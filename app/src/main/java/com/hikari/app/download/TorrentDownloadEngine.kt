package com.hikari.app.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.hikari.app.data.Logs
import com.hikari.app.net.Http
import com.hikari.app.net.PlayerHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TcpEndpoint
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Unified native BitTorrent engine powered by libtorrent4j 2.1.0-39.
 *
 * Tuned for maximum throughput on mobile 4G/5G and Wi-Fi networks:
 *  - Persistent DHT routing table across sessions (instant peer discovery)
 *  - Piece-level fast-resume (`resume.dat`) via SaveResumeDataAlert (no re-hashing)
 *  - Random high listen port + RC4/MSE protocol encryption against ISP throttling
 *  - Active DHT alongside trackers (`use_dht_as_fallback = false`) + PEX + LSD
 *  - TCP-preferred mixed-mode congestion (`mixed_mode_algorithm = 0`) so mobile
 *    uTP latency jitter never throttles fast TCP seeders
 *  - Deep I/O & request queues (300 peers, 2500 out-requests, 16 MiB disk queue, 4 AIO threads)
 *  - Up-to-date public trackers with automatic daily background refresh
 */
object TorrentDownloadEngine {

    private val sessionLock = Any()
    private var sessionManager: SessionManager? = null
    private val activeUsers = AtomicInteger(0)

    /** Active torrent handles (downloads + streams) notified on network handoff. */
    private val activeHandles = ConcurrentHashMap<String, TorrentHandle>()

    /** Connectivity callback for instant 4G/5G <-> Wi-Fi socket recovery. */
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkCm: ConnectivityManager? = null
    private val lastNetworkId = AtomicLong(0L)
    private val lastReopenMs = AtomicLong(0L)

    /** Upload cap during active downloads/streams (200 KiB/s) so asymmetric
     *  mobile 4G/5G uplinks don't saturate and delay incoming TCP ACKs. */
    private const val MOBILE_UPLOAD_LIMIT_BPS = 200 * 1024

