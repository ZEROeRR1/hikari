package com.hikari.app.download

import android.content.Context
import com.hikari.app.data.Logs
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.PieceFinishedAlert
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock

/**
 * Lightweight local HTTP streamer backed by the shared libtorrent4j session
 * and NanoHTTPD — replaces the bundled Go TorrServer (`libgojni.so`).
 *
 * Uses event-driven [PieceFinishedAlert] wakeups, prioritizes opening header
 * pieces + closing tail pieces (MP4 moov / MKV cues) + a 12-piece sliding
 * lookahead window with [Priority.TOP_PRIORITY], and serves full HTTP 206
 * byte ranges from `127.0.0.1`.
 */
object TorrentStreamServer {

    private class ActiveStream(
        val token: String,
        val hashHex: String,
        val session: SessionManager,
        val handle: TorrentHandle,
        val listener: AlertListener,
        val pieceLock: ReentrantLock,
        val pieceCond: Condition,
        val file: File,
        val fileSize: Long,
        val fileOffset: Long,
        val pieceLength: Int,
        val totalPieces: Int,
        val mime: String,
        val workDir: File,
        val alive: AtomicBoolean = AtomicBoolean(true),
    )

    private val lock = Any()
    @Volatile
    private var active: ActiveStream? = null
    private var httpServer: LocalHttpServer? = null

    private fun ensureHttpServer(): LocalHttpServer {
        synchronized(lock) {
            val existing = httpServer
            if (existing != null && existing.isAlive) return existing
            val srv = LocalHttpServer()
            srv.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            httpServer = srv
            Logs.log("TorrentStream", "local HTTP server listening on 127.0.0.1:${srv.listeningPort}")
            return srv
        }
    }

    /** Resolves a magnet/hash/.torrent source into a local HTTP stream URL
     *  ready for ExoPlayer. Any previous active stream is stopped first. */
    suspend fun startStream(
        context: Context,
        rawLink: String,
        headers: Map<String, String> = emptyMap(),
        fileIdx: Int = -1,
        fileHint: String = "",
        fileSizeHint: Long = 0L,
        isCancelled: () -> Boolean = { false },
    ): String = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        stopActive(appCtx)
        if (isCancelled()) throw DownloadCancelledException()

        val rootCache = File(appCtx.cacheDir, "torrent_stream").apply { mkdirs() }
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        val workDir = File(rootCache, token).apply { mkdirs() }
        val session = TorrentDownloadEngine.acquireSession(appCtx)
        var transferredOwnership = false
        var listenerAdded: AlertListener? = null

