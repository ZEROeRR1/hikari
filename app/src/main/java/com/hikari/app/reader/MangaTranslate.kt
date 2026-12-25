package com.hikari.app.reader

import android.content.Context
import android.graphics.PointF
import android.util.AttributeSet
import android.view.View
import com.hikari.app.data.Logs
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

enum class MangaTranslateEngine(val title: String, val subtitle: String) {
    MLKIT("ML Kit", "Removed in this build"),
    GOOGLE("Google Translate", "Online, good quality"),
    GEMINI("Gemini", "Best quality, needs an API key"),
}

/** Source-text language of the page. */
enum class MangaOrigLang(val code: String, val label: String) {
    AUTO("auto", "Auto detect"),
    JA("ja", "Japanese"),
    ZH("zh", "Chinese"),
    KO("ko", "Korean"),
    HI("hi", "Hindi"),
    EN("en", "English"),
}

/** Language the page text is translated into. */
enum class MangaTargetLang(val code: String, val label: String) {
    EN("en", "English"),
    JA("ja", "Japanese"),
    KO("ko", "Korean"),
    ZH("zh", "Chinese"),
    BN("bn", "Bengali"),
    HI("hi", "Hindi"),
    ID("id", "Indonesian"),
    ES("es", "Spanish"),
    PT("pt", "Portuguese"),
    RU("ru", "Russian"),
    AR("ar", "Arabic"),
    FR("fr", "French"),
    DE("de", "German"),
    TR("tr", "Turkish"),
    UR("ur", "Urdu"),
    IT("it", "Italian"),
}

/** The whole translate surface as one JSON blob (global or per-series). */
data class MangaTranslateSettings(
    val enabled: Boolean = false,
    val orig: MangaOrigLang = MangaOrigLang.AUTO,
    val target: MangaTargetLang = MangaTargetLang.EN,
    val engine: MangaTranslateEngine = MangaTranslateEngine.GOOGLE,
    val geminiKey: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled)
        .put("orig", orig.name)
        .put("target", target.name)
        .put("engine", engine.name)
        .put("geminiKey", geminiKey)

    companion object {
        val DEFAULTS = MangaTranslateSettings()

        fun fromJson(raw: String?): MangaTranslateSettings {
            if (raw.isNullOrBlank()) return DEFAULTS
            return try {
                val o = JSONObject(raw)
                DEFAULTS.copy(
                    enabled = o.optBoolean("enabled", false),
                    orig = o.optString("orig").let { n ->
                        MangaOrigLang.entries.firstOrNull { it.name == n } ?: MangaOrigLang.AUTO
                    },
                    target = o.optString("target").let { n ->
                        MangaTargetLang.entries.firstOrNull { it.name == n } ?: MangaTargetLang.EN
                    },
                    engine = o.optString("engine").let { n ->
                        MangaTranslateEngine.entries.firstOrNull { it.name == n }
                            ?: MangaTranslateEngine.GOOGLE
                    },
                    geminiKey = o.optString("geminiKey", ""),
                )
            } catch (e: Exception) {
                DEFAULTS
            }
        }
    }
}

data class MangaTranslateUi(
    val enabled: Boolean,
    val onToggle: () -> Unit,
    val orig: MangaOrigLang,
    val onOrig: (MangaOrigLang) -> Unit,
    val target: MangaTargetLang,
    val onTarget: (MangaTargetLang) -> Unit,
    val engine: MangaTranslateEngine,
    val onEngine: (MangaTranslateEngine) -> Unit,
    val geminiKey: String,
    val onSaveKey: (String) -> Unit,
)

/** One translated text block, in full-image pixels. */
data class TLBox(
    val l: Float,
    val t: Float,
    val r: Float,
    val b: Float,
    val text: String,
    val trans: String,
    val bl: Float = 0f,
    val bt: Float = 0f,
    val br: Float = 0f,
    val bb: Float = 0f,
    val art: Boolean = false,
)

/**
 * Lightweight translation runtime without on-device ML Kit OCR.
 *
 * Image OCR ([translatePage]) is disabled to keep the APK lean; plain-text
 * batch translation ([translateTexts], used by [NovelTranslateRuntime])
 * continues to work over HTTP via Google Translate and Gemini.
 */
object MangaTranslateRuntime {
    @Volatile
    var settings: MangaTranslateSettings = MangaTranslateSettings.DEFAULTS
        set(v) {
            field = v
            notifyChanged()
        }

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun notifyChanged() {
        for (l in listeners) runCatching { l() }
    }

    fun configure(@Suppress("UNUSED_PARAMETER") ctx: Context) {
        // ML Kit OCR removed; no on-device warmup needed.
    }

