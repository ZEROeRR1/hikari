package com.hikari.app.data

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.hikari.app.HikariApp
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow

/**
 * Self-learning adaptive server ranker.
 *
 * Learns from every playback start, playback error, and 1DM+/download pre-check
 * which servers and CDN hosts are fast and reliable. Uses Bayesian-smoothed
 * reliability with 7-day exponential time decay so recent outages sink fast
 * and recovered mirrors can climb back up.
 *
 * Stored in a dedicated SharedPreferences file (capped at 160 entries) with
 * throttled async writes — zero DataStore contention and zero network overhead.
 */
object ServerRanker {

    private const val PREFS_NAME = "hikari_server_ranker"
    private const val KEY_STATS = "stats_v1"
    private const val MAX_ENTRIES = 160
    private const val HALF_LIFE_MS = 7.0 * 24.0 * 60.0 * 60.0 * 1000.0
    private const val SAVE_THROTTLE_MS = 2_000L

    private class Stat(
        @Volatile var ok: Float = 0f,
        @Volatile var fail: Float = 0f,
        @Volatile var avgStartMs: Float = 0f,
        @Volatile var lastMs: Long = 0L,
    )

    private val loaded = AtomicBoolean(false)
    private val lastSaveAt = AtomicLong(0L)
    private val stats = ConcurrentHashMap<String, Stat>()

    private val stripQualityRegex = Regex(
        """(?i)\b(4k|2160p?|1440p?|1080p?|720p?|540p?|480p?|360p?|240p?|uhd|fhd|hd|sd|hdr10?\+?|dv|hevc|x265|x264|h265|h264|10bit|8bit|web-?dl|webrip|bluray|brrip|remux)\b"""
    )
    private val stripSizeRegex = Regex("""(?i)\b\d+(?:\.\d+)?\s*(?:gb|mb|gib|mib)\b""")
    private val stripBracketsRegex = Regex("""[\[\(\{][^\]\)\}]*[\]\)\}]""")
    private val nonAlnumRegex = Regex("""[^a-z0-9]+""")