        try {
            val metaFile = File(workDir, "meta.torrent")
            val ti = TorrentDownloadEngine.resolveTorrentInfo(
                ctx = appCtx,
                session = session,
                rawLink = rawLink,
                headers = headers,
                workDir = workDir,
                metaFile = metaFile,
                onStatus = {},
                isCancelled = isCancelled,
            )

            val files = ti.files()
            val count = files.numFiles().coerceAtLeast(1)
            val targetIdx = TorrentDownloadEngine.pickVideoFileIndex(ti, fileIdx, fileHint, fileSizeHint)
            val targetRelPath = files.filePath(targetIdx)
            val targetName = files.fileName(targetIdx)
            val targetSize = files.fileSize(targetIdx)
            val targetOffset = files.fileOffset(targetIdx)
            val pieceLen = ti.pieceLength().coerceAtLeast(16384)
            val totalPieces = ti.numPieces().coerceAtLeast(1)
            val hashHex = ti.infoHash().toHex()

            val priorities = Array(count) { i ->
                if (i == targetIdx) Priority.DEFAULT else Priority.IGNORE
            }
            val payloadDir = File(workDir, "payload").apply { mkdirs() }

            val pieceLock = ReentrantLock()
            val pieceCond = pieceLock.newCondition()
            val listener = object : AlertListener {
                override fun types(): IntArray = intArrayOf(AlertType.PIECE_FINISHED.swig())
                override fun alert(alert: Alert<*>) {
                    if (alert is PieceFinishedAlert) {
                        val h = runCatching { alert.handle().infoHash().toHex() }.getOrNull()
                        if (h == hashHex) {
                            pieceLock.lock()
                            try {
                                pieceCond.signalAll()
                            } finally {
                                pieceLock.unlock()
                            }
                        }
                    }
                }
            }
            session.addListener(listener)
            listenerAdded = listener

            val th = TorrentDownloadEngine.attachTorrentHandle(
                ctx = appCtx,
                session = session,
                ti = ti,
                payloadDir = payloadDir,
                resumeFile = null,
                priorities = priorities,
                flags = TorrentFlags.SEQUENTIAL_DOWNLOAD,
                isCancelled = isCancelled,
            )

            // Prioritize opening header pieces AND closing tail pieces (MP4 moov / MKV cues).
            val firstPiece = (targetOffset / pieceLen).toInt().coerceIn(0, totalPieces - 1)
            val lastPiece = (((targetOffset + targetSize - 1L).coerceAtLeast(targetOffset)) / pieceLen)
                .toInt().coerceIn(firstPiece, totalPieces - 1)
            for (p in firstPiece..minOf(firstPiece + 5, lastPiece)) {
                runCatching {
                    th.piecePriority(p, Priority.TOP_PRIORITY)
                    th.setPieceDeadline(p, (p - firstPiece) * 200)
                }
            }
            for (p in maxOf(firstPiece, lastPiece - 1)..lastPiece) {
                runCatching {
                    th.piecePriority(p, Priority.TOP_PRIORITY)
                    th.setPieceDeadline(p, 0)
                }
            }

            val streamFile = File(payloadDir, targetRelPath)
            val mime = mimeForFile(targetName)
            val srv = ensureHttpServer()
            val stream = ActiveStream(
                token = token,
                hashHex = hashHex,
                session = session,
                handle = th,
                listener = listener,
                pieceLock = pieceLock,
                pieceCond = pieceCond,
                file = streamFile,
                fileSize = targetSize,
                fileOffset = targetOffset,
                pieceLength = pieceLen,
                totalPieces = totalPieces,
                mime = mime,
                workDir = workDir,
            )
            synchronized(lock) {
                active = stream
                transferredOwnership = true
            }

            val url = "http://127.0.0.1:${srv.listeningPort}/stream?token=$token"
            Logs.log(
                "TorrentStream",
                "ready '$targetName' (${targetSize / 1048576} MB, pieces $firstPiece..$lastPiece) -> $url",
            )
            url
        } finally {
            if (!transferredOwnership) {
                listenerAdded?.let { runCatching { session.removeListener(it) } }
                runCatching { workDir.deleteRecursively() }
                TorrentDownloadEngine.releaseSession()
                TorrentDownloadEngine.stopIfIdle(appCtx)
            }
        }
    }

    /** Stops any active torrent stream, shuts down the idle loopback HTTP
     *  server socket, removes its listener & libtorrent handle, wipes temporary
     *  stream bytes, and saves DHT state if idle. */
    fun stopActive(ctx: Context? = null) {
        val prev: ActiveStream?
        val idleServer: LocalHttpServer?
        synchronized(lock) {
            prev = active
            active = null
            idleServer = httpServer
            httpServer = null
        }
        if (idleServer != null) {
            runCatching { idleServer.stop() }
            Logs.log("TorrentStream", "local HTTP server stopped (idle)")
        }
        if (prev != null) {
            prev.alive.set(false)
            prev.pieceLock.lock()
            try {
                prev.pieceCond.signalAll()
            } finally {
                prev.pieceLock.unlock()
            }
            runCatching { prev.session.removeListener(prev.listener) }
            TorrentDownloadEngine.detachTorrentHandle(prev.session, prev.hashHex, prev.handle)
            runCatching { prev.workDir.deleteRecursively() }
            TorrentDownloadEngine.releaseSession()
            TorrentDownloadEngine.stopIfIdle(ctx)
        }
    }

    private fun mimeForFile(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts", "m2ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }

    private class LocalHttpServer : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val token = session.parameters["token"]?.firstOrNull().orEmpty()
            val st = active
            if (st == null || !st.alive.get() || st.token != token) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Stream closed")
            }

            val totalLen = st.fileSize
            if (totalLen <= 0L) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Unknown size")
            }

            val rangeHeader = session.headers["range"]
            var start = 0L
            var end = totalLen - 1L
            var isPartial = false

            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true)) {
                val spec = rangeHeader.substring(6).substringBefore(',').trim()
                val dash = spec.indexOf('-')
                if (dash >= 0) {
                    val sPart = spec.substring(0, dash).trim()
                    val ePart = spec.substring(dash + 1).trim()
                    if (sPart.isEmpty() && ePart.isNotEmpty()) {
                        val suffix = ePart.toLongOrNull() ?: 0L
                        start = (totalLen - suffix).coerceAtLeast(0L)
                        end = totalLen - 1L
                        isPartial = true
                    } else if (sPart.isNotEmpty()) {
                        start = sPart.toLongOrNull() ?: 0L
                        end = ePart.toLongOrNull()?.coerceAtMost(totalLen - 1L) ?: (totalLen - 1L)
                        isPartial = true
                    }
                }
            }

            if (start < 0L || start >= totalLen || end < start) {
                return newFixedLengthResponse(
                    Response.Status.RANGE_NOT_SATISFIABLE,
                    MIME_PLAINTEXT,
                    "",
                ).apply {
                    addHeader("Content-Range", "bytes */$totalLen")
                }
            }

            val contentLen = end - start + 1L
            if (session.method == Method.HEAD) {
                val status = if (isPartial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
                return newFixedLengthResponse(status, st.mime, "").apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Length", contentLen.toString())
                    if (isPartial) addHeader("Content-Range", "bytes $start-$end/$totalLen")
                }
            }

            val stream = TorrentPieceInputStream(st, start, end)
            val status = if (isPartial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
            return newFixedLengthResponse(status, st.mime, stream, contentLen).apply {
                addHeader("Accept-Ranges", "bytes")
                if (isPartial) addHeader("Content-Range", "bytes $start-$end/$totalLen")
            }
        }
    }

    /** Event-driven byte-range InputStream that wakes immediately on
     *  [PieceFinishedAlert] and maintains a 12-piece priority lookahead window. */
    private class TorrentPieceInputStream(
        private val st: ActiveStream,
        startOffset: Long,
        private val endOffset: Long,
    ) : InputStream() {

        private var pos = startOffset
        private var raf: RandomAccessFile? = null
        private var closed = false
        private var lastScheduledPiece = -1

        private fun pieceFor(filePos: Long): Int =
            ((st.fileOffset + filePos) / st.pieceLength).toInt().coerceIn(0, st.totalPieces - 1)

        private fun prioritizeLookahead(piece: Int) {
            if (piece == lastScheduledPiece) return
            lastScheduledPiece = piece
            val lastFilePiece = pieceFor((st.fileSize - 1L).coerceAtLeast(0L))
            val windowEnd = minOf(piece + 12, lastFilePiece)
            for (p in piece..windowEnd) {
                runCatching {
                    if (!st.handle.havePiece(p)) {
                        val prio = if (p <= piece + 4) Priority.TOP_PRIORITY else Priority.SIX
                        st.handle.piecePriority(p, prio)
                        st.handle.setPieceDeadline(p, (p - piece) * 300)
                    }
                }
            }
        }

        private fun waitForPiece(piece: Int): Boolean {
            prioritizeLookahead(piece)
            val deadline = System.currentTimeMillis() + 90_000L
            while (!closed && st.alive.get()) {
                if (!st.handle.isValid) return false
                val ready = runCatching { st.handle.havePiece(piece) }.getOrDefault(false)
                if (ready && st.file.exists()) {
                    return true
                }
                if (System.currentTimeMillis() > deadline) return false
                st.pieceLock.lock()
                try {
                    if (closed || !st.alive.get()) return false
                    st.pieceCond.await(60, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    return false
                } finally {
                    st.pieceLock.unlock()
                }
            }
            return false
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed || !st.alive.get() || pos > endOffset) return -1
            val piece = pieceFor(pos)
            if (!waitForPiece(piece)) return -1

            var r = raf
            if (r == null) {
                r = try {
                    RandomAccessFile(st.file, "r")
                } catch (_: Throwable) {
                    return -1
                }
                raf = r
            }

            val absPos = st.fileOffset + pos
            val pieceEndAbs = ((piece.toLong() + 1L) * st.pieceLength.toLong())
            val availInPiece = (pieceEndAbs - absPos).coerceAtLeast(1L)
            val remaining = (endOffset - pos + 1L)
            val toRead = minOf(len.toLong(), remaining, availInPiece).toInt()
            if (toRead <= 0) return -1

            var tries = 0
            while (r.length() <= pos && tries < 25 && !closed && st.alive.get()) {
                tries++
                try {
                    Thread.sleep(30)
                } catch (_: InterruptedException) {
                    return -1
                }
            }
            if (r.length() <= pos) return -1

            r.seek(pos)
            val n = r.read(b, off, toRead)
            if (n > 0) pos += n
            return n
        }

        override fun close() {
            closed = true
            runCatching { raf?.close() }
            raf = null
        }
    }
}
