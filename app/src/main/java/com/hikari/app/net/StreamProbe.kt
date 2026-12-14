package com.hikari.app.net

import androidx.media3.common.MimeTypes
import com.hikari.app.HikariApp
import com.hikari.app.data.StreamSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object StreamProbe {

    /** The resolved form of a stream URL: what to actually play, and the mime
     *  to force (HLS/DASH) or null to let ExoPlayer sniff a normal container. */
    data class Resolved(val url: String, val mime: String?, val referer: String? = null)

    private val badUrls = ConcurrentHashMap.newKeySet<String>()

    /** True when a probe has already reached [url] and been told it is dead. */
    fun knownBad(url: String): Boolean = url.isNotBlank() && url in badUrls

    private const val MAX_DEPTH = 3
    // Fix 4 (don't buffer bodies): 16KB is plenty to sniff #EXTM3U / <MPD /
    // ftyp + mine wrapper-page URLs. The old 128KB × dozens of parallel
    // probes is what filled the 512MB heap and OOM'd in okio.Segment.
    private const val HEAD_BYTES = 16_384
    private const val HTML_HEAD_BYTES = 32_768
    private const val RANGE_BYTES = "bytes=0-16383"
    private const val OCTET_SNIFF_BYTES = 8_192
    // Fix 2 (lazy probe): warm only the head of the list (origin-first), the
    // rest resolve on tap/failover. The full list still shows — warm only
    // affects pre-play verification, never what the sheet lists.
    private const val WARM_TOP_N = 12
    // Fix 3 (cap fan-out): top-level candidate race + candidate count.
    private const val FOLLOW_TOP_FANOUT = 2
    private const val CANDIDATE_MAX = 5

    /** Probe budgets, scaled up while the Settings "Slow connection mode"
     *  toggle is on (see [NetTuning]). */
    private val RESOLVE_TIMEOUT_MS get() = NetTuning.timeout(12_000L)
    private val SHARED_WAIT_MS get() = NetTuning.timeout(14_000L)
    private const val CACHE_FILE = "stream_probe_cache.json"
    private const val CACHE_MAX = 400
    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    /** Detached scope for [warmAsync] so a caller never waits on warming. */
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** In-flight resolutions, so a source-search warm and the player's own
     *  probe for the same URL share a single network walk instead of racing. */
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<Resolved?>>()

    // Fix 3 (cap fan-out): 4 concurrent resolutions max. Probes share the
    // playback pool; 10 × multi-warm × 4-thread candidate races = 60+ parallel
    // bodies in the crash log. 4 keeps picks fast without the spike.
    private val resolveGate = Semaphore(4)
    // One warm at a time: overlapping warmAsync calls used to run concurrently
    // (search + player + detail each warming 100 URLs). tryLock coalesces them.
    private val warmMutex = Mutex()
    // Fix 5 (cancellable): every in-flight probe Call, so a timeout / low-memory
    // trim can actually unblock the socket instead of leaving the thread parked.
    private val activeCalls = ConcurrentHashMap<okhttp3.Call, Boolean>()
    private val callsByUrl = ConcurrentHashMap<String, MutableSet<okhttp3.Call>>()

    /** Cancel in-flight probe network calls (all, or one URL). Unblocks the
     *  socket reads that withTimeoutOrNull alone cannot interrupt. */
    fun cancelInFlight(url: String? = null) {
        try {
            if (url != null) {
                callsByUrl[url]?.toList()?.forEach { runCatching { it.cancel() } }
            } else {
                activeCalls.keys.toList().forEach { runCatching { it.cancel() } }
            }
        } catch (_: Throwable) { }
    }

    /** url -> resolved form. Shared across the whole app (and read first by the
     *  player, so ANY earlier resolution — source search, a previous play, a
     *  previous session — makes this play start instantly). */
    private val cache = ConcurrentHashMap<String, Resolved>()
    private val cacheAt = ConcurrentHashMap<String, Long>()

    /** OkHttp timeouts are fixed when the client is built, so the client is
     *  rebuilt (from the shared playback pool) whenever the slow-connection
     *  toggle flips — otherwise a client cached for a fast connection would
     *  keep its short 6s/8s budgets after the user enabled slow mode. */
    @Volatile
    private var clientCache: OkHttpClient? = null

    private val client: OkHttpClient
        get() = clientCache ?: synchronized(this) {
            clientCache ?: PlayerHttp.client.newBuilder()
                .connectTimeout(NetTuning.timeout(6_000L), TimeUnit.MILLISECONDS)
                .readTimeout(NetTuning.timeout(8_000L), TimeUnit.MILLISECONDS)
                .build()
                .also { clientCache = it }
        }

    init {
        NetTuning.onChange { clientCache = null }
    }

    private val tokenRe = Regex("""https?://[^\s"'<>\\]+""")

    @Volatile
    private var loaded = false

    private fun cacheFile(): File? =
        runCatching { File(HikariApp.instance.cacheDir, CACHE_FILE) }.getOrNull()

    /** Loads the on-disk cache once, lazily, so replaying a server the user
     *  played in a previous session needs no network at all. */
    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val f = cacheFile() ?: return
            if (!f.exists()) return
            val obj = JSONObject(f.readText())
            obj.keys().forEach { k ->
                val o = obj.optJSONObject(k) ?: return@forEach
                val u = o.optString("u")
                val at = o.optLong("at", 0L)
                if (u.isNotBlank() && at > 0L && System.currentTimeMillis() - at < CACHE_TTL_MS) {
                    cache[k] = Resolved(
                        u,
                        o.optString("m").ifBlank { null },
                        o.optString("r").ifBlank { null },
                    )
                    cacheAt[k] = at
                }
            }
        }
    }

    private fun persist() {
        runCatching {
            val f = cacheFile() ?: return
            val obj = JSONObject()
            cache.entries.toList().takeLast(CACHE_MAX).forEach { (k, v) ->
                obj.put(
                    k,
                    JSONObject()
                        .put("u", v.url)
                        .put("m", v.mime ?: "")
                        .put("r", v.referer ?: "")
                        .put("at", cacheAt[k] ?: System.currentTimeMillis()),
                )
            }
            f.writeText(obj.toString())
        }
    }

    /** The already-known resolution for [url], if any (never hits the network). */
    fun cached(url: String): Resolved? {
        if (url.isBlank()) return null
        ensureLoaded()
        val at = cacheAt[url]
        if (at != null && System.currentTimeMillis() - at < CACHE_TTL_MS) return cache[url]
        cache.remove(url)
        cacheAt.remove(url)
        return null
    }

    /** Drop a resolved wrapper link after a playback failure so the next attempt
     *  asks the provider/extractor for a fresh signed URL rather than replaying
     *  the same dead resolution. */
    fun invalidate(url: String) {
        cache.remove(url)
        cacheAt.remove(url)
        badUrls.remove(url)
    }

    /** Resolves [url] to its playable form, or null when nothing was found (or
     *  the whole walk exceeded [RESOLVE_TIMEOUT_MS]). Successful results are
     *  cached in memory AND on disk, so the same URL never probes twice.
     *  Concurrent callers for the same URL share one network walk. */
    suspend fun resolve(url: String, headers: Map<String, String>): Resolved? =
        withContext(Dispatchers.IO) {
            if (url.isBlank()) return@withContext null
            val t0 = System.currentTimeMillis()
            val host = runCatching { java.net.URI(url).host ?: "-" }.getOrDefault("-")
            com.hikari.app.data.Logs.log("Probe", "resolve start host=$host urlLen=${url.length}")
            ensureLoaded()
            cache[url]?.let { return@withContext it }
            val mine = CompletableDeferred<Resolved?>()
            val existing = inflight.putIfAbsent(url, mine)
            if (existing != null) {
                return@withContext withTimeoutOrNull(SHARED_WAIT_MS) { existing.await() }
            }
            try {
                val deadline = System.currentTimeMillis() + RESOLVE_TIMEOUT_MS
                val task = bgScope.async {
                    resolveGate.withPermit { follow(url, headers, 0, deadline) }
                }
                var resolved: Resolved? = null
                try {
                    resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS + 8_000L) { task.await() }
                } catch (_: Throwable) { resolved = null }
                if (task.isActive) {
                    task.cancel()
                    cancelInFlight(url)
                }
                if (resolved != null) {
                    cache[url] = resolved
                    cacheAt[url] = System.currentTimeMillis()
                    persist()
                }
                runCatching { mine.complete(resolved) }
                com.hikari.app.data.Logs.log(
                    "Probe",
                    "resolve end host=$host in ${System.currentTimeMillis() - t0}ms " +
                        "hit=${resolved != null} mime=${resolved?.mime ?: "-"}",
                )
                resolved
            } finally {
                inflight.remove(url, mine)
                runCatching { mine.complete(null) }
            }
        }

    /** Fire-and-forget [warm] on a process-wide scope, so callers (the source
     *  search, the detail screen, the player) can start resolving the servers
     *  they just discovered without waiting on the network. */
    fun warmAsync(sources: List<StreamSource>) {
        if (sources.isEmpty()) return
        if (!warmMutex.tryLock()) return
        bgScope.launch {
            try { runCatching { warm(sources) } }
            finally { runCatching { warmMutex.unlock() } }
        }
    }

    /** Extension-local proxy URLs are never probed: their ?url= tokens are
     *  single-use — a probe burns the token the play needs. */
    private fun isLoopbackUrl(url: String): Boolean = runCatching { java.net.URI(url).host?.lowercase() }
        .getOrNull()?.let { it == "localhost" || it == "127.0.0.1" || it == "::1" || it == "[::1]" } == true

    /** True when a source URL needs probing: an http(s) non-torrent that isn't
     *  already flagged HLS/DASH and has no media extension ExoPlayer's own
     *  extractors could sniff. */
    fun needsResolve(
        url: String,
        isTorrent: Boolean = false,
        isM3u8: Boolean = false,
        isMpd: Boolean = false,
    ): Boolean {
        if (isTorrent || isM3u8 || isMpd) return false
        if (isLoopbackUrl(url)) return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (url.contains(".m3u8", true) || url.contains(".mpd", true)) return false
        if (url.contains("master.txt", true)) return false
        return !hasMediaExtension(url)
    }

    private val MEDIA_EXTENSIONS = listOf(
        ".mp4", ".webm", ".mkv", ".flv", ".avi", ".mov", ".m4v", ".m4s",
        ".ts", ".mp3", ".aac", ".ogg", ".ogv", ".m4a", ".wav", ".flac",
        ".3gp", ".mpg", ".mpeg", ".opus", ".wmv",
    )

    private val ARCHIVE_EXTENSIONS = listOf(".zip", ".rar", ".7z", ".tar", ".gz", ".001")

    fun isArchive(url: String): Boolean {
        if (url.isBlank()) return false
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return ARCHIVE_EXTENSIONS.any { path.endsWith(it) }
    }

    private fun hasMediaExtension(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#')
        return MEDIA_EXTENSIONS.any { clean.endsWith(it, ignoreCase = true) }
    }

    /** Returns [src] rewritten to its resolved URL/mime — or [src] unchanged
     *  when [resolved] adds nothing. */
    fun apply(src: StreamSource, resolved: Resolved): StreamSource {
        val m3u8 = resolved.mime == MimeTypes.APPLICATION_M3U8
        val mpd = resolved.mime == MimeTypes.APPLICATION_MPD
        val hasRef = src.headers.keys.any { it.equals("Referer", ignoreCase = true) }
        val newHeaders = if (!hasRef && !resolved.referer.isNullOrBlank()) {
            LinkedHashMap(src.headers).apply {
                put("Referer", resolved.referer)
                originOf(resolved.referer)?.let { putIfAbsent("Origin", it) }
            }
        } else {
            src.headers
        }
        if (resolved.url == src.url && src.isM3u8 == m3u8 && src.isMpd == mpd && newHeaders === src.headers) {
            return src
        }
        return src.copy(url = resolved.url, headers = newHeaders, isM3u8 = m3u8, isMpd = mpd)
    }

    private fun originOf(url: String): String? = runCatching {
        val u = java.net.URI(url)
        val scheme = u.scheme ?: return@runCatching null
        val host = u.host ?: return@runCatching null
        val port = if (u.port > 0 && u.port != 80 && u.port != 443) ":${u.port}" else ""
        "$scheme://$host$port"
    }.getOrNull()

    /** Warms the cache for every source that needs resolution, a few at a time,
     *  so a server pick (or an auto-failover) is usually already cached. */
    suspend fun warm(sources: List<StreamSource>) {
        val targets = sources
            .filter { it.url.isNotBlank() && needsResolve(it.url, it.isTorrent, it.isM3u8, it.isMpd) }
        if (targets.isEmpty()) return
        ensureLoaded()
        val pending = targets.filter { cache[it.url] == null }.take(WARM_TOP_N)
        if (pending.isEmpty()) return
        val sem = Semaphore(4)
        coroutineScope {
            pending.map { s ->
                async(Dispatchers.IO) {
                    sem.withPermit { runCatching { resolve(s.url, s.headers) } }
                }
            }.awaitAll()
        }
    }

    // ---- internals -------------------------------------------------------

    /** Detects raw binary video container magic bytes (MP4/MOV ftyp, MKV/WebM EBML, FLV). */
    private fun looksLikeVideoBytes(head: String): Boolean {
        if (head.length >= 8 && head.substring(4, 8) == "ftyp") return true
        if (head.length >= 4 &&
            head[0] == '\u001A' && head[1] == '\u0045' && head[2] == '\u00DF' && head[3] == '\u00A3'
        ) return true
        if (head.length >= 3 && head.startsWith("FLV")) return true
        return false
    }

    private fun follow(
        url: String,
        headers: Map<String, String>,
        depth: Int,
        deadline: Long,
        inheritedReferer: String? = null,
    ): Resolved? {
        if (depth > MAX_DEPTH) return null
        if (System.currentTimeMillis() > deadline) return null
        val response = get(url, headers, deadline, allowRange = true) ?: return null
        var needFullHtmlRetry = false
        var retryFinalUrl = url
        response.use { r ->
            val finalUrl = r.request.url.toString().ifBlank { url }
            retryFinalUrl = finalUrl
            if (!r.isSuccessful) {
                com.hikari.app.data.Logs.log("Probe", "hop ${r.code} host=${runCatching { java.net.URI(finalUrl).host ?: "-" }.getOrDefault("-")}")
                if (CloudflareVerifier.isCloudflareChallenge(r)) {
                    CloudflareVerifier.markBlocked(finalUrl)
                    return null
                }
                if (r.code >= 500 || r.code == 404 || r.code == 410) {
                    badUrls.add(url)
                    if (badUrls.size > 2000) runCatching { badUrls.clear() }
                }
                return null
            }
            val ct = r.headers["Content-Type"]?.lowercase() ?: ""
            val resolvedRef = inheritedReferer ?: headers.entries
                .firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
            // Return finalUrl (post-redirect) so ExoPlayer / 1DM+ connects directly
            // to the signed CDN instead of re-hitting the redirector.
            if (ct.contains("mpegurl") || ct.contains("m3u8")) {
                return Resolved(finalUrl, MimeTypes.APPLICATION_M3U8, resolvedRef)
            }
            if (ct.contains("dash+xml") || ct.contains("mpd")) {
                return Resolved(finalUrl, MimeTypes.APPLICATION_MPD, resolvedRef)
            }
            if (ct.startsWith("video/") || ct.startsWith("audio/")) {
                return Resolved(finalUrl, null, resolvedRef)
            }
            val body = r.body ?: return null
            val isTextEmbed = ct.contains("html") || ct.contains("javascript") || ct.contains("json") || ct.startsWith("text/")
            val sniffLen = when {
                "octet-stream" in ct -> OCTET_SNIFF_BYTES
                isTextEmbed -> HTML_HEAD_BYTES
                else -> HEAD_BYTES
            }
            val head: String = try {
                val buf = ByteArray(sniffLen)
                val input = body.byteStream()
                var read = 0
                while (read < buf.size) {
                    if (System.currentTimeMillis() > deadline) break
                    val n = input.read(buf, read, buf.size - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read, Charsets.ISO_8859_1)
            } catch (t: Throwable) {
                return null
            }
            val trimmed = head.trimStart()
            if (CloudflareVerifier.isCloudflareChallenge(r, head.lowercase())) {
                CloudflareVerifier.markBlocked(finalUrl)
                return null
            }
            if (trimmed.startsWith("#EXTM3U") || ct.contains("mpegurl") || ct.contains("m3u8")) {
                return Resolved(finalUrl, MimeTypes.APPLICATION_M3U8, resolvedRef)
            }
            if ((trimmed.startsWith("<?xml") && head.contains("<MPD")) || ct.contains("dash+xml")) {
                return Resolved(finalUrl, MimeTypes.APPLICATION_MPD, resolvedRef)
            }
            if (ct.startsWith("video/") || ct.startsWith("audio/") || looksLikeVideoBytes(head)) {
                return Resolved(finalUrl, null, resolvedRef)
            }
            val foundCandidates = candidates(head, finalUrl)
            if (foundCandidates.isEmpty()) {
                // Embed HTML/JS truncated by 206 Range bytes=0-16383: retry once without Range
                // so we can scan up to 32KB where player config <script> tags usually sit.
                if (r.code == 206 && isTextEmbed && System.currentTimeMillis() + 1_500L < deadline) {
                    needFullHtmlRetry = true
                } else {
                    com.hikari.app.data.Logs.log(
                        "Probe",
                        "dead-end host=${runCatching { java.net.URI(finalUrl).host ?: "-" }.getOrDefault("-")} " +
                            "ct=${r.headers["Content-Type"] ?: "-"}",
                    )
                    return null
                }
            } else {
                return followCandidates(foundCandidates, finalUrl, headers, depth, deadline)
            }
        }
        if (needFullHtmlRetry) {
            val fullResp = get(retryFinalUrl, headers, deadline, allowRange = false) ?: return null
            fullResp.use { r2 ->
                if (!r2.isSuccessful) return null
                val finalUrl2 = r2.request.url.toString().ifBlank { retryFinalUrl }
                val body2 = r2.body ?: return null
                val head2 = try {
                    val buf = ByteArray(HTML_HEAD_BYTES)
                    val input = body2.byteStream()
                    var read = 0
                    while (read < buf.size) {
                        if (System.currentTimeMillis() > deadline) break
                        val n = input.read(buf, read, buf.size - read)
                        if (n < 0) break
                        read += n
                    }
                    String(buf, 0, read, Charsets.ISO_8859_1)
                } catch (_: Throwable) {
                    return null
                }
                val found2 = candidates(head2, finalUrl2)
                if (found2.isEmpty()) return null
                return followCandidates(found2, finalUrl2, headers, depth, deadline)
            }
        }
        return null
    }

    private fun followCandidates(
        candidates: List<String>,
        embedPageUrl: String,
        headers: Map<String, String>,
        depth: Int,
        deadline: Long,
    ): Resolved? {
        // Propagate the embed page as Referer/Origin on child hops so embed-hosted
        // streams that enforce hotlink checks don't reject the probe with 403.
        val hopHeaders = LinkedHashMap<String, String>(headers).apply {
            put("Referer", embedPageUrl)
            originOf(embedPageUrl)?.let { put("Origin", it) }
        }
        if (depth == 0 && candidates.size > 1) {
            val pool = Executors.newFixedThreadPool(minOf(candidates.size, FOLLOW_TOP_FANOUT)) { runnable ->
                Thread(runnable, "hikari-probe").apply { isDaemon = true }
            }
            try {
                val done = ExecutorCompletionService<Resolved?>(pool)
                candidates.forEach { c ->
                    done.submit(Callable { follow(c, hopHeaders, depth + 1, deadline, embedPageUrl) })
                }
                repeat(candidates.size) {
                    val res = runCatching { done.take().get() }.getOrNull()
                    if (res != null) return res
                }
            } finally {
                pool.shutdownNow()
            }
            return null
        }
        for (c in candidates) {
            val res = follow(c, hopHeaders, depth + 1, deadline, embedPageUrl)
            if (res != null) return res
        }
        return null
    }

    /** Fetches [url] for probing. Sends a Range header so hosts stream just the
     *  opening bytes; if a strict CDN rejects Range (416/403/405), retries once
     *  without Range. On 429, honors a brief backoff within [deadline]. */
    private fun get(
        url: String,
        headers: Map<String, String>,
        deadline: Long,
        allowRange: Boolean = true,
    ): Response? {
        fun exec(withRange: Boolean): Response? {
            val b = okhttp3.Request.Builder().url(url)
                .header("User-Agent", Http.UA)
            if (withRange) b.header("Range", RANGE_BYTES)
            headers.forEach { (k, v) -> if (!k.equals("Range", ignoreCase = true)) b.header(k, v) }
            val call = client.newCall(b.build())
            activeCalls[call] = true
            callsByUrl.computeIfAbsent(url) { ConcurrentHashMap.newKeySet() }.add(call)
            return try {
                call.execute()
            } catch (t: Throwable) {
                null
            } finally {
                activeCalls.remove(call)
                runCatching { callsByUrl[url]?.remove(call) }
            }
        }
        val first = exec(withRange = allowRange) ?: return null
        if (first.code == 429) {
            val retryMs = (first.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1L, 3L) ?: 1L) * 1000L
            first.close()
            if (System.currentTimeMillis() + retryMs + 500L < deadline) {
                try { Thread.sleep(retryMs) } catch (_: Throwable) { }
                return exec(withRange = false)
            }
            return null
        }
        if (allowRange && (first.code == 416 || first.code == 405 || first.code == 403)) {
            first.close()
            return exec(withRange = false)
        }
        return first
    }

    /** Finds the media-looking URLs inside a wrapper/embed page's head (including
     *  JSON-escaped https:\/\/... and protocol-relative //cdn... URLs) and
     *  ranks them (m3u8 > mpd > direct video > player paths). */
    private fun candidates(head: String, pageUrl: String): List<String> {
        val normalized = head
            .replace("""\/""", "/")
            .replace("""\u002F""", "/", ignoreCase = true)
            .replace("""\u0026""", "&", ignoreCase = true)
            .replace("&amp;", "&")
        val scheme = if (pageUrl.startsWith("http://", ignoreCase = true)) "http:" else "https:"
        val scored = LinkedHashMap<String, Int>()
        fun consider(raw: String) {
            val u = raw.trimEnd(')', ']', '}', ',', ';', '.', '"', '\'', 92.toChar())
            if (!u.startsWith("http://") && !u.startsWith("https://")) return
            if (u == pageUrl) return
            val lower = u.lowercase()
            val path = lower.substringBefore('?').substringBefore('#')
            if (path.endsWith(".css") || path.endsWith(".js") || path.endsWith(".png") ||
                path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".webp") ||
                path.endsWith(".gif") || path.endsWith(".svg") || path.endsWith(".ico") ||
                path.endsWith(".woff") || path.endsWith(".woff2") ||
                "w3.org" in lower || "schema.org" in lower || "googletagmanager" in lower ||
                "doubleclick" in lower || "googleapis.com/css" in lower
            ) return
            val score = when {
                "m3u8" in lower -> 100
                "mpd" in lower || "manifest" in lower -> 90
                lower.contains(".mp4") || lower.contains(".webm") || lower.contains(".mkv") ||
                    lower.contains(".m4s") -> 80
                "/get" in lower || "/stream" in lower || "/play" in lower || "/hls" in lower ||
                    "master" in lower || "/video" in lower -> 60
                "video" in lower || "media" in lower || "/embed" in lower -> 40
                else -> 10
            }
            if (score >= 40) scored.putIfAbsent(u, score)
        }
        for (m in tokenRe.findAll(normalized)) {
            consider(m.value)
        }
        val protoRelRe = Regex("""["'](//[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/[^\s"'<>\\]+)["']""")
        for (m in protoRelRe.findAll(normalized)) {
            consider(scheme + m.groupValues[1])
        }
        return scored.entries.sortedByDescending { it.value }.take(CANDIDATE_MAX).map { it.key }
    }
}