    enum class TLStatus { OK, BLANK_PAGE, ALREADY_TARGET, ENGINE_FAILED, OCR_PENDING }

    data class TLPage(val boxes: List<TLBox>, val status: TLStatus, val note: String)

    suspend fun translatePage(
        @Suppress("UNUSED_PARAMETER") pageKey: String,
        @Suppress("UNUSED_PARAMETER") file: File,
        @Suppress("UNUSED_PARAMETER") imgW: Int,
        @Suppress("UNUSED_PARAMETER") imgH: Int,
        @Suppress("UNUSED_PARAMETER") st: MangaTranslateSettings = settings,
        @Suppress("UNUSED_PARAMETER") onStatus: (String) -> Unit = {},
    ): TLPage = TLPage(emptyList(), TLStatus.BLANK_PAGE, "")

    /** Batch text translation over HTTP (Google Translate / Gemini). */
    suspend fun translateTexts(texts: List<String>, st: MangaTranslateSettings): List<String?> =
        when (st.engine) {
            MangaTranslateEngine.GEMINI -> translateGemini(texts, st)
            MangaTranslateEngine.GOOGLE,
            MangaTranslateEngine.MLKIT -> translateGoogle(texts, st)
        }

    private val trSeen = ConcurrentHashMap.newKeySet<String>()
    private fun trNote(sig: String) {
        if (trSeen.add(sig)) Logs.log("Manga", "tl-tr $sig")
    }

    private val gtxGate = Mutex()
    private var gtxLastAt = 0L

    private fun normalizeCaps(t: String): String {
        var letters = 0
        var upper = 0
        for (ch in t) {
            if (ch.isLetter()) {
                letters++
                if (ch.isUpperCase()) upper++
            }
        }
        if (letters < 3 || upper * 10 < letters * 7) return t
        val lower = t.lowercase()
        val sb = StringBuilder(lower.length)
        var capNext = true
        for (ch in lower) {
            sb.append(if (capNext && ch.isLetter()) ch.uppercaseChar() else ch)
            if (ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '。') capNext = true
            else if (ch.isLetter()) capNext = false
        }
        return sb.toString()
    }

    private suspend fun translateGoogle(texts: List<String>, st: MangaTranslateSettings): List<String?> =
        withContext(Dispatchers.IO) {
            val sl = if (st.orig == MangaOrigLang.AUTO) "auto" else st.orig.code
            val send = texts.map { if (it.isBlank()) it else normalizeCaps(it) }
            val nonBlank = send.mapIndexedNotNull { i, t -> if (t.isBlank()) null else i to t }
            if (nonBlank.isEmpty()) return@withContext texts.map { null }
            val numbered = nonBlank.joinToString("\n") { (i, t) -> "${i + 1}. ${t.replace('\n', ' ')}" }
            val mapped = parseNumbered(gtxChunked(numbered, sl, st.target.code), nonBlank.size)
            val gtxSem = Semaphore(4)
            if (mapped != null) {
                val result: MutableList<String?> = texts.map { null }.toMutableList()
                for ((i, _) in nonBlank) result[i] = mapped[i]
                val missing = nonBlank.filter { (i, _) -> result[i] == null }
                if (missing.isNotEmpty()) {
                    val filled = coroutineScope {
                        missing.map { (i, t) ->
                            async {
                                gtxSem.withPermit { i to gtxChunked(t, sl, st.target.code) }
                            }
                        }.awaitAll()
                    }
                    for ((i, tr) in filled) result[i] = tr
                }
                return@withContext result
            }
            val done = coroutineScope {
                texts.mapIndexed { i, t ->
                    async {
                        if (t.isBlank()) i to null
                        else gtxSem.withPermit { i to gtxChunked(send[i], sl, st.target.code) }
                    }
                }.awaitAll()
            }
            val out = texts.map { null as String? }.toMutableList()
            for ((i, tr) in done) out[i] = tr
            out
        }

    private fun parseNumbered(reply: String?, count: Int): Map<Int, String>? {
        if (reply.isNullOrBlank()) return null
        val lineRe = Regex("""^\s*(\d+)[.)]\s?(.*)$""")
        val mapped = HashMap<Int, String>()
        for (line in reply.lines()) {
            val m = lineRe.find(line.trimEnd()) ?: continue
            val n = m.groupValues[1].toIntOrNull() ?: continue
            val v = m.groupValues[2].trim()
            if (v.isNotEmpty()) mapped[n - 1] = v
        }
        return if (mapped.size >= count / 2) mapped else null
    }

