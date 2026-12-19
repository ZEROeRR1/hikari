package com.hikari.app.data

import com.hikari.app.net.StreamProbe
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

object StreamCache {

    data class Entry(val at: Long, val list: List<StreamSource>)

    /** Upper bound on remembered titles. A long session browsed through dozens
     *  of pages should not hold every server list it ever saw in memory. */
    private const val MAX_ENTRIES = 40

    /** Short hard ceiling: signed/tokenized links frequently expire within 2-3 minutes. */
    const val DEFAULT_TTL_MS = 90_000L

    private val entries = ConcurrentHashMap<String, Entry>()

    private data class Pending(
        val deferred: CompletableDeferred<ContentRepository.StreamLookup>,
        val startedAt: Long,
    )

    /** A provider extraction that has made no hand-off for this long is no longer
     *  allowed to hold every later Play tap hostage. The old coroutine is left
     *  alive and may still publish a result; its deferred is simply detached from
     *  the join slot so a fresh lookup can take over. */
    private const val INFLIGHT_STALE_MS = 35_000L

    private val inflight = ConcurrentHashMap<String, Pending>()

    private fun isUsable(s: StreamSource): Boolean {
        if (s.isTorrent) return true
        if (s.url.isBlank()) return false
        return !ContentRepository.signedExpired(s) && !StreamProbe.knownBad(s.url)
    }

    fun get(key: String, maxAgeMs: Long = DEFAULT_TTL_MS): Entry? {
        val e = entries[key] ?: return null
        if (System.currentTimeMillis() - e.at >= maxAgeMs) {
            entries.remove(key, e)
            return null
        }
        val alive = e.list.filter(::isUsable)
        if (alive.isEmpty()) {
            entries.remove(key, e)
            return null
        }
        return if (alive.size == e.list.size) e else e.copy(list = alive)
    }

    fun put(key: String, list: List<StreamSource>) {
        val clean = list.filter(::isUsable)
        if (clean.isEmpty()) return
        entries[key] = Entry(System.currentTimeMillis(), clean)
        if (entries.size > MAX_ENTRIES) {
            entries.entries
                .sortedBy { it.value.at }
                .take(entries.size - MAX_ENTRIES)
                .forEach { entries.remove(it.key) }
        }
    }

    /** Immediately strips a URL proved dead (403/404/410) from every cached list. */
    fun removeUrl(url: String) {
        if (url.isBlank()) return
        for ((k, entry) in entries) {
            if (entry.list.any { it.url == url }) {
                val kept = entry.list.filterNot { it.url == url }
                if (kept.isEmpty()) entries.remove(k, entry)
                else entries[k] = entry.copy(list = kept)
            }
        }
    }

    /** Drops one entry (the player proved every server in it is dead). */
    fun invalidate(key: String) {
        entries.remove(key)
    }

    /** Drops everything: plugin reinstall/update or app upgrade must never replay old servers. */
    fun clearAll() {
        entries.clear()
        inflight.clear()
    }

    /** The extraction already running for [key], or null when there is none. */
    fun joined(key: String): CompletableDeferred<ContentRepository.StreamLookup>? {
        val pending = inflight[key] ?: return null
        if (pending.deferred.isCompleted) {
            inflight.remove(key, pending)
            return null
        }
        if (System.currentTimeMillis() - pending.startedAt >= INFLIGHT_STALE_MS) {
            if (inflight.remove(key, pending)) {
                Logs.log(
                    "Search",
                    "discarding stale shared extraction for $key after " +
                        (INFLIGHT_STALE_MS / 1000) +
                        "s so a new Play can retry",
                )
            }
            return null
        }
        return pending.deferred
    }

    /** Claims the extraction slot for [key]; false when someone else holds it. */
    fun claim(key: String, deferred: CompletableDeferred<ContentRepository.StreamLookup>): Boolean =
        inflight.putIfAbsent(key, Pending(deferred, System.currentTimeMillis())) == null

    /** Release only the owner that still occupies the slot. An older extraction
     *  may finish after a stale takeover and must never remove the new owner's slot. */
    fun release(
        key: String,
        owner: CompletableDeferred<ContentRepository.StreamLookup>? = null,
    ) {
        val pending = inflight[key] ?: return
        if (owner == null || pending.deferred === owner) {
            inflight.remove(key, pending)
        }
    }
}