    private fun ensureLoaded() {
        if (loaded.get()) return
        if (!loaded.compareAndSet(false, true)) return
        runCatching {
            val prefs = HikariApp.instance.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_STATS, null) ?: return
            if (raw.isBlank()) return
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = obj.optJSONObject(k) ?: continue
                val ok = o.optDouble("o", 0.0).toFloat().coerceAtLeast(0f)
                val fail = o.optDouble("f", 0.0).toFloat().coerceAtLeast(0f)
                val avg = o.optDouble("t", 0.0).toFloat().coerceAtLeast(0f)
                val last = o.optLong("m", 0L)
                if (k.isNotBlank() && (ok > 0f || fail > 0f)) {
                    stats[k] = Stat(ok, fail, avg, last)
                }
            }
        }
    }

    private fun serverKey(providerId: String, name: String): String? {
        val pid = providerId.trim().lowercase()
        val cleaned = name
            .replace(stripBracketsRegex, " ")
            .replace(stripQualityRegex, " ")
            .replace(stripSizeRegex, " ")
            .lowercase()
            .replace(nonAlnumRegex, " ")
            .trim()
            .split(' ')
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString("-")
        if (pid.isBlank() && cleaned.isBlank()) return null
        return "s|$pid|$cleaned"
    }

    private fun hostKey(url: String): String? {
        if (!url.startsWith("http", ignoreCase = true)) return null
        val host = runCatching { Uri.parse(url).host?.lowercase()?.trim() }.getOrNull()
        if (host.isNullOrBlank() || host == "127.0.0.1" || host == "localhost") return null
        val parts = host.split('.')
        val domain = if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
        return "h|$domain"
    }

    private fun decayFactor(lastMs: Long, nowMs: Long): Float {
        if (lastMs <= 0L || nowMs <= lastMs) return 1f
        val age = (nowMs - lastMs).toDouble()
        return 0.5.pow(age / HALF_LIFE_MS).toFloat().coerceIn(0.05f, 1f)
    }

    private fun statScore(st: Stat?, nowMs: Long): Float {
        if (st == null) return 0.5f
        val d = decayFactor(st.lastMs, nowMs)
        val ok = st.ok * d
        val fail = st.fail * d
        // Bayesian smoothing: unknown starts at 0.50, climbs toward 0.95+, sinks toward 0.05
        val reliability = (ok + 1.0f) / (ok + fail + 2.0f)
        val speedBonus = when {
            st.avgStartMs <= 0f || ok < 0.5f -> 0f
            st.avgStartMs <= 2_500f -> 0.12f
            st.avgStartMs <= 5_000f -> 0.05f
            st.avgStartMs >= 10_000f -> -0.08f
            st.avgStartMs >= 7_000f -> -0.04f
            else -> 0f
        }
        return (reliability + speedBonus).coerceIn(0.02f, 1.15f)
    }

    /**
     * Returns an adaptive quality score in [0.02, 1.15].
     * Unknown servers return 0.50 (neutral).
     */
    fun score(providerId: String, name: String, url: String): Float {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val sk = serverKey(providerId, name)
        val hk = hostKey(url)
        val sStat = sk?.let { stats[it] }
        val hStat = hk?.let { stats[it] }
        return when {
            sStat != null && hStat != null -> statScore(sStat, now) * 0.70f + statScore(hStat, now) * 0.30f
            sStat != null -> statScore(sStat, now)
            hStat != null -> statScore(hStat, now) * 0.75f + 0.50f * 0.25f
            else -> 0.50f
        }
    }

    fun recordSuccess(
        providerId: String,
        name: String,
        url: String,
        startupMs: Long = 0L,
        weight: Float = 1.0f,
    ) {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val clampedStart = startupMs.coerceIn(0L, 30_000L).toFloat()
        serverKey(providerId, name)?.let { updateStat(it, okDelta = weight, failDelta = 0f, startMs = clampedStart, nowMs = now) }
        hostKey(url)?.let { updateStat(it, okDelta = weight * 0.8f, failDelta = 0f, startMs = clampedStart, nowMs = now) }
        persistThrottled()
    }

    fun recordFailure(
        providerId: String,
        name: String,
        url: String,
        weight: Float = 1.0f,
    ) {
        ensureLoaded()
        val now = System.currentTimeMillis()
        serverKey(providerId, name)?.let { updateStat(it, okDelta = 0f, failDelta = weight, startMs = 0f, nowMs = now) }
        hostKey(url)?.let { updateStat(it, okDelta = 0f, failDelta = weight * 0.75f, startMs = 0f, nowMs = now) }
        persistThrottled()
    }

    private fun updateStat(key: String, okDelta: Float, failDelta: Float, startMs: Float, nowMs: Long) {
        val cur = stats[key]
        if (cur == null) {
            stats[key] = Stat(
                ok = okDelta.coerceAtLeast(0f),
                fail = failDelta.coerceAtLeast(0f),
                avgStartMs = if (startMs > 0f) startMs else 0f,
                lastMs = nowMs,
            )
            trimIfNeeded()
        } else {
            val d = decayFactor(cur.lastMs, nowMs)
            cur.ok = (cur.ok * d + okDelta).coerceIn(0f, 40f)
            cur.fail = (cur.fail * d + failDelta).coerceIn(0f, 40f)
            if (startMs > 0f) {
                cur.avgStartMs = if (cur.avgStartMs <= 0f) startMs else (cur.avgStartMs * 0.7f + startMs * 0.3f)
            }
            cur.lastMs = nowMs
        }
    }

    private fun trimIfNeeded() {
        if (stats.size <= MAX_ENTRIES) return
        val toDrop = stats.entries
            .sortedBy { it.value.lastMs }
            .take(stats.size - MAX_ENTRIES)
        for (e in toDrop) stats.remove(e.key)
    }

    private fun persistThrottled() {
        val nowMono = SystemClock.elapsedRealtime()
        val prev = lastSaveAt.get()
        if (nowMono - prev < SAVE_THROTTLE_MS) return
        if (!lastSaveAt.compareAndSet(prev, nowMono)) return
        runCatching {
            val obj = JSONObject()
            for ((k, v) in stats.entries) {
                obj.put(
                    k,
                    JSONObject()
                        .put("o", v.ok.toDouble())
                        .put("f", v.fail.toDouble())
                        .put("t", v.avgStartMs.toDouble())
                        .put("m", v.lastMs),
                )
            }
            HikariApp.instance
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STATS, obj.toString())
                .apply()
        }
    }
}