    private suspend fun gtxOne(text: String, sl: String, tl: String): String? {
        val q = URLEncoder.encode(text, "UTF-8")
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=$q"
        var attempt = 0
        while (true) {
            var code = -1
            var raw: String? = null
            var broken = false
            try {
                gtxGate.withLock {
                    val wait = 250 - (System.currentTimeMillis() - gtxLastAt)
                    if (wait > 0) delay(wait)
                    com.hikari.app.net.Http.getQuiet(url).use { resp ->
                        code = resp.code
                        raw = try {
                            resp.body?.string()
                        } catch (e: Exception) {
                            trNote("gtx-body-${e.javaClass.simpleName}")
                            broken = true
                            null
                        }
                    }
                    gtxLastAt = System.currentTimeMillis()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trNote("gtx-err-${e.javaClass.simpleName}")
                return null
            }
            if (broken) return null
            if (code == 429 && attempt < 3) {
                attempt++
                trNote("gtx-retry429")
                delay(1000L * attempt * attempt + (Math.random() * 500).toLong())
                continue
            }
            if (code !in 200..299) {
                trNote("gtx-http-$code")
                return null
            }
            val body = raw ?: return null
            return try {
                val root = JSONArray(body)
                val segs = root.optJSONArray(0) ?: return null
                val sb = StringBuilder()
                for (i in 0 until segs.length()) {
                    sb.append(segs.optJSONArray(i)?.optString(0).orEmpty())
                }
                sb.toString().trim().ifEmpty { null }
            } catch (_: Exception) {
                trNote("gtx-parse")
                null
            }
        }
    }

    private suspend fun gtxChunked(text: String, sl: String, tl: String): String? {
        if (text.length <= 1500) return gtxOne(text, sl, tl)
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        val sentences = text.split(Regex("(?<=[.!?।。…])\\s+"))
        for (s in sentences) {
            if (sb.length + s.length + 1 > 1200 && sb.isNotEmpty()) {
                parts.add(sb.toString())
                sb.clear()
            }
            if (s.length > 1200) {
                if (sb.isNotEmpty()) {
                    parts.add(sb.toString())
                    sb.clear()
                }
                var k = 0
                while (k < s.length) {
                    parts.add(s.substring(k, min(k + 1200, s.length)))
                    k += 1200
                }
            } else {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(s)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        if (parts.isEmpty()) return gtxOne(text, sl, tl)
        val out = StringBuilder()
        for (p in parts) {
            val tr = gtxOne(p, sl, tl) ?: return null
            if (out.isNotEmpty()) out.append(' ')
            out.append(tr)
        }
        return out.toString().trim().ifEmpty { null }
    }

    private suspend fun translateGemini(texts: List<String>, st: MangaTranslateSettings): List<String?> =
        withContext(Dispatchers.IO) {
            val key = st.geminiKey.trim()
            if (key.isEmpty()) {
                trNote("gemini-no-key")
                return@withContext texts.map { null }
            }
            val nonBlank = texts.mapIndexedNotNull { i, t -> if (t.isBlank()) null else i to t }
            if (nonBlank.isEmpty()) return@withContext texts.map { null }
            val origLabel = st.orig.label
            val numbered = nonBlank.joinToString("\n") { (i, t) -> "${i + 1}. ${t.replace('\n', ' ')}" }
            val prompt = JSONObject().put(
                "text",
                "Translate these numbered lines from $origLabel to ${st.target.label}. " +
                    "Reply with ONLY the translations, one per line, keeping the same numbers " +
                    "in the form \"1. ...\". Do not add explanations.\n$numbered",
            ).toString()
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .toString()
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$key"
            val raw = com.hikari.app.net.Http.postStringQuiet(url, body)
            if (raw == null) {
                trNote("gemini-http-fail")
                return@withContext texts.map { null }
            }
            try {
                val root = JSONObject(raw)
                val out = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                val mapped = parseNumbered(out, nonBlank.size) ?: emptyMap()
                val result: MutableList<String?> = texts.map { null }.toMutableList()
                if (mapped.isNotEmpty()) {
                    for ((i, _) in nonBlank) result[i] = mapped[i]?.ifEmpty { null }
                } else {
                    val lines = out.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(nonBlank.size)
                    nonBlank.forEachIndexed { k, (i, _) -> result[i] = lines.getOrNull(k) }
                }
                result
            } catch (_: Exception) {
                texts.map { null }
            }
        }
}

/** No-op overlay placeholder retained for viewer layout compatibility. */
class TranslationOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    var locator: ((Float, Float) -> PointF?)? = null

    init {
        isClickable = false
        isFocusable = false
    }

    fun setContent(
        @Suppress("UNUSED_PARAMETER") w: Float,
        @Suppress("UNUSED_PARAMETER") h: Float,
        @Suppress("UNUSED_PARAMETER") list: List<TLBox>,
        loc: (Float, Float) -> PointF?,
    ) {
        locator = loc
    }

    fun clearContent() {
        locator = null
    }
}