    /** Serializes two tasks sharing the exact same infoHash (e.g. two episodes
     *  from one season pack) while distinct torrents run fully in parallel. */
    private val hashLocks = ConcurrentHashMap<String, Mutex>()

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "m2ts",
        "wmv", "flv", "mpg", "mpeg", "3gp", "ogv",
    )

    private val RE_HEX_HASH = Regex("^[A-Fa-f0-9]{40}$")
    private val RE_B32_HASH = Regex("^[A-Z2-7]{32}$", RegexOption.IGNORE_CASE)
    private val RE_BTIH = Regex("btih:([A-Za-z0-9]{32,40})", RegexOption.IGNORE_CASE)
    private val RE_DN = Regex("(?:^|[?&])dn=([^&]+)")

    private const val DHT_STATE_FILENAME = "hikari_torrent_session.state"
    private const val TRACKERS_CACHE_FILENAME = "hikari_trackers_best.txt"
    private const val TRACKERS_REFRESH_MS = 24L * 60L * 60L * 1000L
    private const val TRACKERS_FEED_URL =
        "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt"

    private const val DHT_BOOTSTRAP_NODES =
        "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881"

    /** Verified high-uptime public trackers (ngosang trackers_best.txt). */
    val TRACKERS = listOf(
        "udp://open.stealth.si:80/announce",
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://open.tracker.cl:1337/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.qu.ax:6969/announce",
        "udp://tracker-udp.gbitt.info:80/announce",
        "udp://tracker.theoks.net:6969/announce",
        "udp://tracker.corpscorp.online:80/announce",
        "udp://tracker.startwork.cv:1337/announce",
        "udp://tracker.bittor.pw:1337/announce",
        "udp://tracker2.dler.org:80/announce",
        "http://tracker.dler.org:6969/announce",
        "https://tracker.dler.com:443/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.t-rb.org:6969/announce",
        "https://tracker.ixuexi.click:443/announce",
        "https://tracker.edkj.club:443/announce",
        "https://tracker.aburaya.live:443/announce",
    )

    @Volatile
    private var cachedTrackers: List<String> = TRACKERS
    private val trackersRefreshing = AtomicBoolean(false)

    /** Returns the freshest known tracker list (baked-in + cached daily feed). */
    fun activeTrackers(ctx: Context? = null): List<String> {
        if (ctx != null) maybeRefreshTrackersAsync(ctx.applicationContext)
        return cachedTrackers
    }

    private fun maybeRefreshTrackersAsync(appCtx: Context) {
        val cacheFile = File(appCtx.noBackupFilesDir, TRACKERS_CACHE_FILENAME)
        if (cachedTrackers === TRACKERS && cacheFile.exists() && cacheFile.length() > 0L) {
            runCatching {
                val loaded = parseTrackerLines(cacheFile.readText())
                if (loaded.size >= 8) cachedTrackers = (loaded + TRACKERS).distinct().take(32)
            }
        }
        val stale = !cacheFile.exists() || (System.currentTimeMillis() - cacheFile.lastModified() > TRACKERS_REFRESH_MS)
        if (!stale || !trackersRefreshing.compareAndSet(false, true)) return

        Thread({
            try {
                val req = Request.Builder()
                    .url(TRACKERS_FEED_URL)
                    .header("User-Agent", Http.UA)
                    .build()
                PlayerHttp.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val fresh = parseTrackerLines(body)
                    if (fresh.size >= 8) {
                        val merged = (fresh + TRACKERS).distinct().take(32)
                        cachedTrackers = merged
                        val tmp = File(appCtx.noBackupFilesDir, "$TRACKERS_CACHE_FILENAME.tmp")
                        tmp.writeText(fresh.joinToString("\n"))
                        tmp.renameTo(cacheFile)
                        Logs.log("TorrentDL", "refreshed ${fresh.size} public trackers")
                    }
                }
            } catch (_: Throwable) {
                // Silent fallback to baked-in TRACKERS
            } finally {
                trackersRefreshing.set(false)
            }
        }, "hikari-tracker-sync").apply {
            isDaemon = true
            start()
        }
    }

    private fun parseTrackerLines(raw: String): List<String> =
        raw.lineSequence()
            .map { it.trim() }
            .filter {
                it.startsWith("udp://", ignoreCase = true) ||
                    it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
            }
            .distinct()
            .toList()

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

    internal fun acquireSession(ctx: Context?): SessionManager {
        activeUsers.incrementAndGet()
        return try {
            ensureSession(ctx?.applicationContext)
        } catch (t: Throwable) {
            activeUsers.decrementAndGet()
            throw t
        }
    }

    internal fun releaseSession() {
        val remaining = activeUsers.decrementAndGet()
        if (remaining < 0) activeUsers.set(0)
    }

    private fun buildTunedSettings(listenPort: Int): SettingsPack {
        val sp = SettingsPack()
            .connectionsLimit(300)
            .activeDownloads(10)
            .activeSeeds(4)
            .activeLimit(20)
            .downloadRateLimit(0)
            .uploadRateLimit(MOBILE_UPLOAD_LIMIT_BPS)
            .maxPeerlistSize(1000)

        // Random high port + explicit DHT bootstrap + DHT always active alongside trackers
        sp.setString(
            settings_pack.string_types.listen_interfaces.swigValue(),
            "0.0.0.0:$listenPort,[::]:$listenPort",
        )
        sp.setString(
            settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
            DHT_BOOTSTRAP_NODES,
        )
        sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
        setBoolIfPresent(sp, "use_dht_as_fallback", false)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.prefer_udp_trackers.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)

        // Prevent mobile uTP latency jitter from throttling TCP seeders (0 = prefer_tcp)
        sp.setInteger(settings_pack.int_types.mixed_mode_algorithm.swigValue(), 0)
        // Protocol encryption + RC4 preference to resist carrier BitTorrent shaping
        sp.setInteger(settings_pack.int_types.in_enc_policy.swigValue(), 1)
        sp.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), 1)
        sp.setInteger(settings_pack.int_types.allowed_enc_level.swigValue(), 3)
        sp.setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), true)

        // Swarm & disk I/O throughput tuning (exceeds stock LibreTorrent mobile defaults)
        sp.setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.prioritize_partial_pieces.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), false)
        sp.setBoolean(settings_pack.bool_types.rate_limit_ip_overhead.swigValue(), false)
        sp.setBoolean(settings_pack.bool_types.dont_count_slow_torrents.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), true)
        sp.setInteger(settings_pack.int_types.connection_speed.swigValue(), 150)
        sp.setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), 2500)
        sp.setInteger(settings_pack.int_types.max_queued_disk_bytes.swigValue(), 16 * 1024 * 1024)
        sp.setInteger(settings_pack.int_types.aio_threads.swigValue(), 4)
        sp.setInteger(settings_pack.int_types.send_buffer_watermark.swigValue(), 1024 * 1024)
        sp.setInteger(settings_pack.int_types.send_buffer_low_watermark.swigValue(), 256 * 1024)
        sp.setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), 7)
        sp.setInteger(settings_pack.int_types.request_timeout.swigValue(), 10)
        sp.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 16)
        sp.setInteger(settings_pack.int_types.max_failcount.swigValue(), 2)
        return sp
    }


    /** Sets an optional libtorrent bool setting without hard-linking deprecated
     *  enum constants that may be compiled out in libtorrent 2.0 builds. */
    private fun setBoolIfPresent(sp: SettingsPack, fieldName: String, value: Boolean) {
        runCatching {
            val enumVal = settings_pack.bool_types::class.java.getField(fieldName).get(null)
            if (enumVal is settings_pack.bool_types) {
                sp.setBoolean(enumVal.swigValue(), value)
            }
        }
    }

    private fun loadPersistedSessionParams(appCtx: Context?, sp: SettingsPack): Pair<SessionParams, Boolean> {
        val stateFile = appCtx?.let { File(it.noBackupFilesDir, DHT_STATE_FILENAME) }
        if (stateFile != null && stateFile.exists() && stateFile.length() in 1L..2_097_152L) {
            val loaded = runCatching {
                val bytes = stateFile.readBytes()
                SessionParams::class.java
                    .getConstructor(ByteArray::class.java)
                    .newInstance(bytes)
            }.getOrNull()
            if (loaded != null) return loaded to true
        }
        return SessionParams(sp) to false
    }

    private fun saveSessionState(sm: SessionManager, appCtx: Context?) {
        val dir = appCtx?.noBackupFilesDir ?: return
        runCatching {
            val state = sm.saveState()
            if (state != null && state.isNotEmpty()) {
                val tmp = File(dir, "$DHT_STATE_FILENAME.tmp")
                val dst = File(dir, DHT_STATE_FILENAME)
                tmp.writeBytes(state)
                if (!tmp.renameTo(dst)) {
                    dst.writeBytes(state)
                    tmp.delete()
                }
            }
        }
    }

    private fun ensureSession(appCtx: Context?): SessionManager {
        if (appCtx != null) maybeRefreshTrackersAsync(appCtx)
        synchronized(sessionLock) {
            val existing = sessionManager
            if (existing != null && existing.isRunning) return existing

            val listenPort = (49152..65000).random()
            val sp = buildTunedSettings(listenPort)
            val (params, restoredDht) = loadPersistedSessionParams(appCtx, sp)

            val sm = SessionManager()
            sm.start(params)
            // Always apply tuned settings over restored DHT state
            if (restoredDht) {
                runCatching { sm.applySettings(sp) }
            }
            // Preserve SessionManager's internal alert mask while enabling
            // storage_notification (1<<3) and piece_progress_notification (1<<22).
            runCatching {
                val currentMask = sm.settings()?.getInteger(settings_pack.int_types.alert_mask.swigValue()) ?: 0
                val wantedBits = (1 shl 3) or (1 shl 22)
                if ((currentMask and wantedBits) != wantedBits) {
                    val maskPack = SettingsPack()
                    maskPack.setInteger(
                        settings_pack.int_types.alert_mask.swigValue(),
                        currentMask or wantedBits,
                    )
                    sm.applySettings(maskPack)
                }
            }

            sessionManager = sm
            registerNetworkCallbackLocked(appCtx)
            Logs.log(
                "TorrentDL",
                "libtorrent4j 2.1.0-39 started (port=$listenPort, max 300 peers, " +
                    "ulCap=${MOBILE_UPLOAD_LIMIT_BPS / 1024}KB/s, restoredDht=$restoredDht, DHT+TCP+MSE)",
            )
            return sm
        }
    }

    /** Registers a default-network observer so switching between Wi-Fi and
     *  4G/5G immediately reopens libtorrent sockets and re-announces active
     *  handles instead of waiting for peer timeouts. Caller holds [sessionLock]. */
    private fun registerNetworkCallbackLocked(appCtx: Context?) {
        if (appCtx == null || networkCallback != null) return
        val cm = runCatching {
            appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull() ?: return
        lastNetworkId.set(0L)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val netId = runCatching { network.networkHandle }.getOrDefault(network.hashCode().toLong())
                val prev = lastNetworkId.getAndSet(netId)
                // Skip the initial registration callback; only reopen on real handoffs.
                if (prev != 0L && prev != netId) {
                    onNetworkChanged("network handoff")
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val netId = runCatching { network.networkHandle }.getOrDefault(network.hashCode().toLong())
                val prev = lastNetworkId.get()
                if (prev != 0L && prev != netId &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    lastNetworkId.set(netId)
                    onNetworkChanged("transport change")
                }
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) {
            networkCm = cm
            networkCallback = cb
        }
    }

    /** Unregisters the network observer when the session shuts down. Caller holds [sessionLock]. */
    private fun unregisterNetworkCallbackLocked() {
        val cb = networkCallback ?: return
        val cm = networkCm
        networkCallback = null
        networkCm = null
        lastNetworkId.set(0L)
        if (cm != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    private fun onNetworkChanged(reason: String) {
        val now = System.currentTimeMillis()
        val prevReopen = lastReopenMs.get()
        if (now - prevReopen < 2_500L) return
        if (!lastReopenMs.compareAndSet(prevReopen, now)) return

        val sm = synchronized(sessionLock) { sessionManager } ?: return
        if (!sm.isRunning) return
        runCatching { sm.reopenNetworkSockets() }
        var reannounced = 0
        for (entry in activeHandles.entries) {
            val th = entry.value
            if (th.isValid) {
                runCatching { th.forceReannounce() }
                runCatching { th.forceDHTAnnounce() }
                reannounced++
            } else {
                activeHandles.remove(entry.key, th)
            }
        }
        Logs.log("TorrentDL", "reopened sockets on $reason (re-announced $reannounced active torrent(s))")
    }

    /** Persists DHT routing table, unregisters network callback, and stops the
     *  native session when idle. */
    fun stopIfIdle(ctx: Context? = null) {
        if (activeUsers.get() > 0) return
        synchronized(sessionLock) {
            if (activeUsers.get() > 0) return
            val sm = sessionManager ?: return
            sessionManager = null
            unregisterNetworkCallbackLocked()
            activeHandles.clear()
            saveSessionState(sm, ctx?.applicationContext)
            runCatching { sm.stop() }
            Logs.log("TorrentDL", "libtorrent4j session stopped (idle, DHT state saved)")
        }
    }

    suspend fun download(
        ctx: Context,
        task: DownloadTask,
        workDir: File,
        onProgress: suspend (DlProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): File = withContext(Dispatchers.IO) {
        if (isCancelled()) throw DownloadCancelledException()
        val appCtx = ctx.applicationContext
        val session = acquireSession(appCtx)
        try {
            val metaFile = File(workDir, "meta.torrent")
            val ti = resolveTorrentInfo(
                ctx = appCtx,
                session = session,
                rawLink = task.url,
                headers = task.headers,
                workDir = workDir,
                metaFile = metaFile,
                onStatus = { detail ->
                    onProgress(
                        DlProgress(
                            doneBytes = 0L,
                            totalBytes = -1L,
                            durationMs = 0L,
                            doneDurationMs = 0L,
                            speedBytesPerSec = 0L,
                            statusDetail = detail,
                        )
                    )
                },
                isCancelled = isCancelled,
            )
            val hashHex = ti.infoHash().toHex()
            val lock = hashLocks.getOrPut(hashHex) { Mutex() }
            lock.withLock {
                downloadWithInfo(appCtx, session, ti, task, workDir, onProgress, isCancelled)
            }
        } finally {
            saveSessionState(session, appCtx)
            releaseSession()
        }
    }

    /** Shared handle attachment for both downloads and streaming: cleans any
     *  stale handle for this infoHash, attaches priorities + optional resumeFile,
     *  waits for a valid TorrentHandle, injects active trackers, and announces. */
    internal suspend fun attachTorrentHandle(
        ctx: Context?,
        session: SessionManager,
        ti: TorrentInfo,
        payloadDir: File,
        resumeFile: File?,
        priorities: Array<Priority>,
        flags: torrent_flags_t,
        isCancelled: () -> Boolean,
    ): TorrentHandle {
        val hash = ti.infoHash()
        session.find(hash)?.let { old ->
            if (old.isValid) runCatching { session.remove(old) }
            delay(150)
        }
        val validResume = resumeFile?.takeIf { it.exists() && it.length() > 0L }
        session.download(ti, payloadDir, validResume, priorities, emptyList<TcpEndpoint>(), flags)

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

        activeHandles[hash.toHex()] = th
        for (tr in activeTrackers(ctx)) {
            runCatching { th.addTracker(AnnounceEntry(tr)) }
        }
        runCatching { th.forceReannounce() }
        runCatching { th.forceDHTAnnounce() }
        return th
    }

    internal fun detachTorrentHandle(session: SessionManager, hashHex: String, th: TorrentHandle) {
        activeHandles.remove(hashHex, th)
        if (th.isValid) runCatching { session.remove(th) }
    }

    internal suspend fun resolveTorrentInfo(
        ctx: Context?,
        session: SessionManager,
        rawLink: String,
        headers: Map<String, String>,
        workDir: File,
        metaFile: File,
        onStatus: suspend (String) -> Unit,
        isCancelled: () -> Boolean,
    ): TorrentInfo {
        if (metaFile.exists() && metaFile.length() > 0L) {
            runCatching { return TorrentInfo(metaFile) }
            runCatching { metaFile.delete() }
        }
        if (isCancelled()) throw DownloadCancelledException()
        val rawUrl = normalizeInput(rawLink)
        if (rawUrl.isBlank()) throw IOException("Invalid torrent or magnet link")

        // Case 1: .torrent HTTP(S) URL (e.g. YTS)
        if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
            onStatus("Fetching torrent file…")
            val bytes = fetchTorrentFileBytes(rawUrl, headers)
            metaFile.writeBytes(bytes)
            return TorrentInfo(metaFile)
        }

        // Case 2: Magnet URI — enrich with active public trackers and fetch metadata
        val enrichedMagnet = appendFallbackTrackers(rawUrl, ctx)
        val tmpDir = File(workDir, "meta_tmp").apply { mkdirs() }
        try {
            onStatus("Fetching metadata…")
            // 4 rounds x 20s = up to 80s total, immediately responsive to Pause/Cancel.
            for (round in 1..4) {
                if (isCancelled()) throw DownloadCancelledException()
                if (round > 1) onStatus("Fetching metadata (attempt $round/4)…")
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

    internal fun appendFallbackTrackers(magnet: String, ctx: Context? = null): String {
        val sb = StringBuilder(magnet)
        val lower = magnet.lowercase()
        for (tr in activeTrackers(ctx)) {
            val enc = URLEncoder.encode(tr, "UTF-8")
            if (!lower.contains(enc.lowercase()) && !lower.contains(tr.lowercase())) {
                sb.append("&tr=").append(enc)
            }
        }
        return sb.toString()
    }

    internal fun pickVideoFileIndex(
        ti: TorrentInfo,
        fileIdx: Int,
        fileHint: String,
        fileSize: Long,
    ): Int {
        val files = ti.files()
        val count = files.numFiles()
        if (count <= 1) return 0

        if (fileIdx in 0 until count) return fileIdx

        val hint = fileHint.trim()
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
            if (fileSize > 0L) {
                for (i in 0 until count) {
                    if (files.fileSize(i) == fileSize) return i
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
        appCtx: Context,
        session: SessionManager,
        ti: TorrentInfo,
        task: DownloadTask,
        workDir: File,
        onProgress: suspend (DlProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        val files = ti.files()
        val count = files.numFiles().coerceAtLeast(1)
        val targetIdx = pickVideoFileIndex(ti, task.torrentFileIdx, task.torrentFileHint, task.torrentFileSize)
        val targetRelPath = files.filePath(targetIdx)
        val targetSize = files.fileSize(targetIdx)
        val torrentTitle = ti.name().trim().ifBlank { files.fileName(targetIdx).substringBeforeLast('.') }

        val priorities = Array(count) { i ->
            if (i == targetIdx) Priority.DEFAULT else Priority.IGNORE
        }
        val payloadDir = File(workDir, "payload").apply { mkdirs() }
        val resumeFile = File(workDir, "resume.dat")
        val hashHex = ti.infoHash().toHex()

        val pendingResumeLatch = AtomicReference<CountDownLatch?>(null)
        val resumeListener = object : AlertListener {
            override fun types(): IntArray = intArrayOf(
                AlertType.SAVE_RESUME_DATA.swig(),
                AlertType.SAVE_RESUME_DATA_FAILED.swig(),
            )

            override fun alert(alert: Alert<*>) {
                if (alert is SaveResumeDataAlert) {
                    val h = runCatching { alert.handle().infoHash().toHex() }.getOrNull()
                    if (h != hashHex) return
                    runCatching {
                        val buf = AddTorrentParams.writeResumeData(alert.params()).bencode()
                        if (buf != null && buf.isNotEmpty()) {
                            val tmp = File(workDir, "resume.dat.tmp")
                            tmp.writeBytes(buf)
                            if (!tmp.renameTo(resumeFile)) {
                                resumeFile.writeBytes(buf)
                                tmp.delete()
                            }
                        }
                    }
                    pendingResumeLatch.getAndSet(null)?.countDown()
                } else if (alert.type() == AlertType.SAVE_RESUME_DATA_FAILED) {
                    pendingResumeLatch.getAndSet(null)?.countDown()
                }
            }
        }

        session.addListener(resumeListener)
        val th = try {
            attachTorrentHandle(
                ctx = appCtx,
                session = session,
                ti = ti,
                payloadDir = payloadDir,
                resumeFile = resumeFile,
                priorities = priorities,
                flags = torrent_flags_t(),
                isCancelled = isCancelled,
            )
        } catch (t: Throwable) {
            runCatching { session.removeListener(resumeListener) }
            throw t
        }

        Logs.log(
            "TorrentDL",
            "started '${torrentTitle.take(50)}' file=${targetIdx + 1}/$count " +
                "(${targetSize / 1048576} MB) fastResume=${resumeFile.exists()} path=$targetRelPath",
        )

        var lastReannounce = System.currentTimeMillis()
        var lastResumeSave = System.currentTimeMillis()
        var reportedName = false
        var completed = false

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
                    completed = true
                    Logs.log("TorrentDL", "completed '${torrentTitle.take(50)}' ($doneBytes bytes)")
                    break
                }

                val now = System.currentTimeMillis()
                // Periodically re-announce until swarm saturates so mobile links ramp fast.
                if (peers < 20 && now - lastReannounce > 18_000L) {
                    lastReannounce = now
                    runCatching { th.forceReannounce() }
                    runCatching { th.forceDHTAnnounce() }
                }
                // Checkpoint fast-resume data every 30s so unexpected kills resume instantaneously.
                if (!checking && doneBytes > 0L && now - lastResumeSave > 30_000L) {
                    lastResumeSave = now
                    runCatching { th.saveResumeData() }
                }

                delay(400)
            }
        } finally {
            // Flush fast-resume data on pause/error before detaching the handle.
            if (!completed && th.isValid) {
                val latch = CountDownLatch(1)
                pendingResumeLatch.set(latch)
                if (runCatching { th.saveResumeData() }.isSuccess) {
                    runCatching { latch.await(800, TimeUnit.MILLISECONDS) }
                }
                pendingResumeLatch.set(null)
            } else if (completed) {
                runCatching { resumeFile.delete() }
            }
            detachTorrentHandle(session, hashHex, th)
            runCatching { session.removeListener(resumeListener) }
        }

        val outFile = File(payloadDir, targetRelPath)
        if (!outFile.exists() || outFile.length() <= 0L) {
            throw IOException("Torrent finished but output video file is missing")
        }
        return outFile
    }
}
