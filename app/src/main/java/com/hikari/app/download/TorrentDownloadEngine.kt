package com.hikari.app.download

import com.hikari.app.data.Logs
import com.hikari.app.net.Http
import com.hikari.app.net.PlayerHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TcpEndpoint
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Full native BitTorrent download engine powered by libtorrent4j (the same C++
 * libtorrent core used by LibreTorrent).
 *
 * Uses rarest-first out-of-order piece selection across up to 200 concurrent
 * peers, DHT + PEX + LSD + uTP/TCP, all-tracker announce, single-file priority
 * targeting (skipping sidecar images/samples/.nfo), and on-disk piece-level
 * resume across pauses or process restarts.
 */
object TorrentDownloadEngine {

    private val sessionLock = Any()
    private var sessionManager: SessionManager? = null
    private val activeDownloads = AtomicInteger(0)

    /** Serializes two tasks that happen to share the exact same infoHash
     *  (e.g., two episodes from one season pack) while letting distinct
     *  torrents run completely in parallel. */
    private val hashLocks = ConcurrentHashMap<String, Mutex>()

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "m2ts",
        "wmv", "flv", "mpg", "mpeg", "3gp", "ogv",
    )

    private val RE_HEX_HASH = Regex("^[A-Fa-f0-9]{40}$")
    private val RE_B32_HASH = Regex("^[A-Z2-7]{32}$", RegexOption.IGNORE_CASE)
    private val RE_BTIH = Regex("btih:([A-Za-z0-9]{32,40})", RegexOption.IGNORE_CASE)
    private val RE_DN = Regex("(?:^|[?&])dn=([^&]+)")

    /** Active public trackers added to every torrent so magnets without
     *  trackers (or with stale ones) connect to peers within seconds. */
    val TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.tiny-vps.com:6969/announce",
        "udp://tracker.theoks.net:6969/announce",
        "udp://tracker.bittor.pw:1337/announce",
        "udp://uploads.gamecoast.net:6969/announce",
        "udp://tracker-udp.gbitt.info:80/announce",
        "https://tracker.gbitt.info:443/announce",
        "http://tracker.gbitt.info:80/announce",
        "http://tracker.openbittorrent.com:80/announce",
        "https://tracker.tamersunion.org:443/announce",
        "https://tracker.loligirl.cn:443/announce",
        "udp://tracker1.bt.moack.co.kr:80/announce",
    )

    fun looksLikeTorrent(raw: String): Boolean {
        val s = raw.trim()
        if (s.isBlank()) return false
        if (s.startsWith("magnet:", ignoreCase = true)) return true
        if (RE_HEX_HASH.matches(s) || RE_B32_HASH.matches(s)) return true
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            val clean = s.substringBefore('?').substringBefore('#').lowercase()
            if (clean.endsWith(".torrent")) return true
        }
        return false
    }

    /** Normalizes a magnet link, raw infohash, or .torrent HTTP(S) URL.
     *  Returns empty string if the input is not a valid torrent source. */
    fun normalizeInput(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return ""
        if (s.startsWith("magnet:", ignoreCase = true)) {
            return if (RE_BTIH.containsMatchIn(s) || s.contains("btmh:", ignoreCase = true)) s else ""
        }
        if (RE_HEX_HASH.matches(s) || RE_B32_HASH.matches(s)) {
            return "magnet:?xt=urn:btih:$s"
        }
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            return s
        }
        return ""
    }

    /** Extracts a human-readable display name from a magnet's `dn=` param or
     *  a `.torrent` URL filename, or empty string if none is present. */
    fun displayNameFromLink(raw: String): String {
        val s = raw.trim()
        if (s.startsWith("magnet:", ignoreCase = true)) {
            val m = RE_DN.find(s)?.groupValues?.getOrNull(1) ?: return ""
            return runCatching { URLDecoder.decode(m, "UTF-8").trim() }.getOrDefault("")
        }
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            val seg = s.substringBefore('?').substringBefore('#').substringAfterLast('/')
            if (seg.isBlank()) return ""
            val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
            return decoded.removeSuffix(".torrent").removeSuffix(".TORRENT").trim()
        }
        return ""
    }

    private fun ensureSession(): SessionManager {
        synchronized(sessionLock) {
            val existing = sessionManager
            if (existing != null && existing.isRunning) return existing
            val sp = SettingsPack()
                .connectionsLimit(200)
                .activeDownloads(10)
                .activeSeeds(4)
                .activeLimit(20)
                .downloadRateLimit(0)
                .uploadRateLimit(0)
                .maxPeerlistSize(500)
            sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            sp.setInteger(settings_pack.int_types.connection_speed.swigValue(), 100)
            sp.setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), 1500)
            val sm = SessionManager()
            sm.start(SessionParams(sp))
            sessionManager = sm
            Logs.log("TorrentDL", "libtorrent4j session started (max 200 peers, DHT/PEX/LSD on)")
            return sm
        }
    }

    /** Stops the native session when no torrent downloads are active so it
     *  consumes zero background CPU, network, or RAM when idle. */
    fun stopIfIdle() {
        if (activeDownloads.get() > 0) return
        synchronized(sessionLock) {
            if (activeDownloads.get() > 0) return
            val sm = sessionManager ?: return
            sessionManager = null
            runCatching { sm.stop() }
            Logs.log("TorrentDL", "libtorrent4j session stopped (idle)")
        }
    }

    suspend fun download(
        task: DownloadTask,
        workDir: File,
        onProgress: suspend (DlProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): File = withContext(Dispatchers.IO) {
        if (isCancelled()) throw DownloadCancelledException()
        activeDownloads.incrementAndGet()
        try {
            val session = ensureSession()
            val metaFile = File(workDir, "meta.torrent")
            val ti = resolveMetadata(session, task, workDir, metaFile, onProgress, isCancelled)
            val hashHex = ti.infoHash().toHex()
            val lock = hashLocks.getOrPut(hashHex) { Mutex() }
            lock.withLock {
                downloadWithInfo(session, ti, task, workDir, onProgress, isCancelled)
            }
        } finally {
            activeDownloads.decrementAndGet()
        }
    }

    private suspend fun resolveMetadata(
        session: SessionManager,
        task: DownloadTask,
        workDir: File,
        metaFile: File,
        onProgress: suspend (DlProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): TorrentInfo {
        if (metaFile.exists() && metaFile.length() > 0L) {
            runCatching { return TorrentInfo(metaFile) }
            runCatching { metaFile.delete() }
        }
        if (isCancelled()) throw DownloadCancelledException()
        val rawUrl = normalizeInput(task.url)
        if (rawUrl.isBlank()) throw IOException("Invalid torrent or magnet link")

        // Case 1: .torrent HTTP(S) URL (e.g. YTS)
        if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
            onProgress(DlProgress(0L, -1L, 0L, 0L, speedBytesPerSec = 0L, statusDetail = "Fetching torrent file…"))
            val bytes = fetchTorrentFileBytes(rawUrl, task.headers)
            metaFile.writeBytes(bytes)
            return TorrentInfo(metaFile)
        }

        // Case 2: Magnet URI — enrich with active public trackers and fetch metadata
        val enrichedMagnet = appendFallbackTrackers(rawUrl)
        val tmpDir = File(workDir, "meta_tmp").apply { mkdirs() }
        try {
            onProgress(
                DlProgress(
                    doneBytes = 0L,
                    totalBytes = -1L,
                    durationMs = 0L,
                    doneDurationMs = 0L,
                    speedBytesPerSec = 0L,
                    statusDetail = "Fetching metadata…",
                )
            )
            // 4 rounds x 20s = up to 80s total, immediately responsive to Pause/Cancel.
            for (round in 1..4) {
                if (isCancelled()) throw DownloadCancelledException()
                if (round > 1) {
                    onProgress(
                        DlProgress(
                            doneBytes = 0L,
                            totalBytes = -1L,
                            durationMs = 0L,
                            doneDurationMs = 0L,
                            speedBytesPerSec = 0L,
                            statusDetail = "Fetching metadata (attempt $round/4)…",
                        )
                    )
                }
                val data = fetchMagnetCancellable(session, enrichedMagnet, 20, tmpDir, isCancelled)
                if (data != null && data.isNotEmpty()) {
                    metaFile.writeBytes(data)
                    val ti = runCatching { TorrentInfo(metaFile) }.getOrNull()
                    if (ti != null) return ti
                    runCatching { metaFile.delete() }
                }
            }
            throw IOException("Could not fetch torrent metadata (no peers responded)")
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }
    }

    private suspend fun fetchMagnetCancellable(
        session: SessionManager,
        magnet: String,
        timeoutSec: Int,
        tmpDir: File,
        isCancelled: () -> Boolean,
    ): ByteArray? {
        val resultRef = AtomicReference<ByteArray?>(null)
        val errRef = AtomicReference<Throwable?>(null)
        val worker = Thread({
            try {
                resultRef.set(session.fetchMagnet(magnet, timeoutSec, tmpDir))
            } catch (t: Throwable) {
                errRef.set(t)
            }
        }, "hikari-magnet-meta").apply {
            isDaemon = true
            start()
        }
        while (worker.isAlive) {
            if (isCancelled()) {
                worker.interrupt()
                throw DownloadCancelledException()
            }
            delay(200)
        }
        if (isCancelled()) throw DownloadCancelledException()
        val err = errRef.get()
        if (err != null) {
            Logs.log("TorrentDL", "fetchMagnet round note: ${err.message}")
        }
        return resultRef.get()
    }

    private fun fetchTorrentFileBytes(url: String, headers: Map<String, String>): ByteArray {
        val ua = headers["User-Agent"]?.takeIf { it.isNotBlank() } ?: Http.UA
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank() && !k.equals("User-Agent", true)) header(k, v)
            }
            header("User-Agent", ua)
        }.build()
        PlayerHttp.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Torrent file HTTP ${resp.code}")
            val ct = resp.header("Content-Type").orEmpty()
            if (ct.contains("text/html", ignoreCase = true)) {
                throw IOException("Server returned a web page instead of a .torrent file")
            }
            val bytes = resp.body?.bytes() ?: throw IOException("Empty .torrent file")
            if (bytes.isEmpty() || bytes[0] != 'd'.code.toByte()) {
                throw IOException("Downloaded file is not a valid .torrent")
            }
            return bytes
        }
    }

    private fun appendFallbackTrackers(magnet: String): String {
        val sb = StringBuilder(magnet)
        val lower = magnet.lowercase()
        for (tr in TRACKERS) {
            val enc = URLEncoder.encode(tr, "UTF-8")
            if (!lower.contains(enc.lowercase()) && !lower.contains(tr.lowercase())) {
                sb.append("&tr=").append(enc)
            }
        }
        return sb.toString()
    }

    private fun selectTargetFileIndex(ti: TorrentInfo, task: DownloadTask): Int {
        val files = ti.files()
        val count = files.numFiles()
        if (count <= 1) return 0

        if (task.torrentFileIdx in 0 until count) return task.torrentFileIdx

        val hint = task.torrentFileHint.trim()
        if (hint.isNotBlank()) {
            for (i in 0 until count) {
                val p = files.filePath(i).trim()
                val n = files.fileName(i).trim()
                if (p.equals(hint, ignoreCase = true) ||
                    n.equals(hint, ignoreCase = true) ||
                    p.endsWith("/$hint", ignoreCase = true) ||
                    p.endsWith(hint, ignoreCase = true)
                ) {
                    return i
                }
            }
            if (task.torrentFileSize > 0L) {
                for (i in 0 until count) {
                    if (files.fileSize(i) == task.torrentFileSize) return i
                }
            }
        }

        // Largest video file in the torrent
        var bestVideo = -1
        var bestVideoSize = -1L
        for (i in 0 until count) {
            val ext = files.fileName(i).substringAfterLast('.', "").lowercase()
            if (ext in VIDEO_EXTENSIONS) {
                val sz = files.fileSize(i)
                if (sz > bestVideoSize) {
                    bestVideoSize = sz
                    bestVideo = i
                }
            }
        }
        if (bestVideo >= 0) return bestVideo

        // Non-video torrent fallback: largest file overall
        var bestAny = 0
        var bestAnySize = -1L
        for (i in 0 until count) {
            val sz = files.fileSize(i)
            if (sz > bestAnySize) {
                bestAnySize = sz
                bestAny = i
            }
        }
        return bestAny
    }

    private suspend fun downloadWithInfo(
        session: SessionManager,
        ti: TorrentInfo,
        task: DownloadTask,
        workDir: File,
        onProgress: suspend (DlProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        val files = ti.files()
        val count = files.numFiles().coerceAtLeast(1)
        val targetIdx = selectTargetFileIndex(ti, task)
        val targetRelPath = files.filePath(targetIdx)
        val targetSize = files.fileSize(targetIdx)
        val torrentTitle = ti.name().trim().ifBlank { files.fileName(targetIdx).substringBeforeLast('.') }

        val priorities = Array(count) { i ->
            if (i == targetIdx) Priority.DEFAULT else Priority.IGNORE
        }
        val payloadDir = File(workDir, "payload").apply { mkdirs() }

        // Clear any lingering handle for this infoHash before attaching fresh priorities.
        val hash = ti.infoHash()
        session.find(hash)?.let { old ->
            if (old.isValid) runCatching { session.remove(old) }
            delay(150)
        }

        session.download(ti, payloadDir, null, priorities, emptyList<TcpEndpoint>(), torrent_flags_t())

        var handle: TorrentHandle? = null
        for (wait in 0 until 50) {
            if (isCancelled()) {
                session.find(hash)?.let { if (it.isValid) runCatching { session.remove(it) } }
                throw DownloadCancelledException()
            }
            val found = session.find(hash)
            if (found != null && found.isValid) {
                handle = found
                break
            }
            delay(100)
        }
        val th = handle ?: throw IOException("Torrent engine could not initialize task")

        Logs.log(
            "TorrentDL",
            "started '${torrentTitle.take(50)}' file=${targetIdx + 1}/$count " +
                "(${targetSize / 1048576} MB) path=$targetRelPath",
        )

        // Inject fallback trackers and trigger immediate peer discovery.
        for (tr in TRACKERS) {
            runCatching { th.addTracker(AnnounceEntry(tr)) }
        }
        runCatching { th.forceReannounce() }
        runCatching { th.forceDHTAnnounce() }

        var lastReannounce = System.currentTimeMillis()
        var reportedName = false
        try {
            while (true) {
                if (isCancelled()) throw DownloadCancelledException()
                if (!th.isValid) throw IOException("Torrent handle became invalid")

                val st = th.status()
                val err = st.errorCode()
                if (err != null && err.isError) {
                    throw IOException(err.message.orEmpty().ifBlank { "Torrent error" })
                }

                val state = st.state()
                val fp = runCatching { th.fileProgress() }.getOrNull()
                val doneBytes = if (fp != null && targetIdx in fp.indices) {
                    fp[targetIdx]
                } else {
                    st.totalWantedDone()
                }
                val totalBytes = if (targetSize > 0L) targetSize else st.totalWanted()
                val speed = maxOf(st.downloadPayloadRate(), st.downloadRate()).toLong().coerceAtLeast(0L)
                val peers = st.numPeers().coerceAtLeast(0)
                val seeds = st.numSeeds().coerceAtLeast(0)

                val detail = when (state) {
                    TorrentStatus.State.CHECKING_FILES,
                    TorrentStatus.State.CHECKING_RESUME_DATA -> "Checking files…"
                    TorrentStatus.State.DOWNLOADING_METADATA -> "Fetching metadata…"
                    else -> if (peers == 0 && doneBytes == 0L) "Finding peers…" else null
                }

                val resolved = if (!reportedName && torrentTitle.isNotBlank()) {
                    reportedName = true
                    torrentTitle
                } else {
                    null
                }

                onProgress(
                    DlProgress(
                        doneBytes = doneBytes,
                        totalBytes = totalBytes,
                        durationMs = 0L,
                        doneDurationMs = 0L,
                        speedBytesPerSec = speed,
                        peers = peers,
                        seeds = seeds,
                        statusDetail = detail,
                        resolvedName = resolved,
                    )
                )

                val checking = state == TorrentStatus.State.CHECKING_FILES ||
                    state == TorrentStatus.State.CHECKING_RESUME_DATA
                val fileComplete = !checking && (
                    st.isFinished ||
                        st.isSeeding ||
                        (totalBytes > 0L && doneBytes >= totalBytes)
                    )
                if (fileComplete) {
                    Logs.log("TorrentDL", "completed '${torrentTitle.take(50)}' ($doneBytes bytes)")
                    break
                }

                // Periodically re-announce if swarm is quiet so mobile network switches recover fast.
                val now = System.currentTimeMillis()
                if (peers < 5 && now - lastReannounce > 25_000L) {
                    lastReannounce = now
                    runCatching { th.forceReannounce() }
                    runCatching { th.forceDHTAnnounce() }
                }

                delay(400)
            }
        } finally {
            // Always detach handle on completion, pause, or error so seeding
            // stops immediately; files remain on disk for export or resume.
            if (th.isValid) runCatching { session.remove(th) }
        }

        val outFile = File(payloadDir, targetRelPath)
        if (!outFile.exists() || outFile.length() <= 0L) {
            throw IOException("Torrent finished but output video file is missing")
        }
        return outFile
    }
}
