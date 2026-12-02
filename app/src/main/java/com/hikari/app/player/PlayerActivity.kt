package com.hikari.app.player

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Dialog
import android.app.AppOpsManager
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Rational
import android.util.TypedValue
import android.view.GestureDetector
import android.view.ScaleGestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil.load
import coil.request.ImageRequest
import com.google.common.collect.ImmutableList
import com.hikari.app.HikariApp
import com.hikari.app.R
import com.hikari.app.data.ContentRepository
import com.hikari.app.data.HistoryEntry
import com.hikari.app.data.DrmSpec
import com.hikari.app.data.Episode
import com.hikari.app.data.MediaType
import com.hikari.app.data.MediaItem as AppMediaItem
import com.hikari.app.data.StreamSource
import com.hikari.app.data.SubtitleSource
import com.hikari.app.data.ServerMeta
import com.hikari.app.data.WatchProgress
import com.hikari.app.data.WatchStats
import com.hikari.app.download.DownloadEngine
import com.hikari.app.download.DownloadKind
import com.hikari.app.download.DownloadStatus
import com.hikari.app.download.DownloadTask
import com.hikari.app.download.DownloadsRepository
import com.hikari.app.dub.AiDubLangs
import com.hikari.app.dub.AiDubManager
import com.hikari.app.dub.HardSubDub
import com.hikari.app.i18n.I18n
import com.hikari.app.net.Http
import com.hikari.app.net.NetTuning
import com.hikari.app.net.PlayerHttp
import com.hikari.app.net.SlowNetTip
import com.hikari.app.net.StreamProbe
import com.hikari.app.tracker.TrackerSync
import com.hikari.app.tv.TvInput
import com.hikari.app.tv.TvMode
import com.hikari.app.ui.AccentStore
import com.hikari.app.ui.PosterLoader
import com.hikari.app.ui.UiScale
import com.hikari.app.ui.theme.HikariAccent
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val USER_SUB_PREFIX = "Added · "

private val FULL_LANG_NAMES = mapOf(
    "english" to "en", "spanish" to "es", "latino" to "es", "french" to "fr",
    "german" to "de", "italian" to "it", "portuguese" to "pt",
    "brazilian" to "pt", "russian" to "ru", "ukrainian" to "uk",
    "turkish" to "tr", "arabic" to "ar", "hindi" to "hi", "urdu" to "ur",
    "bengali" to "bn", "tamil" to "ta", "telugu" to "te", "malayalam" to "ml",
    "indonesian" to "id", "malay" to "ms", "vietnamese" to "vi", "thai" to "th",
    "korean" to "ko", "japanese" to "ja", "chinese" to "zh", "cantonese" to "zh",
    "polish" to "pl", "dutch" to "nl", "greek" to "el", "hebrew" to "he",
    "swedish" to "sv", "danish" to "da", "norwegian" to "no", "finnish" to "fi",
    "czech" to "cs", "hungarian" to "hu", "romanian" to "ro", "persian" to "fa",
    "farsi" to "fa", "filipino" to "fil", "tagalog" to "fil", "swahili" to "sw",
)

class PlayerActivity : ComponentActivity() {

    private data class PlayerSource(
        val name: String,
        val url: String,
        val headers: Map<String, String>,
        val subtitles: List<SubtitleSource>,
        val isM3u8: Boolean = false,
        val isMpd: Boolean = false,
        val isTorrent: Boolean = false,
        val infoHash: String? = null,
        val fileIdx: Int? = null,
        val trackers: List<String> = emptyList(),
        val torrentStream: Boolean = false,
        val drm: DrmSpec? = null,
        val local: Boolean = false,
        val provider: String = "",
        val providerId: String = "",
        val providerName: String = "",
        val details: String = "",
        val torrentFileHint: String? = null,
        val torrentFileSize: Long = 0L,
    ) {
        fun identityKey(): String =
            infoHash?.takeIf { it.isNotBlank() }?.let { h ->
                val idx = fileIdx?.let { "i$it" }
                    ?: ("n:" + (torrentFileHint?.trim().orEmpty().ifBlank { name.trim() }.take(120) +
                        (if (torrentFileSize > 0) "#$torrentFileSize" else "")))
                "h${h.lowercase()}#$idx"
            } ?: "u$url"
        fun probeVerified(): Boolean =
            !isTorrent && !local && url.isNotBlank() &&
                !StreamProbe.knownBad(url) && StreamProbe.cached(url) != null
    }

    private var addonSubs: List<SubtitleSource> = emptyList()

    private var addonSubsFetched = false

    private var addonSubsRunning = false

    private var subsDialog: Dialog? = null

    private val MAX_ADDON_SUBS = 60
    private val ADDON_SUBTITLE_MS = 30_000L

    private val MAX_AUTO_SITE_SUBS = 4

    private val SITE_SUBTITLE_MS = 18_000L

    private val MAX_SUBTITLE_ROWS = 150

    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null

    private lateinit var aiDub: AiDubManager
    private var aiDubSavedVolume = 1f
    private var hardSubDub: HardSubDub? = null
    private var aiDubSheet: Dialog? = null

    private val aiDubListener = object : Player.Listener {
        override fun onCues(cues: List<Cue>) {
            aiDub.onProviderCues(cues.lastOrNull()?.text?.toString().orEmpty())
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            aiDub.onPlayingChanged(isPlaying)
            hardSubDub?.onPlayingChanged(isPlaying)
        }
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) aiDub.onSeek()
        }
    }

    private var dropCount = 0

    private var lastLoggedDrops = 0

    private var batterySaverOn = false

    private var lastPlayedUrl: String = ""

    private val dropWatcher = object : AnalyticsListener {
        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            if (droppedFrames <= 0) return
            dropCount += droppedFrames
            if (dropCount - lastLoggedDrops >= 25) {
                lastLoggedDrops = dropCount
                com.hikari.app.data.Logs.log(
                    "Player",
                    "dropped frames total=$dropCount (+$droppedFrames) " +
                        "decoder=${videoDecoderName ?: "?"} " +
                        "pos=${player?.currentPosition ?: -1}",
                )
            }
            maybeEscapeSoftwareDecode()
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            videoDecoderName = decoderName
            com.hikari.app.data.Logs.log(
                "Player",
                "video decoder $decoderName for " +
                    "\"${sources.getOrNull(currentIndex)?.name ?: "?"}\"",
            )
        }
    }

    private var videoDecoderName: String? = null

    private var hwOnlyDecode = false

    private var hwOnlyAttemptUrl: String? = null

    private var swPreferDecode = false

    private var swPreferAttemptUrl: String? = null

    private var compatDownshift = false

    private var compatDownshiftAttemptUrl: String? = null

    private var externalOfferUrl: String = ""

    private var decoderMode: String = "auto"

    private var decoderShiftPromptShown: Boolean = false

    private fun decoderForbidsSoftware(): Boolean = decoderMode == "hw" || hwOnlyDecode

    private val SOFT_DECODE_DROP_LIMIT = 240
    private val UNKNOWN_DECODER_DROP_LIMIT = 600

    private fun isSoftwareDecoderName(name: String?): Boolean {
        if (name == null) return false
        return name.startsWith("OMX.google.", ignoreCase = true) ||
            name.startsWith("c2.android.", ignoreCase = true) ||
            "ffmpeg" in name.lowercase() ||
            "libav" in name.lowercase() ||
            name.startsWith("sw-", ignoreCase = true)
    }

    private fun maybeEscapeSoftwareDecode() {
        if (hwOnlyDecode) return
        val url = sources.getOrNull(currentIndex)?.url ?: return
        if (url == hwOnlyAttemptUrl) return
        val name = videoDecoderName
        val software = isSoftwareDecoderName(name)
        val limit = if (software) SOFT_DECODE_DROP_LIMIT
        else if (name == null) UNKNOWN_DECODER_DROP_LIMIT
        else if (decoderMode == "hw") SOFT_DECODE_DROP_LIMIT
        else return
        if (dropCount < limit) return
        if (decoderMode != "auto") {
            maybePromptDecoderShift(name, software)
            return
        }
        if (!software && name != null) return
        val src = sources.getOrNull(currentIndex) ?: return
        if (src.isTorrent && (src.infoHash != null || src.url.startsWith("magnet:", ignoreCase = true))) return
        if (player == null) return
        hwOnlyDecode = true
        hwOnlyAttemptUrl = url
        com.hikari.app.data.Logs.log(
            "Player",
            "sustained frame loss ($dropCount dropped) on " +
                (if (software) "software decoder $name" else "unknown decoder") +
                " — rebuilding with hardware-only decoding at the same quality",
        )
        runCatching {
            Toast.makeText(
                this,
                I18n.t("Switching to hardware decoding…"),
                Toast.LENGTH_SHORT,
            ).show()
        }
        rebuildPlayerHwOnly()
    }

    private fun rebuildPlayerHwOnly() {
        val p = player ?: return
        if (currentIndex !in sources.indices) return
        val position = p.currentPosition
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        silentEffectsRebuild = true
        try {
            playDirectInner(currentIndex)
        } finally {
            silentEffectsRebuild = false
        }
    }

    private fun maybePreferSoftwareDecode(index: Int): Boolean {
        if (decoderMode != "auto" || swPreferDecode) return false
        val src = sources.getOrNull(index) ?: return false
        val url = src.url
        if (url.isBlank() || url == swPreferAttemptUrl) return false
        if (src.isTorrent && (src.infoHash != null || src.url.startsWith("magnet:", ignoreCase = true))) return false
        if (player == null) return false
        swPreferDecode = true
        swPreferAttemptUrl = url
        com.hikari.app.data.Logs.log(
            "Player",
            "audio but no picture from \"${src.name}\" " +
                "(server ${index + 1}/${sources.size}) with effects disarmed — " +
                "rebuilding with software-preferred decoding",
        )
        runCatching {
            Toast.makeText(
                this,
                I18n.t("Trying software decoding…"),
                Toast.LENGTH_SHORT,
            ).show()
        }
        rebuildPlayerSwPrefer()
        return true
    }

    private fun rebuildPlayerSwPrefer() {
        val p = player ?: return
        if (currentIndex !in sources.indices) return
        val position = p.currentPosition
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        silentEffectsRebuild = true
        try {
            playDirectInner(currentIndex)
        } finally {
            silentEffectsRebuild = false
        }
    }

    private fun rebuildPlayerCompat() {
        val p = player ?: return
        if (currentIndex !in sources.indices) return
        val position = p.currentPosition
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        silentEffectsRebuild = true
        try {
            playDirectInner(currentIndex)
        } finally {
            silentEffectsRebuild = false
        }
    }

    private fun maybeDownshiftRendition(index: Int): Boolean {
        if (compatDownshift) return false
        val src = sources.getOrNull(index) ?: return false
        val url = src.url
        if (url.isBlank() || url == compatDownshiftAttemptUrl) return false
        if (src.isTorrent) return false
        if (mainMimeOf(src) == null) return false
        if (player == null) return false
        compatDownshift = true
        compatDownshiftAttemptUrl = url
        com.hikari.app.data.Logs.log(
            "Player",
            "audio but no picture from \"${src.name}\" " +
                "(server ${index + 1}/${sources.size}) after software decode — " +
                "rebuilding capped to the compatibility rendition",
        )
        runCatching {
            Toast.makeText(
                this,
                I18n.t("Trying compatibility quality…"),
                Toast.LENGTH_SHORT,
            ).show()
        }
        rebuildPlayerCompat()
        return true
    }

    private fun audioOnlyPlayback(): Boolean {
        val p = player ?: return false
        return !renderedFirstFrame &&
            p.playbackState == Player.STATE_READY &&
            p.playWhenReady
    }

    private fun offerExternalPlayback() {
        val src = sources.getOrNull(currentIndex) ?: return
        val url = src.url
        if (url.isBlank() || url == externalOfferUrl) return
        if (isFinishing || isDestroyed) return
        externalOfferUrl = url
        runCatching { player?.pause() }
        com.hikari.app.data.Logs.log(
            "Player",
            "no picture from \"${src.name}\" after the full ladder " +
                "(effects off, software decode, compatibility rendition) — " +
                "offering the external player",
        )
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            showGlassMenu(
                I18n.t("No picture on this video"),
                listOf(
                    GlassOption(
                        I18n.t("Open in another player"),
                        I18n.t("VLC & co often show it"),
                        iconRes = R.drawable.ic_external, marker = RowMarker.ICON,
                    ),
                    GlassOption(
                        I18n.t("Keep playing audio"),
                        I18n.t("Stay with sound only"),
                        iconRes = R.drawable.ic_settings, marker = RowMarker.ICON,
                    ),
                ),
                message = I18n.t("Hikari's player — hardware, software and compatibility quality — could not draw this video's picture on your device, but the sound is playing. Another video app decodes differently and often shows it."),
                iconRes = R.drawable.ic_external,
            ) { which ->
                if (which == 0) openExternalPlayer()
                else runCatching { player?.play() }
            }
        }
    }

    private fun maybePromptDecoderShift(decoderName: String?, software: Boolean) {
        if (decoderShiftPromptShown) return
        if (isFinishing || isDestroyed) return
        decoderShiftPromptShown = true
        val drops = dropCount
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val modeLabel = com.hikari.app.data.AppStore.DecoderModes.label(decoderMode)
            val decoderLabel = decoderName ?: I18n.t("unknown decoder")
            showGlassMenu(
                I18n.t("Video is lagging"),
                listOf(
                    GlassOption(
                        I18n.t("Shift to Best (auto)"),
                        I18n.t("Fix the stutter"),
                        iconRes = R.drawable.ic_settings, marker = RowMarker.ICON,
                    ),
                    GlassOption(
                        I18n.t("Keep ") + modeLabel,
                        I18n.t("Stay on my choice"),
                        iconRes = R.drawable.ic_settings, marker = RowMarker.ICON,
                    ),
                ),
                message = I18n.t("Falling behind") + " ($drops " +
                    I18n.t("dropped frames") + ") " + I18n.t("on") + " " +
                    decoderLabel + " " + I18n.t("with") + " " + modeLabel + ".",
                iconRes = R.drawable.ic_settings,
            ) { which ->
                if (which == 0) {
                    decoderMode = "auto"
                    hwOnlyDecode = false
                    hwOnlyAttemptUrl = null
                    swPreferDecode = false
                    swPreferAttemptUrl = null
                    lifecycleScope.launch {
                        runCatching {
                            (applicationContext as HikariApp).store.setPlayerDecoderMode("auto")
                        }
                    }
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "decoder stutter accepted ($drops dropped on $decoderLabel) — shifted to Best (auto)",
                    )
                    silentDecoderRebuild()
                } else {
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "decoder stutter kept ($drops dropped on $decoderLabel) — staying on $modeLabel per user",
                    )
                }
            }
        }
    }

    private fun silentDecoderRebuild() {
        val p = player ?: return
        if (currentIndex !in sources.indices) return
        val position = p.currentPosition
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        silentEffectsRebuild = true
        try {
            playDirectInner(currentIndex)
        } finally {
            silentEffectsRebuild = false
        }
    }

    private fun applyDecoderMode(mode: String) {
        val clean = com.hikari.app.data.AppStore.DecoderModes.normalize(mode)
        decoderMode = clean
        if (clean == "sw") {
            hwOnlyDecode = false
        }
        swPreferDecode = false
        swPreferAttemptUrl = null
        decoderShiftPromptShown = false
        lifecycleScope.launch {
            runCatching {
                (applicationContext as HikariApp).store.setPlayerDecoderMode(clean)
            }
        }
        com.hikari.app.data.Logs.log("Player", "decoder mode → $clean (silent rebuild)")
        silentDecoderRebuild()
    }


    private fun releaseTelegramFile(url: String) {
        if (!url.startsWith("hikari-td:")) return
        val id = Regex("[?&]id=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return
        runCatching { com.hikari.app.telegram.Td.forgetPlayedFile(id) }
    }

    private var skin: String = PlayerSkins.FALLBACK

    private var sources: List<PlayerSource> = emptyList()
    private var currentIndex = 0

    private var playbackCommitted = false
    private var committedServerKey = ""
    private var committedEpisodeKey = ""
    private fun committedKeyFor(ep: com.hikari.app.data.Episode?): String =
        (ep?.id?.takeIf { it.isNotBlank() } ?: "") + "|" + (ep?.season ?: 0) + "|" + (ep?.number ?: 0)
    private fun shouldPlayTap(i: Int): Boolean {
        if (!playbackCommitted) return true
        val src = sources.getOrNull(i) ?: return false
        if (committedServerKey.isNotBlank() && src.identityKey() != committedServerKey) return true
        return committedKeyFor(liveEpisode) != committedEpisodeKey
    }
    private fun isSelectedRow(i: Int): Boolean {
        if (!playbackCommitted || i != currentIndex) return false
        val src = sources.getOrNull(i) ?: return false
        if (committedServerKey.isNotBlank() && src.identityKey() != committedServerKey) return false
        return true
    }

    @Volatile
    private var coverPlaybackLine: String? = null

    private var openDownloadPending = false

    private var startChoicePending = false

    private var chooserEmptyNote: String? = null

    private var serverPickActed = false

    private var startChooserShown = false

    private var userRotated = false

    private var askServerOnPlay = false

    private var askServerPrefLoaded = false

    private var failoverAskOnFailure = true

    private var failoverAskPrefLoaded = false

    private var pickedByUser = false

    private var failDialog: Dialog? = null
    private var failDialogTicker: Runnable? = null

    private var downloadFlowActive = false

    private var downloadPickMode = false

    private val askServerThisLaunch: Boolean
        get() = intent?.getBooleanExtra("askServer", false) == true

    private val sourcesWatchers = ArrayList<() -> Unit>()

    private var serverChooserDialog: Dialog? = null

    private fun notifySourcesChanged() {
        rememberTitleQuality()
        maybePrefetchTorrent()
        if (defaultAudio.isNotBlank()) {
            rebuildHandler.post { if (renderedFirstFrame) applyDefaultAudio(allowServerSwitch = true) }
        }
        if (rebuildPosted) return
        rebuildPosted = true
        rebuildHandler.removeCallbacks(rebuildSources)
        rebuildHandler.postDelayed(rebuildSources, REBUILD_COALESCE_MS)
    }

    @Volatile
    private var rebuildPosted = false

    private fun rememberTitleQuality() {
        val list = sources
        if (list.isEmpty()) return
        val item = favouriteItem ?: return
        runCatching {
            com.hikari.app.data.TitleQuality.remember(item, list.map { it.toStreamSource() })
        }
    }

    private val rebuildHandler = Handler(Looper.getMainLooper())

    private val rebuildSources = Runnable {
        rebuildPosted = false
        sourcesWatchers.toList().forEach { runCatching { it() } }
    }

    private val REBUILD_COALESCE_MS = 250L

    private var liveSessionId: String? = null

    private var originProviderId: String = ""
    private var originProviderName: String = ""

    private val triedUrls = HashSet<String>()

    private val deadHosts = HashSet<String>()

    private fun mirrorHostOf(url: String): String = runCatching {
        java.net.URI(url).host.orEmpty().lowercase()
    }.getOrDefault("")

    private fun isShieldTv(): Boolean = runCatching {
        val man = android.os.Build.MANUFACTURER.orEmpty()
        val model = android.os.Build.MODEL.orEmpty()
        val device = android.os.Build.DEVICE.orEmpty()
        man.contains("nvidia", true) ||
            model.contains("shield", true) ||
            device.contains("shield", true)
    }.getOrDefault(false)

    private fun httpStatusOf(details: String): Int? =
        Regex("Response code: (\\d{3})").find(details)?.groupValues?.get(1)?.toIntOrNull()

    private var refreshAttempts = 0

    private var startedWhileSearching = false

    private var liveSearchDone = false

    private var liveOriginSettled = false

    private var sameServerRelinkUsed = false

    private var liveStreamsJob: Job? = null

    private var liveEpisodeJob: Job? = null

    private var liveStatusJob: Job? = null

    private var rescueRefreshUsed = false

    private var loadingTickerJob: Job? = null

    private var loadingStatusBase: String? = null

    private var notificationPermLauncher: ActivityResultLauncher<String>? = null

    private fun StreamSource.toPlayerSource() = PlayerSource(
        name,
        Http.normalizeDriveUrl(url),
        headers,
        subtitles,
        isM3u8,
        isMpd,
        isTorrent,
        infoHash,
        fileIdx,
        trackers,
        drm = drm,
        provider = provider,
        providerId = providerId,
        providerName = providerName,
        details = details,
        torrentFileHint = torrentFileHint,
        torrentFileSize = torrentFileSize,
    )

    private fun PlayerSource.toStreamSource() = StreamSource(
        name,
        url,
        headers,
        subtitles,
        isTorrent,
        infoHash,
        isM3u8,
        isMpd,
        fileIdx,
        trackers,
        drm = drm,
        provider = provider,
        providerId = providerId,
        providerName = providerName,
        details = details,
        torrentFileHint = torrentFileHint,
        torrentFileSize = torrentFileSize,
    )

    private var headerVariant = 0

    private var uaVariant = 0

    private val exoPlayerUa = "ExoPlayerLib/1.7.1"

    private var noSubsRetry = false

    private val bufferingWatchdog = Handler(Looper.getMainLooper())
    private var watchdogTask: Runnable? = null

    private var renderedFirstFrame = false

    private var serverStartAtMs = 0L

    private var firstFrameRetried = false

    private var noVideoPolls = 0

    private var noVideoSince = 0L

    private var noVideoLastPosition = -1L

    private var silentSkips = 0

    private var firstFrameTask: Runnable? = null

    private var sweepReleaseTask: Runnable? = null

    private fun releaseSweepThrottled() {
        val id = liveSessionId ?: return
        if (!com.hikari.app.data.PerfMode.tvDevice) {
            StreamsLive.releaseSweep(id)
            return
        }
        sweepReleaseTask?.let { bufferingWatchdog.removeCallbacks(it) }
        sweepReleaseTask = Runnable { StreamsLive.releaseSweep(liveSessionId) }
        bufferingWatchdog.postDelayed(sweepReleaseTask!!, 20_000L)
    }

    private var inPip = false

    private var testingOverlay: ComposeView? = null
    private var testingActionsCached: TActions? = null
    private val testingQualityTargets = HashMap<Int, Pair<Tracks.Group, Int>>()
    private val testingAudioTargets = HashMap<Int, Pair<Tracks.Group, Int>>()
    private val testingSubTargets = HashMap<Int, Pair<Tracks.Group, Int>>()
    private val testingAudioVariantTargets = HashMap<Int, Int>()
    private val testingEnhanceKeys = ArrayList<String>()
    private var lastTestingState: TState? = null

    private var pipExitSilenceArmed = false

    private var pipExitPending = false

    private var pipStoppedWithPending = false

    private var pipSilenceWasPlaying = false
    private var pipSilenceVolume = 1f

    private var pipDismissCheck: Runnable? = null

    private var slowDialog: Dialog? = null
    private var slowDialogTicker: Runnable? = null

    private var slowNetDialog: Dialog? = null

    private var speedChip: TextView? = null
    private var qualityBtn: TextView? = null
    private var sourcesBtn: TextView? = null
    private var episodesBtn: TextView? = null
    private var channelsBtn: TextView? = null
    private var prevEpBtn: TextView? = null
    private var nextEpBtn: TextView? = null
    private var autoplayBtn: TextView? = null
    private var subsBtn: TextView? = null
    private var audioBtn: TextView? = null
    private var errorPanel: View? = null
    private var errorText: TextView? = null
    private var nextBtn: TextView? = null
    private var lockBtn: TextView? = null
    private var favBtn: TextView? = null
    private var resizeBtn: ImageButton? = null
    private var skipBtn: TextView? = null
    private var rotateBtn: TextView? = null
    private var unlockBtn: ImageButton? = null
    private var playHint: TextView? = null

    private val unlockHandler = Handler(Looper.getMainLooper())
    private var unlockHideTask: Runnable? = null

    private var swipesEnabled = true

    private var slideSeekEnabled = true


    private var volumeBoostOn = false

    private var subsDefaultOn = true

    private var volumeBoostProcessor: VolumeBoostProcessor? = null

    private fun applyVolumeBoost() {
        volumeBoostProcessor?.gain = if (volumeBoostOn) 2f else 1f
    }

    private var codecOverlay: View? = null
    private var codecOverlayBody: TextView? = null
    private var codecOverlayPin: ImageView? = null
    private var codecOverlayPinned = false
    private val codecHandler = Handler(Looper.getMainLooper())
    private var codecTicker: Runnable? = null

    private var favouriteItem: AppMediaItem? = null
    private var isFavourite = false

    private val playingTitle: String
        get() = favouriteItem?.searchTitle?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra("title").orEmpty().trim().takeIf { it.isNotBlank() }
            ?: intent.getStringExtra("histTitle").orEmpty().trim().takeIf { it.isNotBlank() }
            ?: runCatching {
                findViewById<TextView>(R.id.title_text)?.text?.toString()?.trim().orEmpty()
            }.getOrNull().orEmpty()

    private fun subtitleSearchSeed(): String {
        val name = playingTitle
        val ep = currentEpisode() ?: return name
        if (name.isBlank()) return name
        return name + " " + String.format(java.util.Locale.US, "S%02dE%02d", ep.season, ep.number)
    }

    private val contentRepo by lazy { ContentRepository((applicationContext as HikariApp).providers) }

    private var loadingBanner: View? = null
    private var loadingSpinner: View? = null
    private var loadingBackdrop: ImageView? = null
    private var loadingTitleBox: View? = null
    private var loadingTitle: TextView? = null
    private var loadingLogo: ImageView? = null
    private var loadingLogoPercent: Int = 100
    private var loadingEpisode: TextView? = null
    private var loadingDetail: TextView? = null
    private var loadingStatus: TextView? = null
    private var loadingSpinnerStatus: TextView? = null
    private var loadingCardPoster: ImageView? = null
    private var loadingGlow: View? = null
    private var loadingEffectRing: View? = null
    private var loadingEffectSheen: View? = null
    private var loadingEffectFrame: View? = null
    private var loadingScrim: View? = null
    private var bannerAnimators: List<android.animation.Animator> = emptyList()

    private var bannerMode = true

    private var loadingStyle = com.hikari.app.ui.LoadingStyles.CINEMATIC

    private var loadingEffects: Set<String> = emptySet()

    private var auraRingColor = 0

    private var speedIndex = 2
    private var holdFastSpeed = 2f
    private var iconOnlyControls = false
    private var externalPlayerRow = true
    private var iconOnlySizeDp = 24
    private var topIconSizeDp = 24
    private val topPillIds = setOf(
        R.id.fav_btn, R.id.download_btn, R.id.pip_btn, R.id.options_btn, R.id.lock_btn
    )
    private var tvPanelsEnabled = false
    private val originalPillLabels = HashMap<Int, CharSequence>()
    private val originalPillDrawables = HashMap<Int, Array<Drawable?>>()
    private var signedLinkRefreshes = 0

    private var controlsLocked = false

    private var lockToastAt = 0L

    private var autoRotated = false

    private var userPickedSubs = false

    private var pickText: TrackPick? = null
    private var pickAudio: TrackPick? = null

    private var defaultQualityH = 0
    private var defaultAudio = ""
    private var defaultAudio2 = ""

    private var userPickedQuality = false
    private var userPickedAudio = false

    private var audioServerSwitched = false
    private var audioSwitchDeadline = 0L

    private var dualAudioOn = false
    private var dualPlayer: ExoPlayer? = null
    private var dualAudioIndex = -1
    private var dualSyncTask: Runnable? = null
    private var dualPickerShownFor = -1
    private var dualTriedDonorTracks = mutableSetOf<String>()
    private fun donorAudioPlayable(f: Format): Boolean {
        val mime = f.sampleMimeType ?: return true
        if (mime.equals("audio/eac3", ignoreCase = true) ||
            mime.equals("audio/ac3", ignoreCase = true)
        ) return true
        return runCatching {
            androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfo(mime, false, false) != null
        }.getOrDefault(true)
    }

    private var textOff = false

    private var resizeIndex = 0

    private val subsPrefs by lazy { getSharedPreferences("player_subs", MODE_PRIVATE) }
    private var subtitleScale = 1f
    private var subtitleOffsetMs = 0L

    private var subtitlePosition = 0.14f

    private var subtitleStyle = SubtitleStyle()

    private var autoSubtitleSites = false

    private var fontPicked: (() -> Unit)? = null

    private var fontLauncher: ActivityResultLauncher<Array<String>>? = null

    private val subtitleRawCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private class UserSubtitle(
        val label: String,
        val fileName: String,
        val text: String,
        val mime: String,
        val lang: String = "",
    ) {
        var uri: Uri? = null
        var forOffset: Long = Long.MIN_VALUE
    }

    private val userSubs = mutableListOf<UserSubtitle>()

    private val dubEngineLazy: Lazy<com.hikari.app.dub.DubEngine> = lazy {
        com.hikari.app.dub.DubEngine(
            context = applicationContext,
            scope = lifecycleScope,
            positionMs = { player?.currentPosition ?: 0L },
            isPlaying = { player?.isPlaying == true },
            offsetMs = { subtitleOffsetMs },
            setOriginalVolume = { v -> runCatching { player?.volume = v } },
            onStatus = { msg -> showDubToast(msg) },
            holdVideo = { runCatching { player?.pause() } },
            releaseVideo = { runCatching { player?.play() } },
        )
    }
    private val dubEngine: com.hikari.app.dub.DubEngine get() = dubEngineLazy.value

    private fun dubEngineRunning(): Boolean = dubEngineLazy.isInitialized() && dubEngineLazy.value.active

    private fun stopDubAudio() {
        val stopKey = dubSaveKey()
        dubStoppedForKey = stopKey
        runCatching { com.hikari.app.dub.DubStore.clearResume(applicationContext, stopKey) }
        dubRun = null
        dubResumeJob?.cancel()
        dubResumeJob = null
        dubScanJob?.cancel()
        dubScanJob = null
        if (dubEngineLazy.isInitialized()) runCatching { dubEngineLazy.value.stop() }
        runCatching { player?.removeListener(dubCueListener) }
    }

    private fun stopAiDub() {
        if (!::aiDub.isInitialized) return
        val wasOn = aiDub.enabled
        if (wasOn) {
            aiDub.enabled = false
            aiDub.save()
        }
        aiDub.stopSpeech(clearInput = true)
        hardSubDub?.onPlayingChanged(false)
        if (wasOn) runCatching { player?.volume = aiDubSavedVolume }
    }

    private var dubToast: android.widget.Toast? = null

    private fun showDubToast(msg: String) {
        runCatching { dubToast?.cancel() }
        dubToast = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG)
            .also { it.show() }
    }

    private val dubCueListener = object : androidx.media3.common.Player.Listener {
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
            val text = cueGroup.cues
                .mapNotNull { it.text?.toString()?.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            dubEngine.feedLive(text.ifEmpty { null })
        }
    }

    private fun dubPlan(): com.hikari.app.dub.DubPlan? {
        val p = player ?: return null
        if (p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return null
        var fmt: androidx.media3.common.Format? = null
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (g.isTrackSelected(i)) fmt = g.getTrackFormat(i)
            }
        }
        val f = fmt ?: return null
        val fLabel = f.label.orEmpty()
        val fLang = f.language.orEmpty()
        val shown = listOf(fLang, fLabel).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { "Subtitle" }
        fun langMatch(a: String, b: String) =
            a.isBlank() || b.isBlank() || a.equals(b, true) || a.take(2).equals(b.take(2), true)

        if (fLabel.isNotEmpty()) {
            userSubs.firstOrNull { it.label == fLabel }?.let {
                return com.hikari.app.dub.DubPlan(shown, it.text, live = false)
            }
        }
        val all = (sources.getOrNull(currentIndex)?.subtitles.orEmpty() + addonSubs).distinctBy { it.url }
        val withText = all.filter { subtitleRawCache[it.url] != null }
        val hit = withText.firstOrNull { fLabel.isNotEmpty() && it.name == fLabel && langMatch(it.lang, fLang) }
            ?: withText.filter { it.name.isBlank() && langMatch(it.lang, fLang) }.singleOrNull()
        if (hit != null) {
            return com.hikari.app.dub.DubPlan(shown, subtitleRawCache[hit.url], live = false)
        }
        val mime = f.sampleMimeType.orEmpty()
        val picture = mime == "application/pgs" || mime == "application/dvbsubs" ||
            mime == "application/vobsub"
        return com.hikari.app.dub.DubPlan(shown, null, live = true, imageBased = picture)
    }

    private fun showDubDialog() {
        com.hikari.app.dub.DubDialog.show(
            activity = this,
            engine = dubEngine,
            plan = dubPlan(),
            onUpload = { externalSubLauncher?.launch(arrayOf("*/*")) },
            onGenerate = { generateSubtitleFromVoice() },
            onStop = { stopDubAudio() },
            onStart = { lang, mode, duck, multi ->
                val plan = dubPlan()
                if (plan != null && !plan.imageBased) {
                    stopAiDub()
                    player?.removeListener(dubCueListener)
                    dubScanJob?.cancel()
                    dubScanJob = null
                    dubResumeJob?.cancel()
                    dubResumeJob = null
                    dubRawText = plan.raw
                    val cues = plan.raw
                        ?.let { com.hikari.app.dub.SubtitleCues.parse(it, multi) }
                        .orEmpty()
                    val live = plan.raw == null
                    if (multi && !live && cues.size >= 3 && com.hikari.app.dub.DubPrefs.scan(this)) {
                        startDubWithScan(cues, lang, mode, duck, multi)
                    } else {
                        beginDub(cues, lang, mode, duck, multi, live, null)
                    }
                }
            },
        )
    }

    private fun beginDub(
        cues: List<com.hikari.app.dub.DubCue>,
        lang: String,
        mode: com.hikari.app.dub.VoiceMode,
        duck: Float,
        multi: Boolean,
        live: Boolean,
        scan: com.hikari.app.dub.VoiceScanResult?,
        quiet: Boolean = false,
    ) {
        val saveKey = dubSaveKey()
        if (!live && cues.isNotEmpty()) dubEngine.pretranslate(cues, lang)
        dubEngine.start(
            cues, lang, mode, duck, multi,
            live = live, scan = scan,
            saveKey = if (live) null else saveKey,
        )
        if (dubEngine.active && live) {
            player?.removeListener(dubCueListener)
            player?.addListener(dubCueListener)
        }
        if (dubEngine.active) {
            dubRun = DubRun(cues, lang, mode, duck, multi, live, scan)
            dubStoppedForKey = null
            val rawForResume = dubRawText
            if (!live && rawForResume != null) {
                runCatching {
                    com.hikari.app.dub.DubStore.saveResume(
                        applicationContext, saveKey, lang, mode, duck, multi, rawForResume,
                    )
                }
            }
            if (!quiet) {
                android.widget.Toast.makeText(
                    this, I18n.t("Dubbing started"), android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private var dubScanJob: Job? = null

    private class DubRun(
        val cues: List<com.hikari.app.dub.DubCue>,
        val lang: String,
        val mode: com.hikari.app.dub.VoiceMode,
        val duck: Float,
        val multi: Boolean,
        val live: Boolean,
        val scan: com.hikari.app.dub.VoiceScanResult?,
    )
    private var dubRun: DubRun? = null

    private var dubRawText: String? = null

    private var dubStoppedForKey: String? = null
    private var dubResumeJob: Job? = null

    private fun dubSaveKey(): String = historyKey.ifBlank { "title:$playingTitle" }

    private fun aiDubIsOn(): Boolean = ::aiDub.isInitialized && aiDub.enabled

    private fun dubAfterPlayerRebuilt() {
        val run = dubRun
        if (run != null) {
            val eng = dubEngine
            if (eng.active) {
                eng.onPlayerReplaced()
            } else {
                beginDub(run.cues, run.lang, run.mode, run.duck, run.multi, run.live, run.scan, quiet = true)
            }
            if (run.live && dubEngine.active) {
                player?.removeListener(dubCueListener)
                player?.addListener(dubCueListener)
            }
            return
        }
        resumeSavedDubIfAny()
    }

    private fun resumeSavedDubIfAny() {
        dubResumeJob?.cancel()
        dubResumeJob = null
        val key = dubSaveKey()
        if (dubStoppedForKey == key || dubEngineRunning() || aiDubIsOn()) return
        if (dubScanJob?.isActive == true) return
        val info = runCatching {
            com.hikari.app.dub.DubStore.loadResume(applicationContext, key)
        }.getOrNull() ?: return
        dubResumeJob = lifecycleScope.launch {
            var waited = 0
            while (waited < 20 && player?.currentMediaItem == null) {
                delay(500L)
                waited++
            }
            if (isFinishing || isDestroyed) return@launch
            if (dubRun != null || dubEngineRunning() || aiDubIsOn() || dubStoppedForKey == key) return@launch
            if (dubScanJob?.isActive == true) return@launch
            val cues = runCatching {
                com.hikari.app.dub.SubtitleCues.parse(info.raw, info.multi)
            }.getOrNull().orEmpty()
            if (cues.isEmpty()) return@launch
            if (!com.hikari.app.dub.DubStore.hasSaved(applicationContext, key, cues)) return@launch
            dubRawText = info.raw
            if (info.multi && cues.size >= 3 && com.hikari.app.dub.DubPrefs.scan(this@PlayerActivity)) {
                startDubWithScan(cues, info.lang, info.mode, info.duck, info.multi, quiet = true)
            } else {
                beginDub(cues, info.lang, info.mode, info.duck, info.multi, false, null, quiet = true)
            }
        }
    }

    private val dubScanClient: com.hikari.app.dub.VoiceScanClient by lazy {
        com.hikari.app.dub.VoiceScanClient(applicationContext)
    }

    private fun startDubWithScan(
        cues: List<com.hikari.app.dub.DubCue>,
        lang: String,
        mode: com.hikari.app.dub.VoiceMode,
        duck: Float,
        multi: Boolean,
        quiet: Boolean = false,
    ) {
        val savedScan = runCatching {
            com.hikari.app.dub.DubStore.loadScan(applicationContext, dubSaveKey(), cues, subtitleOffsetMs)
        }.getOrNull()
        if (savedScan != null) {
            beginDub(cues, lang, mode, duck, multi, false, savedScan, quiet)
            return
        }
        val url = player?.currentMediaItem?.localConfiguration?.uri?.toString()
        val src = sources.getOrNull(currentIndex)
        if (url.isNullOrBlank() || src == null) {
            beginDub(cues, lang, mode, duck, multi, false, null, quiet)
            return
        }
        val clean = sanitizeHeaders(src.headers)
        val withRef = if (src.providerId.startsWith("cs3|")) clean else withKnownHotlinkReferer(url, clean)
        val headers = if (!src.providerId.startsWith("cs3|") && isLoopbackHost(url)) {
            loopbackQueryHeaders(url) + withRef
        } else {
            withRef
        }
        val offset = subtitleOffsetMs
        val scanKey = dubSaveKey()
        showDubToast(
            I18n.t("Dub: listening to the original voices to tell men from women. The dub starts right after it.")
        )
        dubEngine.pretranslate(cues, lang)
        dubScanJob = lifecycleScope.launch {
            val scan = try {
                dubScanClient.scan(
                    cues = cues,
                    offsetMs = offset,
                    url = url,
                    headers = headers,
                    hls = src.isM3u8,
                    onStatus = { msg -> showDubToast(msg) },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (isFinishing || isDestroyed) return@launch
            if (scan != null) {
                runCatching {
                    com.hikari.app.dub.DubStore.saveScan(applicationContext, scanKey, cues, offset, scan)
                }
            }
            beginDub(cues, lang, mode, duck, multi, false, scan, quiet)
        }
    }

    private val subtitleGenClient: com.hikari.app.dub.SubtitleGenClient by lazy {
        com.hikari.app.dub.SubtitleGenClient(applicationContext)
    }

    private var subtitleGenJob: Job? = null

    private fun generateSubtitleFromVoice() {
        if (subtitleGenJob?.isActive == true) {
            showDubToast(I18n.t("A subtitle is already being written. Open the Subtitles list to stop it."))
            return
        }
        val url = player?.currentMediaItem?.localConfiguration?.uri?.toString()
        val src = sources.getOrNull(currentIndex)
        if (url.isNullOrBlank() || src == null) {
            showDubToast(I18n.t("The video is not ready yet. Start it first, then try again."))
            return
        }
        com.hikari.app.dub.SubtitleGenUi.show(this) { size, lang ->
            startSubtitleGen(url, src, size, lang)
        }
    }

    private fun stopSubtitleGen() {
        subtitleGenJob?.cancel()
        subtitleGenJob = null
        showDubToast(I18n.t("Writing the subtitle was stopped."))
    }

    private fun startSubtitleGen(
        url: String,
        src: PlayerSource,
        size: com.hikari.app.dub.WhisperSize,
        lang: String,
    ) {
        val clean = sanitizeHeaders(src.headers)
        val withRef = if (src.providerId.startsWith("cs3|")) clean else withKnownHotlinkReferer(url, clean)
        val headers = if (!src.providerId.startsWith("cs3|") && isLoopbackHost(url)) {
            loopbackQueryHeaders(url) + withRef
        } else {
            withRef
        }
        val durationMs = player?.duration?.takeIf { it > 0L } ?: 0L
        showDubToast(
            I18n.t("Subtitle: listening to the voice. This takes several minutes; the video keeps playing.")
        )
        subtitleGenJob = lifecycleScope.launch {
            val made = try {
                subtitleGenClient.generate(
                    url = url,
                    headers = headers,
                    hls = src.isM3u8,
                    durationMs = durationMs,
                    language = lang,
                    size = size,
                    onStatus = { msg -> showDubToast(msg) },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (isFinishing || isDestroyed) return@launch
            if (made == null) return@launch
            val name = if (made.lang.isNotBlank()) "Voice subtitle (" + made.lang + ")" else "Voice subtitle"
            addGeneratedSubtitle(made.srt, name, made.lang, made.partial)
        }
    }

    private var externalSubLauncher: ActivityResultLauncher<Array<String>>? = null

    private var torrentDialog: Dialog? = null
    private var torrentJob: Job? = null
    private val torrentPrefetched =
        java.util.concurrent.ConcurrentHashMap<Int, com.lagradost.cloudstream3.utils.ExtractorLink>()
    @Volatile private var torrentPrefetchRunning = false
    @Volatile private var torrentPrefetchKey: String? = null

    private fun dismissTorrentDialog() {
        torrentDialog?.let { runCatching { it.dismiss() } }
        torrentDialog = null
    }

    private var probeDialog: Dialog? = null

    private lateinit var client: OkHttpClient

    private var historyKey: String = ""
    @Volatile
    private var historySnapshot: List<HistoryEntry>? = null

    private var lastSavedSourceIndex = -1

    private var lastSavedVariant = -1

    private var historyEntry: HistoryEntry? = null

    private var startPositionMs = 0L

    private var resumeOffered = false

    private var resumeHintMs = 0L
    private var resumeHintDurMs = 0L

    private var seekPending = true

    private var lastSavedPos = -1L

    private val saveHandler = Handler(Looper.getMainLooper())
    private var saveTask: Runnable? = null

    private val speedHandler = Handler(Looper.getMainLooper())
    private var holdSpeedTimer: Runnable? = null
    private var holdingFast = false
    private var holdSpeedBadge: View? = null
    private var holdSpeedText: TextView? = null
    private var showHoldSpeedBadge = true

    private var suppressNextTap = false

    private var controllerVisible = false

    private var testingLastShownMs = 0L

    private val gestureDetector: GestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (suppressNextTap) {
                    suppressNextTap = false
                    return true
                }
                if (controlsLocked) {
                    flashUnlockIcon()
                    if (System.currentTimeMillis() - lockToastAt > 4_000L) {
                        lockToastAt = System.currentTimeMillis()
                        Toast.makeText(this@PlayerActivity, I18n.t("Locked — tap the small lock icon to unlock"), Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
                toggleController()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                suppressNextTap = false
                seekByTap(e.x)
                return true
            }
        }).apply { setIsLongpressEnabled(false) }
    }

    private var pinchZoomEnabled = false
    private var videoZoom = 1f
    private var pinchActive = false
    private val pinchDetector: ScaleGestureDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinchActive = true
                holdSpeedTimer?.let { speedHandler.removeCallbacks(it) }
                holdSpeedTimer = null
                if (holdingFast) {
                    holdingFast = false
                    applySpeed(SPEEDS[speedIndex])
                    hideHoldSpeedBadge()
                }
                if (horizontalMode) {
                    horizontalMode = false
                    hideScrubFeedback()
                }
                if (verticalMode != 0) endVerticalGesture()
                suppressNextTap = true
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinchActive = false
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!pinchZoomEnabled || controlsLocked) return false
                videoZoom = (videoZoom * detector.scaleFactor).coerceIn(1f, 4f)
                applyVideoZoom()
                suppressNextTap = true
                return true
            }
        })
    }

    private fun applyVideoZoom() {
        val frame = exoView("exo_content_frame") ?: return
        frame.pivotX = frame.width / 2f
        frame.pivotY = frame.height / 2f
        frame.scaleX = videoZoom
        frame.scaleY = videoZoom
        anchorSubtitlesToScreen()
    }

    private fun resetVideoZoom() {
        videoZoom = 1f
        runCatching {
            exoView("exo_content_frame")?.let { it.scaleX = 1f; it.scaleY = 1f }
        }
    }

    private var seekFeedback: View? = null
    private var seekIcon: TextView? = null
    private var seekText: TextView? = null

    private var gestureHud: View? = null
    private var hudBright: View? = null
    private var hudVol: View? = null
    private var hudBrightTrack: View? = null
    private var hudVolTrack: View? = null
    private var hudBrightFill: View? = null
    private var hudVolFill: View? = null
    private var hudBrightThumb: View? = null
    private var hudVolThumb: View? = null
    private var hudBrightValue: TextView? = null
    private var hudVolValue: TextView? = null
    private val hudHandler = Handler(Looper.getMainLooper())
    private var hudHideTask: Runnable? = null
    private var verticalMode = 0
    private var horizontalMode = false
    private var scrubBaseMs = 0L
    private var scrubTargetMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var startBrightness = -1f
    private var startVolume = 0
    private var maxVolume = 1
    private var audioManager: AudioManager? = null

    private var badgeDuration: TextView? = null
    private var badgeQuality: TextView? = null
    private var badgeSource: TextView? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiScale.wrap(newBase))
    }

    override fun startActivity(intent: android.content.Intent) {
        if (com.hikari.app.net.ExtensionUiGuardMixins.startAllowed(intent)) super.startActivity(intent)
    }

    override fun startActivity(intent: android.content.Intent, options: android.os.Bundle?) {
        if (com.hikari.app.net.ExtensionUiGuardMixins.startAllowed(intent, options)) {
            super.startActivity(intent, options)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvMode.detect(this)
        setContentView(R.layout.activity_player)
        com.hikari.app.ui.AppFonts.applyToContent(this, window.decorView)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        playerView = findViewById(R.id.player_view)
        aiDub = AiDubManager(applicationContext).also { m ->
            m.onSpeakingChanged = { speaking ->
                val p = player
                if (speaking) {
                    aiDubSavedVolume = p?.volume ?: 1f
                    runCatching { p?.volume = 0.12f }
                } else {
                    runCatching { if (p != null) p.volume = aiDubSavedVolume }
                }
            }
            runCatching { m.setTitle(playingTitle, null) }
        }
        findViewById<android.view.View>(androidx.media3.ui.R.id.exo_progress)?.setOnKeyListener { _, keyCode, event ->
            if (event.action == android.view.KeyEvent.ACTION_DOWN && playerTvRemote()) {
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        tvSeek(-TV_SEEK_STEP_MS)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        tvSeek(TV_SEEK_STEP_MS)
                        true
                    }
                    else -> false
                }
            } else false
        }
        skin = PlayerSkins.current()
        subtitleScale = subsPrefs.getFloat("sub_scale", 1f)
        subtitleOffsetMs = subsPrefs.getLong("sub_offset", 0L)
        subtitlePosition = subsPrefs.getFloat("sub_pos", subtitlePosition)
        subtitleStyle = SubtitleStyle.load(subsPrefs)
        autoSubtitleSites = subsPrefs.getBoolean("sub_auto_sites", false)
        applySubtitleSize(subtitleScale)
        applySubtitlePosition(subtitlePosition)
        applySubtitleStyle()
        playerView?.controllerShowTimeoutMs = 3000
        runCatching {
            (playerView?.findViewById<View>(androidx.media3.ui.R.id.exo_controller) as? PlayerControlView)
                ?.isAnimationEnabled = false
        }
        playerView?.setControllerVisibilityListener(object : PlayerView.ControllerVisibilityListener {
            override fun onVisibilityChanged(visibility: Int) {
                controllerVisible = visibility == View.VISIBLE
                if (controllerVisible && isTestingSkin()) {
                    testingLastShownMs = android.os.SystemClock.uptimeMillis()
                }
                syncTestingOverlay()
                if (controllerVisible) resetPillScroll()
                if (!controllerVisible && !codecOverlayPinned) hideCodecOverlay()
                if (controllerVisible && playerTvRemote()) {
                    applyTvFocus()
                    runCatching {
                        (playerView as? android.view.ViewGroup)?.let { applyFocusRings(it) }
                    }
                    if (currentFocus == null) {
                        runCatching {
                            val pills = findViewById<android.view.ViewGroup>(R.id.player_pills)
                            (findFirstFocusable(pills)
                                ?: findFirstFocusable(playerView))?.requestFocus()
                        }
                    }
                }
            }
        })
        installPlayerFocusRings()
        setupTestingOverlay()
        speedChip = findViewById(R.id.speed_btn)
        favBtn = findViewById(R.id.fav_btn)
        playHint = findViewById(R.id.play_hint)
        qualityBtn = findViewById(R.id.quality_btn)
        sourcesBtn = findViewById(R.id.sources_btn)
        episodesBtn = findViewById(R.id.episodes_btn)
        channelsBtn = findViewById(R.id.channels_btn)
        prevEpBtn = findViewById(R.id.prev_ep_btn)
        nextEpBtn = findViewById(R.id.next_ep_btn)
        autoplayBtn = findViewById(R.id.autoplay_btn)
        subsBtn = findViewById(R.id.subs_btn)
        audioBtn = findViewById(R.id.audio_btn)
        lockBtn = findViewById(R.id.lock_btn)
        resizeBtn = findViewById(R.id.resize_btn)
        skipBtn = findViewById(R.id.skip_btn)
        rotateBtn = findViewById(R.id.rotate_btn)
        unlockBtn = findViewById(R.id.unlock_btn)
        errorPanel = findViewById(R.id.error_panel)
        errorText = findViewById(R.id.error_text)
        nextBtn = findViewById(R.id.next_btn)
        seekFeedback = findViewById(R.id.seek_feedback)
        seekIcon = findViewById(R.id.seek_icon)
        seekText = findViewById(R.id.seek_text)
        holdSpeedBadge = findViewById(R.id.hold_speed_badge)
        holdSpeedText = findViewById(R.id.hold_speed_text)
        gestureHud = findViewById(R.id.gesture_hud)
        hudBright = findViewById(R.id.hud_bright)
        hudVol = findViewById(R.id.hud_vol)
        hudBrightTrack = findViewById(R.id.hud_bright_track)
        hudVolTrack = findViewById(R.id.hud_vol_track)
        hudBrightFill = findViewById(R.id.hud_bright_fill)
        hudVolFill = findViewById(R.id.hud_vol_fill)
        hudBrightThumb = findViewById(R.id.hud_bright_thumb)
        hudVolThumb = findViewById(R.id.hud_vol_thumb)
        hudBrightValue = findViewById(R.id.hud_bright_value)
        hudVolValue = findViewById(R.id.hud_vol_value)
        audioManager = runCatching { getSystemService(AUDIO_SERVICE) as? AudioManager }.getOrNull()
        maxVolume = runCatching {
            audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1)
        }.getOrNull() ?: 1
        badgeDuration = findViewById(R.id.badge_duration)
        badgeQuality = findViewById(R.id.badge_quality)
        badgeSource = findViewById(R.id.badge_source)
        findViewById<TextView>(R.id.title_text).text = intent.getStringExtra("title").orEmpty()

        val epSeason = intent.getIntExtra("histEpisodeSeason", 0)
        val epNumber = intent.getIntExtra("histEpisodeNumber", 0)
        val epName = intent.getStringExtra("histEpisodeName").orEmpty()
        val subtitle = findViewById<TextView>(R.id.subtitle_text)
        subtitle.text = when {
            epSeason > 1 && epNumber > 0 ->
                "S$epSeason E$epNumber" + episodeNameSuffix(epName)
            epNumber > 0 -> "Episode $epNumber" + episodeNameSuffix(epName)
            else -> epName
        }
        subtitle.visibility = if (subtitle.text.isBlank()) View.GONE else View.VISIBLE

        findViewById<View>(R.id.back_btn).setOnClickListener {
            silencePlaybackForExit()
            finish()
        }

        loadingBanner = findViewById(R.id.loading_banner)
        loadingSpinner = findViewById(R.id.loading_spinner)
        loadingBackdrop = findViewById(R.id.loading_backdrop)
        loadingTitleBox = findViewById(R.id.loading_title_box)
        loadingTitle = findViewById(R.id.loading_title)
        loadingLogo = findViewById(R.id.loading_logo)
        loadingEpisode = findViewById(R.id.loading_episode)
        loadingDetail = findViewById(R.id.loading_detail)
        loadingStatus = findViewById(R.id.loading_status)
        loadingSpinnerStatus = findViewById(R.id.loading_spinner_status)
        loadingCardPoster = findViewById(R.id.loading_card_poster)
        loadingGlow = findViewById(R.id.loading_glow)
        loadingEffectRing = findViewById(R.id.loading_effect_ring)
        loadingEffectSheen = findViewById(R.id.loading_effect_sheen)
        loadingEffectFrame = findViewById(R.id.loading_effect_frame)
        loadingScrim = findViewById(R.id.loading_scrim)

        bannerMode = intent.getBooleanExtra("showLoadingBanner", true)
        loadingStyle = com.hikari.app.ui.LoadingStyles.normalize(
            intent.getStringExtra("loadingStyle")
        )
        loadingEffects = com.hikari.app.ui.LoadingEffects.parse(
            intent.getStringExtra("loadingEffect")
        )
        auraRingColor = intent.getIntExtra("loadingAuraColor", 0)
        openDownloadPending = intent.getBooleanExtra("openDownload", false)
        downloadPickMode = openDownloadPending
        downloadFlowActive = false

        loadingBanner?.setOnClickListener { }
        loadingSpinner?.setOnClickListener { }

        SlowNetTip.onPlaybackStart()
        lifecycleScope.launch {
            SlowNetTip.suggestion.collect { reason ->
                if (reason != null) showSlowNetTip() else dismissSlowNetTip()
            }
        }

        speedChip?.setOnClickListener { cycleSpeed() }
        qualityBtn?.setOnClickListener { showQualityDialog() }
        sourcesBtn?.setOnClickListener { showSourcesDialog() }
        episodesBtn?.visibility = View.GONE
        episodesBtn?.setOnClickListener { showEpisodesDialog() }
        channelsBtn?.visibility = View.GONE
        channelsBtn?.setOnClickListener { showChannelsDialog() }
        prevEpBtn?.visibility = View.GONE
        prevEpBtn?.setOnClickListener { stepEpisode(-1) }
        nextEpBtn?.visibility = View.GONE
        nextEpBtn?.setOnClickListener { stepEpisode(1) }
        autoplayBtn?.visibility = View.GONE
        autoplayBtn?.setOnClickListener { toggleAutoplay() }
        subsBtn?.setOnClickListener { showSubsDialog() }
        audioBtn?.setOnClickListener { showAudioDialog() }
        findViewById<TextView>(R.id.download_btn)?.setOnClickListener { showDownloadDialog() }
        favBtn?.setOnClickListener { toggleFavourite() }
        findViewById<TextView>(R.id.options_btn)?.setOnClickListener {
            fun openOptions() {
                showGlassMenu(
                    getString(R.string.player_options),
                    listOf(
                        GlassOption(
                            I18n.t("Press-and-hold speed"),
                            holdFastSpeed.toString() + "x · " + I18n.t("1 second"),
                            iconRes = R.drawable.ic_speed, marker = RowMarker.ICON, chevron = true,
                        ),
                        GlassOption(
                            I18n.t("Icon-only player controls"),
                            if (iconOnlyControls) I18n.t("On") else I18n.t("Off"),
                            iconRes = R.drawable.ic_settings, marker = RowMarker.ICON,
                            selected = iconOnlyControls,
                        ),
                        GlassOption(
                            getString(R.string.player_fit_video), getString(R.string.player_fit_video_desc),
                            iconRes = R.drawable.ic_resize, marker = RowMarker.ICON,
                            selected = resizeIndex == 0,
                        ),
                        GlassOption(
                            getString(R.string.player_crop_to_fill), getString(R.string.player_crop_to_fill_desc),
                            iconRes = R.drawable.ic_resize, marker = RowMarker.ICON,
                            selected = resizeIndex == 1,
                        ),
                        GlassOption(
                            getString(R.string.player_stretch_video), getString(R.string.player_stretch_video_desc),
                            iconRes = R.drawable.ic_resize, marker = RowMarker.ICON,
                            selected = resizeIndex == 2,
                        ),
                        GlassOption(
                            getString(R.string.player_rotate_screen), getString(R.string.player_rotate_screen_desc),
                            iconRes = R.drawable.ic_rotate, marker = RowMarker.ICON, chevron = true,
                        ),
                        GlassOption(
                            getString(R.string.player_server_chooser),
                            if (askServerOnPlay) {
                                getString(R.string.player_server_on)
                            } else {
                                getString(R.string.player_server_off)
                            },
                            iconRes = R.drawable.ic_server, marker = RowMarker.ICON,
                            selected = askServerOnPlay,
                        ),
                        GlassOption(
                            I18n.t("Codec details"),
                            if (codecOverlayPinned) {
                                I18n.t("Pinned over the video")
                            } else {
                                I18n.t("What is being decoded, right now")
                            },
                            iconRes = R.drawable.ic_codec, marker = RowMarker.ICON,
                            selected = codecOverlay != null,
                        ),
                        GlassOption(
                            I18n.t("Decoder"),
                            com.hikari.app.data.AppStore.DecoderModes.label(decoderMode),
                            iconRes = R.drawable.ic_codec, marker = RowMarker.ICON,
                            chevron = true,
                        ),
                    ) + if (externalPlayerRow) {
                        listOf(
                            GlassOption(
                                I18n.t("Play in external player"),
                                I18n.t("Hand this video to VLC or another installed player"),
                                iconRes = R.drawable.ic_external, marker = RowMarker.ICON,
                                chevron = true,
                            ),
                        )
                    } else emptyList(),
                    hint = getString(R.string.player_options_hint),
                    iconRes = R.drawable.ic_settings,
                ) { which ->
                    when (which) {
                        0 -> showHoldSpeedDialog { openOptions() }
                        1 -> {
                            iconOnlyControls = !iconOnlyControls
                            lifecycleScope.launch {
                                runCatching {
                                    (applicationContext as HikariApp).store.setPlayerIconOnly(iconOnlyControls)
                                }
                            }
                            applyControlLabels()
                            openOptions()
                        }
                        2, 3, 4 -> {
                            resizeIndex = which - 2
                            playerView?.resizeMode = when (which - 2) {
                                1 -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                                2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                            }
                            updateResizeButton()
                        }
                        5 -> cycleRotation()
                        6 -> {
                            askServerOnPlay = !askServerOnPlay
                            askServerPrefLoaded = true
                            val ask = askServerOnPlay
                            lifecycleScope.launch {
                                runCatching {
                                    (applicationContext as HikariApp).store.setAskServerOnPlay(ask)
                                }
                            }
                            openOptions()
                        }
                        7 -> showCodecOverlay()
                        8 -> showDecoderDialog { openOptions() }
                        9 -> openExternalPlayer()
                    }
                }
            }
            openOptions()
        }

        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermLauncher = registerForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
        }

        externalSubLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri -> if (uri != null) lifecycleScope.launch { addUserSubtitle(uri) } }

        fontLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@registerForActivityResult
            val key = SubtitleFonts.importFile(this, uri)
            if (key == null) {
                Toast.makeText(
                    this,
                    I18n.t("That file isn't a caption font Hikari can use"),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                subtitleStyle = subtitleStyle.copy(font = key, enabled = true).copySaved(subsPrefs)
                applySubtitleStyle()
                fontPicked?.invoke()
            }
        }

        lockBtn?.setOnClickListener { lockControls() }
        resizeBtn?.setOnClickListener { cycleResize() }
        rotateBtn?.setOnClickListener { cycleRotation() }
        skipBtn?.setOnClickListener {
            val p = player ?: return@setOnClickListener
            val target = (p.currentPosition + 85_000L).coerceIn(
                0L, p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
            )
            seekBoth(target)
        }
        unlockBtn?.setOnClickListener { unlockControls() }

        runCatching { setAccent(AccentStore.player(this)) }
        applyPlayerSkin()

        findViewById<TextView>(R.id.enhance_btn)?.setOnClickListener { showEnhanceMenu() }
        findViewById<TextView>(R.id.external_btn)?.setOnClickListener { openExternalPlayer() }

        lifecycleScope.launch {
            uiStyle = PlayerUiStyle.decode(
                runCatching { (applicationContext as HikariApp).store.playerUiStyle() }
                    .getOrNull()
            )
            applyPlayerUiStyle()
        }
        lifecycleScope.launch {
            controlLayout = PlayerControlsConfig.decode(
                runCatching { (applicationContext as HikariApp).store.playerControls() }
                    .getOrNull()
            )
            applyControlLayout()
        }
        lifecycleScope.launch {
            val store = (applicationContext as HikariApp).store
            customEnhanceList = runCatching { store.customEnhanceList() }.getOrDefault(emptyList())
            enhancePresetKey = sanitizeEnhanceKey(
                runCatching { store.enhancePreset() }.getOrNull()
            )
            enhanceUnsupported = runCatching {
                (applicationContext as HikariApp).store.enhanceUnsupported()
            }.getOrDefault(false)
            if (!enhanceUnsupported && isShieldTv()) {
                enhanceUnsupported = true
                com.hikari.app.data.Logs.log("Player", "Shield TV detected — starting with video effects off")
            }
            applyVideoEnhance(force = true)
        }
        lifecycleScope.launch {
            swipesEnabled = runCatching {
                (applicationContext as HikariApp).store.playerSwipes()
            }.getOrDefault(true)
        }
        lifecycleScope.launch {
            holdFastSpeed = runCatching {
                (applicationContext as HikariApp).store.playerHoldSpeed()
            }.getOrDefault(2f).coerceIn(2f, 4f)
        }
        lifecycleScope.launch {
            showHoldSpeedBadge = runCatching {
                (applicationContext as HikariApp).store.playerShowHoldSpeed()
            }.getOrDefault(true)
        }
        lifecycleScope.launch {
            externalPlayerRow = runCatching {
                (applicationContext as HikariApp).store.playerExternalButton()
            }.getOrDefault(true)
        }
        lifecycleScope.launch {
            dualAudioOn = runCatching {
                (applicationContext as HikariApp).store.dualAudio()
            }.getOrDefault(false)
        }
        lifecycleScope.launch {
            autoplayNextOn = runCatching {
                (applicationContext as HikariApp).store.autoplayNext()
            }.getOrDefault(true)
            updateAutoplayPill()
        }
        lifecycleScope.launch {
            iconOnlyControls = runCatching {
                (applicationContext as HikariApp).store.playerIconOnly()
            }.getOrDefault(false)
            iconOnlySizeDp = runCatching {
                (applicationContext as HikariApp).store.playerIconSize()
            }.getOrDefault(24).coerceIn(20, 44)
            topIconSizeDp = runCatching {
                (applicationContext as HikariApp).store.playerTopIconSize()
            }.getOrDefault(24).coerceIn(20, 44)
            applyControlLabels()
        }
        lifecycleScope.launch {
            tvPanelsEnabled = runCatching {
                (applicationContext as HikariApp).store.playerTvPanels()
            }.getOrDefault(false)
        }
        lifecycleScope.launch {
            slideSeekEnabled = runCatching {
                (applicationContext as HikariApp).store.playerSlideSeek()
            }.getOrDefault(true)
        }
        lifecycleScope.launch {
            pinchZoomEnabled = runCatching {
                (applicationContext as HikariApp).store.playerPinchZoom()
            }.getOrDefault(false)
        }
        lifecycleScope.launch {
            decoderMode = runCatching {
                com.hikari.app.data.AppStore.DecoderModes.normalize(
                    (applicationContext as HikariApp).store.playerDecoderMode()
                )
            }.getOrDefault("auto")
        }
        lifecycleScope.launch {
            volumeBoostOn = runCatching {
                (applicationContext as HikariApp).store.volumeBoost()
            }.getOrDefault(false)
            applyVolumeBoost()
        }
        lifecycleScope.launch {
            subsDefaultOn = runCatching {
                (applicationContext as HikariApp).store.subsDefaultOn()
            }.getOrDefault(true)
            if (!subsDefaultOn && !userPickedSubs) {
                textOff = true
                player?.let { p ->
                    runCatching {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                    }
                }
            }
        }
        lifecycleScope.launch {
            val st = (applicationContext as HikariApp).store
            defaultQualityH = runCatching { st.playerDefaultQuality() }.getOrDefault(0)
            defaultAudio = runCatching { st.playerDefaultAudio() }.getOrDefault("")
            defaultAudio2 = runCatching { st.playerDefaultAudio2() }.getOrDefault("")
            applyDefaultQuality()
            applyDefaultAudio(allowServerSwitch = false)
        }
        startStatsTicker()

        val pipBtn = findViewById<TextView>(R.id.pip_btn)
        if (Build.VERSION.SDK_INT >= 26) {
            pipBtn?.setOnClickListener { enterPip() }
            if (Build.VERSION.SDK_INT >= 31) {
                setPictureInPictureParams(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .setAutoEnterEnabled(isPipAllowedNow())
                        .build()
                )
            }
        } else {
            pipBtn?.visibility = View.GONE
        }

        nextBtn?.setOnClickListener {
            if (sources.isEmpty()) {
                noSubsRetry = false
                if (!refreshSources(-1)) {
                    showError(I18n.t("No playable sources received."), false)
                }
                return@setOnClickListener
            }
            if (currentIndex + 1 < sources.size) {
                noSubsRetry = false
                playSource(currentIndex + 1)
            } else {
                noSubsRetry = false
                resetHeaderWalk()
                val fresh = freshIndex("")
                playSource(if (fresh >= 0) fresh else 0)
            }
        }

        playerView?.setOnTouchListener { _, event ->
            pinchDetector.onTouchEvent(event)
            if (pinchActive || event.pointerCount > 1) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    pinchActive = false
                }
                true
            } else {
            gestureDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    holdingFast = false
                    verticalMode = 0
                    horizontalMode = false
                    downX = event.x
                    downY = event.y
                    holdSpeedTimer?.let { speedHandler.removeCallbacks(it) }
                    val task = Runnable {
                        if (controlsLocked) return@Runnable
                        holdingFast = true
                        applySpeed(holdFastSpeed)
                        showHoldSpeedBadge()
                    }
                    holdSpeedTimer = task
                    speedHandler.postDelayed(task, 1000)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (verticalMode == 0 && !horizontalMode) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        val slop = 18 * resources.displayMetrics.density
                        val dur = player?.duration ?: 0L
                        if (swipesEnabled && slideSeekEnabled && !controlsLocked && abs(dx) > slop && abs(dx) > abs(dy) && dur > 0L) {
                            holdSpeedTimer?.let { speedHandler.removeCallbacks(it) }
                            holdSpeedTimer = null
                            if (holdingFast) {
                                holdingFast = false
                                applySpeed(SPEEDS[speedIndex])
                                hideHoldSpeedBadge()
                            }
                            suppressNextTap = true
                            playerView?.showController()
                            horizontalMode = true
                            scrubBaseMs = player?.currentPosition ?: 0L
                            scrubTargetMs = scrubBaseMs
                            showScrubFeedback(scrubTargetMs, 0L, flash = false)
                            updateScrubTimeBar(scrubTargetMs)
                        } else if (swipesEnabled && !controlsLocked && abs(dy) > slop && abs(dy) > abs(dx)) {
                            holdSpeedTimer?.let { speedHandler.removeCallbacks(it) }
                            holdSpeedTimer = null
                            if (holdingFast) {
                                holdingFast = false
                                applySpeed(SPEEDS[speedIndex])
                                hideHoldSpeedBadge()
                            }
                            suppressNextTap = true
                            playerView?.hideController()
                            beginVerticalGesture()
                        }
                    }
                    if (horizontalMode) {
                        val width = playerView?.width?.toFloat()?.takeIf { it > 0f }
                            ?: resources.displayMetrics.widthPixels.toFloat()
                        val dur = player?.duration ?: 0L
                        if (dur > 0L) {
                            scrubTargetMs = (scrubBaseMs + (event.x - downX) / width * dur * 2f)
                                .toLong().coerceIn(0L, dur)
                            showScrubFeedback(scrubTargetMs, scrubTargetMs - scrubBaseMs, flash = false)
                            updateScrubTimeBar(scrubTargetMs)
                        }
                    }
                    if (verticalMode != 0) {
                        val travel = playerView?.height?.toFloat()?.takeIf { it > 0f }
                            ?: resources.displayMetrics.heightPixels.toFloat()
                        val delta = -((event.y - downY) / travel) * GESTURE_SWIPE_GAIN
                        if (verticalMode == 1) {
                            applyBrightness(startBrightness + delta)
                        } else {
                            applyVolume(startVolume + (delta * maxVolume).roundToInt())
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    holdSpeedTimer?.let { speedHandler.removeCallbacks(it) }
                    holdSpeedTimer = null
                    if (holdingFast) {
                        holdingFast = false
                        suppressNextTap = true
                        applySpeed(SPEEDS[speedIndex])
                        hideHoldSpeedBadge()
                    }
                    if (horizontalMode) {
                        horizontalMode = false
                        if (event.actionMasked == MotionEvent.ACTION_UP && !controlsLocked) {
                            player?.let { p ->
                                val dur = p.duration.takeIf { it > 0L }
                                if (dur != null) seekBoth(scrubTargetMs.coerceIn(0L, dur))
                            }
                        }
                        hideScrubFeedback()
                    }
                    if (verticalMode != 0) endVerticalGesture()
                }
            }
            true
            }
        }


        val histProvider = intent.getStringExtra("histProviderId")
        originProviderId = histProvider.orEmpty()
        originProviderName = runCatching {
            (applicationContext as HikariApp).providers.byId(originProviderId)?.config?.name
        }.getOrNull().orEmpty()
        if (!histProvider.isNullOrBlank()) {
            historyEntry = HistoryEntry(
                providerId = histProvider,
                mediaId = intent.getStringExtra("histMediaId").orEmpty(),
                type = runCatching { MediaType.valueOf(intent.getStringExtra("histType").orEmpty()) }
                    .getOrDefault(MediaType.UNKNOWN),
                title = intent.getStringExtra("histTitle").orEmpty(),
                posterUrl = intent.getStringExtra("histPoster").takeIf { !it.isNullOrBlank() },
                episodeId = intent.getStringExtra("histEpisodeId").orEmpty(),
                episodeName = intent.getStringExtra("histEpisodeName").orEmpty(),
                episodeNumber = intent.getIntExtra("histEpisodeNumber", 0),
                seasonNumber = intent.getIntExtra("histEpisodeSeason", 0),
            )
            historyKey = historyEntry!!.uniqueKey
            startPositionMs = intent.getLongExtra("startPosition", 0L).coerceAtLeast(0L)
            resumeHintMs = intent.getLongExtra("histResumePosition", 0L).coerceAtLeast(0L)
            resumeHintDurMs = intent.getLongExtra("histResumeDuration", 0L).coerceAtLeast(0L)
            (applicationContext as HikariApp).appScope.launch {
                runCatching { (applicationContext as HikariApp).store.history() }
                    .getOrNull()
                    ?.let { historySnapshot = it }
            }
            saveTask = object : Runnable {
                override fun run() {
                    recordProgress()
                    saveHandler.postDelayed(this, 5000)
                }
            }
            saveHandler.postDelayed(saveTask!!, 5000)

            if (historyEntry!!.mediaId.isNotBlank()) {
                favouriteItem = AppMediaItem(
                    providerId = histProvider,
                    id = historyEntry!!.mediaId,
                    title = historyEntry!!.title,
                    type = historyEntry!!.type,
                    posterUrl = historyEntry!!.posterUrl,
                    backdropUrl = intent.getStringExtra("bannerBackdrop")?.takeIf { it.isNotBlank() },
                )
                lifecycleScope.launch {
                    runCatching {
                        (applicationContext as HikariApp).store.favoritesFlow().collect { list ->
                            val on = list.any { it.uniqueId == favouriteItem?.uniqueId }
                            if (on != isFavourite) {
                                isFavourite = on
                                favBtn?.setCompoundDrawablesRelativeWithIntrinsicBounds(
                                    if (on) R.drawable.ic_heart_filled else R.drawable.ic_heart, 0, 0, 0
                                )
                                favBtn?.compoundDrawableTintList = tintOf(on)
                                originalPillDrawables[R.id.fav_btn]?.set(0, favBtn?.compoundDrawablesRelative?.getOrNull(0))
                                applyPlayerUiStyle()
                            }
                        }
                    }
                }
            }
        }

        val seriesKnown = favouriteItem != null && favouriteItem?.type != MediaType.MOVIE
        episodesBtn?.visibility = if (seriesKnown) View.VISIBLE else View.GONE
        val liveKnown = originProviderId.startsWith(com.hikari.app.iptv.LiveTvEngine.PROVIDER_PREFIX)
        channelsBtn?.visibility = if (liveKnown && !seriesKnown) View.VISIBLE else View.GONE
        prevEpBtn?.visibility = if (seriesKnown) View.VISIBLE else View.GONE
        nextEpBtn?.visibility = if (seriesKnown) View.VISIBLE else View.GONE
        autoplayBtn?.visibility = if (seriesKnown) View.VISIBLE else View.GONE

        sources = runCatching {
            val arr = JSONArray(intent.getStringExtra("sources").orEmpty())
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                val o = arr.getJSONObject(i)
                val headersObj = o.optJSONObject("headers") ?: JSONObject()
                val headers = HashMap<String, String>()
                val keys = headersObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    headers[k] = if (headersObj.isNull(k)) "" else (headersObj.opt(k)?.toString() ?: "")
                }
                val subsObj = o.optJSONArray("subtitles") ?: JSONArray()
                val subs = (0 until subsObj.length()).map { j ->
                    val s = subsObj.getJSONObject(j)
                    SubtitleSource(s.optString("lang"), s.optString("url"))
                }
                val trackersObj = o.optJSONArray("trackers") ?: JSONArray()
                val trackers = (0 until trackersObj.length()).mapNotNull { j ->
                    trackersObj.optString(j).ifBlank { null }
                }
                PlayerSource(
                    o.optString("name", "Source ${i + 1}"),
                    Http.normalizeDriveUrl(o.optString("url")),
                    headers,
                    subs,
                    o.optBoolean("isM3u8"),
                    o.optBoolean("isMpd"),
                    o.optBoolean("isTorrent"),
                    o.optString("infoHash").ifBlank { null },
                    o.optInt("fileIdx", -1).takeIf { it >= 0 },
                    trackers,
                    drm = parseDrmSpec(o.optJSONObject("drm")),
                    local = o.optBoolean("local"),
                    provider = o.optString("provider"),
                    providerId = o.optString("providerId"),
                    providerName = o.optString("providerName"),
                    details = o.optString("details"),
                    torrentFileHint = o.optString("torrentFileHint").ifBlank { null },
                    torrentFileSize = o.optLong("torrentFileSize", 0L),
                )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
            .distinctBy { it.identityKey() }
            .sortedBy { if (it.isFromOrigin()) 0 else 1 }

        val liveId = intent.getStringExtra("streamsLiveId")
        liveSessionId = liveId
        com.hikari.app.data.Logs.log(
            "Player",
            "open \"${intent.getStringExtra("title")}\" origin=" +
                "$originProviderName ($originProviderId) sources=${sources.size} live=${!liveId.isNullOrBlank()}",
        )
        val awaitLive = sources.isEmpty() && liveId != null
        if (sources.isEmpty() && !awaitLive) {
            showError(I18n.t("No playable sources received."), false)
            return
        }

        showLoadingCover()

        startAddonSubtitleFetch()

        if (liveId != null) {
            liveStreamsJob = lifecycleScope.launch {
                var pendingStart = awaitLive && !downloadPickMode
                val startAfter = intent.getIntExtra("startAfterServers", 1).coerceIn(1, 8)
                val askMode = shouldAskServer()
                var searchDone = false
                var originSettled = false
                var onOriginSettled: (() -> Unit)? = null
                if (!liveId.isNullOrBlank()) launch {
                    StreamsLive.originSettledFlow(liveId).collect { settled ->
                        if (settled && !originSettled) {
                            originSettled = true
                            liveOriginSettled = true
                            com.hikari.app.data.Logs.log(
                                "Player",
                                "origin \"$originProviderName\" ($originProviderId) answered " +
                                    "(${sources.size} server(s) in hand)",
                            )
                        }
                        if (settled) onOriginSettled?.invoke()
                    }
                }
                val waitTimeout = if (awaitLive) launch {
                    delay(LIVE_WAIT_TIMEOUT_MS)
                    if (sources.isEmpty() && !liveSearchDone) {
                        if (!originSettled) {
                            StreamsLive.setStatus(liveId, "Still searching for servers…")
                            com.hikari.app.data.Logs.log(
                                "Player",
                                "no server yet after ${LIVE_WAIT_TIMEOUT_MS / 1000}s but the origin " +
                                    "has not answered — waiting on (cap ${(LIVE_WAIT_TIMEOUT_MS + LIVE_WAIT_EXTENSION_MS) / 1000}s)",
                            )
                            delay(LIVE_WAIT_EXTENSION_MS)
                        }
                    }
                    if (sources.isEmpty() && !liveSearchDone) {
                        if (serverChooserDialog?.isShowing == true) {
                            chooserEmptyNote = I18n.t("No servers found.")
                        } else {
                            runCatching { serverChooserDialog?.dismiss() }
                            showError(I18n.t("No playable sources received."), false)
                        }
                    }
                } else null
                val tryStart: suspend () -> Unit = tryStart@{
                    if (pendingStart && sources.isNotEmpty() &&
                        (searchDone || askMode || sources.size >= startAfter)
                    ) {
                        pendingStart = false
                        waitTimeout?.cancel()
                        startedWhileSearching = !searchDone
                        startOrAsk()
                    }
                }
                onOriginSettled = { if (pendingStart) launch { tryStart() } }
                if (originSettled) onOriginSettled?.invoke()
                if (awaitLive && !downloadPickMode && !rescueRefreshUsed && !com.hikari.app.data.SearchScope.serverPageOpen) launch {
                    delay(SEARCH_RESCUE_MS)
                    if (playbackCommitted || sources.isNotEmpty() || liveSearchDone) return@launch
                    rescueRefreshUsed = true
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "SEARCH RESCUE: no live server after " + (SEARCH_RESCUE_MS / 1000) +
                            "s — requesting a fresh lookup"
                    )
                    StreamsLive.setStatus(liveId, "Search is taking too long — retrying…")
                    StreamsLive.requestRefresh(liveId)
                }
                if (awaitLive && !downloadPickMode) launch {
                    var firstBatchAt = 0L
                    while (true) {
                        delay(START_FAILSAFE_POLL_MS)
                        if (playbackCommitted) return@launch
                        if (sources.isEmpty() && liveId != null) {
                            val current = StreamsLive.flow(liveId).value
                            if (current.isNotEmpty()) {
                                val have = sources.mapTo(HashSet()) { it.identityKey() }
                                val fresh = current.mapNotNull { runCatching { it.toPlayerSource() }.getOrNull() }
                                    .filter { it.identityKey() !in have }
                                if (fresh.isNotEmpty()) {
                                    sources = sources + fresh
                                    notifySourcesChanged()
                                }
                            }
                        }
                        if (!pendingStart || askMode || sources.isEmpty()) continue
                        val now = System.currentTimeMillis()
                        if (firstBatchAt == 0L) {
                            firstBatchAt = now
                            continue
                        }
                        if (now - firstBatchAt < START_FAILSAFE_MS) continue
                        com.hikari.app.data.Logs.log(
                            "Player",
                            "FAILSAFE: ${sources.size} server(s) in hand for " +
                                "${START_FAILSAFE_MS / 1000}s and playback had not started " +
                                "(searchDone=$searchDone, need=$startAfter, ask=$askMode) — " +
                                "starting on the first one now",
                        )
                        pendingStart = false
                        waitTimeout?.cancel()
                        startedWhileSearching = !searchDone
                        startOrAsk()
                        return@launch
                    }
                }
                if (awaitLive) launch {
                    StreamsLive.doneFlow(liveId).collect { done ->
                        if (!done || searchDone) return@collect
                        searchDone = true
                        liveSearchDone = true
                        if (sources.isEmpty() && StreamsLive.flow(liveId).value.isEmpty()) {
                            val last = StreamsLive.statusFlow(liveId).value
                            val emptyMsg = if (last != null && isNoResultVerdict(last)) {
                                I18n.t("No servers found.")
                            } else {
                                I18n.t("The search was cut short before it found anything.")
                            }
                            if (serverChooserDialog?.isShowing == true) {
                                chooserEmptyNote = emptyMsg
                            } else {
                                runCatching { serverChooserDialog?.dismiss() }
                                showError(
                                    if (last != null && isNoResultVerdict(last)) {
                                        I18n.t("No playable sources received.")
                                    } else emptyMsg,
                                    false,
                                )
                            }
                        } else {
                            tryStart()
                        }
                    }
                }
                StreamsLive.flow(liveId).collect { incoming ->
                    if (incoming.isEmpty()) return@collect
                    val have = sources.map { it.identityKey() }.toHashSet()
                    val fresh = incoming
                        .mapNotNull { runCatching { it.toPlayerSource() }.getOrNull() }
                        .filter { it.identityKey() !in have }
                    if (fresh.isEmpty()) return@collect
                    sources = sources + fresh
                    notifySourcesChanged()
                    lifecycleScope.launch(Dispatchers.IO) {
                        runCatching { StreamProbe.warm(fresh.map { it.toStreamSource() }) }
                    }
                    if (playReplacementIfWaiting()) return@collect
                    tryStart()
                }
            }
            liveStatusJob = lifecycleScope.launch {
                StreamsLive.statusFlow(liveId).collect { s ->
                    if (!awaitingReplacement) {
                        loadingStatusBase = s
                        val line = coverPlaybackLine ?: s ?: DEFAULT_LOADING_STATUS
                        loadingStatus?.text = line
                        loadingSpinnerStatus?.text = line
                    }
                    if (awaitLive && !liveSearchDone && liveOriginSettled && sources.isEmpty() &&
                        s != null && isNoResultVerdict(s)
                    ) {
                        liveSearchDone = true
                        if (serverChooserDialog?.isShowing == true) {
                            chooserEmptyNote = I18n.t("No servers found.")
                        } else {
                            runCatching { serverChooserDialog?.dismiss() }
                            showError(I18n.t("No playable sources received."), false)
                        }
                    }
                }
            }
            liveEpisodeJob = lifecycleScope.launch {
                StreamsLive.episodeFlow(liveId).collect { ep ->
                    if (ep != null) applyLiveEpisode(ep)
                }
            }
        }

        client = PlayerHttp.client

        if (!downloadPickMode) lifecycleScope.launch(Dispatchers.IO) {
            runCatching { StreamProbe.warm(sources.map { it.toStreamSource() }) }
        }

        if (sources.isNotEmpty() || liveId != null) startOrAsk()
    }

    private suspend fun preferredStartIndex(): Int {
        if (sources.isEmpty()) return 0
        val last = if (historyKey.isBlank()) null else runCatching {
            (applicationContext as HikariApp).store.lastSource(historyKey)
        }.getOrNull()
        val byUrl = if (last != null && last.url.isNotBlank()) {
            sources.indexOfFirst { it.url == last.url }
        } else -1
        val byName = if (last != null && byUrl < 0 && last.name.isNotBlank()) {
            sources.indexOfFirst { it.name.equals(last.name, ignoreCase = true) }
        } else -1
        if (last != null && byUrl >= 0) headerVariant = last.headerVariant.coerceIn(0, 2)
        return when {
            byUrl >= 0 -> byUrl
            byName >= 0 -> byName
            else -> {
                val wanted = runCatching {
                    (applicationContext as HikariApp).store.playerDefaultQuality()
                }.getOrDefault(0)
                val qi = qualityStartIndex(wanted)
                if (qi >= 0) qi else healthyStartIndex()
            }
        }
    }

    private fun qualityStartIndex(wanted: Int): Int {
        if (wanted <= 0 || sources.isEmpty()) return -1
        val healthyIdx = sources.indices.filter { i ->
            val s = sources[i]
            !s.isTorrent && s.url.isNotBlank() &&
                mirrorHostOf(s.url) !in deadHosts && !StreamProbe.knownBad(s.url)
        }
        if (healthyIdx.isEmpty()) return -1
        val known = healthyIdx.mapNotNull { i ->
            val h = DefaultPlayback.heightOfName(sources[i].name, sources[i].details)
            if (h > 0) i to h else null
        }
        if (known.isEmpty()) return -1
        val h = known.filter { it.second <= wanted }.maxByOrNull { it.second }?.second
            ?: known.minByOrNull { it.second }!!.second
        val same = known.filter { it.second == h }.map { it.first }
        return same.firstOrNull { sources[it].probeVerified() }
            ?: same.firstOrNull { sources[it].isFromOrigin() }
            ?: same.first()
    }

    private fun healthyStartIndex(): Int {
        val healthy = { s: PlayerSource ->
            !s.isTorrent && s.url.isNotBlank() &&
                mirrorHostOf(s.url) !in deadHosts && !StreamProbe.knownBad(s.url)
        }
        val verified = sources.filterIndexed { _, s -> healthy(s) && s.probeVerified() }
        if (verified.isNotEmpty()) {
            val originVerified = verified.firstOrNull { it.isFromOrigin() }
            if (originVerified != null) return sources.indexOf(originVerified)
            return sources.indexOf(verified.first())
        }
        val origin = sources.indexOfFirst { it.isFromOrigin() && healthy(it) }
        if (origin >= 0) return origin
        val i = sources.indexOfFirst { healthy(it) }
        return if (i >= 0) i else 0
    }

    private fun startOrAsk() {
        lifecycleScope.launch {
            if (downloadPickMode) {
                showServerChooser(startMode = true, forDownload = true)
            } else if (shouldAskServer()) {
                showServerChooser(startMode = true)
            } else if (sources.isNotEmpty()) {
                playSource(preferredStartIndex())
            }
        }
    }

    private suspend fun shouldAskServer(): Boolean {
        if (askServerThisLaunch) return true
        if (!askServerPrefLoaded) {
            askServerOnPlay = runCatching {
                (applicationContext as HikariApp).store.askServerOnPlay()
            }.getOrDefault(false)
            askServerPrefLoaded = true
        }
        return askServerOnPlay
    }

    private suspend fun shouldAskOnFailure(): Boolean {
        if (!failoverAskPrefLoaded) {
            failoverAskOnFailure = runCatching {
                (applicationContext as HikariApp).store.failoverAskOnFailure()
            }.getOrDefault(true)
            failoverAskPrefLoaded = true
        }
        return failoverAskOnFailure
    }

    private fun isPipAllowedNow(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return runCatching {
            val ops = getSystemService(AppOpsManager::class.java) ?: return@runCatching true
            when (ops.checkOpNoThrow(
                AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                android.os.Process.myUid(),
                packageName,
            )) {
                AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> false
                else -> true
            }
        }.getOrDefault(true)
    }

    @Suppress("DEPRECATION")
    private fun enterPip() {
        if (Build.VERSION.SDK_INT < 26 || inPip) return
        if (!isPipAllowedNow()) {
            Toast.makeText(this, I18n.t("Picture-in-picture is turned off"), Toast.LENGTH_SHORT).show()
            return
        }
        val p = player ?: return
        val hasVideo = p.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
        if (!hasVideo) {
            Toast.makeText(this, I18n.t("No video track to keep in the background"), Toast.LENGTH_SHORT).show()
            return
        }
        val builder = PictureInPictureParams.Builder()
        val ratio = if (p.videoSize.width > 0 && p.videoSize.height > 0) {
            Rational(p.videoSize.width, p.videoSize.height)
        } else Rational(16, 9)
        builder.setAspectRatio(ratio)
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(true)
        try {
            enterPictureInPictureMode(builder.build())
        } catch (t: Throwable) {
            Toast.makeText(this, I18n.t("Picture-in-picture unavailable"), Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30) {
            if (inPip || isFinishing) return
            if (player?.isPlaying == true && isPipAllowedNow()) enterPip()
        }
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        syncTestingOverlay()
        if (isInPictureInPictureMode) {
            pipExitSilenceArmed = true
            pipExitPending = false
        } else if (pipExitSilenceArmed) {
            pipExitPending = true
            schedulePipDismissCheck()
        }
        val pv = playerView ?: return
        if (isInPictureInPictureMode) {
            hideLoadingBanner(immediate = true)
            pv.useController = false
            pv.hideController()
            clearUnlockIcon()
            unlockBtn?.visibility = View.GONE
            seekFeedback?.visibility = View.GONE
            codecOverlay?.visibility = View.GONE
            stopCodecTicker()
        } else {
            pv.useController = true
            if (controlsLocked) {
                pv.hideController()
                flashUnlockIcon()
            }
            codecOverlay?.let {
                it.visibility = View.VISIBLE
                updateCodecOverlay()
                startCodecTicker()
            }
        }
    }

    private fun schedulePipDismissCheck() {
        pipDismissCheck?.let { bufferingWatchdog.removeCallbacks(it) }
        val check = Runnable {
            pipDismissCheck = null
            runCatching {
                if ((pipExitPending || pipStoppedWithPending || pipExitSilenceArmed) &&
                    !isFinishing &&
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    silencePlaybackForExit()
                    finish()
                }
                pipExitPending = false
                pipStoppedWithPending = false
                pipExitSilenceArmed = false
            }
        }
        pipDismissCheck = check
        bufferingWatchdog.postDelayed(check, 750L)
    }

    private fun pipSilenceForPossibleExpand() {
        val p = player
        pipSilenceWasPlaying = p?.isPlaying == true
        pipSilenceVolume = p?.volume ?: 1f
        dualPlayer?.let { d ->
            runCatching { d.playWhenReady = false }
            runCatching { d.pause() }
            runCatching { d.volume = 0f }
        }
        p?.let {
            runCatching { it.volume = 0f }
            runCatching { it.playWhenReady = false }
            runCatching { it.pause() }
        }
    }

    private fun pipRestoreAfterExpand() {
        val p = player ?: return
        runCatching { p.volume = pipSilenceVolume }
        runCatching { dualPlayer?.volume = 1f }
        if (pipSilenceWasPlaying) {
            runCatching { p.playWhenReady = true }
            runCatching { dualPlayer?.playWhenReady = true }
        }
    }

    private fun showHoldSpeedDialog(onDone: (() -> Unit)? = null) {
        val values = (200..400 step 25).map { it / 100f }
        val options = values.map { value ->
            GlassOption(
                label = value.toString() + "x",
                sub = if (value == holdFastSpeed) I18n.t("Used while you keep your finger down") else null,
                iconRes = R.drawable.ic_speed,
                marker = RowMarker.ICON,
                selected = kotlin.math.abs(value - holdFastSpeed) < 0.001f,
            )
        }
        showGlassMenu(
            I18n.t("Press-and-hold speed"),
            options,
            hint = I18n.t("Hold your finger on the video for 1 second to use this speed."),
            iconRes = R.drawable.ic_speed,
        ) { which ->
            holdFastSpeed = values.getOrNull(which) ?: 2f
            lifecycleScope.launch {
                runCatching {
                    (applicationContext as HikariApp).store.setPlayerHoldSpeed(holdFastSpeed)
                }
            }
            onDone?.invoke()
        }
    }

    private fun showDecoderDialog(onDone: (() -> Unit)? = null) {
        val modes = listOf("auto", "hw", "sw")
        val options = modes.map { mode ->
            GlassOption(
                label = com.hikari.app.data.AppStore.DecoderModes.label(mode),
                sub = when (mode) {
                    "hw" -> I18n.t("Never decode on CPU")
                    "sw" -> I18n.t("Prefer CPU decoding")
                    else -> I18n.t("Hardware first, fixes itself on stutter")
                },
                iconRes = R.drawable.ic_codec,
                marker = RowMarker.ICON,
                selected = decoderMode == mode,
            )
        }
        showGlassMenu(
            I18n.t("Decoder"),
            options,
            hint = I18n.t("Applies at once. A forced choice that stutters offers to shift back to Best."),
            iconRes = R.drawable.ic_codec,
        ) { which ->
            applyDecoderMode(modes.getOrNull(which) ?: "auto")
            onDone?.invoke()
        }
    }

    private fun applyControlLabels() {
        val density = resources.displayMetrics.density
        val iconPx = (iconOnlySizeDp * density).roundToInt().coerceAtLeast(1)
        val topPx = (topIconSizeDp * density).roundToInt().coerceAtLeast(1)
        fun sizedTop(id: Int, drawable: Drawable?): Drawable? {
            val px = if (id in topPillIds) topPx else iconPx
            return drawable?.mutate()?.apply { setBounds(0, 0, px, px) }
        }
        fun intrinsic(drawable: Drawable?): Drawable? =
            drawable?.mutate()?.apply {
                setBounds(0, 0, intrinsicWidth.coerceAtLeast(1), intrinsicHeight.coerceAtLeast(1))
            }
        for (id in pillIds) {
            val v = findViewById<TextView>(id) ?: continue
            val original = originalPillLabels.getOrPut(id) { v.text }
            val drawables = originalPillDrawables.getOrPut(id) { v.compoundDrawablesRelative.copyOf() }
            if (iconOnlyControls) {
                v.text = ""
                v.setCompoundDrawablesRelative(
                    sizedTop(id, drawables[0]), sizedTop(id, drawables[1]),
                    if (id == R.id.speed_btn) null else sizedTop(id, drawables[2]),
                    sizedTop(id, drawables[3]),
                )
                v.compoundDrawablePadding = 0
                val side = (7f * density).roundToInt()
                v.setPadding(side, v.paddingTop, side, v.paddingBottom)
            } else {
                v.text = original
                v.setCompoundDrawablesRelative(
                    intrinsic(drawables[0]), intrinsic(drawables[1]),
                    intrinsic(drawables[2]), intrinsic(drawables[3]),
                )
                v.compoundDrawablePadding = (6f * density).roundToInt()
                val side = (PlayerSkins.spec(skin).pillPadH * density).roundToInt()
                v.setPadding(side, v.paddingTop, side, v.paddingBottom)
            }
        }
        applyPlayerUiStyle()
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % SPEEDS.size
        val newSpeed = SPEEDS[speedIndex]
        applySpeed(newSpeed)
        speedChip?.text = "${newSpeed}x"
    }

    private fun cycleRotation() {
        val next = when (requestedOrientation) {
            SCREEN_ORIENTATION_UNSPECIFIED, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> SCREEN_ORIENTATION_PORTRAIT
        }
        userRotated = true
        requestedOrientation = next
        Toast.makeText(
            this,
            if (next == SCREEN_ORIENTATION_PORTRAIT) I18n.t("Portrait") else I18n.t("Landscape"),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun applySpeed(speed: Float) {
        val p = player ?: return
        p.playbackParameters = p.playbackParameters.withSpeed(speed)
    }

    private fun lockControls() {
        controlsLocked = true
        val pv = playerView ?: return
        pv.useController = false
        pv.hideController()
        flashUnlockIcon()
        hideSystemUi()
        syncTestingOverlay()
    }

    private fun unlockControls() {
        controlsLocked = false
        val pv = playerView ?: return
        clearUnlockIcon()
        pv.useController = true
        unlockBtn?.visibility = View.GONE
        pv.showController()
        syncTestingOverlay()
    }

    private val unlockIconMs = 2000L

    private fun flashUnlockIcon() {
        if (!controlsLocked) return
        val btn = unlockBtn ?: return
        unlockHideTask?.let { unlockHandler.removeCallbacks(it) }
        btn.animate().cancel()
        btn.visibility = View.VISIBLE
        btn.alpha = 1f
        val hide = Runnable {
            btn.animate().alpha(0f).setDuration(220L).withEndAction {
                if (controlsLocked) btn.visibility = View.GONE
            }.start()
        }
        unlockHideTask = hide
        unlockHandler.postDelayed(hide, unlockIconMs)
    }

    private fun clearUnlockIcon() {
        unlockHideTask?.let { unlockHandler.removeCallbacks(it) }
        unlockHideTask = null
        unlockBtn?.let {
            it.animate().cancel()
            it.alpha = 1f
        }
    }


    private fun showCodecOverlay() {
        val existing = codecOverlay
        if (existing != null) {
            existing.visibility = View.VISIBLE
            updateCodecOverlay()
            startCodecTicker()
            return
        }
        val density = resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@PlayerActivity, R.drawable.hud_panel)
            setPadding(dp(11f), dp(9f), dp(11f), dp(10f))
            isClickable = false
        }
        val title = TextView(this).apply {
            text = I18n.t("Codec details")
            dpText(10f)
            includeFontPadding = false
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        val pin = ImageView(this).apply {
            setImageResource(R.drawable.ic_pin)
            imageTintList = ColorStateList.valueOf(0x99FFFFFF.toInt())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = ContextCompat.getDrawable(this@PlayerActivity, R.drawable.circle_glass_ripple)
            isClickable = true
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            contentDescription = I18n.t("Pin")
            setOnClickListener { toggleCodecPin() }
        }
        val close = TextView(this).apply {
            text = "\u2715"
            dpText(10f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(0xE6FFFFFF.toInt())
            background = ContextCompat.getDrawable(this@PlayerActivity, R.drawable.circle_glass_ripple)
            isClickable = true
            setOnClickListener { hideCodecOverlay() }
        }
        card.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    title,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginEnd = dp(8f) },
                )
                addView(
                    pin,
                    LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(4f) },
                )
                addView(close, LinearLayout.LayoutParams(dp(20f), dp(20f)))
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ),
        )
        val body = TextView(this).apply {
            dpText(9f)
            includeFontPadding = false
            setTextColor(0xFFD7DEEA.toInt())
            typeface = Typeface.MONOSPACE
        }
        card.addView(
            body,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6f) },
        )

        codecOverlay = card
        codecOverlayBody = body
        codecOverlayPin = pin
        codecOverlayPinned = false
        addContentView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(8f)
                topMargin = dp(44f)
            },
        )
        updateCodecOverlay()
        startCodecTicker()
    }

    private fun toggleCodecPin() {
        codecOverlayPinned = !codecOverlayPinned
        codecOverlayPin?.imageTintList = ColorStateList.valueOf(
            if (codecOverlayPinned) accentMidColor else 0x99FFFFFF.toInt()
        )
        Toast.makeText(
            this,
            if (codecOverlayPinned) I18n.t("Pinned — the readout stays on screen")
            else I18n.t("Unpinned — it goes away with the controls"),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun hideCodecOverlay() {
        stopCodecTicker()
        codecOverlay?.let { view -> (view.parent as? ViewGroup)?.removeView(view) }
        codecOverlay = null
        codecOverlayBody = null
        codecOverlayPin = null
        codecOverlayPinned = false
    }

    private fun startCodecTicker() {
        if (codecTicker != null) return
        val task = object : Runnable {
            override fun run() {
                updateCodecOverlay()
                codecHandler.postDelayed(this, 1000L)
            }
        }
        codecTicker = task
        codecHandler.postDelayed(task, 1000L)
    }

    private fun stopCodecTicker() {
        codecTicker?.let { codecHandler.removeCallbacks(it) }
        codecTicker = null
    }

    private fun updateCodecOverlay() {
        val body = codecOverlayBody ?: return
        val text = codecDetailsText()
        if (body.text != text) body.text = text
    }

    private fun codecDetailsText(): String {
        val p = player ?: return I18n.t("Nothing is playing.")
        val lines = ArrayList<String>(12)
        val video = p.videoFormat
        lines += I18n.t("VIDEO") + "   " + (video?.let { videoSummary(it) }
            ?: I18n.t("no video track"))
        val audio = p.audioFormat
        lines += I18n.t("AUDIO") + "   " + (audio?.let { audioSummary(it) }
            ?: I18n.t("no audio track"))
        val size = p.videoSize
        if (size.width > 0 && size.height > 0) {
            lines += I18n.t("FRAME") + "   ${size.width}\u00D7${size.height}"
        }
        val counters = runCatching { p.videoDecoderCounters }.getOrNull()
        if (counters != null && counters.renderedOutputBufferCount > 0) {
            lines += I18n.t("DECODED") + "   " +
                counters.renderedOutputBufferCount + " " + I18n.t("frames") + " · " +
                counters.droppedBufferCount + " " + I18n.t("dropped")
        }
        val source = sources.getOrNull(currentIndex)
        val bits = ArrayList<String>(4)
        streamKind(p, source?.url.orEmpty()).takeIf { it.isNotBlank() }?.let { bits += it }
        source?.url?.let { hostOf(it) }?.let { bits += it }
        source?.name?.takeIf { it.isNotBlank() }?.let { bits += it }
        if (bits.isNotEmpty()) lines += I18n.t("STREAM") + "   " + bits.joinToString(" · ")
        if (p.duration > 0L) {
            lines += I18n.t("POSITION") + "   " + formatDurationBadge(p.currentPosition) + " / " +
                formatDurationBadge(p.duration)
        }
        val buffered = (p.bufferedPosition - p.currentPosition).coerceAtLeast(0L) / 1000L
        lines += I18n.t("BUFFER") + "   " + buffered + "s · " +
            String.format(java.util.Locale.US, "%.2fx", p.playbackParameters.speed) + " · " +
            playbackStateLabel(p)
        source?.url?.takeIf { it.isNotBlank() }?.let { lines += I18n.t("URL") + "   " + it }
        return lines.joinToString("\n")
    }

    private fun videoSummary(f: Format): String {
        val bits = ArrayList<String>(5)
        bits += codecName(f.sampleMimeType, f.codecs)
        if (f.width > 0 && f.height > 0) bits += "${f.width}\u00D7${f.height}"
        if (f.frameRate > 0f) {
            bits += String.format(java.util.Locale.US, "%.2f fps", f.frameRate)
        }
        val bitrate = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).toLong()
        bitrateBadge(bitrate)?.let { bits += it }
        bits += rangeLabel(f)
        return bits.filter { it.isNotBlank() }.joinToString(" · ")
    }

    private fun audioSummary(f: Format): String {
        val bits = ArrayList<String>(5)
        bits += codecName(f.sampleMimeType, f.codecs)
        channelsBadge(f.channelCount)?.let { bits += it }
        if (f.sampleRate > 0) bits += (f.sampleRate / 1000).toString() + " kHz"
        val bitrate = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).toLong()
        bitrateBadge(bitrate)?.let { bits += it }
        languageOf(f.language)?.let { bits += it }
        return bits.filter { it.isNotBlank() }.joinToString(" · ")
    }

    private fun rangeLabel(f: Format): String {
        val info = f.colorInfo ?: return "SDR"
        return when {
            info.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            info.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            info.colorSpace == C.COLOR_SPACE_BT2020 -> I18n.t("Wide colour")
            else -> "SDR"
        }
    }

    private fun codecName(mime: String?, codecs: String?): String {
        val name = if (mime.isNullOrBlank()) "" else when {
            mime.contains("eac3", true) -> "E-AC-3"
            mime.contains("ac3", true) -> "AC-3"
            mime.contains("truehd", true) -> "TrueHD"
            mime.contains("dts", true) -> "DTS"
            mime.contains("avc", true) || mime.contains("h264", true) -> "H.264"
            mime.contains("hevc", true) || mime.contains("h265", true) -> "H.265"
            mime.contains("av01", true) -> "AV1"
            mime.contains("vp9", true) -> "VP9"
            mime.contains("vp8", true) -> "VP8"
            mime.contains("mp4v", true) -> "MPEG-4"
            mime.contains("mpeg2", true) -> "MPEG-2"
            mime.contains("mp4a", true) || mime.contains("aac", true) -> "AAC"
            mime.contains("opus", true) -> "Opus"
            mime.contains("vorbis", true) -> "Vorbis"
            mime.contains("flac", true) -> "FLAC"
            mime.contains("mpeg", true) -> "MP3"
            mime.contains("subrip", true) -> "SRT"
            mime.contains("vtt", true) -> "VTT"
            else -> mime.substringAfter('/').uppercase()
        }
        val extra = codecs?.takeIf { it.isNotBlank() && !name.equals(it, true) }
        return if (extra != null) "$name ($extra)" else name
    }

    private fun streamKind(p: Player, url: String): String {
        val lower = url.lowercase()
        val kind = when {
            lower.contains(".m3u8") -> "HLS"
            lower.contains(".mpd") -> "DASH"
            lower.startsWith("content:") -> I18n.t("File")
            lower.contains(".mp4") || lower.contains(".mkv") || lower.contains(".webm") ->
                I18n.t("File")
            lower.isBlank() -> ""
            else -> I18n.t("Stream")
        }
        val live = p.playbackState == Player.STATE_READY && p.duration == C.TIME_UNSET
        return when {
            live && kind.isBlank() -> I18n.t("Live")
            live -> I18n.t("Live") + " · " + kind
            else -> kind
        }
    }

    private fun playbackStateLabel(p: Player): String = when {
        p.playbackState == Player.STATE_BUFFERING -> I18n.t("Buffering")
        p.playbackState == Player.STATE_ENDED -> I18n.t("Ended")
        p.isPlaying -> I18n.t("Playing")
        p.playbackState == Player.STATE_READY -> I18n.t("Paused")
        else -> I18n.t("Idle")
    }


    private var watchSecondsPending = 0L

    private var watchItemCounted = false

    private val statsHandler = Handler(Looper.getMainLooper())
    private var statsTicker: Runnable? = null

    private fun startStatsTicker() {
        if (statsTicker != null) return
        val task = object : Runnable {
            override fun run() {
                if (player?.isPlaying == true) {
                    watchSecondsPending += STATS_TICK_SECONDS
                    if (!watchItemCounted) {
                        watchItemCounted = true
                        val row = statsRow()
                        val app = applicationContext as? HikariApp
                        if (app != null) {
                            app.appScope.launch {
                                runCatching {
                                    app.store.recordVideoStarted(
                                        row[0], row[1], row[2], row[3],
                                    )
                                }
                            }
                        }
                    }
                    if (watchSecondsPending >= STATS_FLUSH_SECONDS) flushWatchSeconds()
                }
                statsHandler.postDelayed(this, STATS_TICK_SECONDS * 1000L)
            }
        }
        statsTicker = task
        statsHandler.postDelayed(task, STATS_TICK_SECONDS * 1000L)
    }

    private fun stopStatsTicker() {
        statsTicker?.let { statsHandler.removeCallbacks(it) }
        statsTicker = null
    }

    private fun flushWatchSeconds() {
        val seconds = watchSecondsPending
        if (seconds <= 0L) return
        watchSecondsPending = 0L
        val row = statsRow()
        val app = applicationContext as? HikariApp ?: return
        app.appScope.launch {
            runCatching {
                app.store.recordWatchSeconds(seconds, row[0], row[1], row[2], row[3])
            }
        }
    }

    private fun statsRow(): Array<String?> {
        val title = playingTitle
        return arrayOf(
            historyKey.ifBlank { "title:$title" },
            title,
            intent.getStringExtra("histPoster"),
            if (currentEpisode() != null || favouriteItem?.type == MediaType.SERIES) {
                WatchStats.KIND_SERIES
            } else {
                WatchStats.KIND_MOVIE
            },
        )
    }

    private fun cycleResize() {
        val pv = playerView ?: return
        resizeIndex = (resizeIndex + 1) % 3
        pv.resizeMode = when (resizeIndex) {
            1 -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
        updateResizeButton()
        anchorSubtitlesToScreen()
    }

    private fun updateResizeButton() {
        resizeBtn?.imageTintList = tintOf(resizeIndex == 0)
        val own = uiStyle.resolved(PlayerElements.pillKey(PlayerControl.RESIZE)).color
        if (own != 0) resizeBtn?.imageTintList = ColorStateList.valueOf(own)
    }

    private fun tintOf(on: Boolean) = ColorStateList.valueOf(
        if (on) accentMidColor else android.graphics.Color.WHITE
    )

    private fun toggleFavourite() {
        val item = favouriteItem ?: return
        val next = !isFavourite
        isFavourite = next
        favBtn?.setCompoundDrawablesRelativeWithIntrinsicBounds(if (next) R.drawable.ic_heart_filled else R.drawable.ic_heart, 0, 0, 0)
        favBtn?.compoundDrawableTintList = tintOf(next)
        originalPillDrawables[R.id.fav_btn]?.set(0, favBtn?.compoundDrawablesRelative?.getOrNull(0))
        applyPlayerUiStyle()
        val app = applicationContext as HikariApp
        app.appScope.launch {
            runCatching {
                if (next) {
                    if (app.store.favorites().none { it.uniqueId == item.uniqueId }) {
                        app.store.addFavorite(item)
                    }
                } else {
                    app.store.removeFavorite(item.uniqueId)
                }
            }
        }
        Toast.makeText(this, if (next) I18n.t("Added to library") else I18n.t("Removed from library"), Toast.LENGTH_SHORT).show()
    }

    private fun toggleController() {
        if (holdingFast || controlsLocked) return
        val pv = playerView ?: return
        if (isTestingSkin() && !inPip && controllerVisible &&
            android.os.SystemClock.uptimeMillis() - testingLastShownMs < 600
        ) {
            pokeTesting()
            return
        }
        if (controllerVisible) pv.hideController() else pv.showController()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        TvInput.noteKey(event)
        if (!TvMode.isTv) return super.dispatchKeyEvent(event)
        if (event.action == android.view.KeyEvent.ACTION_DOWN && handleTvKey(event.keyCode)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleTvKey(code: Int): Boolean {
        val p = player
        return when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (controllerVisible || holdingFast || controlsLocked) {
                    false
                } else {
                    playerView?.showController()
                    true
                }
            }

            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (p == null) {
                    false
                } else {
                    if (p.isPlaying) p.pause() else p.play()
                    playerView?.showController()
                    true
                }
            }

            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (controllerVisible) false else { tvSeek(TV_SEEK_LONG_MS); true }
            }

            android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (controllerVisible) false else { tvSeek(-TV_SEEK_LONG_MS); true }
            }

            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (controllerVisible) false else { tvSeek(-TV_SEEK_STEP_MS); true }
            }

            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (controllerVisible) false else { tvSeek(TV_SEEK_STEP_MS); true }
            }

            android.view.KeyEvent.KEYCODE_DPAD_UP,
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (controllerVisible || holdingFast || controlsLocked) {
                    false
                } else {
                    playerView?.showController()
                    true
                }
            }

            android.view.KeyEvent.KEYCODE_BACK -> {
                if (controllerVisible) {
                    playerView?.hideController()
                    true
                } else {
                    false
                }
            }

            else -> false
        }
    }

    private fun tvSeek(deltaMs: Long) {
        if (controlsLocked) return
        val p = player ?: return
        val target = (p.currentPosition + deltaMs)
            .coerceIn(0L, p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
        seekBoth(target)
        showSeekFeedback(deltaMs)
    }

    private fun seekByTap(x: Float) {
        if (controlsLocked) return
        val p = player ?: return
        val mid = (playerView?.width ?: resources.displayMetrics.widthPixels) / 2f
        val forward = x >= mid
        val delta = if (forward) 10_000L else -10_000L
        val target = (p.currentPosition + delta)
            .coerceIn(0L, p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
        seekBoth(target)
        showSeekFeedback(delta)
    }

    private fun showSeekFeedback(deltaMs: Long) {
        showScrubFeedback(
            (player?.currentPosition ?: 0L),
            deltaMs,
            flash = true,
        )
    }

    private fun showScrubFeedback(targetMs: Long, deltaMs: Long, flash: Boolean) {
        val v = seekFeedback ?: return
        seekIcon?.text = if (deltaMs >= 0) "▶▶" else "◀◀"
        val absS = kotlin.math.abs(deltaMs) / 1000
        val sign = if (deltaMs >= 0) "+" else "−"
        val target = formatDurationBadge(targetMs)
        seekText?.text = if (target.isNotBlank()) "$target  ($sign${absS}s)"
        else "$sign${absS}s"
        v.visibility = View.VISIBLE
        v.animate().cancel()
        if (!flash) {
            v.alpha = 1f
            return
        }
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(120).withEndAction {
            v.postDelayed({
                v.animate().alpha(0f).setDuration(250).withEndAction {
                    v.visibility = View.GONE
                }.start()
            }, 450)
        }.start()
    }

    private fun showHoldSpeedBadge() {
        if (!showHoldSpeedBadge) return
        val v = holdSpeedBadge ?: return
        val label = holdFastSpeed.toString().trimEnd('0').trimEnd('.') + "x"
        holdSpeedText?.text = if (label == "x") holdFastSpeed.toString() + "x" else label
        v.visibility = View.VISIBLE
        v.alpha = 1f
        v.animate().cancel()
    }

    private fun hideHoldSpeedBadge() {
        val v = holdSpeedBadge ?: return
        v.animate().cancel()
        v.visibility = View.GONE
    }

    private fun hideScrubFeedback() {
        val v = seekFeedback ?: return
        v.animate().cancel()
        v.postDelayed({
            v.animate().alpha(0f).setDuration(250).withEndAction {
                v.visibility = View.GONE
            }.start()
        }, 450)
    }

    private fun updateScrubTimeBar(targetMs: Long) {
        runCatching {
            val bar = exoView("exo_progress") as? androidx.media3.ui.DefaultTimeBar
            bar?.setPosition(targetMs)
        }
        runCatching {
            val label = exoView("exo_position") as? TextView
            if (label != null) {
                label.text = androidx.media3.common.util.Util.getStringForTime(
                    StringBuilder(), java.util.Formatter(), targetMs,
                ).toString()
            }
        }
    }

    private fun beginVerticalGesture() {
        val half = (playerView?.width ?: resources.displayMetrics.widthPixels) / 2f
        verticalMode = if (downX < half) 1 else 2
        hudHideTask?.let { hudHandler.removeCallbacks(it) }
        hudHideTask = null
        val hud = gestureHud ?: return
        hud.animate().cancel()
        hud.alpha = 1f
        if (verticalMode == 1) {
            hudVol?.visibility = View.INVISIBLE
            hudBright?.visibility = View.VISIBLE
            startBrightness = currentBrightness()
            applyBrightness(startBrightness)
        } else {
            hudBright?.visibility = View.INVISIBLE
            hudVol?.visibility = View.VISIBLE
            startVolume = runCatching {
                audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.getOrNull() ?: 0
            applyVolume(startVolume)
        }
    }

    private fun currentBrightness(): Float {
        val win = window.attributes.screenBrightness
        if (win >= 0f) return win.coerceIn(0.02f, 1f)
        val system = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull() ?: 128
        return (system / 255f).coerceIn(0.02f, 1f)
    }

    private fun applyBrightness(fraction: Float) {
        val f = fraction.coerceIn(0.02f, 1f)
        val lp = window.attributes
        lp.screenBrightness = f
        window.attributes = lp
        setHudFraction(hudBrightFill, hudBrightThumb, hudBrightTrack, f)
        hudBrightValue?.text = "${(f * 100).roundToInt()}%"
    }

    private fun applyVolume(level: Int) {
        val v = level.coerceIn(0, maxVolume)
        runCatching { audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
        val fraction = if (maxVolume > 0) v.toFloat() / maxVolume else 0f
        setHudFraction(hudVolFill, hudVolThumb, hudVolTrack, fraction)
        hudVolValue?.text = if (volumeBoostOn) "${(fraction * 200).roundToInt()}%"
        else "${(fraction * 100).roundToInt()}%"
    }

    private fun setHudFraction(fill: View?, thumb: View?, track: View?, fraction: Float) {
        val h = track?.height ?: 0
        if (h <= 0 || fill == null) return
        val fillPx = (h * fraction.coerceIn(0f, 1f)).toInt().coerceIn(0, h)
        val lp = fill.layoutParams
        if (lp != null && lp.height != fillPx) {
            lp.height = fillPx
            fill.layoutParams = lp
        }
        thumb?.let { it.translationY = -(fillPx - it.height / 2f) }
    }

    private fun endVerticalGesture() {
        verticalMode = 0
        hudHideTask?.let { hudHandler.removeCallbacks(it) }
        val task = Runnable {
            hudHideTask = null
            gestureHud?.animate()?.alpha(0f)?.setDuration(220)?.start()
        }
        hudHideTask = task
        hudHandler.postDelayed(task, 700)
    }

    private fun formatDurationBadge(ms: Long): String {
        if (ms <= 0L) return ""
        val total = ms / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%d:%02d", m, s)
    }

    private fun qualityBadgeFor(height: Int): String = when {
        height <= 0 -> ""
        height >= 2000 -> "4K"
        height >= 1000 -> "FHD"
        height >= 700 -> "HD"
        else -> "${height}p"
    }

    private var accent = HikariAccent.DEFAULT_PLAYER

    private var accentStartColor: Int = HikariAccent.DEFAULT_PLAYER.start.toArgb()
    private var accentEndColor: Int = HikariAccent.DEFAULT_PLAYER.end.toArgb()
    private var accentMidColor: Int = HikariAccent.DEFAULT_PLAYER.mid.toArgb()

    private fun setAccent(next: HikariAccent) {
        accent = next
        accentStartColor = next.start.toArgb()
        accentEndColor = next.end.toArgb()
        accentMidColor = next.mid.toArgb()
    }

    private val accentPillIds = intArrayOf(
        R.id.sources_btn, R.id.skip_btn, R.id.enhance_btn
    )

    private val pillIds = intArrayOf(
        R.id.speed_btn, R.id.episodes_btn, R.id.channels_btn, R.id.prev_ep_btn, R.id.next_ep_btn,
        R.id.autoplay_btn, R.id.sources_btn, R.id.quality_btn,
        R.id.audio_btn, R.id.subs_btn, R.id.rotate_btn, R.id.skip_btn, R.id.enhance_btn,
        R.id.fav_btn, R.id.download_btn, R.id.pip_btn, R.id.options_btn, R.id.lock_btn,
        R.id.external_btn
    )

    private fun accentShape(radiusDp: Float): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(accentStartColor, accentEndColor)
    ).apply { cornerRadius = radiusDp * resources.displayMetrics.density }

    private fun withAlpha(color: Int, fraction: Float): Int =
        (color and 0x00FFFFFF) or (fraction.coerceIn(0f, 1f) * 255f).roundToInt().shl(24)

    private fun auraRingDrawable(color: Int): Drawable {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()
        val radius = dp(26).toFloat()
        val soft = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setStroke(dp(14), withAlpha(color, 0.20f))
        }
        val crisp = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setStroke(dp(2), color)
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(soft, crisp))
    }


    private fun accentBadgeDrawable(radiusDp: Float): Drawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(accentStartColor, accentEndColor)
    ).apply { cornerRadius = radiusDp * resources.displayMetrics.density }

    private fun accentPillRipple(radiusDp: Float = 22f): Drawable = RippleDrawable(
        ColorStateList.valueOf(0x4DFFFFFF.toInt()),
        accentShape(radiusDp),
        null
    )

    private fun playRingDrawable(): Drawable {
        val d = resources.displayMetrics.density
        val treatment = PlayerSkins.spec(skin).playTreatment
        val discColor = 0x66060A14.toInt()
        val ripple = ColorStateList.valueOf(0x4DFFFFFF.toInt())

        if (treatment == PlayerSkins.PlayTreatment.WHITE) {
            val white = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = 18f * d
            }
            return RippleDrawable(
                ColorStateList.valueOf(0x33000000),
                white,
                null,
            )
        }

        if (treatment == PlayerSkins.PlayTreatment.SOLID) {
            val solid = GradientDrawable(
                GradientDrawable.Orientation.BL_TR,
                intArrayOf(accentStartColor, accentEndColor)
            ).apply { shape = GradientDrawable.OVAL }
            return RippleDrawable(ripple, solid, null)
        }

        val ring = GradientDrawable(
            GradientDrawable.Orientation.BL_TR,
            intArrayOf(accentStartColor, accentEndColor)
        ).apply { shape = GradientDrawable.OVAL }
        val disc = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(discColor)
        }

        if (treatment == PlayerSkins.PlayTreatment.PLAIN) {
            return RippleDrawable(ripple, disc, null)
        }

        if (treatment == PlayerSkins.PlayTreatment.GLOW) {
            val halo = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(accentMidColor, 0.22f))
            }
            val layers = LayerDrawable(arrayOf(halo, ring, disc))
            val ringInset = (5f * d).roundToInt()
            val discInset = (8f * d).roundToInt()
            layers.setLayerInset(1, ringInset, ringInset, ringInset, ringInset)
            layers.setLayerInset(2, discInset, discInset, discInset, discInset)
            return RippleDrawable(ripple, layers, null)
        }

        val layers = LayerDrawable(arrayOf(ring, disc))
        val inset = (3f * d).roundToInt()
        layers.setLayerInset(1, inset, inset, inset, inset)
        return RippleDrawable(ripple, layers, null)
    }

    private fun applyPlayerSkin() {
        val spec = PlayerSkins.spec(skin)
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).roundToInt()

        val topBar = findViewById<View>(R.id.player_top_bar)
        val bottomBar = exoView("exo_bottom_bar")

        for ((bar, drawable, bottomAnchored) in listOf(
            Triple(topBar, spec.topBarBackground, false),
            Triple(bottomBar, spec.bottomBarBackground, true),
        )) {
            if (bar == null) continue
            bar.background = when {
                PlayerSkins.normalize(skin) == PlayerSkins.TV -> softScrim(bottomAnchored)
                drawable != 0 -> ContextCompat.getDrawable(this, drawable)
                PlayerSkins.normalize(skin) == PlayerSkins.MINIMAL -> softScrim(bottomAnchored)
                else -> null
            }
        }

        val deckMargin = dp(spec.deckMarginDp)
        for (bar in listOfNotNull(topBar, bottomBar)) {
            (bar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.marginStart = deckMargin
                lp.marginEnd = deckMargin
                lp.topMargin = if (bar === topBar) deckMargin else 0
                lp.bottomMargin = if (bar === bottomBar) deckMargin else 0
                bar.layoutParams = lp
            }
        }
        topBar?.let { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, dp(spec.topBarPadBottom)) }

        for (id in pillIds) {
            val v = findViewById<TextView>(id) ?: continue
            v.background = if (PlayerSkins.normalize(skin) == PlayerSkins.TV) {
                ColorDrawable(android.graphics.Color.TRANSPARENT)
            } else {
                ContextCompat.getDrawable(this, spec.pillBackground)
            }
            v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spec.pillTextDp)
            v.setPadding(dp(spec.pillPadH), dp(spec.pillPadV), dp(spec.pillPadH), dp(spec.pillPadV))
            (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.marginStart = dp(spec.pillMargin)
                lp.marginEnd = dp(spec.pillMargin)
                v.layoutParams = lp
            }
        }

        exoView("exo_play_pause")?.let { v ->
            val side = dp(spec.playSizeDp)
            val lp = v.layoutParams
            lp.width = side
            lp.height = side
            v.layoutParams = lp
            if (v is ImageButton) {
                val pad = when (spec.playTreatment) {
                    PlayerSkins.PlayTreatment.SOLID -> dp((spec.playSizeDp * 0.26f).roundToInt())
                    PlayerSkins.PlayTreatment.GLOW -> dp((spec.playSizeDp * 0.21f).roundToInt())
                    PlayerSkins.PlayTreatment.PLAIN -> dp((spec.playSizeDp * 0.19f).roundToInt())
                    PlayerSkins.PlayTreatment.WHITE -> dp((spec.playSizeDp * 0.22f).roundToInt())
                    PlayerSkins.PlayTreatment.RING -> dp((spec.playSizeDp * 0.17f).roundToInt())
                }
                v.setPadding(pad, pad, pad, pad)
                v.imageTintList =
                    if (spec.playTreatment == PlayerSkins.PlayTreatment.WHITE)
                        ColorStateList.valueOf(0xFF000000.toInt())
                    else null
            }
        }

        applyAccentPalette()
        applyControlLabels()
        syncTestingOverlay()
    }

    private fun softScrim(bottomAnchored: Boolean): Drawable = GradientDrawable(
        if (bottomAnchored) GradientDrawable.Orientation.BOTTOM_TOP
        else GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x99000000.toInt(), 0x00000000),
    )

    private fun tvAccentPillRipple(radiusDp: Float): Drawable {
        val d = resources.displayMetrics.density
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * d
            setColor(withAlpha(accentMidColor, 0.20f))
        }
        return RippleDrawable(ColorStateList.valueOf(0x35FFFFFF), base, null)
    }

    private fun applyAccentPalette() {
        val d = resources.displayMetrics.density
        val accentRadius = PlayerSkins.spec(skin).accentPillRadius
        for (id in accentPillIds) {
            val v = findViewById<TextView>(id) ?: continue
            v.background = if (PlayerSkins.normalize(skin) == PlayerSkins.TV) {
                tvAccentPillRipple(accentRadius)
            } else {
                accentPillRipple(accentRadius)
            }
        }

        findViewById<TextView>(R.id.badge_quality)?.background = accentBadgeDrawable(11f)
        exoView("exo_play_pause")?.background = playRingDrawable()

        val fill = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(accentStartColor, accentEndColor)
        ).apply { cornerRadius = 5f * d }
        hudBrightFill?.background = fill
        hudVolFill?.background = fill.constantState?.newDrawable() ?: fill

        (exoView("exo_progress") as? androidx.media3.ui.DefaultTimeBar)
            ?.setPlayedColor(accentMidColor)

        loadingEpisode?.setTextColor(accentMidColor)
        seekText?.setTextColor(withAlpha(accentMidColor, 0.95f))
        findViewById<View>(R.id.loading_banner)?.let { tintProgressBars(it) }
        findViewById<View>(R.id.loading_spinner)?.let { tintProgressBars(it) }
    }

    private fun tintProgressBars(v: View) {
        if (v is ProgressBar) {
            v.indeterminateTintList = ColorStateList.valueOf(accentMidColor)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) tintProgressBars(v.getChildAt(i))
        }
    }

    private fun exoView(name: String): View? {
        val id = resources.getIdentifier(name, "id", packageName)
        return if (id != 0) findViewById<View>(id) else null
    }


    private var uiStyle: PlayerUiStyle = PlayerUiStyle()

    private fun uiPx(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()

    private fun uiCorner(shape: PlayerButtonShape): Float {
        val d = resources.displayMetrics.density
        return when (shape) {
            PlayerButtonShape.ROUNDED -> 12f * d
            PlayerButtonShape.SQUARE -> 3f * d
            PlayerButtonShape.CIRCLE, PlayerButtonShape.DEFAULT -> 999f * d
        }
    }

    private fun uiBody(st: ElementStyle, accentFill: Boolean): Drawable? {
        if (st.bgColor == 0 && st.shape == PlayerButtonShape.DEFAULT) return null
        val body: GradientDrawable =
            if (st.bgColor == 0 && accentFill) {
                GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(accentStartColor, accentEndColor),
                )
            } else {
                GradientDrawable().apply {
                    setColor(if (st.bgColor != 0) st.bgColor else 0x66000000)
                }
            }
        body.shape = GradientDrawable.RECTANGLE
        body.cornerRadius = uiCorner(st.shape)
        return RippleDrawable(ColorStateList.valueOf(0x35FFFFFF), body, null)
    }

    private fun uiStylePill(v: TextView, es: ElementStyle, accent: Boolean) {
        if (es.color != 0) {
            v.setTextColor(es.color)
            v.compoundDrawableTintList = ColorStateList.valueOf(es.color)
        }
        if (es.sizeDp > 0) {
            val px = uiPx(es.sizeDp).coerceAtLeast(1)
            val cd = v.compoundDrawablesRelative
            val start = cd[0]?.mutate()
            start?.setBounds(0, 0, px, px)
            v.setCompoundDrawablesRelative(start, cd[1], cd[2], cd[3])
        }
        uiBody(es, accent)?.let { v.background = it }
        if (es.alphaPct > 0) v.alpha = es.alphaPct / 100f
    }

    private fun uiStyleIconButton(v: View, es: ElementStyle, accentFill: Boolean) {
        val lp = v.layoutParams
        if (es.sizeDp > 0 && lp != null) {
            val px = uiPx(es.sizeDp)
            val old = lp.width
            if (old > 0) {
                val scale = px.toFloat() / old
                v.setPadding(
                    (v.paddingLeft * scale).roundToInt(),
                    (v.paddingTop * scale).roundToInt(),
                    (v.paddingRight * scale).roundToInt(),
                    (v.paddingBottom * scale).roundToInt(),
                )
            }
            lp.width = px
            lp.height = px
            v.layoutParams = lp
        }
        if (es.color != 0 && v is ImageView) v.imageTintList = ColorStateList.valueOf(es.color)
        uiBody(es, accentFill)?.let { v.background = it }
        if (es.alphaPct > 0) v.alpha = es.alphaPct / 100f
    }

    private fun uiStyleSeekButton(btn: View, es: ElementStyle) {
        val frame = btn.parent as? View
        if (es.sizeDp > 0) {
            val px = uiPx(es.sizeDp)
            for (t in listOfNotNull(frame, btn)) {
                val lp = t.layoutParams ?: continue
                lp.width = px
                lp.height = px
                t.layoutParams = lp
            }
            (btn as? TextView)?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, es.sizeDp * 0.35f)
        }
        if (es.color != 0) (btn as? TextView)?.setTextColor(es.color)
        if (frame != null) {
            uiBody(es, false)?.let { frame.background = it }
            if (es.alphaPct > 0) frame.alpha = es.alphaPct / 100f
        }
    }

    private fun uiStyleText(v: View, es: ElementStyle) {
        val t = v as? TextView ?: return
        if (es.color != 0) t.setTextColor(es.color)
        if (es.sizeDp > 0) t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, es.sizeDp.toFloat())
        if (es.alphaPct > 0) t.alpha = es.alphaPct / 100f
    }

    private fun uiUnclip(v: View) {
        var p: android.view.ViewParent? = v.parent
        var hops = 0
        while (p is ViewGroup && hops < 6) {
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
            hops++
        }
    }

    private fun applyPlayerUiStyle() {
        val st = uiStyle
        if (st.isDefault) return
        try {
            val nudged = ArrayList<Pair<View, ElementStyle>>()

            for (c in PlayerControl.entries) {
                val v = controlView(c) ?: continue
                val es = st.resolved(PlayerElements.pillKey(c))
                if (v is TextView) {
                    uiStylePill(v, es, v.id in accentPillIds)
                } else {
                    uiStyleIconButton(v, es.copy(sizeDp = if (es.sizeDp > 0) es.sizeDp + 2 else 0), false)
                }
                nudged.add(Pair(v, es))
            }

            val base = st.get(PlayerElements.ALL)
            for (id in intArrayOf(R.id.prev_ep_btn, R.id.next_ep_btn, R.id.autoplay_btn)) {
                val v = findViewById<TextView>(id) ?: continue
                uiStylePill(v, base, false)
            }

            if (st.gapDp >= 0) {
                val half = uiPx(st.gapDp) / 2
                for (id in pillIds) {
                    val v = findViewById<View>(id) ?: continue
                    val lp = v.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                    lp.marginStart = half
                    lp.marginEnd = half
                    v.layoutParams = lp
                }
            }

            fun icon(v: View?, key: String, accentFill: Boolean) {
                if (v == null) return
                val es = st.resolved(key)
                uiStyleIconButton(v, es, accentFill)
                nudged.add(Pair(v, es))
            }
            icon(findViewById<View>(R.id.back_btn), PlayerElements.BACK, false)
            icon(exoView("exo_prev"), PlayerElements.PREV, false)
            icon(exoView("exo_next"), PlayerElements.NEXT, false)
            icon(exoView("exo_play_pause"), PlayerElements.PLAY, true)

            for ((name, key) in listOf(
                "exo_rew_with_amount" to PlayerElements.REWIND,
                "exo_ffwd_with_amount" to PlayerElements.FORWARD,
            )) {
                val btn = exoView(name) ?: continue
                val es = st.resolved(key)
                uiStyleSeekButton(btn, es)
                val target: View = (btn.parent as? View) ?: btn
                nudged.add(Pair(target, es))
            }

            fun text(v: View?, key: String) {
                if (v == null) return
                val es = st.get(key)
                uiStyleText(v, es)
                nudged.add(Pair(v, es))
            }
            text(findViewById<View>(R.id.title_text), PlayerElements.TITLE)
            text(exoView("exo_position"), PlayerElements.POSITION)
            text(exoView("exo_duration"), PlayerElements.DURATION)

            exoView("exo_progress")?.let { bar ->
                val es = st.get(PlayerElements.PROGRESS)
                if (bar is androidx.media3.ui.DefaultTimeBar && es.color != 0) {
                    bar.setPlayedColor(es.color)
                    bar.setScrubberColor(es.color)
                }
                if (es.alphaPct > 0) bar.alpha = es.alphaPct / 100f
                nudged.add(Pair(bar, es))
            }

            val d = resources.displayMetrics.density
            val boxIds = intArrayOf(R.id.player_top_actions, R.id.player_pills, R.id.player_right_actions)
            val room = HashMap<ViewGroup, IntArray>()
            for (pair in nudged) {
                val v = pair.first
                val es = pair.second
                v.translationX = es.dx * d
                v.translationY = es.dy * d
                if (es.dx == 0 && es.dy == 0) continue
                if (v.visibility == View.GONE) continue
                val parent = v.parent as? ViewGroup ?: continue
                if (parent.id in boxIds) {
                    val r = room.getOrPut(parent) { IntArray(4) }
                    r[0] = maxOf(r[0], -es.dx)
                    r[1] = maxOf(r[1], -es.dy)
                    r[2] = maxOf(r[2], es.dx)
                    r[3] = maxOf(r[3], es.dy)
                } else {
                    uiUnclip(v)
                }
            }
            for (id in boxIds) {
                val box = findViewById<ViewGroup>(id) ?: continue
                val r = room[box]
                box.setPadding(
                    if (r != null) uiPx(r[0]) else 0,
                    if (r != null) uiPx(r[1]) else 0,
                    if (r != null) uiPx(r[2]) else 0,
                    if (r != null) uiPx(r[3]) else 0,
                )
            }
        } catch (e: Throwable) {
            android.util.Log.w("HikariPlayer", "Player UI style skipped: ${e.message}")
        }
    }


    private var controlLayout: Map<PlayerControl, PlayerControlSlot> =
        PlayerControlsConfig.defaults()

    private class PillOriginal(
        val text: CharSequence,
        val start: Drawable?,
        val end: Drawable?,
        val background: Drawable?,
        val padStart: Int,
        val padTop: Int,
        val padEnd: Int,
        val padBottom: Int,
        val params: ViewGroup.LayoutParams,
    )

    private val pillOriginals = HashMap<Int, PillOriginal>()

    private val controlOrder = listOf(
        PlayerControl.FAVORITE, PlayerControl.DOWNLOAD, PlayerControl.PIP,
        PlayerControl.OPTIONS, PlayerControl.LOCK,
        PlayerControl.SPEED, PlayerControl.EPISODES, PlayerControl.CHANNELS, PlayerControl.SOURCES,
        PlayerControl.QUALITY, PlayerControl.AUDIO, PlayerControl.SUBS,
        PlayerControl.ROTATE, PlayerControl.SKIP,
        PlayerControl.ENHANCE, PlayerControl.EXTERNAL, PlayerControl.RESIZE,
    )

    private fun controlView(c: PlayerControl): View? = when (c) {
        PlayerControl.FAVORITE -> findViewById(R.id.fav_btn)
        PlayerControl.DOWNLOAD -> findViewById(R.id.download_btn)
        PlayerControl.PIP -> findViewById(R.id.pip_btn)
        PlayerControl.OPTIONS -> findViewById(R.id.options_btn)
        PlayerControl.LOCK -> findViewById(R.id.lock_btn)
        PlayerControl.SPEED -> findViewById(R.id.speed_btn)
        PlayerControl.EPISODES -> findViewById(R.id.episodes_btn)
        PlayerControl.CHANNELS -> findViewById(R.id.channels_btn)
        PlayerControl.SOURCES -> findViewById(R.id.sources_btn)
        PlayerControl.QUALITY -> findViewById(R.id.quality_btn)
        PlayerControl.AUDIO -> findViewById(R.id.audio_btn)
        PlayerControl.SUBS -> findViewById(R.id.subs_btn)
        PlayerControl.ROTATE -> findViewById(R.id.rotate_btn)
        PlayerControl.SKIP -> findViewById(R.id.skip_btn)
        PlayerControl.RESIZE -> findViewById(R.id.resize_btn)
        PlayerControl.ENHANCE -> findViewById(R.id.enhance_btn)
        PlayerControl.EXTERNAL -> findViewById(R.id.external_btn)
    }

    private fun applyControlLayout() {
        val top = findViewById<ViewGroup>(R.id.player_top_actions) ?: return
        val left = findViewById<ViewGroup>(R.id.player_pills) ?: return
        val right = findViewById<ViewGroup>(R.id.player_right_actions) ?: return

        val managedHidden = listOf(R.id.episodes_btn, R.id.channels_btn, R.id.pip_btn).filter {
            findViewById<View>(it)?.visibility == View.GONE
        }

        for (c in controlOrder) {
            val v = controlView(c) ?: continue
            (v.parent as? ViewGroup)?.removeView(v)
            when (effectiveControlSlot(c)) {
                PlayerControlSlot.TOP_BAR -> {
                    top.addView(v)
                    compactForTopBar(v)
                    v.visibility = View.VISIBLE
                }
                PlayerControlSlot.BOTTOM_LEFT -> {
                    left.addView(v)
                    restorePill(v)
                    v.visibility = View.VISIBLE
                }
                PlayerControlSlot.BOTTOM_RIGHT -> {
                    right.addView(v)
                    restorePill(v)
                    v.visibility = View.VISIBLE
                }
                PlayerControlSlot.HIDDEN -> {
                    left.addView(v)
                    restorePill(v)
                    v.visibility = View.GONE
                }
            }
        }
        for (id in managedHidden) findViewById<View>(id)?.visibility = View.GONE

        right.post { syncLeftSpacer() }

        applyPlayerSkin()

        resetPillScroll()

        applyTvFocus()
        runCatching {
            (playerView as? android.view.ViewGroup)?.let { applyFocusRings(it) }
        }
    }

    private fun effectiveControlSlot(control: PlayerControl): PlayerControlSlot {
        if (PlayerSkins.normalize(skin) != PlayerSkins.TV ||
            !PlayerControlsConfig.isDefault(controlLayout)
        ) return controlLayout[control] ?: control.defaultSlot
        return when (control) {
            PlayerControl.FAVORITE,
            PlayerControl.DOWNLOAD,
            PlayerControl.PIP,
            PlayerControl.OPTIONS,
            PlayerControl.LOCK -> PlayerControlSlot.TOP_BAR

            PlayerControl.SPEED,
            PlayerControl.EPISODES,
            PlayerControl.CHANNELS,
            PlayerControl.SOURCES,
            PlayerControl.QUALITY,
            PlayerControl.AUDIO,
            PlayerControl.SUBS,
            PlayerControl.ROTATE,
            PlayerControl.SKIP -> PlayerControlSlot.BOTTOM_LEFT

            PlayerControl.ENHANCE,
            PlayerControl.EXTERNAL,
            PlayerControl.RESIZE -> PlayerControlSlot.BOTTOM_RIGHT
        }
    }

    private fun resetPillScroll() {
        val sc = findViewById<HorizontalScrollView>(R.id.player_pill_scroll) ?: return
        if (sc.scrollX != 0) sc.scrollTo(0, 0)
        findViewById<HorizontalScrollView>(R.id.player_top_scroll)?.let { if (it.scrollX != 0) it.scrollTo(0, 0) }
    }

    private fun playerTvRemote(): Boolean = TvMode.isTv

    private fun applyTvFocus() {
        if (!playerTvRemote()) return
        runCatching {
            findViewById<HorizontalScrollView>(R.id.player_pill_scroll)?.descendantFocusability =
                ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        runCatching { window?.decorView?.tvFocusableTree() }
    }

    private fun View.tvFocusableTree() {
        if (isClickable && !isFocusable) {
            isFocusable = true
            isFocusableInTouchMode = true
            if (foreground == null) foreground = tvFocusRing()
        }
        if (this is ViewGroup) {
            for (i in 0 until childCount) getChildAt(i).tvFocusableTree()
        }
    }

    private fun tvFocusRing(): Drawable {
        val d = resources.displayMetrics.density
        val outer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((3f * d).roundToInt().coerceAtLeast(2), android.graphics.Color.WHITE)
        }
        val inner = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((1.5f * d).roundToInt().coerceAtLeast(1), accentMidColor)
        }
        val insetOuter = (1f * d).roundToInt().coerceAtLeast(1)
        val insetInner = (3f * d).roundToInt().coerceAtLeast(2)
        val layered = android.graphics.drawable.LayerDrawable(
            arrayOf(
                InsetDrawable(outer, insetOuter),
                InsetDrawable(inner, insetInner),
            )
        )
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), layered)
            addState(intArrayOf(), ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
    }

    private fun wireTvFocus(container: ViewGroup) {
        val children = (0 until container.childCount)
            .map { container.getChildAt(it) }
            .filter { it.isShown && it.visibility == View.VISIBLE && it.isFocusable }
        children.forEach { if (it.id == View.NO_ID) it.id = View.generateViewId() }
        if (children.size >= 2) {
            val horizontal = container is HorizontalScrollView ||
                (container as? LinearLayout)?.orientation == LinearLayout.HORIZONTAL
            for (i in children.indices) {
                val v = children[i]
                if (horizontal) {
                    if (i > 0) v.nextFocusLeftId = children[i - 1].id
                    if (i < children.lastIndex) v.nextFocusRightId = children[i + 1].id
                } else {
                    if (i > 0) v.nextFocusUpId = children[i - 1].id
                    if (i < children.lastIndex) v.nextFocusDownId = children[i + 1].id
                }
            }
        }
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child is ViewGroup && child !is ScrollView && child !is HorizontalScrollView) {
                wireTvFocus(child)
            }
        }
    }

    private fun findFirstFocusable(root: View?): View? {
        if (root == null) return null
        if (root.isShown && root.visibility == View.VISIBLE && root.isFocusable) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findFirstFocusable(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun syncLeftSpacer() {
        val right = findViewById<View>(R.id.player_right_actions) ?: return
        val spacer = findViewById<View>(R.id.player_left_spacer) ?: return
        val pills = findViewById<View>(R.id.player_pills)
        val scroll = findViewById<HorizontalScrollView>(R.id.player_pill_scroll)
        val overflows = pills != null && scroll != null && scroll.measuredWidth > 0 &&
            pills.measuredWidth > scroll.measuredWidth
        val target = if (overflows) (2 * resources.displayMetrics.density).roundToInt()
        else right.measuredWidth
        if (target <= 0) return
        val lp = spacer.layoutParams
        if (lp.width != target) {
            lp.width = target
            spacer.layoutParams = lp
        }
    }

    private fun compactForTopBar(v: View) {
        if (v !is TextView) return
        pillOriginals.getOrPut(v.id) {
            PillOriginal(
                text = v.text,
                start = v.compoundDrawablesRelative.getOrNull(0),
                end = v.compoundDrawablesRelative.getOrNull(2),
                background = v.background,
                padStart = v.paddingStart,
                padTop = v.paddingTop,
                padEnd = v.paddingEnd,
                padBottom = v.paddingBottom,
                params = ViewGroup.LayoutParams(v.layoutParams),
            )
        }
        v.visibility = View.VISIBLE
        val d = resources.displayMetrics.density
        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.marginStart = (2f * d).roundToInt()
            lp.marginEnd = (2f * d).roundToInt()
            v.layoutParams = lp
        }
    }

    private fun restorePill(v: View) {
        if (v !is TextView) return
        val orig = pillOriginals[v.id] ?: return
        v.text = orig.text
        v.setCompoundDrawablesRelativeWithIntrinsicBounds(orig.start, null, orig.end, null)
        v.background = orig.background
        v.setPadding(orig.padStart, orig.padTop, orig.padEnd, orig.padBottom)
        v.layoutParams = orig.params
    }


    private var enhancePresetKey: String = EnhancePreset.DEFAULT.key
    private var customEnhanceList: List<CustomEnhancePreset> = emptyList()
    private var editorDraft: CustomEnhancePreset? = null
    private var silentEffectsRebuild = false
    private var previewArmedOnce = false
    private var previewTask: Runnable? = null
    private var appliedEnhanceKey: String? = null
    private var appliedEnhanceHdr: Boolean? = null
    private var liveEpisode: Episode? = null
    private var episodeSwitchGen = 0
    private var episodeSwitchRestore: (() -> Unit)? = null
    private var playerEpisodes: List<Episode> = emptyList()
    private var autoplayNextOn = true
    private var autoplayRunning = false

    private var enhanceUnsupported = false

    private var videoSinkArmed = false

    private val ENHANCE_CREATE_KEY = "__create_custom__"

    private class EnhanceSlider(
        val title: String,
        val min: Int,
        val max: Int,
        val get: (CustomEnhancePreset) -> Int,
        val set: (CustomEnhancePreset, Int) -> CustomEnhancePreset,
    )

    private fun enhanceSliderText(value: Int): String =
        (if (value >= 0) "+" else "") + value

    private fun customEnhanceOf(key: String): CustomEnhancePreset? {
        if (!CustomEnhancePreset.isCustomKey(key)) return null
        if (editorDraft?.key() == key) return editorDraft
        return customEnhanceList.firstOrNull { it.key() == key }
    }

    private fun enhanceEffects(key: String, hdr: Boolean): List<Effect> =
        customEnhanceOf(key)?.effects(hdr) ?: EnhancePreset.fromKey(key).effects(hdr)

    private fun effectiveEnhanceEffects(key: String, hdr: Boolean): List<Effect> {
        if (!enhanceIsNatural(key)) return enhanceEffects(key, hdr)
        return listOf(HslAdjustment.Builder().build())
    }

    private fun enhanceIsNatural(key: String): Boolean =
        if (CustomEnhancePreset.isCustomKey(key)) {
            customEnhanceOf(key)?.isNeutral() ?: true
        } else {
            EnhancePreset.fromKey(key) == EnhancePreset.NATURAL
        }

    private fun enhanceLabel(key: String): String =
        customEnhanceOf(key)?.displayName() ?: EnhancePreset.fromKey(key).label

    private fun sanitizeEnhanceKey(key: String?): String {
        if (key.isNullOrBlank()) return EnhancePreset.DEFAULT.key
        if (CustomEnhancePreset.isCustomKey(key)) {
            return if (customEnhanceList.any { it.key() == key }) key
            else EnhancePreset.DEFAULT.key
        }
        return EnhancePreset.fromKey(key).key
    }

    private fun applyVideoEnhance(force: Boolean = false) {
        val p = player ?: return
        if (batterySaverOn && !force) return
        val key = enhancePresetKey
        val hdr = isCurrentVideoHdr()
        if (!force && key == appliedEnhanceKey && hdr == appliedEnhanceHdr) return
        appliedEnhanceKey = key
        appliedEnhanceHdr = hdr
        if (enhanceIsNatural(key) && !videoSinkArmed) return
        runCatching { p.setVideoEffects(effectiveEnhanceEffects(key, hdr)) }
            .onFailure {
                enhanceUnsupported = true
                com.hikari.app.data.Logs.logError("Player", "video effects unavailable", it)
                android.util.Log.w("HikariPlayer", "video effects unavailable", it)
            }
    }

    private fun isCurrentVideoHdr(): Boolean {
        val tracks = player?.currentTracks ?: return false
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val ci = mediaGroup.getFormat(i).colorInfo ?: continue
                if (ci.colorTransfer == C.COLOR_TRANSFER_ST2084 ||
                    ci.colorTransfer == C.COLOR_TRANSFER_HLG ||
                    ci.colorSpace == C.COLOR_SPACE_BT2020
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun setEnhancePreset(preset: EnhancePreset) = setEnhanceKey(preset.key)

    private fun setEnhanceKey(key: String) {
        enhancePresetKey = key
        editorDraft = null
        val label = enhanceLabel(key)
        val needsPipeline = !enhanceIsNatural(key)
        val p = player
        if (needsPipeline && !enhanceUnsupported && !videoSinkArmed &&
            p != null && currentIndex in sources.indices
        ) {
            armPipelineForKey(key, label)
            persistEnhanceKey(key)
            return
        }
        applyVideoEnhance(force = true)
        if (enhanceUnsupported && needsPipeline) {
            Toast.makeText(
                this,
                I18n.t("This device can't apply video effects — the preset was skipped."),
                Toast.LENGTH_SHORT
            ).show()
        } else if (needsPipeline) {
            Toast.makeText(this, I18n.t("%s applied").replace("%s", label), Toast.LENGTH_SHORT).show()
        }
        persistEnhanceKey(key)
    }

    private fun persistEnhanceKey(key: String) {
        lifecycleScope.launch {
            runCatching {
                val s = (applicationContext as HikariApp).store
                s.setEnhancePreset(key)
                s.setEnhanceChosen(true)
            }
        }
    }

    private fun armPipelineForKey(key: String, label: String) {
        if (player == null || currentIndex !in sources.indices) return
        com.hikari.app.data.Logs.log(
            "Player",
            "arming video effects pipeline for $key (reopening current source)"
        )
        Toast.makeText(this, I18n.t("Applying %s…").replace("%s", label), Toast.LENGTH_SHORT).show()
        rebuildPlayerForEffects()
    }

    private fun rebuildPlayerForEffects() {
        val p = player ?: return
        if (currentIndex !in sources.indices) return
        val src = sources[currentIndex]
        if (src.isTorrent && (src.infoHash != null || src.url.startsWith("magnet:", ignoreCase = true))) {
            playSource(currentIndex)
            return
        }
        val position = p.currentPosition
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        appliedEnhanceKey = null
        appliedEnhanceHdr = null
        noSubsRetry = false
        silentEffectsRebuild = true
        try {
            playDirectInner(currentIndex)
        } finally {
            silentEffectsRebuild = false
        }
    }

    private fun showEnhanceMenu() {
        val customs = customEnhanceList
        val current = enhancePresetKey
        val keys = ArrayList<String>(EnhancePreset.entries.size + customs.size + 1)
        val options = ArrayList<GlassOption>(keys.size)
        for (p in EnhancePreset.entries) {
            keys += p.key
            options += GlassOption(
                label = p.label,
                sub = p.desc,
                iconRes = R.drawable.ic_enhance,
                marker = RowMarker.ICON,
                selected = p.key == current,
            )
        }
        for (c in customs) {
            keys += c.key()
            options += GlassOption(
                label = c.displayName(),
                sub = c.summary(),
                badge = I18n.t("Custom"),
                iconRes = R.drawable.ic_enhance,
                marker = RowMarker.ICON,
                selected = c.key() == current,
            )
        }
        keys += ENHANCE_CREATE_KEY
        options += GlassOption(
            label = I18n.t("Create custom preset"),
            sub = I18n.t("Brightness, saturation, contrast, gamma and hue sliders"),
            iconRes = R.drawable.ic_enhance,
            marker = RowMarker.ICON,
            chevron = true,
        )
        showGlassMenu(
            I18n.t("Video enhance"),
            options,
            hint = if (enhanceUnsupported) {
                "Not available on this device — its video pipeline refused " +
                    "media3's effects engine, so Natural is used instead."
            } else if (customs.isNotEmpty()) {
                "Realtime colour grading of the video itself. " +
                    "Natural applies nothing at all. Tap a custom preset to " +
                    "apply it — tap it again to edit or delete it."
            } else {
                "Realtime colour grading of the video itself. " +
                    "Natural applies nothing at all."
            },
            iconRes = R.drawable.ic_enhance,
        ) { which ->
            val key = keys.getOrNull(which) ?: return@showGlassMenu
            if (key == ENHANCE_CREATE_KEY) {
                showCustomEnhanceEditor(null)
                return@showGlassMenu
            }
            if (CustomEnhancePreset.isCustomKey(key)) {
                if (key == enhancePresetKey) {
                    showCustomEnhanceEditor(customs.firstOrNull { it.key() == key })
                } else {
                    setEnhanceKey(key)
                }
                return@showGlassMenu
            }
            setEnhancePreset(EnhancePreset.fromKey(key))
        }
    }

    private fun showCustomEnhanceEditor(existing: CustomEnhancePreset?) {
        val density = resources.displayMetrics.density
        val previousKey = enhancePresetKey
        var draft = existing?.copy() ?: CustomEnhancePreset(id = CustomEnhancePreset.newId(), name = "")
        var settled = false
        previewArmedOnce = false
        cancelPreview()
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (14 * density).toInt(), (4 * density).toInt(),
                (14 * density).toInt(), (6 * density).toInt()
            )
        }
        val nameInput = EditText(this).apply {
            hint = I18n.t("Preset name")
            setText(draft.name)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF8A94A6.toInt())
            isSingleLine = true
            textSize = 15f
        }
        content.addView(
            nameInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        )
        val defs = listOf(
            EnhanceSlider(I18n.t("Brightness"), -100, 100, { it.brightness }) { p, v -> p.copy(brightness = v) },
            EnhanceSlider(I18n.t("Saturation"), -100, 100, { it.saturation }) { p, v -> p.copy(saturation = v) },
            EnhanceSlider(I18n.t("Contrast"), -100, 100, { it.contrast }) { p, v -> p.copy(contrast = v) },
            EnhanceSlider(I18n.t("Gamma"), -100, 100, { it.gamma }) { p, v -> p.copy(gamma = v) },
            EnhanceSlider(I18n.t("Hue"), -180, 180, { it.hue }) { p, v -> p.copy(hue = v) },
        )
        for (def in defs) {
            val valueView: TextView
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(this).apply {
                text = def.title
                dpText(12f)
                includeFontPadding = false
                setTextColor(0xFFE8EDF5.toInt())
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            valueView = TextView(this).apply {
                dpText(12f)
                includeFontPadding = false
                setTextColor(0xFF9AA5B5.toInt())
            }
            head.addView(valueView)
            row.addView(head)
            val bar = android.widget.SeekBar(this).apply {
                max = def.max - def.min
                progress = def.get(draft) - def.min
            }
            valueView.text = enhanceSliderText(def.get(draft))
            bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    draft = def.set(draft, (progress + def.min).coerceIn(def.min, def.max))
                    valueView.text = enhanceSliderText(def.get(draft))
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) {
                    editorDraft = draft
                    enhancePresetKey = draft.key()
                    applyPreviewNow(draft)
                }
            })
            row.addView(bar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (2 * density).toInt()
                bottomMargin = (8 * density).toInt()
            })
            content.addView(row)
        }
        fun restore() {
            if (settled) return
            settled = true
            cancelPreview()
            editorDraft = null
            enhancePresetKey = previousKey
            applyVideoEnhance(force = true)
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        fun button(label: String, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                dpText(13f)
                includeFontPadding = false
                gravity = android.view.Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt())
                setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
                background = androidx.core.content.ContextCompat.getDrawable(
                    this@PlayerActivity, R.drawable.circle_glass_ripple
                )
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        if (existing != null) {
            buttons.addView(button(I18n.t("Delete")) {
                val list = customEnhanceList.filterNot { it.id == draft.id }
                settled = true
                cancelPreview()
                editorDraft = null
                customEnhanceList = list
                lifecycleScope.launch {
                    runCatching { (applicationContext as HikariApp).store.setCustomEnhanceList(list) }
                }
                dialog.dismiss()
                enhancePresetKey = if (previousKey == draft.key()) EnhancePreset.NATURAL.key else previousKey
                applyVideoEnhance(force = true)
                Toast.makeText(this, I18n.t("Custom preset deleted"), Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * density).toInt()
            })
        }
        buttons.addView(button(I18n.t("Cancel")) {
            restore()
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = (6 * density).toInt()
        })
        buttons.addView(button(I18n.t("Save")) {
            val name = CustomEnhancePreset.cleanName(nameInput.text?.toString().orEmpty())
            draft = draft.copy(name = name.ifBlank { I18n.t("Custom") })
            val list = customEnhanceList.toMutableList()
            val at = list.indexOfFirst { it.id == draft.id }
            if (at >= 0) {
                list[at] = draft
            } else {
                if (list.size >= 12) {
                    Toast.makeText(this, I18n.t("Preset list is full (12) — delete one first."), Toast.LENGTH_SHORT).show()
                    return@button
                }
                list += draft
            }
            settled = true
            cancelPreview()
            editorDraft = null
            customEnhanceList = list.toList()
            lifecycleScope.launch {
                runCatching { (applicationContext as HikariApp).store.setCustomEnhanceList(list) }
            }
            dialog.dismiss()
            setEnhanceKey(draft.key())
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(buttons)
        val scroll = ScrollView(this).apply {
            addView(content)
            isFillViewport = true
        }
        com.hikari.app.ui.AppFonts.applyToViewTree(scroll, com.hikari.app.ui.AppFonts.appTypeface(this))
        presentGlass(
            dialog,
            I18n.t("Custom preset"),
            scroll,
            0f,
            if (existing == null) I18n.t("Name it, move the sliders — the picture updates live. Save keeps it.")
            else I18n.t("Move the sliders — the picture updates live. Save keeps it."),
            R.drawable.ic_enhance,
            fillFractionX = 0.78f,
            fillFractionY = 0.55f,
            dimAmount = 0.30f,
        )
        dialog.setOnCancelListener { restore() }
        dialog.setOnDismissListener { restore() }
    }

    private var previewWatchGen = 0

    private fun cancelPreview() {
        previewTask?.let { bufferingWatchdog.removeCallbacks(it) }
        previewTask = null
        previewWatchGen++
    }

    private fun applyPreviewNow(draft: CustomEnhancePreset) {
        previewTask = null
        if (player == null) return
        if (!renderedFirstFrame) return
        if (!draft.isNeutral() && !enhanceUnsupported && !videoSinkArmed &&
            currentIndex in sources.indices && !previewArmedOnce
        ) {
            previewArmedOnce = true
            rebuildPlayerForEffects()
            return
        }
        applyVideoEnhance(force = true)
        watchPreviewStall()
    }

    private fun watchPreviewStall() {
        val token = ++previewWatchGen
        val p = player ?: return
        val pos0 = p.currentPosition
        bufferingWatchdog.postDelayed({
            if (token != previewWatchGen) return@postDelayed
            val q = player ?: return@postDelayed
            if (!q.isPlaying || q.playbackState != Player.STATE_READY) return@postDelayed
            if (q.currentPosition - pos0 >= 1000L) return@postDelayed
            runCatching {
                q.setVideoEffects(effectiveEnhanceEffects(enhancePresetKey, isCurrentVideoHdr()))
            }
            Toast.makeText(
                this, I18n.t("Preview stalled the video — re-applied it"), Toast.LENGTH_SHORT
            ).show()
        }, 3000L)
    }

    private fun TextView.dpText(sizeDp: Float) {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, sizeDp * resources.displayMetrics.density)
    }

    private enum class RowMarker { RADIO, ICON, NONE }

    private class GlassOption(
        val label: String,
        val sub: String? = null,
        val badge: String? = null,
        val iconRes: Int = 0,
        val chevron: Boolean = false,
        val selected: Boolean = false,
        val marker: RowMarker = RowMarker.RADIO,
        val labelMaxLines: Int = 1,
        val topLabel: String? = null,
        val chips: List<String> = emptyList(),
    ) {
        fun withSelected(value: Boolean): GlassOption = GlassOption(
            label, sub, badge, iconRes, chevron, value, marker, labelMaxLines,
            topLabel, chips
        )
    }

    private data class TrackRow(
        val label: String,
        val sub: String?,
        val badge: String?,
        val group: Tracks.Group,
        val index: Int,
    )

    private data class TrackPick(
        val type: Int,
        val lang: String?,
        val label: String?,
        val index: Int,
    ) {
        fun matches(format: androidx.media3.common.Format, i: Int, loose: Boolean = false): Boolean {
            if (loose) {
                if (!label.isNullOrBlank() && format.label == label) return true
                if (!lang.isNullOrBlank() && format.language == lang) return true
                return lang.isNullOrBlank() && label.isNullOrBlank() && i == index
            }
            return when {
                !label.isNullOrBlank() -> format.label == label && i == index
                !lang.isNullOrBlank() -> format.language == lang && i == index
                else -> i == index
            }
        }
    }

    private fun bitrateBadge(bitsPerSecond: Long): String? = when {
        bitsPerSecond <= 0L -> null
        bitsPerSecond >= 1_000_000L ->
            "~" + String.format(
                java.util.Locale.US, "%.1f", Math.floor(bitsPerSecond / 100_000.0) / 10.0
            ) + " Mbps"
        else -> "~" + ((bitsPerSecond + 500L) / 1000L) + " kbps"
    }

    private fun codecBadge(mime: String?): String? = when {
        mime.isNullOrBlank() -> null
        mime.contains("subrip", true) -> "SRT"
        mime.contains("vtt", true) -> "VTT"
        mime.contains("ssa", true) -> "ASS"
        mime.contains("ttml", true) -> "TTML"
        mime.contains("mp4a", true) -> "AAC"
        mime.contains("eac3", true) -> "E-AC-3"
        mime.contains("ac3", true) -> "AC-3"
        mime.contains("opus", true) -> "Opus"
        mime.contains("vorbis", true) -> "Vorbis"
        mime.contains("flac", true) -> "FLAC"
        else -> null
    }

    private fun channelsBadge(count: Int): String? = when (count) {
        0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${count}ch"
    }

    private fun hostOf(url: String): String? =
        runCatching { Uri.parse(url).host }.getOrNull()
            ?.removePrefix("www.")?.takeIf { it.isNotBlank() }

    private fun languageOf(language: String?): String? {
        if (language.isNullOrBlank()) return null
        val lc = language.trim().lowercase()
        if (lc in setOf("und", "qaa", "qad", "mis", "mul", "zxx", "unk", "unknown")) return null
        val pretty = runCatching {
            java.util.Locale(language).getDisplayLanguage(java.util.Locale.ENGLISH)
        }.getOrNull()
        if (pretty.isNullOrBlank() || pretty.equals(language, true)) return language
        if (pretty.lowercase() in setOf("undetermined", "unknown")) return null
        return pretty.replaceFirstChar { it.uppercase() }
    }

    private fun trackSub(primary: String, vararg candidates: String?): String? =
        candidates.asSequence()
            .mapNotNull { it?.takeIf { c -> c.isNotBlank() && c != primary } }
            .firstOrNull { c -> c.count { ch -> ch.isLetter() } >= 2 }

    private fun trackLabel(label: String?, fallbackIndex: Int): String =
        label?.takeIf { it.count { ch -> ch.isLetter() } >= 2 } ?: "Track ${fallbackIndex + 1}"

    private fun glassPill(text: String, sizeDp: Float = 8.5f): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            dpText(sizeDp)
            includeFontPadding = false
            setTextColor(0xFFC9D2E0.toInt())
            gravity = Gravity.CENTER
            setPadding(
                (6 * density).toInt(), (2 * density).toInt(),
                (6 * density).toInt(), (2 * density).toInt()
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(0x1FFFFFFF)
            }
        }
    }

    private fun checkMark(): View {
        val density = resources.displayMetrics.density
        return ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                (12 * density).toInt(), (12 * density).toInt()
            ).apply { marginStart = (6 * density).toInt() }
        }
    }

    private fun rowMarker(option: GlassOption): View? {
        val density = resources.displayMetrics.density
        val size = ((if (PlayerSkins.normalize(skin) == PlayerSkins.TV) 20 else 16) * density).toInt()
        return when (option.marker) {
            RowMarker.RADIO -> {
                val marker = if (option.selected) {
                    LayerDrawable(
                        arrayOf(
                            accentShape(10f).apply { shape = GradientDrawable.OVAL },
                            GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(0xFFFFFFFF.toInt())
                            }
                        )
                    ).apply {
                        val inset = (4.5f * density).roundToInt()
                        setLayerInset(1, inset, inset, inset, inset)
                    }
                } else {
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x00000000)
                        setStroke((1.5f * density).roundToInt().coerceAtLeast(1), 0x8CFFFFFF.toInt())
                    }
                }
                View(this).apply {
                    background = marker
                    layoutParams = LinearLayout.LayoutParams(size, size)
                        .apply { marginEnd = (10 * density).toInt() }
                }
            }
            RowMarker.ICON -> {
                if (option.iconRes == 0) {
                    null
                } else {
                    val disc = (26 * density).toInt()
                    FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(disc, disc)
                            .apply { marginEnd = (10 * density).toInt() }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(0x1FFFFFFF)
                            setStroke((1 * density).toInt().coerceAtLeast(1), 0x2EFFFFFF)
                        }
                        addView(ImageView(this@PlayerActivity).apply {
                            setImageResource(option.iconRes)
                            imageTintList = ColorStateList.valueOf(0xFFE6EAF3.toInt())
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                            setPadding(
                                (6 * density).toInt(), (6 * density).toInt(),
                                (6 * density).toInt(), (6 * density).toInt()
                            )
                        }, FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        ))
                    }
                }
            }
            RowMarker.NONE -> null
        }
    }

    private fun breakableRowText(s: String): String {
        val out = StringBuilder(s.length + 16)
        for (c in s) {
            out.append(c)
            if (c == '.' || c == '/' || c == ':' || c == '?' || c == '&' || c == '=' || c == ';' || c == ',') out.append('\u200B')
        }
        return out.toString()
    }

    private fun serverChip(text: String): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            dpText(8f)
            includeFontPadding = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFC9D2E0.toInt())
            gravity = Gravity.CENTER
            setPadding(
                (7 * density).toInt(), (3 * density).toInt(),
                (7 * density).toInt(), (3 * density).toInt()
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(0x22FFFFFF)
                setStroke((1 * density).toInt().coerceAtLeast(1), 0x59000000)
            }
        }
    }

    private fun serverSizeBadge(text: String): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            dpText(9f)
            includeFontPadding = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(
                (8 * density).toInt(), (3 * density).toInt(),
                (8 * density).toInt(), (3 * density).toInt()
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(0xFFE5484D.toInt())
            }
        }
    }

    private fun serverCard(
        option: GlassOption,
        onClick: (() -> Unit)?,
        titleLines: Int = 2,
        subLines: Int = 3,
        maxIconChips: Int = 4,
        maxTextChips: Int = 6,
        padHdp: Int = 12,
        padVdp: Int = 10,
    ): View {
        val density = resources.displayMetrics.density
        val cardShape = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                if (option.selected) withAlpha(accentMidColor, 0.22f) else 0x14FFFFFF,
                if (option.selected) withAlpha(accentEndColor, 0.16f) else 0x14FFFFFF
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setStroke(
                ((if (option.selected) 1.6f else 1.0f) * density).roundToInt().coerceAtLeast(1),
                if (option.selected) withAlpha(accentMidColor, 0.95f) else 0x59000000
            )
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = onClick != null
            isFocusable = onClick != null
            clipToOutline = true
            if (onClick != null && playerTvRemote()) {
                isFocusableInTouchMode = true
                if (foreground == null) foreground = tvFocusRing()
            }
            setPadding(
                (padHdp * density).toInt(), (padVdp * density).toInt(),
                (padHdp * density).toInt(), (padVdp * density).toInt()
            )
            background = if (onClick == null) cardShape
            else RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), cardShape, cardShape)
        }
        if (!option.topLabel.isNullOrBlank() || !option.badge.isNullOrBlank()) {
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (!option.topLabel.isNullOrBlank()) {
                    addView(TextView(this@PlayerActivity).apply {
                        text = option.topLabel
                        dpText(9.5f)
                        includeFontPadding = false
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(0xFFFF6B6B.toInt())
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                } else {
                    addView(View(this@PlayerActivity), LinearLayout.LayoutParams(0, 1, 1f))
                }
                if (!option.badge.isNullOrBlank()) {
                    addView(serverSizeBadge(option.badge!!), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = (8 * density).toInt() })
                }
                if (option.selected) addView(checkMark())
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (4 * density).toInt() })
        }
        card.addView(TextView(this).apply {
            text = option.label
            dpText(13f)
            includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (option.selected) 0xFFFFFFFF.toInt() else 0xFFDCE3EE.toInt())
            maxLines = titleLines
            ellipsize = TextUtils.TruncateAt.END
        })
        option.sub?.takeIf { it.isNotBlank() }?.let { sub ->
            card.addView(TextView(this).apply {
                text = breakableRowText(sub)
                dpText(10f)
                includeFontPadding = false
                setTextColor(0xFF98A3B5.toInt())
                maxLines = subLines
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (3 * density).toInt() })
        }
        val iconChips = option.chips.filter { ServerMeta.badgeIconRes(it) != 0 }.distinct().take(maxIconChips)
        if (iconChips.isNotEmpty()) {
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                for ((bi, chip) in iconChips.withIndex()) {
                    addView(ImageView(this@PlayerActivity).apply {
                        setImageResource(ServerMeta.badgeIconRes(chip))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        adjustViewBounds = true
                        contentDescription = chip
                    }, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, (20 * density).toInt()
                    ).apply {
                        if (bi > 0) marginStart = (8 * density).toInt()
                    })
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * density).toInt() })
        }
        val chips = option.chips.filter { ServerMeta.badgeIconRes(it) == 0 }.take(maxTextChips)
        if (chips.isNotEmpty()) {
            val rows = ArrayList<LinearLayout>()
            var cur = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            var used = 0
            val maxW = 300
            for (c in chips) {
                val w = c.length * 7 + 18
                if (used > 0 && used + w > maxW) {
                    rows += cur
                    cur = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    used = 0
                }
                cur.addView(serverChip(c), LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (used > 0) marginStart = (6 * density).toInt()
                })
                used += w
            }
            rows += cur
            for ((ri, r) in rows.withIndex()) {
                card.addView(r, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = ((if (ri == 0) 6 else 4) * density).toInt() })
            }
        }
        if (onClick != null) card.setOnClickListener { onClick() }
        return card
    }
    private fun serverRefRow(
        src: PlayerSource,
        selected: Boolean,
        onPlay: () -> Unit,
        onDownload: () -> Unit,
        onExternal: () -> Unit,
    ): View {
        val density = resources.displayMetrics.density
        val phoneBig = !com.hikari.app.tv.TvMode.isTv
        val rowMinDp = if (phoneBig) 64 else 56
        val rowPadVDp = if (phoneBig) 11 else 9
        val titleSp = if (phoneBig) 14f else 13f
        val metaSp = if (phoneBig) 11f else 10.5f
        val glass = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(if (selected) withAlpha(accentMidColor, 0.22f) else 0x14FFFFFF)
            setStroke(
                (1 * density).toInt().coerceAtLeast(1),
                if (selected) withAlpha(accentMidColor, 0.9f) else 0x59000000
            )
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            clipToOutline = true
            if (playerTvRemote()) {
                isFocusableInTouchMode = true
                if (foreground == null) foreground = tvFocusRing()
            }
            minimumHeight = (rowMinDp * density).roundToInt()
            setPadding(
                (10 * density).toInt(), (rowPadVDp * density).toInt(),
                (10 * density).toInt(), (rowPadVDp * density).toInt()
            )
            background = RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), glass, glass)
            setOnClickListener { onPlay() }
        }
        val quality = com.hikari.app.data.ServerMeta.rowQuality(src.name, src.details)
        row.addView(TextView(this).apply {
            text = quality
            dpText(10f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            isSingleLine = true
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(withAlpha(accentMidColor, 0.30f))
                setStroke((1 * density).toInt().coerceAtLeast(1), withAlpha(accentMidColor, 0.7f))
            }
            val vPad = (7 * density).toInt()
            setPadding((4 * density).toInt(), vPad, (4 * density).toInt(), vPad)
        }, LinearLayout.LayoutParams((54 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = (9 * density).toInt()
        })
        var facts = com.hikari.app.data.ServerMeta.enrichedDetails(src.name, src.details, src.url)
        if (quality != "SRC") {
            val segs = facts.split(" • ").toMutableList()
            if (segs.isNotEmpty() && segs[0].equals(quality, ignoreCase = true)) segs.removeAt(0)
            facts = segs.joinToString(" • ")
        }
        val badgeLine = listOfNotNull(
            if (src.isM3u8) "HLS" else null,
            if (src.isMpd) "DASH" else null,
            if (src.isTorrent || src.torrentStream) "TORRENT" else null,
            if (src.subtitles.isNotEmpty()) "SUBS " + src.subtitles.size else null,
        ).joinToString(" · ")
        val metaLine = listOf(badgeLine, facts)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            if (src.providerName.isNotBlank()) {
                addView(TextView(this@PlayerActivity).apply {
                    text = src.providerName
                    dpText(9.5f)
                    includeFontPadding = false
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(0xFFFF6B6B.toInt())
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(TextView(this@PlayerActivity).apply {
                text = serverLabel(src)
                dpText(titleSp)
                includeFontPadding = false
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFFDCE3EE.toInt())
                setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            hostOf(src.url)?.takeIf { it.isNotBlank() }?.let { host ->
                addView(TextView(this@PlayerActivity).apply {
                    text = host
                    dpText(metaSp)
                    includeFontPadding = false
                    setTextColor(0xFF98A3B5.toInt())
                    setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (2 * density).toInt() })
            }
            val allChips = com.hikari.app.data.ServerMeta.chipsOf(src.name, src.details, src.url)
            val iconChips = allChips.filter { com.hikari.app.data.ServerMeta.badgeIconRes(it) != 0 }.distinct().take(5)
            if (iconChips.isNotEmpty()) {
                addView(LinearLayout(this@PlayerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    for ((bi, chip) in iconChips.withIndex()) {
                        addView(ImageView(this@PlayerActivity).apply {
                            setImageResource(com.hikari.app.data.ServerMeta.badgeIconRes(chip))
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            adjustViewBounds = true
                            contentDescription = chip
                        }, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, (18 * density).toInt()
                        ).apply {
                            if (bi > 0) marginStart = (7 * density).toInt()
                        })
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (5 * density).toInt() })
            }
            val textChips = allChips.filter { com.hikari.app.data.ServerMeta.badgeIconRes(it) == 0 }.take(6)
            if (textChips.isNotEmpty()) {
                var cur = LinearLayout(this@PlayerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                var used = 0
                val maxW = 300
                var firstRow = true
                for (c in textChips) {
                    val w = c.length * 7 + 18
                    if (used > 0 && used + w > maxW) {
                        addView(cur, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = ((if (firstRow) 5 else 4) * density).toInt() })
                        firstRow = false
                        cur = LinearLayout(this@PlayerActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        used = 0
                    }
                    cur.addView(serverChip(c), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (used > 0) marginStart = (6 * density).toInt()
                    })
                    used += w
                }
                addView(cur, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = ((if (firstRow) 5 else 4) * density).toInt() })
            }
            if (metaLine.isNotBlank()) {
                addView(TextView(this@PlayerActivity).apply {
                    text = metaLine
                    dpText(metaSp)
                    includeFontPadding = false
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(0xFF98A3B5.toInt())
                    setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
                    maxLines = 10
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (2 * density).toInt() })
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = if (selected) "PLAYING" else "READY"
            dpText(10f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            isSingleLine = true
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(withAlpha(accentMidColor, 0.95f))
            setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = (8 * density).toInt()
            marginEnd = (4 * density).toInt()
        })
        fun iconBtn(iconRes: Int, desc: String, onClick: () -> Unit) {
            row.addView(ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(0xE6FFFFFF.toInt())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                background = ContextCompat.getDrawable(
                    this@PlayerActivity, R.drawable.circle_glass_ripple
                )
                isClickable = true
                if (playerTvRemote()) {
                    isFocusable = true
                    isFocusableInTouchMode = true
                    if (foreground == null) foreground = tvFocusRing()
                }
                val p = (7 * density).toInt()
                setPadding(p, p, p, p)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(
                (36 * density).toInt(), (36 * density).toInt()
            ).apply { marginStart = (4 * density).toInt() })
        }
        iconBtn(R.drawable.ic_download, I18n.t("Download")) {
            onDownload()
        }
        iconBtn(R.drawable.ic_external, I18n.t("Open in browser")) {
            onExternal()
        }
        row.addView(TextView(this).apply {
            text = "▶"
            dpText(13f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(withAlpha(accentStartColor, 0.9f), withAlpha(accentEndColor, 0.95f))
            ).apply { cornerRadius = 999f }
            val hPad = (13 * density).toInt()
            val vPad = (9 * density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            isClickable = true
            if (playerTvRemote()) {
                isFocusable = true
                isFocusableInTouchMode = true
                if (foreground == null) foreground = tvFocusRing()
            }
            setOnClickListener { onPlay() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = (6 * density).toInt() })
        return row
    }

    private fun serverVertRow(
        src: PlayerSource,
        selected: Boolean,
        onPlay: () -> Unit,
        onDownload: () -> Unit,
        onExternal: () -> Unit,
    ): View {
        val quality = com.hikari.app.data.ServerMeta.rowQuality(src.name, src.details)
        var facts = com.hikari.app.data.ServerMeta.enrichedDetails(src.name, src.details, src.url)
        if (quality != "SRC") {
            val segs = facts.split(" • ").toMutableList()
            if (segs.isNotEmpty() && segs[0].equals(quality, ignoreCase = true)) segs.removeAt(0)
            facts = segs.joinToString(" • ")
        }
        val badgeLine = listOfNotNull(
            if (src.isM3u8) "HLS" else null,
            if (src.isMpd) "DASH" else null,
            if (src.isTorrent || src.torrentStream) "TORRENT" else null,
            if (src.subtitles.isNotEmpty()) "SUBS " + src.subtitles.size else null,
        ).joinToString(" · ")
        val hostLine = hostOf(src.url)?.takeIf { it.isNotBlank() }
        val factsLine = listOf(badgeLine, facts)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val metaLine = listOfNotNull(hostLine, factsLine.takeIf { it.isNotBlank() })
            .joinToString("\n")
        val chips = com.hikari.app.data.ServerMeta.chipsOf(src.name, src.details, src.url)
        val size = runCatching {
            com.hikari.app.data.ServerMeta.sizeOf(src.name, src.details)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val card = serverCard(
            GlassOption(
                label = serverLabel(src),
                sub = metaLine.takeIf { it.isNotBlank() },
                badge = size,
                selected = selected,
                labelMaxLines = 2,
                topLabel = src.providerName.takeIf { it.isNotBlank() },
                chips = chips,
            ),
            onClick = { onPlay() },
            titleLines = 3,
            subLines = 6,
            maxIconChips = 6,
            maxTextChips = 10,
            padHdp = 13,
            padVdp = 12,
        )
        card.setOnLongClickListener { onDownload(); true }
        return card
    }

    private fun serverRow(
        src: PlayerSource,
        selected: Boolean,
        onPlay: () -> Unit,
        onDownload: () -> Unit,
        onExternal: () -> Unit,
        horizontal: Boolean = false,
    ): View =
        if (!horizontal && com.hikari.app.player.ServerLayouts.isVertical() && !com.hikari.app.tv.TvMode.isTv) serverVertRow(src, selected, onPlay, onDownload, onExternal)
        else serverRefRow(src, selected, onPlay, onDownload, onExternal)

    private fun glassRow(option: GlassOption, onClick: (() -> Unit)?): View {
        if (option.labelMaxLines >= 3) return serverCard(option, onClick)
        val density = resources.displayMetrics.density
        val tvMenu = PlayerSkins.normalize(skin) == PlayerSkins.TV && playerTvRemote()
        val tvServerCard = tvMenu && tvPanelsEnabled && option.labelMaxLines >= 3
        val testingRow = PlayerSkins.normalize(skin) == PlayerSkins.TESTING
        val rowShape = if (testingRow) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                if (option.selected) {
                    setColor(0xFF5A3D1E.toInt())
                    setStroke((1.2f * density).roundToInt().coerceAtLeast(1), 0xFFE8A33D.toInt())
                } else {
                    setColor(0xFF232328.toInt())
                }
            }
        } else if (tvServerCard) {
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    if (option.selected) withAlpha(accentMidColor, 0.22f) else 0x201A2430,
                    if (option.selected) withAlpha(accentEndColor, 0.16f) else 0x14141D28
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setStroke(
                    ((if (option.selected) 1.6f else 1.0f) * density).roundToInt().coerceAtLeast(1),
                    if (option.selected) withAlpha(accentMidColor, 0.95f) else 0x38FFFFFF
                )
            }
        } else if (tvMenu) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(if (option.selected) withAlpha(accentMidColor, 0.18f) else 0x00000000)
                if (option.selected) {
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), 0x30FFFFFF)
                }
            }
        } else if (option.selected) {
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(withAlpha(accentStartColor, 0.30f), withAlpha(accentEndColor, 0.34f))
            ).apply {
                cornerRadius = 999f
                setStroke(
                    (1.5f * density).roundToInt().coerceAtLeast(1),
                    withAlpha(accentMidColor, 0.85f)
                )
            }
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(0x14FFFFFF.toInt())
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = onClick != null
            isFocusable = onClick != null
            clipToOutline = true
            if (onClick != null && playerTvRemote()) {
                isFocusableInTouchMode = true
                if (foreground == null) foreground = tvFocusRing()
            }
            val card = tvMenu && tvPanelsEnabled && option.labelMaxLines >= 3
            if (card) minimumHeight = (74 * density).roundToInt()
            setPadding(
                ((if (card) 16 else 10) * density).toInt(),
                ((if (card) 12 else 6) * density).toInt(),
                ((if (card) 16 else 10) * density).toInt(),
                ((if (card) 12 else 6) * density).toInt()
            )
            background = if (onClick == null) rowShape
            else RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), rowShape, rowShape)
        }
        rowMarker(option)?.let { row.addView(it) }
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@PlayerActivity).apply {
                text = option.label
                dpText(if (tvMenu && tvPanelsEnabled && option.labelMaxLines >= 3) 14.5f else 11.5f)
                maxLines = if (option.labelMaxLines >= 3) 6 else option.labelMaxLines
                if (option.labelMaxLines >= 3) breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
                ellipsize = if (option.labelMaxLines >= 3) null else TextUtils.TruncateAt.END
                includeFontPadding = false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (option.selected || testingRow) 0xFFFFFFFF.toInt() else 0xFFDCE3EE.toInt())
            })
            option.sub?.takeIf { it.isNotBlank() }?.let { sub ->
                addView(TextView(this@PlayerActivity).apply {
                    text = if (option.labelMaxLines >= 3) breakableRowText(sub) else sub
                    dpText(if (tvMenu && tvPanelsEnabled && option.labelMaxLines >= 3) 10.5f else 9f)
                    maxLines = if (option.labelMaxLines >= 3) 8 else 2
                    if (option.labelMaxLines >= 3) breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
                    ellipsize = if (option.labelMaxLines >= 3) null else TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setTextColor(0xFF98A3B5.toInt())
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (1 * density).toInt() })
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        option.badge?.takeIf { it.isNotBlank() }?.let { badge ->
            row.addView(glassPill(badge), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (7 * density).toInt() })
        }
        if (option.selected) {
            row.addView(checkMark())
        } else if (option.chevron) {
            row.addView(TextView(this).apply {
                text = "\u203A"
                dpText(13f)
                includeFontPadding = false
                setTextColor(0xFF7E8AA0.toInt())
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (5 * density).toInt() })
        }
        if (onClick != null) row.setOnClickListener { onClick() }
        return row
    }

    private fun optionList(): LinearLayout {
        val density = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val tvMenu = PlayerSkins.normalize(skin) == PlayerSkins.TV && playerTvRemote()
            setPadding(
                ((if (tvMenu) 12 else 8) * density).toInt(),
                ((if (tvMenu) 6 else 4) * density).toInt(),
                ((if (tvMenu) 12 else 8) * density).toInt(),
                ((if (tvMenu) 6 else 2) * density).toInt()
            )
        }
    }

    private fun addOptionRow(list: LinearLayout, option: GlassOption, onClick: (() -> Unit)?) {
        val density = resources.displayMetrics.density
        list.addView(
            glassRow(option, onClick),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = if (option.labelMaxLines >= 3 ||
                    (PlayerSkins.normalize(skin) == PlayerSkins.TV && playerTvRemote())) {
                    (6 * density).toInt()
                } else {
                    (3 * density).toInt()
                }
            }
        )
    }

    private fun addOptionRow(list: LinearLayout, label: String, selected: Boolean, onClick: (() -> Unit)?) {
        addOptionRow(list, GlassOption(label, selected = selected), onClick)
    }

    private fun windowSize(): Point {
        val density = resources.displayMetrics.density
        val size = Point()
        val decor = window?.decorView
        if (decor != null && decor.width > 0 && decor.height > 0) {
            size.set(decor.width, decor.height)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
            size.set(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(size)
        }
        val cfgW = (resources.configuration.screenWidthDp * density).toInt()
        val cfgH = (resources.configuration.screenHeightDp * density).toInt()
        val cfgMatches = if (size.x >= size.y) {
            if (cfgW >= cfgH) Pair(cfgW, cfgH) else Pair(cfgH, cfgW)
        } else {
            if (cfgW <= cfgH) Pair(cfgW, cfgH) else Pair(cfgH, cfgW)
        }
        if (cfgMatches.first > 0 && cfgMatches.first < size.x) size.x = cfgMatches.first
        if (cfgMatches.second > 0 && cfgMatches.second < size.y) size.y = cfgMatches.second
        return size
    }

    private fun verticalScrollerOf(v: View): ScrollView? {
        var p: ViewParent? = v.parent
        while (p != null) {
            if (p is ScrollView) return p
            p = (p as? View)?.parent
        }
        return null
    }

    private fun sidewaysStrip(child: View): SidewaysScrollView =
        SidewaysScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            isFillViewport = false
            clipToPadding = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(child, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }

    private val glassHaloPx: Int
        get() = (26 * resources.displayMetrics.density).toInt()

    private fun presentGlass(
        dialog: Dialog,
        title: String,
        content: View,
        preferredHeightDp: Float,
        hint: String? = null,
        iconRes: Int = 0,
        cancelable: Boolean = true,
        rowHosts: List<ViewGroup> = emptyList(),
        headerActions: List<Pair<Int, () -> Unit>> = emptyList(),
        fillFractionX: Float = 0f,
        fillFractionY: Float = 0f,
        edgeToEdge: Boolean = false,
        tightHalo: Boolean = false,
        dimAmount: Float = 0.65f,
        artUrl: Any? = null,
        titleSizeSp: Float = 0f,
        headerView: View? = null,
        footerView: View? = null,
        ghostPanel: Boolean = false,
        centered: Boolean = false,
    ): TextView? {
        val density = resources.displayMetrics.density
        val testingPanels = PlayerSkins.normalize(skin) == PlayerSkins.TESTING
        val sideTvPanel = tvPanelsEnabled && !testingPanels
        val tvSheet = (PlayerSkins.normalize(skin) == PlayerSkins.TV || sideTvPanel)
        val panelSkin = when {
            testingPanels -> PlayerSkins.TESTING
            sideTvPanel -> PlayerSkins.TV
            else -> skin
        }
        val flatPanel = PlayerSkins.isFlat(panelSkin)
        val halo = if (tightHalo) (6 * density).toInt()
        else if (flatPanel) (10 * density).toInt() else glassHaloPx
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val hintView = (hint?.takeIf { it.isNotBlank() } ?: title.takeIf { it.isNotBlank() })
            ?.let { line ->
                TextView(this).apply {
                    text = line
                    dpText(if (fillFractionY > 0.9f) 8.5f else 10f)
                    includeFontPadding = false
                    maxLines = if (fillFractionY > 0.9f) 2 else 4
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(0xFF9AA5B5.toInt())
                }
            }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(halo + (8 * density).toInt(), 0, halo, 0)
            if (hintView != null) {
                if (iconRes != 0) {
                    addView(ImageView(this@PlayerActivity).apply {
                        setImageResource(iconRes)
                        imageTintList = ColorStateList.valueOf(withAlpha(accentMidColor, 0.95f))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    }, LinearLayout.LayoutParams(
                        (13 * density).toInt(), (13 * density).toInt()
                    ).apply { marginEnd = (6 * density).toInt() })
                }
                if (tvSheet) {
                    val titleStack = LinearLayout(this@PlayerActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        if (title.isNotBlank()) addView(TextView(this@PlayerActivity).apply {
                            text = title
                            dpText(if (titleSizeSp > 0f) titleSizeSp else 24f)
                            includeFontPadding = false
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                            setTextColor(0xFFFFFFFF.toInt())
                        })
                        if (!hint.isNullOrBlank()) {
                            addView(hintView, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = (5 * density).toInt() })
                        }
                    }
                    addView(titleStack, LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginEnd = (16 * density).toInt() })
                } else {
                    addView(hintView, LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginEnd = (8 * density).toInt() })
                }
            } else {
                addView(View(this@PlayerActivity), LinearLayout.LayoutParams(0, 1, 1f))
            }
            headerActions.forEach { (icon, onClick) ->
                addView(ImageView(this@PlayerActivity).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(0xE6FFFFFF.toInt())
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    background = ContextCompat.getDrawable(
                        this@PlayerActivity, R.drawable.circle_glass_ripple
                    )
                    isClickable = true
                    setPadding(
                        (5 * density).toInt(), (5 * density).toInt(),
                        (5 * density).toInt(), (5 * density).toInt()
                    )
                    setOnClickListener { onClick() }
                }, LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt())
                    .apply { marginEnd = (4 * density).toInt() })
            }
            if (playerTvRemote() && cancelable) {
                addView(TextView(this@PlayerActivity).apply {
                    text = "‹ " + I18n.t("Back")
                    dpText(if (tvSheet) 11f else 10f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setTextColor(0xE6FFFFFF.toInt())
                    background = ContextCompat.getDrawable(
                        this@PlayerActivity, R.drawable.circle_glass_ripple
                    )
                    val pad = (7 * density).toInt()
                    setPadding(pad, (4 * density).toInt(), pad, (4 * density).toInt())
                    isClickable = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    if (foreground == null) foreground = tvFocusRing()
                    setOnClickListener { dialog.dismiss() }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, (24 * density).toInt()
                ).apply { marginEnd = (4 * density).toInt() })
            }
            if (cancelable) {
                addView(TextView(this@PlayerActivity).apply {
                    text = "\u2715"
                    dpText(12f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(0xE6FFFFFF.toInt())
                    background = ContextCompat.getDrawable(
                        this@PlayerActivity, R.drawable.circle_glass_ripple
                    )
                    isClickable = true
                    setOnClickListener { dialog.dismiss() }
                }, LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt()))
            }
        }
        root.addView(headerRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        headerView?.let {
            root.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val scroll = ScrollView(this).apply {
            addView(content)
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val panel = CurvedGlassPanel(this).apply {
            haloPx = halo.toFloat()
            startColor = accentStartColor
            midColor = accentMidColor
            endColor = accentEndColor
            applySkin(panelSkin)
            if (!ghostPanel) rowHosts.forEach { bendHost(it) }
            if (!ghostPanel) (content as? ViewGroup)?.let { bendLoose(it) }
        }
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> if (!ghostPanel) panel.rebend() }

        val win = windowSize()
        fun panelWidthFor(w: Point): Int = (if (fillFractionX > 0f) {
            (w.x * fillFractionX).toInt()
        } else {
            minOf(
                (w.x * if (flatPanel) 0.97f else 0.95f).toInt(),
                (w.y * if (flatPanel) 0.97f else 0.93f).toInt(),
                (560 * density).toInt(),
            )
        }).let { base ->
            if (edgeToEdge) base.coerceAtLeast(w.x - 2 * halo).coerceAtMost(w.x)
            else base.coerceAtMost(w.x - 2 * halo - (8 * density).toInt())
                .coerceAtLeast((140 * density).toInt())
        }
        val panelW = if (tvSheet && !centered) {
            val requestedFraction = if (fillFractionX > 0f) fillFractionX
            else if (sideTvPanel) 0.62f else 0.70f
            (win.x * requestedFraction.coerceIn(0.50f, if (edgeToEdge) 1f else 0.94f)).toInt()
                .coerceAtMost(win.x - 2 * halo - (if (edgeToEdge) 0 else (18 * density).toInt()))
        } else {
            panelWidthFor(win)
        }

       fun headerHeightFor(width: Int): Int {
            if (root.childCount == 0) return 0
            val spec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
            headerRow.measure(spec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            var h = headerRow.measuredHeight
            val hv = headerView
            if (hv != null) {
                hv.measure(spec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                h += hv.measuredHeight
            }
            return h
        }

        val footerReserve = if (footerView != null) (72 * density).toInt() else 0
        fun roomFor(winNow: Point, width: Int): Int =
            (winNow.y - headerHeightFor(width + 2 * halo) -
                footerReserve -
                (if (edgeToEdge) halo else 2 * halo) -
                ((if (edgeToEdge) 4 else 8) * density).toInt())
                .coerceAtLeast((110 * density).toInt())

        val room = roomFor(win, panelW)
        val minPanel = (110 * density).toInt()
        val panelH = if (tvSheet) {
            val sideHeight = if (win.x < win.y) 0.82f else 0.90f
            (win.y * if (sideTvPanel) sideHeight else 0.84f).toInt().coerceIn(minPanel, room)
        } else if (fillFractionY > 0f) {
            (win.y * fillFractionY).toInt().coerceIn(minPanel, room)
        } else {
            (preferredHeightDp * density).toInt().coerceIn(minPanel, room)
        }
            if (ghostPanel) {
                (scroll.parent as? ViewGroup)?.removeView(scroll)
                root.addView(scroll, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, panelH
                ))
            } else {
            root.addView(panel, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, panelH + 2 * halo
            ))
        }
        footerView?.let {
            root.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        dialog.setContentView(
            if (artUrl == null || (artUrl is String && artUrl.isBlank())) root else android.widget.FrameLayout(this).apply {
                addView(android.widget.ImageView(this@PlayerActivity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    tag = "glassArtView"
                    val artModel = artUrl
                    runCatching { load(artModel) }
                }, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                ))
                addView(android.view.View(this@PlayerActivity).apply {
                    background = if (ghostPanel) GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0xB3000000.toInt(), 0x26000000.toInt(), 0xB3000000.toInt())
                    ) else GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0xD9000000.toInt(), 0x55000000.toInt(), 0xD9000000.toInt())
                    )
                }, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                ))
                addView(root, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                ))
            },
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        com.hikari.app.ui.AppFonts.applyToViewTree(root, com.hikari.app.ui.AppFonts.appTypeface(this))
        dialog.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(cancelable)
        dialog.setCancelable(cancelable)
        if (isFinishing || isDestroyed) return null
        if (runCatching { dialog.show() }.isFailure) return null
        val wasControllerVisible = controllerVisible
        runCatching { playerView?.hideController() }
        val topBarView = findViewById<View>(R.id.player_top_bar)
        val wasTopBarVisible = topBarView?.visibility == View.VISIBLE
        topBarView?.visibility = View.GONE
        dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                if (wasControllerVisible) runCatching { playerView?.showController() }
                if (wasTopBarVisible) topBarView?.visibility = View.VISIBLE
            }
        })
        dialog.window?.apply {
            setLayout(if (edgeToEdge) panelW else panelW + 2 * halo, WindowManager.LayoutParams.WRAP_CONTENT)
            val sourcesFullPage = edgeToEdge && ghostPanel
            if (tvSheet && !sourcesFullPage && !centered) {
                setGravity(
                    if (sideTvPanel) Gravity.START or Gravity.CENTER_VERTICAL
                    else Gravity.END or Gravity.CENTER_VERTICAL
                )
            } else setGravity(Gravity.CENTER)
            setDimAmount(if (tvSheet && !centered) 0.50f else dimAmount)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        if (tvSheet && !centered) {
            dialog.window?.decorView?.translationX = if (sideTvPanel) (-12 * density) else (22 * density)
            dialog.window?.decorView?.alpha = 0f
            dialog.window?.decorView?.animate()
                ?.translationX(0f)
                ?.alpha(1f)
                ?.setDuration(180L)
                ?.start()
        }

        if (playerTvRemote()) {
            dialog.window?.decorView?.post {
                val decor = dialog.window?.decorView ?: return@post
                decor.tvFocusableTree()
                (decor as? ViewGroup)?.let { wireTvFocus(it) }
                (findFirstFocusable(scroll) ?: findFirstFocusable(decor))?.requestFocus()
            }
            val rewalk = object : android.view.ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: android.view.View, child: android.view.View) {
                    runCatching {
                        child.tvFocusableTree()
                        (child as? ViewGroup)?.let { wireTvFocus(it) }
                        wireTvFocus(scroll)
                    }
                }
                override fun onChildViewRemoved(parent: android.view.View, child: android.view.View) {}
            }
            runCatching {
                (scroll as? android.view.ViewGroup)?.setOnHierarchyChangeListener(rewalk)
                rowHosts.forEach { host ->
                    runCatching { host.setOnHierarchyChangeListener(rewalk) }
                }
            }
        }

        val panelLp = panel.layoutParams as? LinearLayout.LayoutParams
        var appliedSil = -1
        fun fitToContent() {
            if (panelLp == null) return
            if (fillFractionY > 0f) return
            val innerW = if (flatPanel) {
                panel.width - panel.paddingLeft - panel.paddingRight
            } else {
                panel.width - 2 * halo
            }
            if (innerW <= 0 || panel.height - 2 * halo <= 0) return
            content.measure(
                View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val contentH = content.measuredHeight
            if (contentH <= 0) return
            val wanted = contentH + scroll.paddingTop + scroll.paddingBottom +
                (panel.paddingTop - halo).coerceAtLeast(0) +
                (panel.paddingBottom - halo).coerceAtLeast(0)
            val sil = wanted.coerceIn(
                minPanel,
                roomFor(windowSize(), (panel.width - 2 * halo).coerceAtLeast(0)),
            )
            if (sil == appliedSil) return
            appliedSil = sil
            panelLp.height = sil + 2 * halo
            panel.layoutParams = panelLp
        }
        fun clampPanelToRoom() {
            if (panelLp == null) return
            val h = panelLp.height
            if (h <= 0) return
            val maxSil = roomFor(windowSize(), (panel.width - 2 * halo).coerceAtLeast(0))
            val maxH = maxSil + 2 * halo
            if (maxH > 0 && h > maxH) {
                panelLp.height = maxH
                panel.layoutParams = panelLp
            }
        }
        scroll.post { clampPanelToRoom(); fitToContent() }
        scroll.postDelayed({ clampPanelToRoom(); fitToContent() }, 300)
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitToContent() }

        var lastWinW = win.x
        var lastWinH = win.y
        fun refitToWindow() {
            val now = windowSize()
            if (now.x == lastWinW && now.y == lastWinH) return
            lastWinW = now.x
            lastWinH = now.y
            val w = if (tvSheet && !centered) {
                (now.x * (if (fillFractionX > 0f) fillFractionX else if (sideTvPanel) 0.62f else 0.70f).coerceIn(0.50f, if (edgeToEdge) 1f else 0.94f)).toInt().coerceAtMost(now.x - 2 * halo - (if (edgeToEdge) 0 else (18 * density).toInt()))
            } else {
                panelWidthFor(now)
            }
            runCatching {
                dialog.window?.setLayout(
                    w + 2 * halo, WindowManager.LayoutParams.WRAP_CONTENT
                )
            }
            appliedSil = -1
            scroll.post { clampPanelToRoom(); fitToContent() }
        }
        window?.decorView?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            refitToWindow()
        }
        return hintView
    }

    private fun showGlassMenu(
        title: String,
        options: List<GlassOption>,
        hint: String? = null,
        iconRes: Int = 0,
        message: String? = null,
        cancelable: Boolean = true,
        onDialog: ((Dialog) -> Unit)? = null,
        onHint: ((TextView) -> Unit)? = null,
        onPick: (Int) -> Unit,
    ): Dialog {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (!message.isNullOrBlank()) {
            content.addView(TextView(this).apply {
                text = message
                dpText(10.5f)
                includeFontPadding = false
                setLineSpacing(3f * density, 1f)
                setTextColor(0xFF9AA5B5.toInt())
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(
                    (11.5f * density).toInt(), (5 * density).toInt(),
                    (11.5f * density).toInt(), (2 * density).toInt()
                )
            })
        }
        val list = optionList()
        list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight,
            list.paddingBottom + (12 * density).roundToInt())
        options.forEachIndexed { i, option ->
            addOptionRow(list, option) {
                dialog.dismiss()
                onPick(i)
            }
        }
        content.addView(list, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        onDialog?.invoke(dialog)
        val height = options.sumOf { if (it.sub.isNullOrBlank()) 40.0 else 56.0 }.toFloat() +
            options.size * 3f + 12f +
            (if (!message.isNullOrBlank()) 40f else 0f)
        val hintView = presentGlass(dialog, title, content, height, hint, iconRes, cancelable, rowHosts = listOf(list))
        if (hintView != null) onHint?.invoke(hintView)
        return dialog
    }

    private fun showGlassProgress(
        title: String,
        message: String,
        cancelable: Boolean,
        onCancel: (() -> Unit)? = null,
    ): Dialog {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val halo = if (PlayerSkins.isFlat(skin)) (10 * density).toInt() else glassHaloPx
        val panel = CurvedGlassPanel(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            haloPx = halo.toFloat()
            startColor = accentStartColor
            midColor = accentMidColor
            endColor = accentEndColor
            applySkin(skin)
        }
        panel.addView(ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(accentMidColor)
        }, LinearLayout.LayoutParams((34 * density).toInt(), (34 * density).toInt()))
        panel.addView(TextView(this).apply {
            text = title
            dpText(14f)
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (18 * density).toInt() })
        panel.addView(TextView(this).apply {
            text = message
            dpText(11f)
            includeFontPadding = false
            setTextColor(0xFF9AA5B5.toInt())
            gravity = Gravity.CENTER
            setLineSpacing(3f * density, 1f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (8 * density).toInt() })
        val win = windowSize()
        val w = minOf(
            (win.x * 0.62f).toInt(),
            (win.y * 0.6f).toInt(),
            (300 * density).toInt(),
        ).coerceAtMost(win.x - 2 * halo - (8 * density).toInt())
            .coerceAtLeast((140 * density).toInt())
        dialog.setContentView(
            panel,
            ViewGroup.LayoutParams(w + 2 * halo, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        com.hikari.app.ui.AppFonts.applyToViewTree(panel, com.hikari.app.ui.AppFonts.appTypeface(this))
        dialog.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(cancelable)
        if (onCancel != null) dialog.setOnCancelListener { onCancel() }
        if (isFinishing || isDestroyed) return dialog
        runCatching { dialog.show() }
        dialog.window?.apply {
            setLayout(w + 2 * halo, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.55f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        return dialog
    }

    private fun showEpisodesDialog() {
        val item = favouriteItem ?: return
        val repo = contentRepo
        Toast.makeText(this, I18n.t("Loading episodes…"), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val eps = runCatching { repo.episodesFor(item) }.getOrNull().orEmpty()
            if (eps.isEmpty()) {
                Toast.makeText(this@PlayerActivity, I18n.t("No episode list available"), Toast.LENGTH_SHORT).show()
                return@launch
            }
            playerEpisodes = eps
            showEpisodeThumbPanel(item, eps)
        }
    }

    private fun showEpisodeThumbPanel(item: AppMediaItem, eps: List<Episode>) {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val liveId = liveEpisode?.id ?: historyEntry?.episodeId
        val liveNumber = liveEpisode?.number ?: historyEntry?.episodeNumber
        fun isCurrent(ep: Episode): Boolean = if (liveId != null) {
            (liveId.isNotBlank() && ep.id == liveId && ep.number == liveNumber) ||
                (liveId.isBlank() && ep.number == liveNumber)
        } else {
            ep.id == historyEntry?.episodeId
        }
        fun isThumbTmdb(u: String?) = u?.contains("image.tmdb.org") == true
        val titleArts = listOfNotNull(
            item.backdropUrl?.takeIf { it.isNotBlank() },
            item.posterUrl?.takeIf { it.isNotBlank() },
            historyEntry?.posterUrl?.takeIf { it.isNotBlank() },
        ).sortedBy { if (isThumbTmdb(it)) 1 else 0 }
        val fallbackPoster = titleArts.firstOrNull()
        val seasons = eps.map { it.season }.distinct()
        val title = if (seasons.size == 1 && seasons[0] > 0) {
            I18n.t("Season") + " " + seasons[0]
        } else {
            I18n.t("Episodes")
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val thumbW = (132 * density).toInt()
        val thumbH = (thumbW * 9f / 16f).toInt()
        fun thumbRow(ep: Episode): View {
            val selected = isCurrent(ep)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    if (selected) {
                        setColor(withAlpha(accentMidColor, 0.22f))
                        setStroke(
                            (1.5f * density).roundToInt().coerceAtLeast(1),
                            withAlpha(accentMidColor, 0.9f)
                        )
                    } else {
                        setColor(0x14FFFFFF.toInt())
                    }
                }
                val pad = (8 * density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            val frame = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(0xFF10141B.toInt())
                }
            }
            row.addView(frame, LinearLayout.LayoutParams(thumbW, thumbH))
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            frame.addView(
                iv, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            val epStill = ep.image?.takeIf { it.isNotBlank() }
            frame.addView(TextView(this).apply {
                text = if (ep.season > 0 && ep.number > 0) "S" + ep.season + " E" + ep.number else ("Episode " + ep.number).takeIf { ep.number > 0 } ?: "Episode"
                dpText(13f)
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(0xFF9AA5B5.toInt())
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            frame.bringChildToFront(iv)
            val still = epStill ?: titleArts.firstOrNull() ?: fallbackPoster
            fun loadThumb(attempt: Int) {
                if (still.isNullOrBlank()) return
                if (attempt > 0 && !iv.isAttachedToWindow) return
                runCatching {
                    val errUrl = (titleArts + listOfNotNull(epStill))
                        .firstOrNull { it != still && it.isNotBlank() }
                    val base = (PosterLoader.cellModel(still, thumbW, thumbH)
                        ?: PosterLoader.model(still))?.let {
                        (it as? ImageRequest)?.newBuilder()
                            ?: ImageRequest.Builder(this@PlayerActivity).data(it)
                    } ?: return@runCatching
                    base.listener(onError = { _, _ ->
                        if (attempt < 2) {
                            iv.postDelayed({ loadThumb(attempt + 1) }, 1500)
                        } else if (errUrl != null) {
                            iv.load(PosterLoader.cellModel(errUrl, thumbW, thumbH)
                                ?: PosterLoader.model(errUrl))
                        }
                    })
                    iv.load(base.build())
                }
            }
            loadThumb(0)
            frame.addView(
                TextView(this).apply {
                    text = "▶"
                    dpText(11f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x99000000.toInt())
                    }
                }, FrameLayout.LayoutParams(
                    (30 * density).toInt(), (30 * density).toInt(), Gravity.CENTER
                )
            )
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                col, LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = (10 * density).toInt() }
            )
            val number = when {
                ep.season > 1 && ep.number > 0 -> "S" + ep.season + " E" + ep.number
                ep.number > 0 -> "Episode " + ep.number
                else -> "Episode"
            }
            col.addView(TextView(this).apply {
                text = number
                dpText(13f)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
            })
            val named = episodeNameSuffix(ep.name).removePrefix(" · ")
            if (named.isNotEmpty()) {
                col.addView(TextView(this).apply {
                    text = named
                    dpText(11.5f)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(0xFFE8EDF4.toInt())
                })
            }
            val metaBits = buildList {
                ep.rating?.takeIf { it > 0 }?.let {
                    add("★ " + String.format(java.util.Locale.US, "%.1f", it))
                }
                ep.runtime?.takeIf { it > 0 }?.let { add("" + it + "m") }
                ep.released?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
            val sub = ep.overview?.trim()?.takeIf { it.isNotEmpty() }
                ?: metaBits.takeIf { it.isNotEmpty() }
            if (sub != null) {
                col.addView(TextView(this).apply {
                    text = sub
                    dpText(10.5f)
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(0xFF9AA5B5.toInt())
                })
            }
            if (selected) {
                row.addView(
                    checkMark(), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            row.setOnClickListener {
                dialog.dismiss()
                switchToEpisode(ep)
            }
            return row
        }
        val orderedSeasons = (seasons.filter { it > 0 }.sorted() + seasons.filter { it <= 0 }.sorted())
        for (season in orderedSeasons) {
            val list = eps.filter { it.season == season }.sortedBy { it.number }
            if (seasons.size > 1) {
                content.addView(TextView(this).apply {
                    text = if (season > 0) I18n.t("Season") + " " + season else I18n.t("Specials")
                    dpText(12f)
                    includeFontPadding = false
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(0xFF9AA5B5.toInt())
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (if (content.childCount == 0) 2f else 10 * density).toInt()
                    bottomMargin = (4 * density).toInt()
                })
            }
            for (ep in list) {
                content.addView(
                    thumbRow(ep), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * density).toInt() }
                )
            }
        }
        presentGlass(
            dialog,
            title,
            content,
            480f,
            hint = I18n.t("Switching keeps you inside the player."),
            iconRes = R.drawable.ic_episodes,
            rowHosts = listOf(content),
            fillFractionX = 0.9f,
            fillFractionY = 0.82f,
        )
    }

    private fun showChannelsDialog() {
        if (!originProviderId.startsWith(com.hikari.app.iptv.LiveTvEngine.PROVIDER_PREFIX)) return
        Toast.makeText(this, I18n.t("Loading channels…"), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val data = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.hikari.app.iptv.LiveTvEngine.init(this@PlayerActivity)
                    val key = historyEntry?.mediaId?.removePrefix("ch:")?.takeIf {
                        historyEntry?.mediaId?.startsWith("ch:") == true
                    }
                    val current = key?.let { com.hikari.app.iptv.LiveTvEngine.channelByKey(it) }
                    val allGroups = com.hikari.app.iptv.LiveTvEngine.groupsOf(null)
                    val startGroup = current?.let { ch ->
                        allGroups.firstOrNull { it.id == ch.groupId }
                    } ?: allGroups.firstOrNull { it.id == com.hikari.app.iptv.LiveChannelGroup.ALL }
                    val startChannels = startGroup?.let {
                        com.hikari.app.iptv.LiveTvEngine.channelsInGroup(it, null).take(800)
                    }.orEmpty()
                    ChannelsData(current?.key, allGroups, startGroup, startChannels)
                }.getOrElse {
                    com.hikari.app.data.Logs.logError("Player", "channels drawer failed", it)
                    null
                }
            }
            if (data == null) {
                Toast.makeText(this@PlayerActivity, I18n.t("No channels here yet"), Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (data.groups.isEmpty() || data.startChannels.isEmpty()) {
                Toast.makeText(this@PlayerActivity, I18n.t("No channels in this group"), Toast.LENGTH_SHORT).show()
                return@launch
            }
            showGlassMenu(
                I18n.t("Channels") + (data.startGroup?.let { " · " + it.title } ?: ""),
                (listOf(
                    GlassOption(
                        label = I18n.t("All groups…"),
                        badge = data.groups.size.toString(),
                        iconRes = R.drawable.ic_channels,
                        chevron = true,
                    )
                ) + data.startChannels.map { ch ->
                    GlassOption(
                        label = (if (ch.number > 0) ch.number.toString() + "  " else "") + ch.name,
                        sub = ch.group.takeIf { it.isNotBlank() },
                        selected = ch.key == data.currentKey,
                        labelMaxLines = 2,
                    )
                }),
                hint = I18n.t("Switching restarts playback on the new channel.") +
                    if ((data.startGroup?.count ?: 0) > data.startChannels.size) {
                        " " + I18n.t("Showing %s of %s — narrow it from Live TV search.")
                            .replaceFirst("%s", data.startChannels.size.toString())
                            .replaceFirst("%s", (data.startGroup?.count ?: 0).toString())
                    } else "",
                iconRes = R.drawable.ic_channels,
            ) { which ->
                if (which == 0) {
                    showChannelGroupsMenu(data)
                    return@showGlassMenu
                }
                val pick = data.startChannels.getOrNull(which - 1) ?: return@showGlassMenu
                if (pick.key == data.currentKey) return@showGlassMenu
                switchToChannel(pick)
            }
        }
    }

    private data class ChannelsData(
        val currentKey: String?,
        val groups: List<com.hikari.app.iptv.LiveChannelGroup>,
        val startGroup: com.hikari.app.iptv.LiveChannelGroup?,
        val startChannels: List<com.hikari.app.iptv.LiveChannel>,
    )

    private fun showChannelGroupsMenu(data: ChannelsData) {
        showGlassMenu(
            I18n.t("Groups"),
            data.groups.take(300).map { g ->
                GlassOption(
                    label = g.title,
                    badge = g.count.toString(),
                    selected = g.id == data.startGroup?.id,
                    chevron = true,
                    labelMaxLines = 2,
                )
            },
            hint = I18n.t("Pick a group, then a channel."),
            iconRes = R.drawable.ic_channels,
        ) { which ->
            val group = data.groups.take(300).getOrNull(which) ?: return@showGlassMenu
            Toast.makeText(this, I18n.t("Loading channels…"), Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val list = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.hikari.app.iptv.LiveTvEngine.channelsInGroup(group, null).take(800) }
                        .getOrDefault(emptyList())
                }
                if (list.isEmpty()) {
                    Toast.makeText(this@PlayerActivity, I18n.t("No channels in this group"), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                showGlassMenu(
                    I18n.t("Channels") + " · " + group.title,
                    list.map { ch ->
                        GlassOption(
                            label = (if (ch.number > 0) ch.number.toString() + "  " else "") + ch.name,
                            sub = ch.group.takeIf { it.isNotBlank() },
                            selected = ch.key == data.currentKey,
                            labelMaxLines = 2,
                        )
                    },
                    iconRes = R.drawable.ic_channels,
                ) { pick ->
                    list.getOrNull(pick)?.let { switchToChannel(it) }
                }
            }
        }
    }

    private fun switchToChannel(channel: com.hikari.app.iptv.LiveChannel) {
        lifecycleScope.launch {
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.hikari.app.iptv.LiveTvPlayback.playChannel(this@PlayerActivity, channel)
                }.getOrDefault(false)
            }
            if (ok) finish()
            else Toast.makeText(this@PlayerActivity, I18n.t("Nothing playable here yet"), Toast.LENGTH_LONG).show()
        }
    }

    private fun switchToEpisode(ep: Episode, fromAutoplay: Boolean = false) {
        val item = favouriteItem ?: return
        val repo = contentRepo
        val gen = ++episodeSwitchGen
        val switchOldEp = liveEpisode
        liveEpisode = ep
        autoplayRunning = fromAutoplay
        var cancelled = false
        var settled = false
        var dialog: Dialog? = null
        fun dismissDialog() {
            settled = true
            dialog?.let { runCatching { it.dismiss() } }
            dialog = null
        }
        val switchArmed = !fromAutoplay
        fun runSearch(originOnly: Boolean) {
            lifecycleScope.launch {
            val fast = withTimeoutOrNull(45_000L) {
                runCatching { repo.originStreams(item, ep) }.getOrDefault(emptyList())
            }.orEmpty()
            if (gen != episodeSwitchGen || cancelled) {
                dismissDialog()
                if (gen == episodeSwitchGen) autoplayRunning = false
                return@launch
            }
            if (fast.isNotEmpty()) {
                dismissDialog()
                adoptEpisodeStreams(item, ep, fast.map { it.toPlayerSource() }, fromAutoplay)
                if (!originOnly) {
                    lifecycleScope.launch {
                    val full = runCatching {
                        repo.streamsFor(item, ep) { prog ->
                            if (gen == episodeSwitchGen) {
                                withContext(Dispatchers.Main) { appendSources(prog) }
                            }
                        }
                    }.getOrNull().orEmpty()
                    if (gen == episodeSwitchGen) {
                        withContext(Dispatchers.Main) { appendSources(full) }
                        autoplayRunning = false
                    }
                    }
                }
                return@launch
            }
            if (!fromAutoplay && !switchArmed && dialog == null && !cancelled) {
                dialog = showGlassProgress(
                    "Loading episode",
                    "Finding servers for this episode…",
                    cancelable = true,
                ) { cancelled = true }
            }
            val streams = if (originOnly) emptyList() else withTimeoutOrNull(90_000L) {
                runCatching {
                    repo.streamsFor(item, ep) { prog ->
                        if (gen == episodeSwitchGen) {
                            withContext(Dispatchers.Main) { appendSources(prog) }
                        }
                    }
                }.getOrNull().orEmpty()
            }
            dismissDialog()
            if (cancelled) {
                if (gen == episodeSwitchGen) autoplayRunning = false
                return@launch
            }
            if (gen != episodeSwitchGen) return@launch
            if (streams == null) {
                if (switchArmed && gen == episodeSwitchGen && sources.isEmpty()) {
                    chooserEmptyNote = I18n.t("Still searching took too long — try this episode again")
                    notifySourcesChanged()
                }
                autoplayRunning = false
                Toast.makeText(
                    this@PlayerActivity, I18n.t("Still searching took too long — try this episode again"), Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            if (streams.isEmpty()) {
                if (switchArmed && gen == episodeSwitchGen && sources.isEmpty()) {
                    chooserEmptyNote = I18n.t("No servers found for this episode")
                    notifySourcesChanged()
                }
                autoplayRunning = false
                Toast.makeText(
                    this@PlayerActivity, I18n.t("No servers found for this episode"), Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            adoptEpisodeStreams(item, ep, streams.map { it.toPlayerSource() }, fromAutoplay)
            autoplayRunning = false
            }
        }

        fun beginSwitch(originOnly: Boolean) {
            liveEpisode = ep
            val oldStartMs = startPositionMs
            val oldResumeMs = resumeHintMs
            val oldSources = sources
            val oldIndex = currentIndex
            val oldSe = intent.getIntExtra("histEpisodeSeason", 0)
            val oldNe = intent.getIntExtra("histEpisodeNumber", 0)
            val oldNm = intent.getStringExtra("histEpisodeName")
            startChoicePending = false
            serverPickActed = false
            episodeSwitchRestore = null
            runCatching { serverChooserDialog?.dismiss() }
            sources = emptyList()
            currentIndex = 0
            playbackCommitted = false
            committedServerKey = ""
            committedEpisodeKey = ""
            pickedByUser = false
            chooserEmptyNote = null
            notifySourcesChanged()
            intent.putExtra("histEpisodeSeason", ep.season)
            intent.putExtra("histEpisodeNumber", ep.number)
            intent.putExtra("histEpisodeName", ep.name.orEmpty())
            applyLiveEpisode(ep)
            startPositionMs = 0L
            seekPending = false
            resumeHintMs = 0L
            resumeHintDurMs = 0L
            refreshAttempts = 0
            noSubsRetry = false
            resetHeaderWalk()
            triedUrls.clear()
            lastSavedSourceIndex = -1
            startChooserShown = false
            liveStreamsJob?.cancel()
            liveStreamsJob = null
            liveStatusJob?.cancel()
            liveStatusJob = null
            StreamsLive.abandon(liveSessionId)
            liveSessionId = null
            showServerChooser(startMode = true, forceHorizontal = true)
            episodeSwitchRestore = {
                sources = oldSources
                startPositionMs = oldStartMs
                resumeHintMs = oldResumeMs
                currentIndex = oldIndex
                if (switchOldEp != null) applyLiveEpisode(switchOldEp)
                intent.putExtra("histEpisodeSeason", oldSe)
                intent.putExtra("histEpisodeNumber", oldNe)
                intent.putExtra("histEpisodeName", oldNm)
                chooserEmptyNote = null
                notifySourcesChanged()
            }
            runSearch(originOnly)
        }

        if (switchArmed) {
            askEpisodeScope(
                originProviderName.ifBlank { item.providerId },
                onCancel = {
                    if (gen == episodeSwitchGen) {
                        liveEpisode = switchOldEp
                        autoplayRunning = false
                    }
                },
            ) { originOnly ->
                if (gen != episodeSwitchGen || isFinishing || isDestroyed) return@askEpisodeScope
                beginSwitch(originOnly)
            }
        } else {
            Toast.makeText(this, I18n.t("Loading next episode…"), Toast.LENGTH_SHORT).show()
            runSearch(false)
        }
    }

    private fun askEpisodeScope(
        originId: String,
        onCancel: () -> Unit,
        onPick: (Boolean) -> Unit,
    ) {
        val originName = runCatching {
            (applicationContext as HikariApp).providers.byId(originId)?.config?.name
        }.getOrNull().orEmpty()
        var answered = false
        showGlassMenu(
            I18n.t("Search servers in"),
            listOf(
                GlassOption(
                    I18n.t("This extension"),
                    originName.ifBlank { originId }.ifBlank { null },
                    iconRes = R.drawable.ic_server,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("All extensions"),
                    I18n.t("Every installed source, like playback"),
                    iconRes = R.drawable.ic_speed,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
            ),
            hint = I18n.t("Which sources should find this episode's servers?"),
            iconRes = R.drawable.ic_server,
            cancelable = true,
            onDialog = { dlg ->
                dlg.setOnDismissListener {
                    if (!answered) onCancel()
                }
            },
        ) { which ->
            answered = true
            onPick(which == 0)
        }
    }

    private suspend fun adoptEpisodeStreams(
        item: AppMediaItem,
        ep: Episode,
        playerSources: List<PlayerSource>,
        fromAutoplay: Boolean,
    ) {
        if (playerSources.isEmpty()) return
        runCatching { com.hikari.app.data.TitleQuality.remember(item, playerSources.map { it.toStreamSource() }) }
        liveStreamsJob?.cancel()
        liveStreamsJob = null
        liveStatusJob?.cancel()
        liveStatusJob = null
        StreamsLive.abandon(liveSessionId)
        liveSessionId = null
        applyLiveEpisode(ep)
        startPositionMs = 0L
        seekPending = false
        resumeHintMs = 0L
        resumeHintDurMs = 0L
        refreshAttempts = 0
        noSubsRetry = false
        resetHeaderWalk()
        triedUrls.clear()
        val prev = sources.getOrNull(currentIndex)
        val oldUrlSet = prev?.let { setOf(it.url) }.orEmpty()
            sources = playerSources
            chooserEmptyNote = if (playerSources.isNotEmpty() && playerSources.all { oldUrlSet.contains(it.url) })
                "Same links as the previous episode — pick a server, or try All extensions."
            else null
        notifySourcesChanged()
        currentIndex = prev?.let { p ->
            val key = p.identityKey().takeIf { it.isNotBlank() && it != "u" }
            playerSources.indexOfFirst { q ->
                q.providerId == p.providerId && q.providerId.isNotBlank() &&
                    q.name == p.name && q.name.isNotBlank()
            }.takeIf { it >= 0 }
                ?: key?.let { k ->
                    playerSources.indexOfFirst { it.identityKey() == k }.takeIf { it >= 0 }
                }
        }?.takeIf { it >= 0 } ?: 0
        if (serverChooserDialog?.isShowing == true) {
        } else if ((fromAutoplay || !shouldAskServer()) && run {
                val u = playerSources.getOrNull(
                    prev?.let { p ->
                        val key = p.identityKey().takeIf { it.isNotBlank() && it != "u" }
                        playerSources.indexOfFirst { q -> q.providerId == p.providerId && q.providerId.isNotBlank() && q.name == p.name && p.name.isNotBlank() }.takeIf { it >= 0 }
                            ?: key?.let { k -> playerSources.indexOfFirst { it.identityKey() == k }.takeIf { it >= 0 } }
                    }?.takeIf { it >= 0 } ?: 0
                )?.url.orEmpty()
                val autoUrlStale = fromAutoplay && u.isNotBlank() && (oldUrlSet.contains(u) || triedUrls.contains(u))
                !autoUrlStale
            }) {
            playSource(currentIndex)
        } else {
            startChooserShown = false
            showServerChooser(startMode = true)
        }
    }

    private fun appendSources(cumulative: List<com.hikari.app.data.StreamSource>) {
        if (cumulative.isEmpty()) return
        val seen = HashSet<String>(sources.size + cumulative.size)
        for (s in sources) seen.add(s.identityKey())
        val out = sources.toMutableList()
        var added = false
        for (s in cumulative) {
            if (!seen.add(s.identityKey())) continue
            out += runCatching { s.toPlayerSource() }.getOrNull() ?: continue
            added = true
        }
        if (added) {
            sources = out
            notifySourcesChanged()
        }
    }

    private fun stepEpisode(delta: Int) {
        val item = favouriteItem ?: return
        if (item.type == MediaType.MOVIE) return
        val cached = playerEpisodes
        if (cached.isEmpty()) {
            Toast.makeText(this, I18n.t("Loading episodes…"), Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val eps = runCatching { contentRepo.episodesFor(item) }.getOrNull().orEmpty()
                if (eps.isEmpty()) {
                    Toast.makeText(
                        this@PlayerActivity, I18n.t("No episode list available"), Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                playerEpisodes = eps
                stepIn(eps, delta)
            }
            return
        }
        stepIn(cached, delta)
    }

    private fun stepIn(eps: List<Episode>, delta: Int) {
        val at = indexOfLive(eps)
        if (at < 0) {
            Toast.makeText(
                this, I18n.t("Open Episodes to pick one — the list changed"), Toast.LENGTH_SHORT
            ).show()
            return
        }
        val to = eps.getOrNull(at + delta)
        if (to == null) {
            Toast.makeText(
                this,
                I18n.t(if (delta > 0) "This is the last episode" else "This is the first episode"),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        switchToEpisode(to)
    }

    private fun indexOfLive(eps: List<Episode>): Int {
        val live = currentEpisode() ?: return -1
        if (live.id.isNotBlank()) {
            eps.indexOfFirst { it.id == live.id }.takeIf { it >= 0 }?.let { return it }
        }
        eps.indexOfFirst { it.season == live.season && it.number == live.number }
            .takeIf { it >= 0 }?.let { return it }
        return eps.indexOfFirst { it.number == live.number }
    }

    private fun toggleAutoplay() {
        autoplayNextOn = !autoplayNextOn
        updateAutoplayPill()
        lifecycleScope.launch {
            runCatching { (applicationContext as HikariApp).store.setAutoplayNext(autoplayNextOn) }
        }
        Toast.makeText(
            this,
            I18n.t(
                if (autoplayNextOn) "Autoplay on — the next episode starts itself"
                else "Autoplay off"
            ),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun updateAutoplayPill() {
        val v = findViewById<TextView>(R.id.autoplay_btn) ?: return
        val label = getString(
            if (autoplayNextOn) R.string.player_autoplay_on else R.string.player_autoplay_off
        )
        v.text = label
        originalPillLabels[R.id.autoplay_btn] = label
    }

    private fun onPlaybackEnded() {
        if (isFinishing || isDestroyed) return
        if (!autoplayNextOn || autoplayRunning) return
        val item = favouriteItem ?: return
        if (item.type == MediaType.MOVIE) return
        if (runCatching { isLiveSource(sources.getOrNull(currentIndex)) }.getOrDefault(false)) return
        val cached = playerEpisodes
        if (cached.isEmpty()) {
            lifecycleScope.launch {
                val eps = runCatching { contentRepo.episodesFor(item) }.getOrNull().orEmpty()
                if (eps.isEmpty()) return@launch
                playerEpisodes = eps
                advanceFrom(eps)
            }
            return
        }
        advanceFrom(cached)
    }

    private fun advanceFrom(eps: List<Episode>) {
        if (!autoplayNextOn || autoplayRunning) return
        if (isFinishing || isDestroyed) return
        val at = indexOfLive(eps)
        if (at < 0) return
        val next = eps.getOrNull(at + 1) ?: return
        Toast.makeText(this, I18n.t("Playing next episode…"), Toast.LENGTH_SHORT).show()
        switchToEpisode(next, fromAutoplay = true)
    }

    private fun showSourcesDialog() =
        showServerChooser(forceHorizontal = com.hikari.app.tv.TvMode.isTv)

    private val serverGroupOrder: List<String>
        get() {
            val base = listOf("CloudStream", "Hikari", "Nuvio", "Stremio", "IPTV", "Other")
            val originEngine = sources.firstOrNull { it.isFromOrigin() && it.provider.isNotBlank() }
                ?.provider
                ?: return base
            return listOf(originEngine) + base.filter { it != originEngine }
        }

    private fun serverGroup(src: PlayerSource): String {
        src.provider.takeIf { it.isNotBlank() }?.let { return it }
        val prefix = src.name.substringBefore(" \u00B7 ").trim()
        return prefix.takeIf { it.isNotBlank() && prefix.length < src.name.length } ?: "Other"
    }

    private fun PlayerSource.isFromOrigin(): Boolean {
        if (originProviderId.isNotBlank() && providerId == originProviderId) return true
        if (originProviderName.isNotBlank() && providerName.equals(originProviderName, true)) return true
        if (originProviderName.isNotBlank()) {
            val prefix = name.substringBefore(" \u00B7 ").trim()
            if (prefix.equals(originProviderName, ignoreCase = true)) return true
        }
        return false
    }

    private val originLabel: String
        get() {
            val originRow = sources.firstOrNull { it.isFromOrigin() }
            if (originRow != null) {
                val engine = serverGroup(originRow)
                if (engine.isNotBlank() && engine != "Other") return engine
            }
            if (originProviderName.isNotBlank()) return originProviderName
            if (originProviderId.isNotBlank()) {
                return sources.firstOrNull { it.providerId == originProviderId }
                    ?.providerName.orEmpty()
            }
            return ""
        }

    private fun serverLabel(source: PlayerSource): String {
        val name = source.name
        if (name.isBlank()) return name
        val twins = sources.filter { it.name == name }
        if (twins.size < 2) return name
        val key = source.identityKey()
        val host = hostOf(source.url)
        if (host != null && host.isNotBlank() &&
            twins.count { hostOf(it.url) == host } == 1 &&
            !name.contains(host, ignoreCase = true)
        ) {
            return "$name \u00B7 $host"
        }
        val ordinal = twins.indexOfFirst { it.identityKey() == key } + 1
        return "$name ($ordinal)"
    }

    private fun serverOption(source: PlayerSource, index: Int): GlassOption = GlassOption(
        label = serverLabel(source),
        sub = when {
            source.url.startsWith("hikari-td:") -> "Telegram"
            source.local -> "Saved on this device"
            source.details.isNotBlank() -> {
                val host = hostOf(source.url)
                val d = ServerMeta.enrichedDetails(source.name, source.details, source.url)
                val provider = source.providerName.trim()
                val body = if (host.isNullOrBlank()) d else "$host\n$d"
                if (tvPanelsEnabled && TvMode.isTv && provider.isNotBlank()) "$body\n$provider" else body
            }
            else -> {
                val host = hostOf(source.url)
                val parsed = ServerMeta.enrichedDetails(source.name, "", source.url)
                when {
                    parsed.isBlank() -> host
                    host.isNullOrBlank() -> parsed
                    else -> "$host\n$parsed"
                }
            }
        },
        badge = ServerMeta.sizeOf(source.name, source.details)
            ?: when {
                source.url.startsWith("hikari-td:") -> "Telegram"
                source.local -> "Offline"
                source.torrentStream || source.isTorrent -> "Torrent"
                source.isM3u8 -> "HLS"
                source.isMpd -> "DASH"
                else -> null
            },
        selected = isSelectedRow(index),
        labelMaxLines = 3,
        topLabel = source.providerName.trim().ifBlank { null },
        chips = ServerMeta.chipsOf(source.name, source.details, source.url),
    )

    private fun showServerChooser(startMode: Boolean = false, forDownload: Boolean = false, forceHorizontal: Boolean = false) {
        chooserEmptyNote = null
        if (sources.isEmpty() && !startMode) return
        if (!startMode) liveSessionId?.let { StreamsLive.releaseSweep(it) }
        if (com.hikari.app.player.ServerScreenStyles.isStreams() ||
            com.hikari.app.tv.TvMode.isTv
        ) {
            showServerChooserStreams(startMode, forDownload, forceHorizontal)
            return
        }
        val startVerticalSheet = startMode && !forceHorizontal &&
            com.hikari.app.player.ServerLayouts.isVertical() &&
            !com.hikari.app.tv.TvMode.isTv && !playerTvRemote()
        if (startMode) {
            if (startChooserShown) return
            startChooserShown = true
            if (!playerTvRemote()) {
                runCatching {
                    requestedOrientation = if (startVerticalSheet)
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
            }
            startChoicePending = !forDownload
        }
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        serverChooserDialog = dialog
        var chip = "All"

        fun syncFromSession() {
            val id = liveSessionId ?: return
            if (!dialog.isShowing) return
            val current = runCatching { StreamsLive.peek(id) }.getOrDefault(emptyList())
            if (current.isEmpty()) return
            val hadBefore = sources.size
            val have = HashSet<String>(hadBefore + current.size)
            for (s in sources) have.add(s.identityKey())
            var added = false
            val out = sources.toMutableList()
            for (s in current) {
                if (!have.add(s.identityKey())) continue
                out += runCatching { s.toPlayerSource() }.getOrNull() ?: continue
                added = true
            }
            if (added) {
                sources = out
                com.hikari.app.data.Logs.log(
                    "Player",
                    "chooser sync: adopted ${out.size - hadBefore} server(s) from the live session " +
                        "(${current.size} in session, had $hadBefore); list now ${out.size}",
                )
            }
        }

        fun groups(): List<String> {
            val have = sources.map { serverGroup(it) }.toSet()
            return serverGroupOrder.filter { it in have } +
                have.filter { it !in serverGroupOrder }.sorted()
        }

        fun sections(): List<Pair<String, List<Int>>> {
            val origin = sources.indices.filter { sources[it].isFromOrigin() }
            val rest = sources.indices.filter { !sources[it].isFromOrigin() }
            return listOf("All" to (origin + rest))
        }

        val list = optionList()
        if (!com.hikari.app.tv.TvMode.isTv && !startVerticalSheet) {
            list.setPadding(0, list.paddingTop, 0, list.paddingBottom)
        }

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(
                (8 * density).toInt(), (6 * density).toInt(),
                (8 * density).toInt(), (8 * density).toInt()
            )
            clipToPadding = false
            addView(chipRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            visibility = View.GONE
        }

        fun styleChipPill(tv: TextView, label: String, selected: Boolean) {
            val bg = if (selected) {
                GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        withAlpha(accentStartColor, 0.34f),
                        withAlpha(accentEndColor, 0.38f)
                    )
                ).apply {
                    cornerRadius = 999f
                    setStroke(
                        (1.2f * density).roundToInt().coerceAtLeast(1),
                        withAlpha(accentMidColor, 0.8f)
                    )
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(0x14FFFFFF.toInt())
                }
            }
            val tvMenu = PlayerSkins.normalize(skin) == PlayerSkins.TV && playerTvRemote()
            val padX = ((if (tvMenu) 14 else 8) * density).roundToInt()
            tv.apply {
                text = label
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setShadowLayer(4f, 0f, 2f, 0xAA000000.toInt())
                dpText(if (tvMenu) 13f else 10.5f)
            }
            val textW = ceil(tv.paint.measureText(label)).toInt()
            val w = (textW + padX * 2 + (4 * density)).toInt().coerceAtLeast((28 * density).roundToInt())
            val h = ((if (tvMenu) 40 else 24) * density).roundToInt()
            tv.apply {
                setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFFC9D2E0.toInt())
                background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null)
                layoutParams = LinearLayout.LayoutParams(w, h).apply {
                    marginEnd = ((if (tvMenu) 8 else 5) * density).roundToInt()
                }
            }
        }
        fun chipPill(label: String, selected: Boolean, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                isClickable = true
                val tvChip = playerTvRemote()
                isFocusable = tvChip
                isFocusableInTouchMode = tvChip
                if (playerTvRemote() && foreground == null) foreground = tvFocusRing()
                setOnClickListener { onClick() }
                styleChipPill(this, label, selected)
            }
        }

        fun itemKey(i: Int): String {
            val s = sources[i]
            return s.name + "\u0001" + s.url
        }
        fun rowKey(i: Int): String =
            itemKey(i) + "\u0002" + (if (playbackCommitted && i == currentIndex) "1" else "0")

        var builtSig = ArrayList<String>()
        var builtSelected = -1
        val rowViews = HashMap<String, View>()
        val headerViews = HashMap<String, TextView>()
        var stateRowView: View? = null

        var padFooterClearance: (() -> Unit)? = null
        var fittingSheet = false
        fun rebuildList() {
            stateRowView?.let { runCatching { list.removeView(it) } }
            stateRowView = null
            val all = runCatching { sections() }.getOrDefault(
                if (sources.isEmpty()) emptyList()
                else listOf("All" to sources.indices.toList())
            )
            val visible = if (chip == "All") all
            else all.map { (name, memberIdx) ->
                name to memberIdx.filter { serverGroup(sources[it]) == chip }
            }.filter { it.second.isNotEmpty() }
            val sig = ArrayList<String>()
            val sigCounts = HashMap<String, Int>()
            visible.forEach { (name, memberIdx) ->
                if (chip == "All") sig.add("#" + name)
                sigCounts[name] = memberIdx.size
                memberIdx.forEach { sig.add(rowKey(it)) }
            }
            if (sig.isNotEmpty() && sig == builtSig && builtSelected == currentIndex && stateRowView == null &&
                (list.childCount) == sig.size) return
            var slot = 0 // child index inside `list` (rows start at 0 now that
            fun place(v: View) {
                val cur = list.indexOfChild(v)
                if (cur == slot) { slot++; return }
                if (cur >= 0) list.removeViewAt(cur)
                (v.parent as? ViewGroup)?.let { if (it !== list) it.removeView(v) }
                val at = (if (cur >= 0 && cur < slot) slot - 1 else slot).coerceAtMost(list.childCount)
                list.addView(v, at)
                slot = at + 1
            }
            fun headerView(name: String, count: Int, first: Boolean): TextView {
                val hv = headerViews.getOrPut(name) {
                    TextView(this).apply {
                        dpText(9f)
                        includeFontPadding = false
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(withAlpha(accentMidColor, 0.95f))
                    }
                }
                hv.text = name.uppercase() + "  \u00B7  " + count
                hv.tag = "#" + name
                hv.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    val topMargin = if (first) (2 * density).toInt() else (7 * density).toInt()
                    val sideMargin = if (com.hikari.app.tv.TvMode.isTv || startVerticalSheet) (4 * density).toInt() else 0
                    setMargins(sideMargin, topMargin, sideMargin, (4 * density).toInt())
                }
                return hv
            }
            var rendered = 0
            var firstRowError: String? = null
            val newSig = ArrayList<String>()
            fun rowView(i: Int, key: String): View? {
                rowViews[key]?.let { return it }
                return runCatching {
                    val src = sources[i]
                    val v = serverRow(
                        src = src,
                        horizontal = !startVerticalSheet,
                        selected = isSelectedRow(i),
                        onPlay = {
                            if (forDownload) {
                                startChoicePending = false
                                serverPickActed = true
                                currentIndex = i
                                pickedByUser = true
                                dialog.dismiss()
                                showDownloadDialog()
                            } else if (shouldPlayTap(i)) {
                                startChoicePending = false
                                serverPickActed = true
                                noSubsRetry = false
                                com.hikari.app.data.Logs.log(
                                    "Player",
                                    "chooser tap server ${i + 1}/${sources.size} \"${sources.getOrNull(i)?.name ?: "?"}\"",
                                )
                                dialog.dismiss()
                                playSource(i)
                                pickedByUser = true
                            } else {
                                android.widget.Toast.makeText(
                                    this@PlayerActivity,
                                    I18n.t("Already playing this server."),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onDownload = {
                            startChoicePending = false
                            serverPickActed = true
                            currentIndex = i
                            pickedByUser = true
                            dialog.dismiss()
                            showDownloadDialog()
                        },
                        onExternal = {
                            val url = src.url
                            if (url.isBlank() || !url.startsWith("http", ignoreCase = true)) {
                                android.widget.Toast.makeText(
                                    this@PlayerActivity,
                                    I18n.t("No link to open."),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                return@serverRow
                            }
                            runCatching {
                                startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(url)
                                    ).apply {
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                                    }
                                )
                            }.onFailure {
                                android.widget.Toast.makeText(
                                    this@PlayerActivity,
                                    I18n.t("No app can open this link."),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                    )
                    v.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = (6 * density).toInt()
                    }
                    rowViews[key] = v
                    v.tag = key
                    v
                }.onFailure { ex ->
                    if (firstRowError == null) firstRowError = (ex.message ?: ex.javaClass.simpleName).take(160)
                }.getOrNull()
            }
            visible.forEach { (name, memberIdx) ->
                memberIdx.forEach { i ->
                    val key = rowKey(i)
                    val v = rowView(i, key) ?: return@forEach
                    newSig.add(key)
                    place(v)
                    rendered++
                }
            }
            while (list.childCount > newSig.size) list.removeViewAt(list.childCount - 1)
            if (rowViews.size > sources.size + 24) {
                val keepSet = newSig.toHashSet()
                rowViews.keys.retainAll(keepSet)
            }
            sig.clear()
            sig.addAll(newSig)
            val onScreenRows = list.childCount.coerceAtLeast(0)
            if (rendered == 0 && onScreenRows == 0) {
                val sessionSize = liveSessionId?.let {
                    runCatching { StreamsLive.flow(it).value.size }.getOrDefault(-1)
                } ?: -1
                if (sessionSize > 0) {
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "chooser empty with $sessionSize server(s) in the live session " +
                            "(sources=${sources.size}, chip=$chip, sections=${runCatching { sections().size }.getOrDefault(-1)}" +
                            ", visible=${visible.size}/${runCatching { visible.sumOf { it.second.size } }.getOrDefault(-1)}, rendered=$rendered, onScreen=$onScreenRows, child=${list.childCount}" +
                            ", builtSig=${builtSig.size}, sig=${sig.size}, want=${list.childCount}" +
                            (if (firstRowError != null) ", rowErr=$firstRowError" else "") + ")",
                    )
                }
                list.post {
                    runCatching {
                        list.requestLayout()
                        list.invalidate()
                        (list.parent as? View)?.requestLayout()
                        (list.parent as? View)?.invalidate()
                    }
                }
                val stateRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(0, (26 * density).roundToInt(), 0, (12 * density).roundToInt())
                }
                stateRow.addView(ProgressBar(this).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(
                        withAlpha(accentMidColor, 0.95f)
                    )
                }, LinearLayout.LayoutParams(
                    (22 * density).roundToInt(), (22 * density).roundToInt()
                ))
                val who = originProviderName.takeIf { it.isNotBlank() }
                stateRow.addView(TextView(this).apply {
                    text = if (who != null) "Please wait — searching $who for servers\u2026" else "Please wait — servers are loading\u2026"
                    dpText(11.5f)
                    includeFontPadding = false
                    setTextColor(0xFFD5DCE8.toInt())
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (11 * density).roundToInt() })
                stateRow.addView(TextView(this).apply {
                    text = I18n.t(
                        "Your provider is searched first. Every server shows here the " +
                            "moment it is found."
                    )
                    dpText(10f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(0x99FFFFFF.toInt())
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (5 * density).roundToInt() })
                list.addView(stateRow, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                stateRowView = stateRow
            }
            builtSig = if (rendered == 0 && onScreenRows == 0 && sources.isNotEmpty()) ArrayList() else sig
            builtSelected = currentIndex
            runCatching { padFooterClearance?.invoke() }
        }

        fun rebuildChips() {
            val want = listOf("All") + groups()
            if (chip != "All" && chip !in want) chip = "All"
            chipStrip.visibility = if (want.size > 1) View.VISIBLE else View.GONE
            if (want.size <= 1) return
            for (i in chipRow.childCount - 1 downTo 0) {
                val c = chipRow.getChildAt(i)
                if ((c.tag as? String) !in want) chipRow.removeViewAt(i)
            }
            want.forEachIndexed { idx, label ->
                var tv = chipRow.findViewWithTag<TextView>(label)
                if (tv == null) {
                    tv = chipPill(label, label == chip) {
                        chip = label
                        rebuildChips()
                        rebuildList()
                    }
                    tv.tag = label
                    chipRow.addView(tv, idx)
                } else {
                    styleChipPill(tv, label, label == chip)
                    if (chipRow.indexOfChild(tv) != idx) {
                        chipRow.removeView(tv)
                        chipRow.addView(tv, idx)
                    }
                }
            }
        }

        syncFromSession()
        rebuildList()
        rebuildChips()
        list.requestLayout()
        var chooserTouching = false
        var chooserScrolling = false
        var chooserScrollSettleToken = 0
        var chooserScrollListener: ViewTreeObserver.OnScrollChangedListener? = null
        var lastPaintSig = ""
        fun paintChooser() {
            val sv = verticalScrollerOf(list)
            val keepY = sv?.scrollY ?: 0
            val nearBottomPx = (48 * density).roundToInt()
            val canScrollBefore = sv?.let { v ->
                val content = if (v.childCount > 0) v.getChildAt(0) else null
                content != null && content.height > v.height
            } ?: false
            val wasAtBottom = canScrollBefore && (sv?.let { v ->
                val content = if (v.childCount > 0) v.getChildAt(0) else null
                content != null && content.bottom - (v.scrollY + v.height) <= nearBottomPx
            } ?: false)
            val interacting = chooserTouching || chooserScrolling
            var anchorTag: String? = null
            var anchorOff = 0
            sv?.let { v ->
                val y = v.scrollY
                for (ai in 0 until list.childCount) {
                    val c = list.getChildAt(ai) ?: continue
                    if (c.bottom > y + 4) {
                        anchorTag = c.tag as? String
                        anchorOff = c.top - y
                        break
                    }
                }
            }
            syncFromSession()
            var contentHash = 0
            for (s in sources) contentHash = contentHash * 31 + s.identityKey().hashCode()
            val paintSig = sources.size.toString() + "|" + contentHash + "|" + chip + "|" +
                currentIndex + "|" + playbackCommitted
            if (paintSig == lastPaintSig && builtSig.isNotEmpty() && list.childCount > 0) return
            lastPaintSig = paintSig
            rebuildList()
            rebuildChips()
            var laidOut = false
            if (!interacting && sv != null && sv.width > 0) {
                runCatching {
                    list.measure(
                        View.MeasureSpec.makeMeasureSpec(sv.width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                    )
                    list.layout(0, 0, list.measuredWidth, list.measuredHeight)
                    laidOut = true
                }
            }
            if (!laidOut) {
                list.requestLayout()
                (list.parent as? View)?.requestLayout()
                sv?.requestLayout()
            }
            list.invalidate()
            (list.parent as? View)?.invalidate()
            sv?.invalidate()
            val beforeRecover = list.childCount
            if (dialog.isShowing && sources.isNotEmpty() && list.childCount <= 1) {
                com.hikari.app.data.Logs.log(
                    "Player",
                    "chooser paint left zero rows over ${sources.size} server(s); recovering in place",
                )
                syncFromSession()
                rebuildList()
                if (sv != null && sv.width > 0) {
                    runCatching {
                        list.measure(
                            View.MeasureSpec.makeMeasureSpec(sv.width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                        )
                        list.layout(0, 0, list.measuredWidth, list.measuredHeight)
                    }
                } else {
                    list.requestLayout()
                }
                list.invalidate()
                (list.parent as? View)?.invalidate()
                sv?.invalidate()
                if (list.childCount > beforeRecover) {
                    list.post {
                        runCatching { if (dialog.isShowing) paintChooser() }
                    }
                }
            }
            if (playerTvRemote()) {
                runCatching { dialog.window?.decorView?.tvFocusableTree() }
            }
            if (dialog.isShowing && sv != null && !interacting) {
                val contentH = (if (sv.childCount > 0) sv.getChildAt(0) else null)?.height ?: 0
                val maxY = maxOf(contentH, if (laidOut) list.measuredHeight else 0)
                    .minus(sv.height).coerceAtLeast(0)
                if (contentH > 0 || laidOut) {
                    if (wasAtBottom) {
                        val content = if (sv.childCount > 0) sv.getChildAt(0) else null
                        if (content != null && content.height > sv.height) {
                            sv.scrollTo(0, maxY)
                        }
                    } else {
                        val tag = anchorTag
                        var seated = false
                        if (tag != null) {
                            for (ai in 0 until list.childCount) {
                                val c = list.getChildAt(ai) ?: continue
                                if (c.tag as? String == tag) {
                                    sv.scrollTo(0, (c.top - anchorOff).coerceIn(0, maxY))
                                    seated = true
                                    break
                                }
                            }
                        }
                        if (!seated && keepY != sv.scrollY) sv.scrollTo(0, keepY.coerceIn(0, maxY))
                    }
                }
            }
        }
        var lastChooserPaintMs = 0L
        var chooserTrailingQueued = false
        val requestPaint: () -> Unit = {
            val now = android.os.SystemClock.uptimeMillis()
            val onScreenNow = list.childCount
            val interactingNow = chooserTouching || chooserScrolling
            val blankNow = list.childCount <= 0 || (sources.isNotEmpty() && onScreenNow == 0)
            if (blankNow) {
                lastChooserPaintMs = now
                if (dialog.isShowing) paintChooser()
            } else if (interactingNow) {
                if (!chooserTrailingQueued) {
                    chooserTrailingQueued = true
                    list.postDelayed({
                        chooserTrailingQueued = false
                        lastChooserPaintMs = android.os.SystemClock.uptimeMillis()
                        if (dialog.isShowing) paintChooser()
                    }, 600)
                }
            } else if (now - lastChooserPaintMs < 350) {
                if (!chooserTrailingQueued) {
                    chooserTrailingQueued = true
                    list.postDelayed({
                        chooserTrailingQueued = false
                        lastChooserPaintMs = android.os.SystemClock.uptimeMillis()
                        if (dialog.isShowing) paintChooser()
                    }, 400)
                }
            } else {
                lastChooserPaintMs = now
                paintChooser()
            }
        }
        val watcher: () -> Unit = { requestPaint() }
        sourcesWatchers.add(watcher)
        var hintTicker: Job? = null
        var artLoopJob: Job? = null
        dialog.setOnDismissListener {
            hintTicker?.cancel()
            artLoopJob?.cancel()
            sourcesWatchers.remove(watcher)
            chooserScrollListener?.let { runCatching { verticalScrollerOf(list)?.viewTreeObserver?.removeOnScrollChangedListener(it) } }
            chooserScrollListener = null
            if (serverChooserDialog === dialog) serverChooserDialog = null
            if (startMode && !playerTvRemote() && !serverPickActed) {
                runCatching { requestedOrientation = SCREEN_ORIENTATION_UNSPECIFIED }
            }
            val switchRestore = episodeSwitchRestore
            episodeSwitchRestore = null
            if (switchRestore != null && !serverPickActed) {
                startChoicePending = false
                runCatching { switchRestore() }
            } else if (startChoicePending) {
                startChoicePending = false
                if (!isFinishing && !isDestroyed && !isChangingConfigurations) finish()
            }
            if (forDownload && !serverPickActed && !playbackCommitted && !isFinishing) finish()
        }
        val baseHint = if (forDownload) {
            I18n.t("Pick the server to download from \u2014 nothing starts playing.")
        } else if (sources.isEmpty()) {
            val who = originProviderName.takeIf { it.isNotBlank() }
            if (who != null) "Searching $who \u2014 servers appear as they are found."
            else "Searching your providers \u2014 servers appear as they are found."
        } else if (playbackCommitted) {
            "${sources.size} found so far \u2014 still adding any new ones."
        } else {
            "Your provider first, then every engine that found a server."
        }
        val serverTitle = intent.getStringExtra("title").orEmpty().ifBlank { "Sources" }
        val epS = intent.getIntExtra("histEpisodeSeason", 0)
        val epN = intent.getIntExtra("histEpisodeNumber", 0)
        val epNm = intent.getStringExtra("histEpisodeName").orEmpty()
        val epPillText = run {
            val generic = when {
                epS > 0 && epN > 0 -> "S${epS}:E${epN}"
                epN > 0 -> "Episode $epN"
                else -> ""
            }
            val nm = epNm.trim()
            when {
                generic.isBlank() -> nm
                nm.isBlank() -> generic
                nm.equals(generic, ignoreCase = true) -> generic
                nm.equals("Episode $epN", ignoreCase = true) -> generic
                else -> "$generic • $nm"
            }
        }
        val logoModel = PosterLoader.model(intent.getStringExtra("titleLogo")?.takeIf { it.isNotBlank() })
        var foundLine: TextView? = null
        var searchBar: ProgressBar? = null
        val serverHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val hp = (12 * density).toInt()
            setPadding(hp, (2 * density).toInt(), hp, 0)
        }
        if (logoModel != null) {
            val tvHead = com.hikari.app.tv.TvMode.isTv
            serverHeader.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                maxHeight = ((if (tvHead) 84 else 110) * density).toInt()
                runCatching { load(logoModel) }
            }, LinearLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * (if (tvHead) 0.24f else 0.55f)).toInt()
                    .coerceAtMost(((if (tvHead) 240 else 420) * density).toInt()),
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (2 * density).toInt()
            })
        } else {
            serverHeader.addView(TextView(this).apply {
                text = serverTitle.uppercase()
                dpText(13f)
                includeFontPadding = false
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(0xFFFFFFFF.toInt())
                setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * density).toInt() })
        }
        if (epPillText.isNotBlank()) {
            serverHeader.addView(TextView(this).apply {
                text = epPillText
                dpText(10f)
                includeFontPadding = false
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (resources.displayMetrics.widthPixels * 0.92f).toInt()
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFFFFFFF.toInt())
                setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(withAlpha(accentStartColor, 0.55f), withAlpha(accentEndColor, 0.6f))
                ).apply { cornerRadius = 999f }
                val px = (10 * density).toInt()
                setPadding(px, (2 * density).toInt(), px, (2 * density).toInt())
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (2 * density).toInt()
            })
        }
        val foundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        foundLine = TextView(this).apply {
            text = baseHint
            dpText(10f)
            includeFontPadding = false
            setTextColor(0xFFD5DCE8.toInt())
            setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
        }
        foundRow.addView(foundLine, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ))
        serverHeader.addView(foundRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = (2 * density).toInt() })
        serverHeader.addView(chipStrip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = (1 * density).toInt() })
        searchBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(withAlpha(accentMidColor, 0.95f))
        }
        serverHeader.addView(searchBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (3 * density).toInt()
        ))
        var artLoopUrls: List<String> = emptyList()
        val verticalSheet = startVerticalSheet
        fun showSheet() {
        val hintView = presentGlass(
            dialog,
            if (forDownload) I18n.t("Download from") else "",
            list,
            700f,
            hint = baseHint,
            iconRes = if (forDownload) R.drawable.ic_download else R.drawable.ic_server,
            rowHosts = listOf(list),
            fillFractionY = if (verticalSheet) 0f else 1.0f,
            edgeToEdge = !verticalSheet,
            tightHalo = !verticalSheet,
            fillFractionX = if (verticalSheet) 0f else 1.0f,
            artUrl = run {
                if (verticalSheet) {
                    val posters = intent?.getStringArrayListExtra("serverPosters")
                        ?.filter { it.isNotBlank() }?.distinct()?.take(8).orEmpty()
                    if (posters.size > 1) {
                        artLoopUrls = posters
                        posters.first()
                    } else if (posters.size == 1) {
                        artLoopUrls = emptyList()
                        posters.first()
                    } else {
                        val poster = intent?.getStringExtra("histPoster")?.takeIf { it.isNotBlank() }
                        val resolved = poster?.let { PosterLoader.model(it) }
                        if (resolved != null) {
                            artLoopUrls = emptyList()
                            resolved
                        } else {
                            val loop = intent?.getStringArrayListExtra("serverArts")
                                ?.filter { it.isNotBlank() }?.distinct()?.take(8).orEmpty()
                            artLoopUrls = emptyList()
                            (loop.firstOrNull()
                                ?: intent?.getStringExtra("serverArt"))?.takeIf { it.isNotBlank() }
                        }
                    }
                } else {
                    val loop = intent?.getStringArrayListExtra("serverArts")
                        ?.filter { it.isNotBlank() }?.distinct()?.take(8).orEmpty()
                    artLoopUrls = loop
                    (loop.firstOrNull()
                        ?: intent?.getStringExtra("serverArt"))?.takeIf { it.isNotBlank() }
                }
            },
            dimAmount = if (verticalSheet) 0.65f else 0.30f,
                headerView = serverHeader,
            titleSizeSp = 16f,
            ghostPanel = true,
            centered = verticalSheet,
        )
        if (artLoopUrls.size > 1) {
            val artView = dialog.window?.decorView
                ?.findViewWithTag<android.widget.ImageView>("glassArtView")
            if (artView != null) {
                var artIndex = 0
                artLoopJob?.cancel()
                artLoopJob = lifecycleScope.launch {
                    while (isActive && dialog.isShowing) {
                        delay(2_500L)
                        if (!dialog.isShowing) break
                        artIndex = (artIndex + 1) % artLoopUrls.size
                        val url = artLoopUrls[artIndex]
                        runCatching { artView.load(url) }
                    }
                }
            }
        }
        list.post {
            if (!dialog.isShowing) return@post
            syncFromSession()
            rebuildList()
            rebuildChips()
            padFooterClearance = {
                if (!fittingSheet) runCatching {
                    fittingSheet = true
                    try {
                    val fh = ((if (playerTvRemote()) 56 else 24) * density).toInt()
                    val want = fh + (12 * density).toInt()
                    val minDelta = (3 * density).toInt().coerceAtLeast(3)
                    if (abs(list.paddingBottom - want) >= minDelta) {
                        list.setPadding(
                            list.paddingLeft, list.paddingTop, list.paddingRight, want
                        )
                    }
                    val scroller = verticalScrollerOf(list)
                    if (scroller != null) {
                        val hh = serverHeader.height.takeIf { it > 0 } ?: 0
                        if (hh > 0) {
                            val avail = (windowSize().y - hh - fh - (12 * density).toInt())
                                .coerceAtLeast((110 * density).toInt())
                            val lp = scroller.layoutParams
                            if (lp != null && abs(lp.height - avail) >= minDelta) {
                                lp.height = avail
                                scroller.layoutParams = lp
                            }
                        }
                    }
                    } finally {
                        fittingSheet = false
                    }
                }
            }
            padFooterClearance?.invoke()
            serverHeader.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (dialog.isShowing) runCatching { padFooterClearance?.invoke() }
            }
            list.requestLayout()
            (list.parent as? View)?.requestLayout()
            verticalScrollerOf(list)?.requestLayout()
            list.invalidate()
            (list.parent as? View)?.invalidate()
            verticalScrollerOf(list)?.invalidate()
        }
        list.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) {
                if (!dialog.isShowing) return
                if (playerTvRemote()) runCatching {
                    child.tvFocusableTree()
                    (child as? ViewGroup)?.let { wireTvFocus(it) }
                }
            }
            override fun onChildViewRemoved(parent: View, child: View) {}
        })
        if (hintView != null) {
            hintView.minLines = 2
            hintView.maxLines = 2
            hintTicker = lifecycleScope.launch {
                var shown = ""
                var shownFound = ""
                var shownSearching: Boolean? = null
                var chooserAutoRetried = false
                while (dialog.isShowing) {
                    val text = crossSearchHint() ?: baseHint
                    if (text != shown) {
                        shown = text
                        hintView.text = text
                    }
                    val n = sources.size
                    if (n > 0 && chooserEmptyNote != null) chooserEmptyNote = null
                    val tally = ContentRepository.crossTally
                    val searchingNow = tally.running.size + tally.primaryRunning.size > 0 ||
                        ContentRepository.unfinishedSearchCount() > 0
                    val foundText = if (n > 0) {
                        "Found $n source" + (if (n != 1) "s" else "") +
                            (if (searchingNow) " • Finding more…" else "")
                    } else if (searchingNow) {
                        "Finding servers…"
                    } else {
                        chooserEmptyNote ?: baseHint
                    }
                    if (foundText != shownFound) {
                        shownFound = foundText
                        foundLine?.text = foundText
                    }
                    if (searchingNow != shownSearching) {
                        shownSearching = searchingNow
                        searchBar?.visibility = if (searchingNow) View.VISIBLE else View.GONE
                    }
                    val sessionSize = liveSessionId?.let {
                        runCatching { StreamsLive.flow(it).value.size }.getOrDefault(0)
                    } ?: 0
                    if (list.childCount <= 0 && (sources.isNotEmpty() || sessionSize > 0)) {
                        runCatching { if (dialog.isShowing) requestPaint() }
                    }
                    if (!chooserAutoRetried && !searchingNow && sources.isEmpty() && sessionSize == 0 && dialog.isShowing) {
                        val lastVerdict = liveSessionId?.let { runCatching { StreamsLive.statusFlow(it).value }.getOrNull() }
                        if (lastVerdict == null || !isNoResultVerdict(lastVerdict)) {
                            chooserAutoRetried = true
                            com.hikari.app.data.Logs.log(
                                "Player",
                                "chooser quiet and empty with no genuine empty verdict — asking once more",
                            )
                            liveSessionId?.let { runCatching { StreamsLive.requestRefresh(it) } }
                        }
                    }
                    delay(1500)
                }
            }
        }
        runCatching {
            val sv0 = verticalScrollerOf(list)
            sv0?.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> chooserTouching = true
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        chooserTouching = false
                        list.post { if (dialog.isShowing) requestPaint() }
                    }
                }
                false
            }
            val scrollListener = ViewTreeObserver.OnScrollChangedListener {
                if (!dialog.isShowing) return@OnScrollChangedListener
                chooserScrolling = true
                val token = ++chooserScrollSettleToken
                list.postDelayed({
                    if (token == chooserScrollSettleToken) {
                        chooserScrolling = false
                        if (dialog.isShowing) requestPaint()
                    }
                }, 350)
            }
            chooserScrollListener = scrollListener
            sv0?.viewTreeObserver?.addOnScrollChangedListener(scrollListener)
        }
        } // showSheet — see above: portrait window first in vertical mode.
        if (verticalSheet && runCatching { windowSize().x > windowSize().y }.getOrDefault(false) && !isFinishing && !isDestroyed) {
            var sheetTries = 0
            val sheetHandler = Handler(Looper.getMainLooper())
            fun kickSheet() {
                if (isFinishing || isDestroyed) return
                if (sheetTries++ < 12) {
                    val now = runCatching { windowSize() }.getOrNull()
                    if (now != null && now.x > now.y) {
                        sheetHandler.postDelayed({ kickSheet() }, 80)
                        return
                    }
                }
                showSheet()
            }
            sheetHandler.postDelayed({ kickSheet() }, 120)
        } else {
            showSheet()
        }
    }

    private fun showServerChooserStreams(startMode: Boolean, forDownload: Boolean, forceHorizontal: Boolean = false) {
        if (startMode) {
            if (startChooserShown) return
            startChooserShown = true
            if (!playerTvRemote() && !forceHorizontal) {
                runCatching { requestedOrientation = SCREEN_ORIENTATION_PORTRAIT }
            }
            startChoicePending = !forDownload
        }
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        serverChooserDialog = dialog
        var pageRef: ServerStreamsPage? = null

        fun syncFromSession() {
            val id = liveSessionId ?: return
            if (!dialog.isShowing) return
            val current = runCatching { StreamsLive.peek(id) }.getOrDefault(emptyList())
            if (current.isEmpty()) return
            val have = HashSet<String>(sources.size + current.size)
            for (s in sources) have.add(s.identityKey())
            var added = false
            val out = sources.toMutableList()
            for (s in current) {
                if (!have.add(s.identityKey())) continue
                out += runCatching { s.toPlayerSource() }.getOrNull() ?: continue
                added = true
            }
            if (added) sources = out
        }

        fun addonOf(src: PlayerSource): String =
            src.providerName.trim().ifBlank { serverGroup(src) }

        fun subOf(src: PlayerSource): String {
            val quality = com.hikari.app.data.ServerMeta.rowQuality(src.name, src.details)
            var facts = com.hikari.app.data.ServerMeta.enrichedDetails(src.name, src.details, src.url)
            if (quality != "SRC") {
                val segs = facts.split(" \u2022 ").toMutableList()
                if (segs.isNotEmpty() && segs[0].equals(quality, ignoreCase = true)) segs.removeAt(0)
                facts = segs.joinToString(" \u2022 ")
            }
            val badgeLine = listOfNotNull(
                if (src.isM3u8) "HLS" else null,
                if (src.isMpd) "DASH" else null,
                if (src.isTorrent || src.torrentStream) "TORRENT" else null,
                if (src.subtitles.isNotEmpty()) "SUBS " + src.subtitles.size else null,
            ).joinToString(" \u00B7 ")
            return listOf(if (quality != "SRC") quality else "", badgeLine, facts)
                .filter { it.isNotBlank() }
                .joinToString(" \u00B7 ")
        }

        fun buildState(): ServerStreamsPage.State {
            val snap = sources
            val originIdx = snap.indices.filter { snap[it].isFromOrigin() }
            val restIdx = snap.indices.filter { !snap[it].isFromOrigin() }
            val items = (originIdx + restIdx).map { i ->
                val src = snap[i]
                ServerStreamsPage.Item(
                    index = i,
                    title = serverLabel(src),
                    sub = subOf(src),
                    addon = addonOf(src),
                    selected = isSelectedRow(i),
                )
            }
            val tally = ContentRepository.crossTally
            val runningNames = (tally.running.values + tally.primaryRunning.values)
                .map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val searching = tally.running.size + tally.primaryRunning.size > 0 ||
                ContentRepository.unfinishedSearchCount() > 0
            val names = ArrayList<String>()
            for (item in items) if (names.none { n -> n.equals(item.addon, ignoreCase = true) }) names.add(item.addon)
            for (n in runningNames) if (names.none { x -> x.equals(n, ignoreCase = true) }) names.add(n)
            val addons = names.map { n ->
                ServerStreamsPage.Addon(n, runningNames.any { r -> r.equals(n, ignoreCase = true) })
            }
            return ServerStreamsPage.State(items, addons, searching, chooserEmptyNote)
        }

        fun refresh() {
            if (!dialog.isShowing) return
            pageRef?.update(buildState())
        }

        val onPlay: (Int) -> Unit = { i ->
            if (forDownload) {
                startChoicePending = false
                serverPickActed = true
                currentIndex = i
                pickedByUser = true
                dialog.dismiss()
                showDownloadDialog()
            } else if (shouldPlayTap(i)) {
                startChoicePending = false
                serverPickActed = true
                noSubsRetry = false
                com.hikari.app.data.Logs.log(
                    "Player",
                    "chooser tap server ${i + 1}/${sources.size} \"${sources.getOrNull(i)?.name ?: "?"}\"",
                )
                dialog.dismiss()
                playSource(i)
                pickedByUser = true
            } else {
                android.widget.Toast.makeText(
                    this@PlayerActivity, I18n.t("Already playing this server."),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        val onDownload: (Int) -> Unit = { i ->
            startChoicePending = false
            serverPickActed = true
            currentIndex = i
            pickedByUser = true
            dialog.dismiss()
            showDownloadDialog()
        }
        val onExternal: (Int) -> Unit = ext@{ i ->
            val url = sources.getOrNull(i)?.url.orEmpty()
            if (url.isBlank() || !url.startsWith("http", ignoreCase = true)) {
                android.widget.Toast.makeText(
                    this@PlayerActivity, I18n.t("No link to open."), android.widget.Toast.LENGTH_SHORT
                ).show()
                return@ext
            }
            runCatching {
                startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                    }
                )
            }.onFailure {
                android.widget.Toast.makeText(
                    this@PlayerActivity, I18n.t("No app can open this link."), android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        val onLongPick: (Int) -> Unit = { i ->
            val src = sources.getOrNull(i)
            if (src != null) {
                val labels = ArrayList<String>()
                val acts = ArrayList<() -> Unit>()
                if (!forDownload) {
                    labels.add(I18n.t("Play"))
                    acts.add { onPlay(i) }
                }
                labels.add(I18n.t("Download"))
                acts.add { onDownload(i) }
                if (src.url.startsWith("http", ignoreCase = true)) {
                    labels.add(I18n.t("Open in browser"))
                    acts.add { onExternal(i) }
                }
                android.app.AlertDialog.Builder(this@PlayerActivity)
                    .setItems(labels.toTypedArray()) { d, which ->
                        d.dismiss()
                        acts.getOrNull(which)?.invoke()
                    }
                    .show()
            }
        }

        val epS = intent.getIntExtra("histEpisodeSeason", 0)
        val epN = intent.getIntExtra("histEpisodeNumber", 0)
        val epNm = intent.getStringExtra("histEpisodeName").orEmpty().trim()
        val showTitle = intent.getStringExtra("title").orEmpty().ifBlank { "Sources" }
        val epLabel = when {
            epS > 0 && epN > 0 -> "S$epS E$epN"
            epN > 0 -> "Episode $epN"
            else -> ""
        }
        val epNameUseful = epLabel.isNotBlank() && epNm.isNotBlank() &&
            !epNm.equals("Episode $epN", ignoreCase = true) && !epNm.equals(epLabel, ignoreCase = true)
        val mainTitle = if (epNameUseful) epNm else showTitle
        val subTitle = if (epNameUseful) showTitle else ""
        val artModel: Any? =
            intent?.getStringArrayListExtra("serverArts")?.firstOrNull { it.isNotBlank() }
                ?: intent?.getStringExtra("serverArt")?.takeIf { it.isNotBlank() }
                ?: PosterLoader.model(intent?.getStringExtra("bannerBackdrop")?.takeIf { it.isNotBlank() })
                ?: PosterLoader.model(intent?.getStringExtra("histPoster")?.takeIf { it.isNotBlank() })

        val tvTitleLogo: Any? = if (playerTvRemote()) {
            PosterLoader.model(intent?.getStringExtra("titleLogo")?.takeIf { it.isNotBlank() })
        } else null
        val tvMetaLine = intent?.getStringExtra("serverMeta").orEmpty()
        val page = ServerStreamsPage(
            activity = this,
            episodeLabel = epLabel,
            mainTitle = mainTitle,
            subTitle = subTitle,
            artModel = artModel,
            isTv = playerTvRemote(),
            loadImage = { iv, model -> runCatching { iv.load(model) } },
            focusRing = { tvFocusRing() },
            onBack = { dialog.dismiss() },
            onRefresh = {
                chooserEmptyNote = null
                liveSessionId?.let { runCatching { StreamsLive.requestRefresh(it) } }
                refresh()
            },
            onPick = onPlay,
            onLongPick = onLongPick,
            logoModel = tvTitleLogo,
            metaLine = tvMetaLine,
        )
        pageRef = page

        val uiHandler = Handler(Looper.getMainLooper())
        val repaint = Runnable {
            if (dialog.isShowing) {
                syncFromSession()
                refresh()
            }
        }
        val watcher: () -> Unit = {
            uiHandler.removeCallbacks(repaint)
            uiHandler.postDelayed(repaint, 250L)
        }
        sourcesWatchers.add(watcher)
        var ticker: Job? = null

        dialog.setOnDismissListener {
            ticker?.cancel()
            uiHandler.removeCallbacks(repaint)
            sourcesWatchers.remove(watcher)
            page.stop()
            if (serverChooserDialog === dialog) serverChooserDialog = null
            if (startMode && !playerTvRemote() && !serverPickActed) {
                runCatching { requestedOrientation = SCREEN_ORIENTATION_UNSPECIFIED }
            }
            val switchRestore = episodeSwitchRestore
            episodeSwitchRestore = null
            if (switchRestore != null && !serverPickActed) {
                startChoicePending = false
                runCatching { switchRestore() }
            } else if (startChoicePending) {
                startChoicePending = false
                if (!isFinishing && !isDestroyed && !isChangingConfigurations) finish()
            }
            if (forDownload && !serverPickActed && !playbackCommitted && !isFinishing) finish()
        }

        dialog.setContentView(
            page.root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(0xFF0C0C0C.toInt()))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= 28) {
                val lp = w.attributes
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                w.attributes = lp
            }
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(page.root) { _, insets ->
            val b = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            page.setInsets(b.top, b.bottom, b.left, b.right)
            insets
        }
        dialog.show()
        page.root.requestApplyInsets()
        syncFromSession()
        refresh()
        page.requestInitialFocus()

        ticker = lifecycleScope.launch {
            var autoRetried = false
            while (dialog.isShowing) {
                syncFromSession()
                if (sources.isNotEmpty() && chooserEmptyNote != null) chooserEmptyNote = null
                refresh()
                val tally = ContentRepository.crossTally
                val searchingNow = tally.running.size + tally.primaryRunning.size > 0 ||
                    ContentRepository.unfinishedSearchCount() > 0
                val sessionSize = liveSessionId?.let {
                    runCatching { StreamsLive.flow(it).value.size }.getOrDefault(0)
                } ?: 0
                if (!autoRetried && !searchingNow && sources.isEmpty() && sessionSize == 0 && dialog.isShowing) {
                    val lastVerdict = liveSessionId?.let {
                        runCatching { StreamsLive.statusFlow(it).value }.getOrNull()
                    }
                    if (lastVerdict == null || !isNoResultVerdict(lastVerdict)) {
                        autoRetried = true
                        liveSessionId?.let { runCatching { StreamsLive.requestRefresh(it) } }
                    }
                }
                delay(1000)
            }
        }
    }

    private fun crossSearchHint(): String? {
        val tally = ContentRepository.crossTally
        val asked = tally.asked.values.toList() + tally.primaryAsked.values.toList()
        if (asked.isEmpty()) return null
        val running = tally.running.size + tally.primaryRunning.size
        val found = tally.found.size + tally.primaryFound.size
        val byEngine = asked.groupingBy { it }.eachCount().entries
            .sortedBy { it.key }
            .joinToString(", ") { e ->
                val total = tally.installed[e.key]
                if (total != null && total > e.value) "${e.key} ${e.value} of $total" else "${e.key} ${e.value}"
            }
        val allVerdicts = tally.verdict.values.toList()
        val verdicts = allVerdicts.filterNot {
            com.hikari.app.net.CloudflareVerifier.isVerificationMessage(it.substringAfter(" — ", it)) ||
                ContentRepository.crossReasonBucket(it.substringAfter(" — ", it)) in
                ContentRepository.CROSS_QUIET_BUCKETS
        }
        val servers = if (found > 0) ", $found with servers" else ", no server from them"
        val breakdown = if (verdicts.isNotEmpty()) {
            val buckets = LinkedHashMap<String, Int>()
            for (v in verdicts) {
                val b = ContentRepository.crossReasonBucket(v.substringAfter(" — ", v))
                buckets[b] = (buckets[b] ?: 0) + 1
            }
            buckets.entries.sortedByDescending { it.value }.take(3)
                .joinToString(", ") {
                    "${it.value} ${ContentRepository.crossBucketLabel(it.key)}"
                }
        } else ""
        val why = if (running == 0 && found == 0) {
            val actionable = verdicts.firstOrNull {
                val b = ContentRepository.crossReasonBucket(it)
                b == "could not load" || b == "search error" || b == "timed out"
            } ?: verdicts.firstOrNull()
            actionable?.let { " · e.g. " + oneLine(it).take(56) }.orEmpty()
        } else ""
        val unfinished = ContentRepository.unfinishedSearchCount()
        val state = when {
            running > 0 && ContentRepository.crossStatusQuietForMs() < SEARCH_QUIET_MS ->
                "$running still searching"
            unfinished > 0 || ContentRepository.anySweepBusy() -> "pass over, still searching"
            else -> "done"
        }
        return "Asked ${asked.size} other repos ($byEngine) — $state$servers" +
            (if (breakdown.isBlank()) "" else " · $breakdown") + why
    }

    private fun oneLine(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    private fun showQualityDialog() {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val rows = mutableListOf<TrackRow>()
        var overrideSelected = false
        for (group in groups) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val label = listOfNotNull(
                    f.height.takeIf { it > 0 }?.let { "${it}p" },
                    f.width.takeIf { it > 0 }?.let { "${it}px" },
                ).joinToString(" \u00B7 ").ifBlank { "Track ${i + 1}" }
                val bitrate = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).toLong()
                if (overrideSelects(p, group, i)) overrideSelected = true
                rows.add(
                    TrackRow(
                        label = label,
                        sub = null,
                        badge = bitrateBadge(bitrate),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val indexMap = HashMap<Int, Pair<Tracks.Group, Int>>()
        val options = mutableListOf(
            GlassOption(
                I18n.t("Auto (adaptive)"),
                I18n.t("Automatically adjusts to your connection"),
                selected = !overrideSelected,
            )
        )
        rows.forEachIndexed { i, row ->
            indexMap[i + 1] = row.group to row.index
            options.add(
                GlassOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = overrideSelected && overrideSelects(p, row.group, row.index),
                )
            )
        }
        showGlassMenu(
            I18n.t("Video quality"),
            options,
            hint = I18n.t("Higher quality uses more data"),
            iconRes = R.drawable.ic_quality,
        ) { which ->
            userPickedQuality = true
            if (which == 0) {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    .build()
            } else {
                val (group, ti) = indexMap[which] ?: return@showGlassMenu
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setOverrideForType(
                        TrackSelectionOverride(group.mediaTrackGroup, ImmutableList.of(ti))
                    )
                    .build()
            }
        }
    }

    private fun overrideSelects(player: ExoPlayer, group: Tracks.Group, index: Int): Boolean {
        val override = player.trackSelectionParameters.overrides[group.mediaTrackGroup]
            ?: return false
        return override.trackIndices.any { it == index }
    }

    private fun pickedRow(rows: List<TrackRow>, pick: TrackPick?): TrackRow? {
        if (pick == null) return null
        return rows.firstOrNull { r ->
            pick.matches(r.group.mediaTrackGroup.getFormat(r.index), r.index)
        } ?: rows.firstOrNull { r ->
            pick.matches(r.group.mediaTrackGroup.getFormat(r.index), r.index, loose = true)
        }
    }

    private fun showSubsDialog(waitedForTracks: Boolean = false) {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (groups.isEmpty() && !waitedForTracks && p.playbackState != Player.STATE_READY) {
            lifecycleScope.launch {
                for (i in 0 until 12) {
                    val done = player?.let { pl ->
                        pl.playbackState == Player.STATE_READY ||
                            pl.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
                    } ?: true
                    if (done) break
                    delay(200)
                }
                if (isFinishing || isDestroyed) return@launch
                showSubsDialog(waitedForTracks = true)
            }
            return
        }
        if (groups.isEmpty() &&
            sources.getOrNull(currentIndex)?.subtitles?.isNotEmpty() == true
        ) {
            Toast.makeText(
                this,
                I18n.t("This server's subtitles couldn't be loaded"),
                Toast.LENGTH_SHORT,
            ).show()
        }
        val params = p.trackSelectionParameters
        val textDisabled = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

        if (!addonSubsFetched && !addonSubsRunning) startAddonSubtitleFetch()

        val rows = mutableListOf<TrackRow>()
        var overrideSelected = false
        for (group in groups) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val lang = languageOf(f.language)
                val userFile = f.label?.takeIf { isUserSubLabel(it) }?.removePrefix(USER_SUB_PREFIX)
                val primary = when {
                    userFile != null -> userFile
                    else -> lang ?: trackLabel(f.label ?: f.id, i)
                }
                val sub = if (userFile != null) lang else trackSub(primary, f.label, f.id)
                if (!textDisabled && overrideSelects(p, group, i)) overrideSelected = true
                rows.add(
                    TrackRow(
                        label = primary,
                        sub = sub,
                        badge = codecBadge(f.sampleMimeType),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val pickRow = pickedRow(rows, pickText)
        if (!textDisabled && pickRow != null) overrideSelected = true
        val options = mutableListOf(
            GlassOption(I18n.t("Off"), I18n.t("Hide captions completely"), selected = textDisabled && !overrideSelected),
            GlassOption(
                I18n.t("Auto"), I18n.t("Follow the stream's default captions"),
                selected = !textDisabled && !overrideSelected,
            ),
        )
        val settingsRow = options.size
        options.add(
            GlassOption(
                I18n.t("Subtitle settings"),
                I18n.t("Style, size, sync and position"),
                iconRes = R.drawable.ic_settings,
                marker = RowMarker.ICON,
            )
        )
        val searchRow = options.size
        options.add(
            GlassOption(
                I18n.t("Load from internet"),
                I18n.t("Search every subtitle addon"),
                iconRes = R.drawable.ic_search,
                marker = RowMarker.ICON,
            )
        )
        val translateRow = options.size
        options.add(
            GlassOption(
                I18n.t("Translate subtitle"),
                I18n.t("Any language to your language, in seconds"),
                iconRes = R.drawable.ic_subtitles,
                marker = RowMarker.ICON,
            )
        )
        val addSubRow = options.size
        options.add(
            GlassOption(
                I18n.t("Add external subtitle"),
                I18n.t("Pick a subtitle file from this device"),
                iconRes = R.drawable.ic_download,
                marker = RowMarker.ICON,
            )
        )
        val genSubRow = options.size
        options.add(
            GlassOption(
                if (subtitleGenJob?.isActive == true) I18n.t("Stop writing subtitle") else I18n.t("Make subtitle from voice"),
                I18n.t("Listen to the video's sound and write the subtitle"),
                iconRes = R.drawable.ic_subtitles,
                marker = RowMarker.ICON,
            )
        )
        val removeSubRow = if (userSubs.isNotEmpty()) options.size else -1
        if (removeSubRow >= 0) {
            options.add(
                GlassOption(
                    I18n.t("Remove added subtitles"),
                    userSubs.joinToString(", ") { it.fileName }.take(64),
                    iconRes = R.drawable.ic_close,
                    marker = RowMarker.ICON,
                )
            )
        }
        val trackBase = options.size
        val indexMap = HashMap<Int, Pair<Tracks.Group, Int>>()
        rows.forEachIndexed { i, row ->
            indexMap[trackBase + i] = row.group to row.index
            options.add(
                GlassOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = !textDisabled &&
                        (overrideSelects(p, row.group, row.index) || row === pickRow),
                )
            )
        }

        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        subsDialog?.let { old ->
            subsDialog = null
            old.setOnDismissListener(null)
            old.dismiss()
        }
        subsDialog = dialog
        dialog.setOnDismissListener { if (subsDialog === dialog) subsDialog = null }
        val trackList = optionList()
        options.forEachIndexed { idx, option ->
            addOptionRow(trackList, option) {
                userPickedSubs = true
                when (idx) {
                    0 -> {
                        textOff = true
                        pickText = null
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                    }
                    1 -> {
                        textOff = false
                        pickText = null
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .build()
                    }
                    settingsRow -> {
                        dialog.dismiss()
                        showSubtitleSettingsDialog()
                    }
                    searchRow -> {
                        dialog.dismiss()
                        showSubtitleSearchDialog()
                    }
                    translateRow -> showSubtitleTranslateDialog()
                    addSubRow -> {
                        externalSubLauncher?.launch(arrayOf("*/*"))
                    }
                    genSubRow -> {
                        if (subtitleGenJob?.isActive == true) stopSubtitleGen() else generateSubtitleFromVoice()
                    }
                    removeSubRow -> removeUserSubs()
                    else -> {
                        val (group, ti) = indexMap[idx] ?: return@addOptionRow
                        val format = group.mediaTrackGroup.getFormat(ti)
                        textOff = false
                        val pick = TrackPick(C.TRACK_TYPE_TEXT, format.language, format.label, ti)
                        pickText = pick
                        val live = player ?: return@addOptionRow
                        val liveGroups = live.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                        var targetGroup: Tracks.Group? = null
                        var targetIndex = -1
                        outer@ for (loose in listOf(false, true)) {
                            for (g in liveGroups) {
                                val mg = g.mediaTrackGroup
                                for (i in 0 until mg.length) {
                                    if (!pick.matches(mg.getFormat(i), i, loose)) continue
                                    targetGroup = g
                                    targetIndex = i
                                    break@outer
                                }
                            }
                        }
                        val tg = targetGroup
                        val applied = if (tg != null) {
                            live.trackSelectionParameters = live.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                .setOverrideForType(
                                    TrackSelectionOverride(tg.mediaTrackGroup, ImmutableList.of(targetIndex))
                                )
                                .build()
                            live.currentTracks.groups.any { it.mediaTrackGroup === tg.mediaTrackGroup } &&
                                overrideSelects(live, tg, targetIndex)
                        } else false
                        Toast.makeText(
                            this,
                            if (applied) I18n.t("Subtitle: %s").replace("%s", option.label)
                            else I18n.t("Subtitle will apply when tracks load"),
                            Toast.LENGTH_SHORT,
                        ).show()
                        confirmTrackPick(C.TRACK_TYPE_TEXT)
                    }
                }
                dialog.dismiss()
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(trackList, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        presentGlass(
            dialog,
            "Subtitles",
            root,
            620f,
            hint = I18n.t("Applies while captions are on."),
            iconRes = R.drawable.ic_subtitles,
            rowHosts = listOf(trackList),
            headerActions = listOf(
                R.drawable.ic_settings to {
                    dialog.dismiss()
                    showSubtitleSettingsDialog()
                },
                R.drawable.ic_search to {
                    dialog.dismiss()
                    showSubtitleSearchDialog()
                },
            ),
        )
    }

    private fun showSubtitleSettingsDialog() {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)

        fun pill(text: String, onClick: () -> Unit): TextView {
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(0x1AFFFFFF.toInt())
                setStroke((1 * density).toInt().coerceAtLeast(1), withAlpha(accentMidColor, 0.55f))
            }
            return TextView(this).apply {
                this.text = text
                dpText(11f)
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                background = bg
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding((9 * density).toInt(), (4 * density).toInt(), (9 * density).toInt(), (4 * density).toInt())
                setOnClickListener { onClick() }
            }
        }
        fun rowLabel(text: String): TextView = TextView(this).apply {
            this.text = text
            dpText(12f)
            setTextColor(0xFFE6EAF3.toInt())
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        fun valueLabel(text: String): TextView = TextView(this).apply {
            this.text = text
            dpText(11f)
            setTextColor(0xFF9AA5B5.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        fun weightSpacer(): View = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        fun controlRow(label: String, vararg controls: Pair<View, Float>): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    (10 * density).toInt(), (4 * density).toInt(),
                    (10 * density).toInt(), (4 * density).toInt()
                )
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = if (isTestingSkin()) 12f * density else 999f
                    setColor(if (isTestingSkin()) 0xFF232328.toInt() else 0x14FFFFFF.toInt())
                }
                addView(rowLabel(label), LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
                val cluster = LinearLayout(this@PlayerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    controls.forEachIndexed { i, (v, weight) ->
                        addView(v, LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, weight,
                        ).apply {
                            if (i > 0) marginStart = (6 * density).toInt()
                        })
                    }
                }
                addView(cluster, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (4 * density).toInt() })
            }

        val sizeValue = valueLabel("${(subtitleScale * 100).toInt()}%")
        fun applySize() {
            sizeValue.text = "${(subtitleScale * 100).toInt()}%"
            subsPrefs.edit().putFloat("sub_scale", subtitleScale).apply()
            applySubtitleSize(subtitleScale)
        }
        val syncValue = valueLabel(syncLabel(subtitleOffsetMs))
        fun applySync() {
            syncValue.text = syncLabel(subtitleOffsetMs)
            subsPrefs.edit().putLong("sub_offset", subtitleOffsetMs).apply()
            attachExternalSubtitles()
            if (subtitleOffsetMs != 0L && pickText != null &&
                !(pickText?.label?.startsWith(USER_SUB_PREFIX) == true)
            ) {
                Toast.makeText(
                    this,
                    I18n.t("Sync moves downloaded subtitles — this one is part of the stream"),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        val posValue = valueLabel("${(subtitlePosition * 100).toInt()}%")
        fun applyPos() {
            posValue.text = "${(subtitlePosition * 100).toInt()}%"
            subsPrefs.edit().putFloat("sub_pos", subtitlePosition).apply()
            applySubtitlePosition(subtitlePosition)
        }
        posValue.setOnClickListener { subtitlePosition = 0.14f; applyPos() }
        syncValue.setOnClickListener { subtitleOffsetMs = 0L; applySync() }

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addRow(row: LinearLayout) {
            list.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), 0)
            })
        }
        addRow(controlRow(
            I18n.t("Caption style"),
            valueLabel(subtitleStyle.summary()) to 1.6f,
            pill(I18n.t("Change")) { dialog.dismiss(); showSubtitleStyleDialog() } to 1f,
        ))
        addRow(controlRow(
            I18n.t("Text size"),
            pill("A−") { subtitleScale = (subtitleScale - 0.1f).coerceIn(0.5f, 2.5f); applySize() } to 1f,
            sizeValue to 1f,
            pill("A+") { subtitleScale = (subtitleScale + 0.1f).coerceIn(0.5f, 2.5f); applySize() } to 1f,
        ))
        addRow(controlRow(
            I18n.t("Sync"),
            pill("−0.5s") { subtitleOffsetMs = (subtitleOffsetMs - 500L).coerceIn(-30000L, 30000L); applySync() } to 1f,
            syncValue to 1f,
            pill("+0.5s") { subtitleOffsetMs = (subtitleOffsetMs + 500L).coerceIn(-30000L, 30000L); applySync() } to 1f,
        ))
        addRow(controlRow(
            I18n.t("Position"),
            pill(I18n.t("Lower")) { subtitlePosition = (subtitlePosition - 0.02f).coerceIn(0.02f, 0.60f); applyPos() } to 1f,
            posValue to 1f,
            pill(I18n.t("Higher")) { subtitlePosition = (subtitlePosition + 0.02f).coerceIn(0.02f, 0.60f); applyPos() } to 1f,
        ))
        val autoSites = valueLabel(if (autoSubtitleSites) I18n.t("On") else I18n.t("Off"))
        fun applyAutoSites() {
            autoSites.text = if (autoSubtitleSites) I18n.t("On") else I18n.t("Off")
            subsPrefs.edit().putBoolean("sub_auto_sites", autoSubtitleSites).apply()
            if (autoSubtitleSites && addonSubs.isEmpty()) startAddonSubtitleFetch(force = true)
        }
        addRow(controlRow(
            I18n.t("Find subtitles automatically"),
            autoSites to 1f,
            pill(if (autoSubtitleSites) I18n.t("Turn off") else I18n.t("Turn on")) {
                autoSubtitleSites = !autoSubtitleSites
                applyAutoSites()
            } to 1.4f,
        ))

        presentGlass(
            dialog,
            I18n.t("Subtitle settings"),
            list,
            620f,
            hint = if (autoSubtitleSites) {
                I18n.t("Applies while captions are on.") + " · " +
                    I18n.t("Searches %s subtitle sites and every addon")
                        .replace("%s", com.hikari.app.subtitles.SubtitleSites.ALL.size.toString())
            } else {
                I18n.t("Applies while captions are on.")
            },
            iconRes = R.drawable.ic_settings,
            rowHosts = listOf(list),
        )
    }

    private fun showSubtitleSearchDialog() {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val status = TextView(this).apply {
            dpText(10f)
            setTextColor(0xFF9AA5B5.toInt())
            includeFontPadding = false
            visibility = View.GONE
        }

        val seed = subtitleSearchSeed()
        val input = EditText(this).apply {
            setText(seed)
            hint = I18n.t("Title to search for")
            setHintTextColor(0x88FFFFFF.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            dpText(12f)
            includeFontPadding = false
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(0x1AFFFFFF.toInt())
                setStroke((1 * density).toInt().coerceAtLeast(1), 0x33FFFFFF)
            }
            setPadding(
                (12 * density).toInt(), (8 * density).toInt(),
                (12 * density).toInt(), (8 * density).toInt()
            )
        }

        fun accentPill(text: String): TextView = TextView(this).apply {
            this.text = text
            dpText(11f)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(withAlpha(accentMidColor, 0.22f))
                setStroke((1 * density).toInt().coerceAtLeast(1), withAlpha(accentMidColor, 0.85f))
            }
            setPadding(
                (14 * density).toInt(), (8 * density).toInt(),
                (14 * density).toInt(), (8 * density).toInt()
            )
            isClickable = true
            isFocusable = true
        }

        val searchBtn = accentPill(I18n.t("Search"))
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        content.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (10 * density).toInt(), (4 * density).toInt(),
                    (10 * density).toInt(), (4 * density).toInt()
                )
                addView(input, LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = (8 * density).toInt() })
                addView(searchBtn)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        content.addView(status, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(
                (13 * density).toInt(), (8 * density).toInt(),
                (13 * density).toInt(), 0
            )
        })
        content.addView(results, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        fun setStatus(text: String?) {
            status.text = text.orEmpty()
            status.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        fun setBusy(busy: Boolean) {
            searchBtn.isEnabled = !busy
            searchBtn.alpha = if (busy) 0.55f else 1f
            searchBtn.text = if (busy) I18n.t("Searching…") else I18n.t("Search")
        }

        val episode = currentEpisode()
        val base = favouriteItem
        val wanted = com.hikari.app.i18n.I18n.currentTag.substringBefore('-').lowercase()

        var langFilter = subsPrefs.getString("sub_lang_filter", "").orEmpty()
        var lastQuery = ""
        var searchDone = false

        val siteTracks = java.util.Collections.synchronizedList(
            ArrayList<com.hikari.app.subtitles.SiteTrack>()
        )
        val addonTracks = java.util.Collections.synchronizedList(ArrayList<SubtitleSource>())
        val counts = java.util.Collections.synchronizedMap(LinkedHashMap<String, Int>())
        val failures = java.util.Collections.synchronizedList(ArrayList<String>())
        val idsTried = java.util.Collections.synchronizedList(ArrayList<String>())
        var lastRender = 0L

        fun render(query: String, isDone: Boolean) {
            val now = System.currentTimeMillis()
            if (!isDone && now - lastRender < 250L) return
            lastRender = now
            val filterCode = langFilter
            fun keep(lang: String): Boolean = filterCode.isBlank() ||
                com.hikari.app.subtitles.SubtitleLang.of(lang).code == filterCode

            val siteList = synchronized(siteTracks) {
                siteTracks.withIndex()
                    .sortedWith(
                        compareBy(
                            { com.hikari.app.subtitles.SubtitleLang.rank(it.value.lang, wanted) },
                            { -it.value.downloads },
                            { it.index },
                        )
                    )
                    .map { it.value }
            }.filter { keep(it.lang) }
            val addonList = synchronized(addonTracks) {
                addonTracks.withIndex()
                    .sortedWith(
                        compareBy(
                            { com.hikari.app.subtitles.SubtitleLang.rank(it.value.lang, wanted) },
                            { it.index },
                        )
                    )
                    .map { it.value }
            }.filter { keep(it.lang) }
            val total = siteList.size + addonList.size
            val countsText = if (isDone && filterCode.isNotBlank()) {
                val narrowed = LinkedHashMap<String, Int>()
                for (t in siteList) narrowed[t.siteName] = (narrowed[t.siteName] ?: 0) + 1
                for (s in addonList) narrowed[s.name] = (narrowed[s.name] ?: 0) + 1
                narrowed.entries.joinToString(" · ") { "${it.key} ${it.value}" }
            } else synchronized(counts) {
                counts.entries.joinToString(" · ") { "${it.key} ${it.value}" }
            }
            val langName = if (filterCode.isBlank()) ""
            else com.hikari.app.subtitles.SubtitleLang.of(filterCode).label
            results.removeAllViews()
            when {
                !isDone -> setStatus(
                    I18n.t("Searching…") + if (countsText.isBlank()) "" else "   " + countsText
                )

                total == 0 -> {
                    val ids = synchronized(idsTried) { idsTried.distinct() }
                    val down = synchronized(failures) { failures.toList() }
                    setStatus(
                        I18n.t("No subtitles found for \"%s\"").replace("%s", query) +
                            (if (langName.isBlank()) "" else " · " + langName) +
                            (if (countsText.isBlank()) "" else " · " + countsText) +
                            (if (down.isEmpty()) "" else " · " +
                                I18n.t("No answer from %s").replace("%s", down.joinToString(", "))) +
                            (if (ids.isEmpty()) "" else " · " + ids.joinToString(", "))
                    )
                }

                else -> {
                    setStatus(
                        I18n.t("Found %s subtitles").replace("%s", total.toString()) +
                            (if (langName.isBlank()) "" else " · " + langName) +
                            (if (countsText.isBlank()) "" else "   " + countsText)
                    )
                    var shown = 0
                    for (t in siteList) {
                        if (shown++ >= MAX_SUBTITLE_ROWS) break
                        val bits = ArrayList<String>(4)
                        bits += t.siteName
                        if (t.release.isNotBlank()) bits += t.release.take(70)
                        if (t.format.isNotBlank() && !t.format.equals("srt", true)) {
                            bits += t.format.uppercase()
                        }
                        if (t.trusted) bits += I18n.t("Trusted")
                        addOptionRow(
                            results,
                            GlassOption(
                                label = t.langLabel +
                                    if (t.hearingImpaired) " · " + I18n.t("Hearing impaired")
                                    else "",
                                sub = bits.joinToString(" · "),
                                iconRes = R.drawable.ic_download,
                                marker = RowMarker.ICON,
                            ),
                        ) {
                            dialog.dismiss()
                            applyRemoteSubtitle(com.hikari.app.subtitles.SubtitleSites.toSource(t))
                        }
                    }
                    for (s in addonList) {
                        if (shown++ >= MAX_SUBTITLE_ROWS) break
                        addOptionRow(
                            results,
                            GlassOption(
                                label = languageOf(s.lang) ?: s.lang.ifBlank { I18n.t("Subtitle") },
                                sub = s.name.ifBlank { I18n.t("Subtitle addon") },
                                iconRes = R.drawable.ic_download,
                                marker = RowMarker.ICON,
                            ),
                        ) {
                            dialog.dismiss()
                            applyRemoteSubtitle(s)
                        }
                    }
                }
            }
        }

        fun runSearch() {
            if (!searchBtn.isEnabled) return
            val typed = input.text.toString().trim()
            if (typed.isBlank()) {
                setStatus(I18n.t("Type a title to search for"))
                return
            }
            results.removeAllViews()
            siteTracks.clear()
            addonTracks.clear()
            counts.clear()
            failures.clear()
            idsTried.clear()
            lastQuery = ""
            searchDone = false
            setStatus(I18n.t("Searching…"))
            setBusy(true)
            val sites = com.hikari.app.subtitles.SubtitleSites.ALL
            lifecycleScope.launch {
                val addons = runCatching {
                    (applicationContext as HikariApp).providers.providers.value
                        .filterIsInstance<com.hikari.app.providers.StremioAddon>()
                        .filter { it.config.enabled }
                }.getOrDefault(emptyList())
                if (isFinishing || isDestroyed) return@launch
                if (addons.isEmpty() && sites.isEmpty()) {
                    setBusy(false)
                    setStatus(I18n.t("No subtitle source is available"))
                    return@launch
                }
                val isSeries = episode != null || base?.type == MediaType.SERIES
                val sameTitle = base != null &&
                    (typed.equals(base.title.trim(), true) || typed.equals(seed.trim(), true))
                val query = (if (sameTitle) base?.searchTitle.orEmpty() else typed)
                    .ifBlank { typed }
                lastQuery = query
                val known = if (sameTitle) base?.id.orEmpty() else ""
                val year = if (sameTitle) base?.year else null
                val imdb = if (known.startsWith("tt")) known else withContext(Dispatchers.IO) {
                    com.hikari.app.subtitles.SubtitleIds.imdb(
                        if (sameTitle) base else null, query, year, isSeries,
                    )
                }
                if (isFinishing || isDestroyed) return@launch
                if (imdb.isNotBlank()) idsTried.add(imdb)
                val q = com.hikari.app.subtitles.SubtitleQuery(
                    title = query,
                    year = year,
                    imdbId = imdb,
                    isSeries = isSeries,
                    season = episode?.season ?: 0,
                    episode = episode?.number ?: 0,
                    locale = if (langFilter.isBlank()) wanted else langFilter,
                )
                val addonItem = if (base != null) {
                    base.copy(id = "", title = query, originalTitle = "", posterUrl = null)
                } else {
                    AppMediaItem(providerId = "", id = "", title = query, type = MediaType.MOVIE)
                }
                coroutineScope {
                    for (site in sites) launch(Dispatchers.IO) {
                        val got = runCatching {
                            withTimeoutOrNull(SITE_SUBTITLE_MS) { site.search(q) }
                        }.getOrNull()
                        if (got == null) failures.add(site.name)
                        else siteTracks.addAll(got)
                        counts[site.name] = got?.size ?: 0
                        withContext(Dispatchers.Main) { runCatching { render(query, false) } }
                    }
                    for (addon in addons) launch(Dispatchers.IO) {
                        val lookup = runCatching {
                            withTimeoutOrNull(ADDON_SUBTITLE_MS) {
                                addon.subtitlesForDetailed(addonItem, episode)
                            }
                        }.getOrNull()
                        if (lookup == null) {
                            failures.add(addon.config.name)
                        } else {
                            idsTried.addAll(lookup.idsTried)
                            addonTracks.addAll(lookup.tracks)
                        }
                        counts[addon.config.name] = lookup?.tracks?.size ?: 0
                        withContext(Dispatchers.Main) { runCatching { render(query, false) } }
                    }
                }
                if (isFinishing || isDestroyed) return@launch
                setBusy(false)
                searchDone = true
                runCatching { render(query, true) }.onFailure {
                    setStatus(I18n.t("Something went wrong showing the results — try again."))
                }
            }
        }
        searchBtn.setOnClickListener { runSearch() }
        input.setOnEditorActionListener { _, _, _ -> runSearch(); true }

        val ctx = this
        val langStrip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val langCodes = ArrayList<String>()
        run {
            val common = listOf(
                "en", "hi", "ar", "fr", "es", "pt", "id", "bn", "ta", "te",
                "ml", "ur", "ru", "zh", "ja", "ko",
            )
            langCodes.add("")
            if (wanted.isNotBlank() && wanted != "en" && wanted in common) langCodes.add(wanted)
            for (c in common) if (c !in langCodes) langCodes.add(c)
        }
        val langChips = LinkedHashMap<String, TextView>()
        fun langLabelOf(code: String): String =
            if (code.isBlank()) I18n.t("All")
            else com.hikari.app.subtitles.SubtitleLang.of(code).label
        fun paintChips() {
            for ((code, chip) in langChips) {
                val on = code == langFilter
                (chip.background as? GradientDrawable)?.apply {
                    setColor(if (on) withAlpha(accentMidColor, 0.85f) else 0x1AFFFFFF)
                    setStroke(
                        (1 * density).toInt().coerceAtLeast(1),
                        if (on) withAlpha(accentMidColor, 0.95f) else 0x33FFFFFF,
                    )
                }
                chip.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xCCFFFFFF.toInt())
            }
        }
        fun chooseLang(code: String) {
            langFilter = code
            subsPrefs.edit().putString("sub_lang_filter", code).apply()
            paintChips()
            if (lastQuery.isNotBlank()) render(lastQuery, searchDone)
        }
        for (code in langCodes) {
            val chip = TextView(ctx).apply {
                text = langLabelOf(code)
                dpText(11f)
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                }
                setPadding(
                    (12 * density).toInt(), (6 * density).toInt(),
                    (12 * density).toInt(), (6 * density).toInt(),
                )
                isClickable = true
                isFocusable = true
                setOnClickListener { chooseLang(code) }
            }
            langChips[code] = chip
            langStrip.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (6 * density).toInt() },
            )
        }
        paintChips()
        val langBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((13 * density).toInt(), (6 * density).toInt(), 0, 0)
            addView(TextView(ctx).apply {
                text = I18n.t("Subtitle language")
                dpText(10f)
                setTextColor(0xFF9AA5B5.toInt())
                includeFontPadding = false
            })
            addView(
                android.widget.HorizontalScrollView(ctx).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(langStrip)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (5 * density).toInt() },
            )
        }
        content.addView(
            langBar,
            0,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        presentGlass(
            dialog,
            I18n.t("Load from internet"),
            content,
            620f,
            hint = if (episode != null) {
                I18n.t("Season %s episode %s")
                    .replaceFirst("%s", "${episode.season}")
                    .replaceFirst("%s", "${episode.number}") + " · " +
                    I18n.t("Searches %s subtitle sites and every addon")
                        .replace("%s", com.hikari.app.subtitles.SubtitleSites.ALL.size.toString())
            } else {
                I18n.t("Searches %s subtitle sites and every addon")
                    .replace("%s", com.hikari.app.subtitles.SubtitleSites.ALL.size.toString())
            },
            iconRes = R.drawable.ic_search,
            rowHosts = listOf(results),
            fillFractionX = 0.90f,
            fillFractionY = 0.88f,
        )
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
        input.requestFocus()
    }

    private fun applyRemoteSubtitle(s: SubtitleSource) {
        if (s.url.isBlank()) return
        val src = sources.getOrNull(currentIndex)
        Toast.makeText(this, I18n.t("Downloading subtitle…"), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val checked = withContext(Dispatchers.IO) {
                fetchSubtitleText(s, src?.headers.orEmpty())
            }
            if (checked == null) {
                Toast.makeText(
                    this@PlayerActivity,
                    I18n.t("That subtitle couldn't be downloaded"),
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            val langName = languageOf(s.lang) ?: s.lang.ifBlank { I18n.t("Subtitle") }
            val fileName = if (s.name.isNotBlank()) "$langName · ${s.name}" else langName
            val label = USER_SUB_PREFIX + fileName
            val mime = subtitleMimeOf(checked, s.url)
            val written = withContext(Dispatchers.IO) {
                writeSubtitleFile(shiftSubtitleText(checked, subtitleOffsetMs, s.url), s.url, mime)
            }
            if (written == null) {
                Toast.makeText(this@PlayerActivity, I18n.t("Couldn't read that file"), Toast.LENGTH_LONG).show()
                return@launch
            }
            userSubs.removeAll { it.label == label }
            userSubs.add(UserSubtitle(label, fileName, checked, mime, s.lang).also {
                it.uri = written
                it.forOffset = subtitleOffsetMs
            })
            textOff = false
            noSubsRetry = false
            Toast.makeText(this@PlayerActivity, I18n.t("Subtitle added"), Toast.LENGTH_SHORT).show()
            reattachSubtitles(label)
        }
    }

    private fun currentEpisode(): Episode? {
        liveEpisode?.let { return it }
        return intentEpisode()
    }

    private fun intentEpisode(): Episode? {
        val number = intent.getIntExtra("histEpisodeNumber", 0)
        if (number <= 0) return null
        return Episode(
            number = number,
            id = intent.getStringExtra("histEpisodeId").orEmpty(),
            season = intent.getIntExtra("histEpisodeSeason", 0).coerceAtLeast(1),
        )
    }

    private fun showSubtitleStyleDialog() {
        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun save(next: SubtitleStyle) {
            subtitleStyle = next.copySaved(subsPrefs)
            applySubtitleStyle()
        }

        fun hex(color: Int): String = if (android.graphics.Color.alpha(color) == 255) {
            String.format("#%06X", color and 0xFFFFFF)
        } else {
            String.format("#%02X%06X", android.graphics.Color.alpha(color), color and 0xFFFFFF)
        }

        fun paintPill(v: TextView, active: Boolean) {
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                val testing = isTestingSkin()
                if (testing && active) {
                    setColor(0xFF5A3D1E.toInt())
                    setStroke((1 * density).toInt().coerceAtLeast(1), 0xFFE8A33D.toInt())
                } else if (testing) {
                    setColor(0xFF232328.toInt())
                    setStroke((1 * density).toInt().coerceAtLeast(1), 0x22FFFFFF)
                } else if (active) {
                    setColor(withAlpha(accentMidColor, 0.22f))
                    setStroke((1 * density).toInt().coerceAtLeast(1), withAlpha(accentMidColor, 0.85f))
                } else {
                    setColor(0x1AFFFFFF.toInt())
                    setStroke((1 * density).toInt().coerceAtLeast(1), 0x22FFFFFF)
                }
            }
            v.setTextColor(0xFFFFFFFF.toInt())
        }

        fun pill(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
            this.text = text
            dpText(11f)
            setTextColor(0xFFC9D2E0.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(
                (9 * density).toInt(), (5 * density).toInt(),
                (9 * density).toInt(), (5 * density).toInt()
            )
            isClickable = true
            setOnClickListener { onClick() }
        }

        val toggles = ArrayList<() -> Unit>()
        fun refresh() {
            toggles.forEach { it() }
        }

        fun toggle(text: String, active: () -> Boolean, onClick: () -> Unit): TextView {
            val v = pill(text) { onClick(); refresh() }
            toggles.add { paintPill(v, active()) }
            return v
        }

        fun swatch(color: () -> Int, onClick: () -> Unit): TextView {
            val v = TextView(this).apply {
                text = ""
                includeFontPadding = false
                isClickable = true
                layoutParams = LinearLayout.LayoutParams((32 * density).toInt(), (22 * density).toInt())
                setOnClickListener { onClick(); refresh() }
            }
            toggles.add {
                val c = color()
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(c)
                    setStroke((1 * density).toInt().coerceAtLeast(1), 0x66FFFFFF)
                }
            }
            return v
        }

        fun rowLabel(text: String): TextView = TextView(this).apply {
            this.text = text
            dpText(12f)
            setTextColor(0xFFE6EAF3.toInt())
        }

        fun valueLabel(text: String): TextView = TextView(this).apply {
            this.text = text
            dpText(10.5f)
            setTextColor(0xFF9AA5B5.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            maxWidth = (108 * density).toInt()
        }

        fun controlRow(label: String, vararg controls: View): LinearLayout {
            val pills = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = LinearLayout.LAYOUT_DIRECTION_LTR
            }
            controls.forEachIndexed { i, control ->
                val lp = (control.layoutParams as? LinearLayout.LayoutParams)
                    ?: LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                if (i > 0) lp.marginStart = (5 * density).toInt()
                control.layoutParams = lp
                pills.addView(control)
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                clipToPadding = false
                setPadding(
                    (10 * density).toInt(), (7 * density).toInt(),
                    (10 * density).toInt(), (7 * density).toInt()
                )
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(0x14FFFFFF.toInt())
                }
                addView(rowLabel(label), LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
                addView(
                    sidewaysStrip(pills),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = (6 * density).toInt() }
                )
            }
        }

        fun addRow(row: View) {
            panel.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), 0)
            })
        }


        addRow(controlRow(
            "Caption style",
            toggle("Stream default", { !subtitleStyle.enabled }) {
                save(subtitleStyle.copy(enabled = false))
            },
            toggle("Custom", { subtitleStyle.enabled }) {
                save(subtitleStyle.copy(enabled = true))
            },
        ))

        val classic = SubtitleStyle(
            enabled = true, textColor = 0xFFFFFFFF.toInt(), edge = SubtitleStyle.EDGE_OUTLINE,
            edgeColor = 0xFF000000.toInt(), background = 0x00000000,
        )
        val cinema = SubtitleStyle(
            enabled = true, textColor = 0xFFFFEB3B.toInt(), edge = SubtitleStyle.EDGE_SHADOW,
            edgeColor = 0xFF000000.toInt(), background = 0x00000000,
        )
        val boxed = SubtitleStyle(
            enabled = true, textColor = 0xFFFFFFFF.toInt(), edge = SubtitleStyle.EDGE_NONE,
            background = 0xCC000000.toInt(),
        )
        val mono = SubtitleStyle(
            enabled = true, textColor = 0xFFE6EAF3.toInt(), edge = SubtitleStyle.EDGE_OUTLINE,
            edgeColor = 0xFF000000.toInt(), background = 0x00000000,
            bold = true, font = "monospace",
        )
        fun isPreset(s: SubtitleStyle): Boolean = subtitleStyle.enabled &&
            subtitleStyle.copy(enabled = true) == s
        addRow(controlRow(
            "Presets",
            toggle("Classic", { isPreset(classic) }) { save(classic) },
            toggle("Cinema", { isPreset(cinema) }) { save(cinema) },
            toggle("Boxed", { isPreset(boxed) }) { save(boxed) },
            toggle("Mono", { isPreset(mono) }) { save(mono) },
        ))

        fun edgeName(): String = when (subtitleStyle.edge) {
            SubtitleStyle.EDGE_OUTLINE -> I18n.t("Outline")
            SubtitleStyle.EDGE_SHADOW -> I18n.t("Shadow")
            else -> I18n.t("None")
        }
        val textValue = valueLabel(hex(subtitleStyle.textColor))
        val edgeColorValue = valueLabel(hex(subtitleStyle.edgeColor))
        val bgValue = valueLabel(hex(subtitleStyle.background))
        val fontValue = valueLabel(SubtitleFonts.label(subtitleStyle.font))
        val edgeValue = valueLabel(edgeName())
        toggles.add { textValue.text = hex(subtitleStyle.textColor) }
        toggles.add { edgeColorValue.text = hex(subtitleStyle.edgeColor) }
        toggles.add { bgValue.text = hex(subtitleStyle.background) }
        toggles.add { fontValue.text = SubtitleFonts.label(subtitleStyle.font) }
        toggles.add { edgeValue.text = edgeName() }

        fun pickColor(title: String, initial: Int, allowAlpha: Boolean, apply: (Int) -> Unit) {
            ColorPickerDialog(this, accentMidColor).show(title, initial, allowAlpha) { picked ->
                apply(picked)
                refresh()
            }
        }

        addRow(controlRow(
            "Text colour",
            swatch({ subtitleStyle.textColor }) {
                pickColor(I18n.t("Caption colour"), subtitleStyle.textColor, false) {
                    save(subtitleStyle.copy(textColor = it, enabled = true))
                }
            },
            textValue,
        ))

        addRow(controlRow(
            "Text",
            toggle("Bold", { subtitleStyle.bold }) {
                save(subtitleStyle.copy(bold = !subtitleStyle.bold, enabled = true))
            },
            toggle("Italic", { subtitleStyle.italic }) {
                save(subtitleStyle.copy(italic = !subtitleStyle.italic, enabled = true))
            },
        ))

        addRow(controlRow(
            "Edge",
            toggle("None", { subtitleStyle.edge == SubtitleStyle.EDGE_NONE }) {
                save(subtitleStyle.copy(edge = SubtitleStyle.EDGE_NONE, enabled = true))
            },
            toggle("Outline", { subtitleStyle.edge == SubtitleStyle.EDGE_OUTLINE }) {
                save(subtitleStyle.copy(edge = SubtitleStyle.EDGE_OUTLINE, enabled = true))
            },
            toggle("Shadow", { subtitleStyle.edge == SubtitleStyle.EDGE_SHADOW }) {
                save(subtitleStyle.copy(edge = SubtitleStyle.EDGE_SHADOW, enabled = true))
            },
            edgeValue,
        ))

        addRow(controlRow(
            "Edge colour",
            swatch({ subtitleStyle.edgeColor }) {
                pickColor(I18n.t("Edge colour"), subtitleStyle.edgeColor, false) {
                    save(subtitleStyle.copy(edgeColor = it, enabled = true))
                }
            },
            edgeColorValue,
        ))

        addRow(controlRow(
            "Background",
            swatch({ subtitleStyle.background }) {
                pickColor(I18n.t("Caption background"), subtitleStyle.background, true) {
                    save(subtitleStyle.copy(background = it, enabled = true))
                }
            },
            bgValue,
            toggle("Remove", { subtitleStyle.background == 0 }) {
                save(subtitleStyle.copy(background = 0, enabled = true))
            },
        ))

        addRow(controlRow(
            "Font",
            fontValue,
            pill("Change") { showFontMenu(dialog) { label -> fontValue.text = label } },
        ))

        addRow(controlRow(
            "Reset every caption setting",
            pill("Reset") {
                save(SubtitleStyle())
                refresh()
            },
        ))

        fontPicked = {
            fontValue.text = SubtitleFonts.label(subtitleStyle.font)
            refresh()
        }
        dialog.setOnDismissListener { fontPicked = null }

        presentGlass(
            dialog,
            "Caption style",
            panel,
            620f,
            hint = I18n.t("Applies to every subtitle, from any server."),
            iconRes = R.drawable.ic_subtitles,
            rowHosts = listOf(panel),
        )
    }

    private fun showFontMenu(parent: Dialog, onPicked: (String) -> Unit) {
        val options = ArrayList<GlassOption>()
        SubtitleFonts.FAMILIES.forEachIndexed { i, key ->
            options.add(
                GlassOption(
                    SubtitleFonts.label(key),
                    if (i == 0) I18n.t("The player's built-in caption font") else null,
                    selected = !SubtitleFonts.isFile(subtitleStyle.font) && subtitleStyle.font == key,
                )
            )
        }
        options.add(
            GlassOption(
                I18n.t("Pick a font file"),
                I18n.t("Use a .ttf or .otf from this device"),
                iconRes = R.drawable.ic_download,
                marker = RowMarker.ICON,
                selected = SubtitleFonts.isFile(subtitleStyle.font),
            )
        )
        showGlassMenu(
            I18n.t("Caption font"),
            options,
            hint = I18n.t("Applies to every subtitle, from any server."),
            iconRes = R.drawable.ic_subtitles,
            onDialog = { it.setOnDismissListener { parent.show() } },
        ) { i ->
            if (i < SubtitleFonts.FAMILIES.size) {
                subtitleStyle = subtitleStyle.copy(font = SubtitleFonts.FAMILIES[i], enabled = true)
                    .copySaved(subsPrefs)
                applySubtitleStyle()
                onPicked(SubtitleFonts.label(subtitleStyle.font))
            } else {
                fontLauncher?.launch(arrayOf("*/*"))
            }
        }
    }

    private fun syncLabel(offsetMs: Long): String = if (offsetMs == 0L) "0.0s" else String.format("%+.1fs", offsetMs / 1000.0)

    private fun applySubtitleSize(scale: Float) {
        runCatching { playerView?.getSubtitleView()?.setFractionalTextSize(0.0533f * scale) }
    }

    private fun applySubtitlePosition(fraction: Float, attempt: Int = 0) {
        runCatching {
            val v = playerView?.getSubtitleView()
            if (v == null) {
                if (attempt < 4) playerView?.postDelayed({ applySubtitlePosition(fraction, attempt + 1) }, 400L)
                return
            }
            v.setBottomPaddingFraction(fraction)
        }
    }

    private fun anchorSubtitlesToScreen() {
        runCatching {
            val pv = playerView ?: return
            val sub = pv.getSubtitleView() ?: return
            if (sub.parent === pv) return
            (sub.parent as? android.view.ViewGroup)?.removeView(sub)
            pv.addView(
                sub,
                1,
                android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
    }

    private fun applySubtitleStyle() {
        runCatching {
            val view = playerView?.getSubtitleView() ?: return
            view.setStyle(SubtitleFonts.captionStyle(this, subtitleStyle))
            view.setApplyEmbeddedStyles(!subtitleStyle.enabled)
            view.setApplyEmbeddedFontSizes(!subtitleStyle.enabled)
            applySubtitleSize(subtitleScale)
            applySubtitlePosition(subtitlePosition)
            anchorSubtitlesToScreen()
        }
    }

    private fun showAudioDialog(waitedForTracks: Boolean = false) {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (groups.isEmpty() && !waitedForTracks && p.playbackState != Player.STATE_READY) {
            lifecycleScope.launch {
                for (i in 0 until 12) {
                    val done = player?.let { pl ->
                        pl.playbackState == Player.STATE_READY ||
                            pl.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                    } ?: true
                    if (done) break
                    delay(200)
                }
                if (isFinishing || isDestroyed) return@launch
                showAudioDialog(waitedForTracks = true)
            }
            return
        }
        val rows = mutableListOf<TrackRow>()
        var overrideSelected = false
        for (group in groups) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val label = languageOf(f.language) ?: trackLabel(f.label ?: f.id, i)
                val sub = trackSub(label, f.label, f.id)
                if (overrideSelects(p, group, i)) overrideSelected = true
                rows.add(
                    TrackRow(
                        label = label,
                        sub = sub,
                        badge = channelsBadge(f.channelCount) ?: codecBadge(f.sampleMimeType),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val pickRow = pickedRow(rows, pickAudio)
        if (pickRow != null) overrideSelected = true
        val indexMap = HashMap<Int, Pair<Tracks.Group, Int>>()
        val options = mutableListOf(
            GlassOption(
                I18n.t("Default (adaptive)"),
                I18n.t("Use the track this stream marks as default"),
                selected = !overrideSelected,
            )
        )
        rows.forEachIndexed { i, row ->
            indexMap[i + 1] = row.group to row.index
            options.add(
                GlassOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = overrideSelects(p, row.group, row.index) || row === pickRow,
                )
            )
        }
        val variantMap = HashMap<Int, Int>()
        audioVariantsFor(currentIndex).forEach { (label, index, tagged) ->
            variantMap[options.size] = index
            val donorActive = index == dualAudioIndex
            options.add(
                GlassOption(
                    label = label,
                    sub = if (index == currentIndex) I18n.t("Playing now \u2014 %s").replace("%s", sources[index].name)
                    else if (donorActive) I18n.t("Sound playing \u2014 tap to stop")
                    else if (tagged) sources[index].name
                    else I18n.t("Audio language unknown \u2014 tap for its sound"),
                    badge = if (donorActive) I18n.t("Sound") else I18n.t("Server"),
                    selected = index == currentIndex || donorActive,
                )
            )
        }
        val aiDubIndex = options.size
        options.add(
            GlassOption(
                label = I18n.t("AI Dub"),
                sub = aiDubStatus(),
                badge = if (aiDub.enabled) I18n.t("On") else I18n.t("Off"),
                selected = aiDub.enabled,
            )
        )
        val dubAudioIndex = options.size
        options.add(
            GlassOption(
                label = I18n.t("Dub audio"),
                sub = dubAudioStatus(),
                badge = if (dubEngineRunning()) I18n.t("On") else I18n.t("Off"),
                selected = dubEngineRunning(),
            )
        )
        val dualToggleIndex = options.size
        options.add(
            GlassOption(
                label = I18n.t("Dual-server audio"),
                sub = if (dualAudioOn) I18n.t("On — a server below plays only its sound")
                else I18n.t("Off — a server switch moves picture and sound together"),
                badge = if (dualAudioOn) I18n.t("On") else I18n.t("Off"),
                selected = dualAudioOn,
            )
        )
        showGlassMenu(
            I18n.t("Audio"),
            options,
            hint = if (variantMap.isEmpty()) I18n.t("Some releases ship more than one audio track.")
            else if (dualAudioOn) I18n.t("Pick a server for its sound \u2014 video keeps playing.")
            else I18n.t("Pick a language \u2014 some servers carry the audio."),
            iconRes = R.drawable.ic_audio,
        ) { which ->
            if (which == dualToggleIndex) {
                toggleDualAudio()
                return@showGlassMenu
            }
            variantMap[which]?.let {
                userPickedAudio = true
                if (dualAudioOn) showDualAudioChoice(it) else switchAudioVariant(it)
                return@showGlassMenu
            }
            if (which == aiDubIndex) {
                showAiDubSheet()
                return@showGlassMenu
            }
            if (which == dubAudioIndex) {
                showDubDialog()
                return@showGlassMenu
            }
            if (which == 0) {
                userPickedAudio = true
                stopDualAudio()
                pickAudio = null
                (player ?: return@showGlassMenu).let { live ->
                    live.trackSelectionParameters = live.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .build()
                }
            } else {
                val (group, ti) = indexMap[which] ?: return@showGlassMenu
                userPickedAudio = true
                stopDualAudio()
                val format = group.mediaTrackGroup.getFormat(ti)
                pickAudio = TrackPick(C.TRACK_TYPE_AUDIO, format.language, format.label, ti)
                (player ?: return@showGlassMenu).let { live ->
                    live.trackSelectionParameters = live.trackSelectionParameters.buildUpon()
                        .setOverrideForType(
                            TrackSelectionOverride(group.mediaTrackGroup, ImmutableList.of(ti))
                        )
                        .build()
                }
                Toast.makeText(
                    this,
                    I18n.t("Audio: %s").replace(
                        "%s",
                        languageOf(format.language) ?: trackLabel(format.label ?: format.id, ti),
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
                confirmTrackPick(C.TRACK_TYPE_AUDIO)
            }
        }
    }

    private fun showAiDubSheet() {
        aiDub.load()
        val langs = AiDubLangs.all
        val opts = mutableListOf<GlassOption>()
        opts.add(
            GlassOption(
                label = I18n.t("Engine: System TTS"),
                sub = aiDub.systemSummary(),
                badge = if (aiDub.engine == AiDubManager.ENGINE_SYSTEM && aiDub.enabled) I18n.t("On") else null,
                selected = aiDub.engine == AiDubManager.ENGINE_SYSTEM && aiDub.enabled,
            )
        )
        opts.add(
            GlassOption(
                label = I18n.t("Engine: Piper (natural)"),
                sub = aiDub.piperSummary(),
                badge = if (aiDub.engine == AiDubManager.ENGINE_PIPER && aiDub.enabled) I18n.t("On")
                else if (!aiDub.piperOk) I18n.t("64-bit only") else null,
                selected = aiDub.engine == AiDubManager.ENGINE_PIPER && aiDub.enabled,
            )
        )
        for (L in langs) {
            opts.add(
                GlassOption(
                    label = L.label,
                    sub = aiDubLangSub(L),
                    selected = L.code == aiDub.lang && aiDub.enabled,
                )
            )
        }
        val hardIdx = opts.size
        opts.add(
            GlassOption(
                label = I18n.t("Translate hardcoded subs"),
                sub = if (aiDub.hardsub) I18n.t("On \u2014 reads text burned into the video")
                else I18n.t("Off \u2014 for videos with no subtitle track"),
                badge = if (aiDub.hardsub) I18n.t("On") else I18n.t("Off"),
                selected = aiDub.hardsub,
            )
        )
        val clearIdx: Int
        val mb = aiDub.piperMB()
        if (mb > 0) {
            clearIdx = opts.size
            opts.add(
                GlassOption(
                    label = I18n.t("Delete Piper voices"),
                    sub = I18n.t("%d MB on this phone").replace("%d", mb.toString()),
                )
            )
        } else clearIdx = -1
        val moreIdx = opts.size
        opts.add(
            GlassOption(
                label = I18n.t("More voices & engines"),
                sub = I18n.t("Dub audio: Google, phone and neural voices \u2014 download voice files"),
            )
        )
        val stopIdx = opts.size
        opts.add(
            GlassOption(
                label = I18n.t("Stop AI Dub"),
                sub = I18n.t("Back to the server audio"),
            )
        )
        aiDubSheet = showGlassMenu(
            I18n.t("AI Dub"),
            opts,
            hint = I18n.t("Speaks the subtitles in your language. Server audio ducks underneath."),
            iconRes = R.drawable.ic_audio,
        ) { which ->
            aiDubSheet = null
            when {
                which == 0 -> {
                    stopDubAudio()
                    aiDub.engine = AiDubManager.ENGINE_SYSTEM
                    aiDub.enabled = true
                    aiDub.save()
                    toastAiDub()
                }
                which == 1 -> {
                    if (!aiDub.piperOk) {
                        Toast.makeText(this, I18n.t("Piper needs a 64-bit phone"), Toast.LENGTH_SHORT).show()
                        return@showGlassMenu
                    }
                    stopDubAudio()
                    aiDub.engine = AiDubManager.ENGINE_PIPER
                    aiDub.enabled = true
                    aiDub.save()
                    Toast.makeText(this, aiDub.piperHint(), Toast.LENGTH_SHORT).show()
                    aiDub.ensurePiperForCurrent { ok ->
                        Toast.makeText(
                            this,
                            if (ok) aiDub.piperHint() else I18n.t("Piper voice download failed \u2014 check connection"),
                            Toast.LENGTH_SHORT,
                        ).show()
                        if (aiDubSheet?.isShowing == true) {
                            aiDubSheet?.dismiss()
                            showAiDubSheet()
                        }
                    }
                    toastAiDub()
                }
                which in 2 until hardIdx -> {
                    val L = langs[which - 2]
                    stopDubAudio()
                    aiDub.lang = L.code
                    aiDub.enabled = true
                    aiDub.save()
                    if (aiDub.engine == AiDubManager.ENGINE_PIPER &&
                        L.piperTarball != null && !aiDub.piperVoiceReady(L)
                    ) {
                        Toast.makeText(
                            this,
                            I18n.t("Downloading Piper voice (~20 MB)\u2026"),
                            Toast.LENGTH_SHORT,
                        ).show()
                        aiDub.downloadPiper(L) { ok ->
                            Toast.makeText(
                                this,
                                if (ok) I18n.t("Piper voice ready") else I18n.t("Download failed \u2014 check connection"),
                                Toast.LENGTH_SHORT,
                            ).show()
                            if (aiDubSheet?.isShowing == true) {
                                aiDubSheet?.dismiss()
                                showAiDubSheet()
                            }
                        }
                    } else if (aiDub.engine == AiDubManager.ENGINE_SYSTEM) {
                        val known = aiDub.systemVoiceKnown(L)
                        if (known == false) {
                            Toast.makeText(
                                this,
                                I18n.t("No system voice for this language \u2014 install one in the system TTS settings"),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                    toastAiDub()
                }
                which == hardIdx -> {
                    aiDub.hardsub = !aiDub.hardsub
                    aiDub.save()
                    ensureHardSub()
                    toastAiDub()
                }
                mb > 0 && which == clearIdx -> {
                    aiDub.clearPiper()
                    toastAiDub()
                }
                which == moreIdx -> showDubDialog()
                which == stopIdx -> {
                    aiDub.enabled = false
                    aiDub.save()
                    aiDub.stopSpeech(clearInput = true)
                    toastAiDub()
                }
            }
        }
    }

    private fun dubAudioStatus(): String {
        if (!dubEngineRunning()) {
            return I18n.t("Off \u2014 Google, phone or neural voices (Hindi, English and more)")
        }
        val code = dubEngineLazy.value.activeLang
        val lang = com.hikari.app.data.Translator.LANGUAGES.firstOrNull { it.first == code }?.second ?: code
        val voice = when (com.hikari.app.dub.DubPrefs.mode(this)) {
            com.hikari.app.dub.VoiceMode.AUTO -> I18n.t("Automatic")
            com.hikari.app.dub.VoiceMode.GOOGLE -> I18n.t("Google voice")
            com.hikari.app.dub.VoiceMode.LOCAL -> I18n.t("Phone voice")
            com.hikari.app.dub.VoiceMode.NEURAL -> I18n.t("Neural voice")
        }
        return voice + " \u00b7 " + lang
    }

    private fun aiDubStatus(): String {
        aiDub.load()
        if (!aiDub.enabled) return I18n.t("Off \u2014 speak subtitles in your language")
        val eng = if (aiDub.engine == AiDubManager.ENGINE_PIPER) "Piper" else "System"
        return eng + " \u00b7 " + AiDubLangs.byCode(aiDub.lang).label
    }

    private fun aiDubLangSub(L: com.hikari.app.dub.AiDubLang): String {
        val parts = ArrayList<String>()
        when (aiDub.systemVoiceKnown(L)) {
            true -> parts.add(I18n.t("System ready"))
            false -> parts.add(I18n.t("No system voice"))
            null -> parts.add(I18n.t("System\u2026"))
        }
        val t = L.piperTarball
        if (!aiDub.piperOk) parts.add(I18n.t("Piper needs 64-bit"))
        else if (t == null) parts.add(I18n.t("No Piper voice"))
        else if (aiDub.piperVoiceReady(L)) parts.add(I18n.t("Piper ready"))
        else parts.add(I18n.t("Piper ~20 MB"))
        return parts.joinToString(" \u00b7 ")
    }

    private fun toastAiDub() {
        aiDub.load()
        val msg = if (!aiDub.enabled) I18n.t("AI Dub off")
        else {
            val eng = if (aiDub.engine == AiDubManager.ENGINE_PIPER) "Piper" else "System"
            "AI Dub: " + eng + " \u00b7 " + AiDubLangs.byCode(aiDub.lang).label
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun ensureHardSub() {
        if (!aiDub.enabled || !aiDub.hardsub) {
            hardSubDub?.onPlayingChanged(false)
            return
        }
        var hs = hardSubDub
        if (hs == null) {
            val pv = playerView ?: return
            hs = HardSubDub(this, pv, { player }, aiDub)
            hardSubDub = hs
        }
        hs.onPlayingChanged(player?.isPlaying == true)
    }


    private val audioLangWords = listOf(
        "hindi", "tamil", "telugu", "malayalam", "kannada", "bengali", "marathi",
        "punjabi", "gujarati", "bhojpuri", "urdu", "english", "original", "multi",
        "sub", "dub", "subbed", "dubbed",
    )

    private val audioTrailerWords = setOf(
        "audio", "dub", "dubbed", "dual", "1080p", "720p", "480p", "2160p", "4k",
        "hd", "fhd", "sd", "uhd",
    )

    private fun audioTagOf(name: String): String? {
        Regex("""[\(\[]([^\)\]]*?(?:audio|dub|sub)[^\)\]]*?)[\)\]]""", RegexOption.IGNORE_CASE)
            .find(name)?.let { return it.groupValues[1].trim() }
        val tokens = name.split(Regex("[\\s\u00B7|\\-_/]+")).filter { it.isNotBlank() }
        for (i in tokens.indices.reversed()) {
            val token = tokens[i].trim(',', ':', '.')
            val low = token.lowercase()
            if (low in audioTrailerWords) continue
            if (low in audioLangWords) return token
            break
        }
        return null
    }

    private fun audioBaseName(name: String, tag: String): String {
        val at = name.indexOf(tag, ignoreCase = true)
        val stripped = if (at >= 0) name.removeRange(at, at + tag.length) else name
        return stripped
            .replace(Regex("""[\(\)\[\]]"""), " ")
            .replace(Regex("(?i)\\b\\d{3,4}p\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()
    }

    private fun audioVariantsFor(activeIndex: Int): List<Triple<String, Int, Boolean>> {
        val activeTag = sources.getOrNull(activeIndex)?.let { audioTagOf(it.name) }
        val activeBase = if (activeTag != null) audioBaseName(sources[activeIndex].name, activeTag) else null
        val candidates = sources.mapIndexedNotNull { i, s ->
            val tag = audioTagOf(s.name) ?: return@mapIndexedNotNull null
            val base = audioBaseName(s.name, tag)
            if (base.length < 3) return@mapIndexedNotNull null
            Triple(i, tag, base)
        }.filter { activeBase == null || it.third == activeBase }
        if (!dualAudioOn) {
            if (candidates.size < 2) return emptyList()
            return candidates.map { (i, tag, _) -> Triple(tag.replaceFirstChar { it.uppercase() }, i, true) }
        }
        return sources.mapIndexedNotNull { i, s ->
            if (i == activeIndex || !dualAudioUsable(i)) return@mapIndexedNotNull null
            val tag = audioTagOf(s.name)
            if (tag != null) Triple(tag.replaceFirstChar { it.uppercase() }, i, true)
            else Triple(s.name, i, false)
        }.sortedWith(
            compareByDescending<Triple<String, Int, Boolean>> { it.third }
                .thenBy { it.first.lowercase() }
        )
    }

    private fun switchAudioVariant(index: Int) {
        if (index == currentIndex || index !in sources.indices) return
        stopDualAudio()
        val position = player?.currentPosition ?: 0L
        if (position > 2_000L) {
            startPositionMs = position
            seekPending = true
        }
        noSubsRetry = false
        val name = sources[index].name
        playSource(index)
        Toast.makeText(this, I18n.t("Switching audio \u2014 %s").replace("%s", name), Toast.LENGTH_SHORT).show()
    }

    private fun dualAudioUsable(srcIndex: Int): Boolean {
        val s = sources.getOrNull(srcIndex) ?: return false
        if (s.local || s.torrentStream || s.drm != null) return false
        if (s.isTorrent && (s.infoHash != null || s.url.startsWith("magnet:", ignoreCase = true))) return false
        return s.url.startsWith("http", ignoreCase = true)
    }

    private fun startDualAudio(audioIndex: Int) {
        val primary = player ?: return
        if (audioIndex !in sources.indices || audioIndex == currentIndex) return
        if (!dualAudioUsable(currentIndex) || !dualAudioUsable(audioIndex)) {
            Toast.makeText(
                this,
                I18n.t("Dual audio needs two normal streams — that server can't be mixed."),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val videoIndex = currentIndex
        val src = sources[audioIndex]
        stopDualAudio()
        Toast.makeText(
            this,
            I18n.t("Resolving sound from %s…").replace("%s", src.name),
            Toast.LENGTH_SHORT,
        ).show()
        com.hikari.app.data.Logs.log("Player", "dual audio resolving \"${src.name}\"")
        lifecycleScope.launch {
            val isCs3Audio = src.providerId.startsWith("cs3|")
            val clean = if (isCs3Audio) sanitizeHeaders(src.headers)
                else withKnownHotlinkReferer(src.url, sanitizeHeaders(src.headers))
            val base = if (isCs3Audio) clean
                else loopbackQueryHeaders(src.url).let { if (it.isEmpty() || !isLoopbackHost(src.url)) clean else it + clean }
            if (isCs3Audio) {
                runCatching { com.hikari.app.cs3.Cs3MainApiProvider.warmPlaybackSession(src.url, clean) }
            }
            val ua = uaFor(base)
            val cached = StreamProbe.cached(src.url)
            val resolved = cached ?: runCatching {
                withTimeoutOrNull(15_000L) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        StreamProbe.resolve(src.url, base + mapOf("User-Agent" to ua))
                    }
                }
            }.getOrNull()
            if (isFinishing || isDestroyed) return@launch
            if (player == null || currentIndex != videoIndex) return@launch
            if (resolved != null) {
                com.hikari.app.data.Logs.log(
                    "Player",
                    "dual audio resolved \"${src.name}\" mime=${resolved.mime ?: "-"}",
                )
                val list = sources.toMutableList()
                val cur = list.getOrNull(audioIndex)
                if (cur != null) {
                    list[audioIndex] = StreamProbe.apply(cur.toStreamSource(), resolved).toPlayerSource()
                    sources = list
                    notifySourcesChanged()
                }
            } else {
                com.hikari.app.data.Logs.log(
                    "Player",
                    "dual audio unresolved \"${src.name}\" — trying raw URL",
                )
            }
            val donor = sources.getOrNull(audioIndex) ?: return@launch
            attachDualAudioPlayer(donor, audioIndex)
        }
    }

    private fun attachDualAudioPlayer(src: PlayerSource, audioIndex: Int) {
        val primary = player ?: return
        if (audioIndex !in sources.indices || audioIndex == currentIndex) return
        stopDualAudio()
        try {
            val isCs3Attach = src.providerId.startsWith("cs3|")
            val cleanHeaders = if (isCs3Attach) sanitizeHeaders(src.headers)
                else withKnownHotlinkReferer(src.url, sanitizeHeaders(src.headers))
            val ua = cleanHeaders["User-Agent"]?.takeIf { it.isNotBlank() } ?: Http.UA
            val isCs3Audio = src.providerId.startsWith("cs3|")
            var audioClient = if (isCs3Audio) com.hikari.app.cs3.Cs3MainApiProvider.cs3BaseClient() else client
            if (isCs3Audio) {
                runCatching {
                    com.hikari.app.cs3.Cs3MainApiProvider.videoInterceptorFor(src.url)
                }.getOrNull()?.let { inter ->
                    audioClient = audioClient.newBuilder().addInterceptor(inter).build()
                }
            }
            val audioFactory = OkHttpDataSource.Factory(audioClient)
                .setUserAgent(ua)
                .setDefaultRequestProperties(cleanHeaders)
            val mediaFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, audioFactory))
                .setLoadErrorHandlingPolicy(RetryFriendlyLoadErrorPolicy())
            val dual = ExoPlayer.Builder(this)
                .setMediaSourceFactory(mediaFactory)
                .setRenderersFactory(
                    NextRenderersFactory(this)
                        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                )
                .setLoadControl(buildLoadControl())
                .setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                )
                .build()
            dual.trackSelectionParameters = dual.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            val itemBuilder = MediaItem.Builder().setUri(src.url)
            mainMimeOf(src)?.let { itemBuilder.setMimeType(it) }
            dual.setMediaItem(itemBuilder.build())
            dual.playWhenReady = primary.playWhenReady
            dual.prepare()
            val pos = primary.currentPosition
            if (pos > 0L) dual.seekTo(pos)
            dualPlayer = dual
            dualAudioIndex = audioIndex
            dualPickerShownFor = -1
            dualTriedDonorTracks.clear()
            dual.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "dual audio error on \"${src.name}\": ${rootMessage(error).take(220)}",
                    )
                    if (dualAudioIndex == audioIndex && tryNextDonorTrack(audioIndex)) {
                        runOnUiThread {
                            Toast.makeText(
                                this@PlayerActivity,
                                I18n.t("Trying compatible audio…"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        return
                    }
                    runOnUiThread {
                        Toast.makeText(
                            this@PlayerActivity,
                            I18n.t("Dual audio failed: %s").replace("%s", rootMessage(error).take(120)),
                            Toast.LENGTH_LONG,
                        ).show()
                        if (dualAudioIndex == audioIndex) stopDualAudio()
                    }
                }
            })
            runCatching { primary.volume = 0f }
            startDualSync()
            Toast.makeText(
                this,
                I18n.t("Dual audio — sound from %s").replace("%s", src.name),
                Toast.LENGTH_SHORT,
            ).show()
            maybeOfferDualTrackPicker(audioIndex)
        } catch (t: Throwable) {
            stopDualAudio()
            Toast.makeText(
                this,
                I18n.t("Dual audio failed: %s").replace("%s", rootMessage(t)),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun stopDualAudio() {
        dualSyncTask?.let { bufferingWatchdog.removeCallbacks(it) }
        dualSyncTask = null
        dualPlayer?.let { runCatching { it.release() } }
        dualPlayer = null
        dualAudioIndex = -1
        dualPickerShownFor = -1
        dualTriedDonorTracks.clear()
        runCatching { player?.volume = 1f }
    }

    private fun startDualSync() {
        dualSyncTask?.let { bufferingWatchdog.removeCallbacks(it) }
        val task = object : Runnable {
            override fun run() {
                syncDualAudio()
                if (dualPlayer != null) bufferingWatchdog.postDelayed(this, 1000L)
                else dualSyncTask = null
            }
        }
        dualSyncTask = task
        bufferingWatchdog.postDelayed(task, 1000L)
    }

    private fun syncDualAudio() {
        val primary = player ?: return
        val dual = dualPlayer ?: return
        try {
            if (dual.playWhenReady != primary.playWhenReady) {
                dual.playWhenReady = primary.playWhenReady
            }
            val diff = primary.currentPosition - dual.currentPosition
            if (primary.isPlaying) {
                if (diff > 800L || diff < -800L) dual.seekTo(primary.currentPosition)
            } else {
                if (dual.isPlaying) dual.pause()
                if (diff > 1500L || diff < -1500L) dual.seekTo(primary.currentPosition)
            }
        } catch (_: Throwable) {
        }
    }

    @Volatile
    private var heldSeekMs: Long? = null
    @Volatile
    private var holdSinceMs: Long = 0L
    @Volatile
    private var seekWarnedFor: Int = -1

    private fun seekableNow(p: Player): Boolean {
        val dur = runCatching { p.duration }.getOrDefault(C.TIME_UNSET)
        if (dur == C.TIME_UNSET || dur <= 0L) return false
        return runCatching {
            val tl = p.currentTimeline
            tl.isEmpty || tl.getWindow(0, androidx.media3.common.Timeline.Window()).isSeekable
        }.getOrDefault(true)
    }

    private fun seekBoth(targetMs: Long) {
        val live = runCatching { isLiveSource(sources.getOrNull(currentIndex)) }.getOrDefault(false)
        try {
            val p = player
            if (p != null && !live && !seekableNow(p)) {
                heldSeekMs = targetMs.coerceAtLeast(0L)
                if (holdSinceMs == 0L) holdSinceMs = android.os.SystemClock.elapsedRealtime()
                com.hikari.app.data.Logs.log(
                    "Player",
                    "seek held — timeline not seekable yet target=" + targetMs,
                )
            } else if (p != null) {
                heldSeekMs = null
                holdSinceMs = 0L
                p.seekTo(if (!live && p.duration > 0L) targetMs.coerceIn(0L, p.duration) else targetMs)
            }
        } catch (_: Throwable) { }
        try {
            val d = dualPlayer
            if (d != null) {
                if (!live && !seekableNow(d)) {
                    heldSeekMs = targetMs.coerceAtLeast(0L)
                    if (holdSinceMs == 0L) holdSinceMs = android.os.SystemClock.elapsedRealtime()
                } else {
                    d.seekTo(if (!live && d.duration > 0L) targetMs.coerceIn(0L, d.duration) else targetMs)
                }
            }
        } catch (_: Throwable) { }
    }

    private fun applyHeldSeek(): Boolean {
        val target = heldSeekMs ?: return false
        val p = player ?: return false
        if (!seekableNow(p)) return false
        heldSeekMs = null
        holdSinceMs = 0L
        runCatching { p.seekTo(target) }
        runCatching { dualPlayer?.let { d -> if (seekableNow(d)) d.seekTo(target) } }
        com.hikari.app.data.Logs.log("Player", "held seek applied target=" + target)
        return true
    }

    private fun tryNextDonorTrack(audioIndex: Int): Boolean {
        val dual = dualPlayer ?: return false
        if (dualAudioIndex != audioIndex) return false
        val groups = dual.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        for (g in groups) {
            val ov = dual.trackSelectionParameters.overrides[g.mediaTrackGroup]
            ov?.trackIndices?.forEach { dualTriedDonorTracks.add("$audioIndex:${g.mediaTrackGroup.hashCode()}:$it") }
        }
        for (g in groups) {
            val mg = g.mediaTrackGroup
            for (i in 0 until mg.length) {
                val key = "$audioIndex:${mg.hashCode()}:$i"
                if (key in dualTriedDonorTracks) continue
                if (!donorAudioPlayable(mg.getFormat(i))) continue
                dualTriedDonorTracks.add(key)
                dual.trackSelectionParameters = dual.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(mg, ImmutableList.of(i)))
                    .build()
                runCatching { player?.currentPosition?.let { dual.seekTo(it) } }
                com.hikari.app.data.Logs.log(
                    "Player",
                    "dual audio fallback to playable donor track $i (${mg.getFormat(i).sampleMimeType})",
                )
                return true
            }
        }
        return false
    }

    private fun maybeOfferDualTrackPicker(audioIndex: Int) {
        if (dualPickerShownFor == audioIndex) return
        lifecycleScope.launch {
            for (i in 0 until 20) {
                val dual = dualPlayer ?: return@launch
                if (currentIndex == audioIndex || dualAudioIndex != audioIndex) return@launch
                val hasAudio = dual.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                if (hasAudio || dual.playbackState == Player.STATE_READY) break
                delay(300)
            }
            val dual = dualPlayer ?: return@launch
            if (dualAudioIndex != audioIndex || dualPickerShownFor == audioIndex) return@launch
            val count = dual.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .sumOf { it.mediaTrackGroup.length }
            val srcName = sources.getOrNull(audioIndex)?.name.orEmpty()
            if (count == 0) {
                com.hikari.app.data.Logs.log("Player", "dual audio has no audio tracks on \"${srcName.take(80)}\" — releasing")
                runOnUiThread {
                    Toast.makeText(
                        this@PlayerActivity,
                        I18n.t("That server gave no sound — video sound restored."),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (dualAudioIndex == audioIndex) stopDualAudio()
                return@launch
            }
            var pinned = false
            for (g in dual.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }) {
                if (pinned) break
                val mg = g.mediaTrackGroup
                for (i in 0 until mg.length) {
                    if (!donorAudioPlayable(mg.getFormat(i))) continue
                    val key = "$audioIndex:${mg.hashCode()}:$i"
                    dualTriedDonorTracks.add(key)
                    dual.trackSelectionParameters = dual.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(mg, ImmutableList.of(i)))
                        .build()
                    runCatching { player?.currentPosition?.let { dual.seekTo(it) } }
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "dual audio pinned playable donor track $i (${mg.getFormat(i).sampleMimeType})",
                    )
                    pinned = true
                    break
                }
            }
            if (!pinned) {
                com.hikari.app.data.Logs.log("Player", "dual audio donor has no phone-playable tracks on \"${srcName.take(80)}\" — releasing")
                runOnUiThread {
                    Toast.makeText(
                        this@PlayerActivity,
                        I18n.t("Your phone can't decode that server's sound — video sound restored."),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (dualAudioIndex == audioIndex) stopDualAudio()
                return@launch
            }
            dualPickerShownFor = audioIndex
            if (isFinishing || isDestroyed) return@launch
            showDualAudioTrackPicker()
        }
    }

    private fun showDualAudioTrackPicker(waited: Boolean = false) {
        val dual = dualPlayer ?: return
        val groups = dual.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (groups.isEmpty() && !waited && dual.playbackState != Player.STATE_READY) {
            lifecycleScope.launch {
                for (i in 0 until 12) {
                    val done = dualPlayer?.let {
                        it.playbackState == Player.STATE_READY ||
                            it.currentTracks.groups.any { g -> g.type == C.TRACK_TYPE_AUDIO }
                    } ?: true
                    if (done) break
                    delay(200)
                }
                if (isFinishing || isDestroyed) return@launch
                showDualAudioTrackPicker(waited = true)
            }
            return
        }
        if (groups.isEmpty()) {
            com.hikari.app.data.Logs.log("Player", "dual audio donor has no audio tracks — releasing")
            Toast.makeText(this, I18n.t("That server gave no sound — video sound restored."), Toast.LENGTH_LONG).show()
            stopDualAudio()
            return
        }
        val rows = mutableListOf<TrackRow>()
        val playableFlags = mutableListOf<Boolean>()
        for (group in groups) {
            val mg = group.mediaTrackGroup
            for (i in 0 until mg.length) {
                val f = mg.getFormat(i)
                val label = languageOf(f.language) ?: trackLabel(f.label ?: f.id, i)
                val playable = donorAudioPlayable(f)
                playableFlags.add(playable)
                rows.add(
                    TrackRow(
                        label = label,
                        sub = trackSub(label, f.label, f.id),
                        badge = if (!playable) I18n.t("Not playable")
                        else channelsBadge(f.channelCount) ?: codecBadge(f.sampleMimeType),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val options = rows.mapIndexed { i, row ->
            val selected = runCatching {
                dual.trackSelectionParameters.overrides[row.group.mediaTrackGroup]
                    ?.trackIndices?.contains(row.index) == true
            }.getOrDefault(false)
            GlassOption(label = row.label, sub = row.sub, badge = row.badge, selected = selected)
        }
        showGlassMenu(
            I18n.t("Second server audio"),
            options,
            hint = I18n.t("Pick a language — video keeps playing from %s.").replace(
                "%s", sources.getOrNull(currentIndex)?.name.orEmpty()
            ),
            iconRes = R.drawable.ic_audio,
        ) { which ->
            val row = rows.getOrNull(which) ?: return@showGlassMenu
            if (playableFlags.getOrElse(which) { true } != true) {
                Toast.makeText(
                    this,
                    I18n.t("Your phone can't decode that track — pick another."),
                    Toast.LENGTH_SHORT,
                ).show()
                showDualAudioTrackPicker(waited = true)
                return@showGlassMenu
            }
            dualTriedDonorTracks.add("$dualAudioIndex:${row.group.mediaTrackGroup.hashCode()}:${row.index}")
            dual.trackSelectionParameters = dual.trackSelectionParameters.buildUpon()
                .setOverrideForType(
                    TrackSelectionOverride(row.group.mediaTrackGroup, ImmutableList.of(row.index))
                )
                .build()
            runCatching { player?.currentPosition?.let { dual.seekTo(it) } }
            Toast.makeText(
                this,
                I18n.t("Audio: %s").replace("%s", row.label),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun toggleDualAudio(reopenSheet: Boolean = true) {
        dualAudioOn = !dualAudioOn
        val on = dualAudioOn
        lifecycleScope.launch {
            runCatching { (applicationContext as HikariApp).store.setDualAudio(on) }
        }
        if (!on) {
            stopDualAudio()
            Toast.makeText(this, I18n.t("Dual-server audio off"), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(
                this,
                I18n.t("Dual-server audio on — pick a server for its sound"),
                Toast.LENGTH_SHORT,
            ).show()
        }
        if (reopenSheet) showAudioDialog(waitedForTracks = true)
    }

    private fun showDualAudioChoice(audioIndex: Int) {
        if (audioIndex == currentIndex) {
            stopDualAudio()
            return
        }
        if (audioIndex == dualAudioIndex) {
            stopDualAudio()
            Toast.makeText(this, I18n.t("Dual audio off — sound back on video"), Toast.LENGTH_SHORT).show()
            return
        }
        val audioName = sources.getOrNull(audioIndex)?.name.orEmpty()
        val videoName = sources.getOrNull(currentIndex)?.name.orEmpty()
        showGlassMenu(
            I18n.t("Use sound from %s").replace("%s", audioName),
            listOf(
                GlassOption(
                    I18n.t("Audio only"),
                    I18n.t("Keep this video — take only the sound from the other server"),
                    iconRes = R.drawable.ic_audio,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Audio + video"),
                    I18n.t("Switch to that server completely"),
                    iconRes = R.drawable.ic_server,
                    marker = RowMarker.ICON,
                ),
            ),
            hint = if (videoName.isNotBlank()) {
                I18n.t("Video keeps playing from %s.").replace("%s", videoName)
            } else null,
            iconRes = R.drawable.ic_audio,
        ) { which ->
            if (which == 0) startDualAudio(audioIndex)
            else switchAudioVariant(audioIndex)
        }
    }

    private fun resetHeaderWalk() {
        headerVariant = 0
        uaVariant = 0
        lastSavedSourceIndex = -1
        lastSavedVariant = -1
    }

    private fun playSource(index: Int) {
        if (index < 0 || index >= sources.size) {
            showError(I18n.t("No more servers to try."), false)
            return
        }
        runCatching {
            (applicationContext as com.hikari.app.HikariApp).relieveHeapPressure("play")
        }
        stopDualAudio()
        resetVideoZoom()
        torrentJob?.cancel()
        torrentJob = null
        if (index != currentIndex) {
            headerVariant = 0
            uaVariant = 0
            firstFrameRetried = false
        }
        serverStartAtMs = android.os.SystemClock.elapsedRealtime()
        autoRotated = false
        userRotated = false
        userPickedSubs = false
        userPickedQuality = false
        currentIndex = index
        heldSeekMs = null
        holdSinceMs = 0L
        seekWarnedFor = -1
        coverPlaybackLine = null
        pickedByUser = false
        playbackCommitted = true
        val src = sources[index]
        committedServerKey = src.identityKey()
        committedEpisodeKey = committedKeyFor(liveEpisode)
        com.hikari.app.data.Logs.log(
            "Player",
            "play tap server ${index + 1}/${sources.size} \"${src.name}\" prov=${src.providerId} " +
                "m3u8=${src.isM3u8} mpd=${src.isMpd} torrent=${src.isTorrent} local=${src.local} " +
                "host=${runCatching { java.net.URI(src.url).host ?: "-" }.getOrDefault("-")} " +
                "urlLen=${src.url.length} pickedByUser=$pickedByUser hdrVar=$headerVariant uaVar=$uaVariant",
        )
        if (src.isTorrent && (src.infoHash != null || src.url.startsWith("magnet:", ignoreCase = true))) {
            playTorrent(index)
            return
        }
        if (src.providerId.startsWith("aniyomi|")) {
            resolveAniyomiAndPlay(index)
            return
        }
        playDirect(index)
    }

    private fun rememberPlayedSource(index: Int, src: PlayerSource) {
        if (historyKey.isBlank()) return
        if (index == lastSavedSourceIndex && headerVariant == lastSavedVariant) return
        lastSavedSourceIndex = index
        lastSavedVariant = headerVariant
        val key = historyKey
        val url = src.url
        val name = src.name
        val variant = headerVariant
        (applicationContext as HikariApp).appScope.launch {
            runCatching { (applicationContext as HikariApp).store.setLastSource(key, url, name, variant) }
        }
    }

    private fun maybePrefetchTorrent() {
        val key = (liveSessionId ?: "") + "|" + historyKey
        if (torrentPrefetchKey != key) {
            torrentPrefetchKey = key
            torrentPrefetched.clear()
            torrentPrefetchRunning = false
        }
        if (torrentPrefetchRunning) return
        val snaps = sources.indices.mapNotNull { i ->
            val s = sources[i]
            if (s.isTorrent && (s.infoHash != null || s.url.startsWith("magnet:", ignoreCase = true)) &&
                !torrentPrefetched.containsKey(i)
            ) i to s else null
        }
        if (snaps.isEmpty()) return
        torrentPrefetchRunning = true
        val myKey = key
        lifecycleScope.launch(Dispatchers.IO) {
            coroutineScope {
                snaps.map { (idx, snap) ->
                    async {
                        val playable = runCatching { transformTorrent(snap) }.getOrNull()
                        if (playable != null && torrentPrefetchKey == myKey) {
                            torrentPrefetched[idx] = playable
                            com.hikari.app.data.Logs.log("Player", "torrent prefetch ready — tap plays instantly")
                        }
                    }
                }.awaitAll()
            }
            if (torrentPrefetchKey == myKey) torrentPrefetchRunning = false
        }
    }

    private fun playConvertedTorrent(
        index: Int,
        src: PlayerSource,
        playable: com.lagradost.cloudstream3.utils.ExtractorLink,
    ) {
        val converted = src.copy(
            url = playable.url,
            headers = playable.referer?.takeIf { it.isNotBlank() }
                ?.let { mapOf("Referer" to it) } ?: emptyMap(),
            isM3u8 = false,
            isTorrent = false,
            torrentStream = true,
        )
        val list = sources.toMutableList()
        list[index] = converted
        sources = list
        notifySourcesChanged()
        Toast.makeText(
            this@PlayerActivity,
            I18n.t("Torrent ready — streaming from peers"),
            Toast.LENGTH_SHORT
        ).show()
        playDirect(index)
    }

    @Suppress("DEPRECATION")
    private fun playTorrent(index: Int) {
        val src = sources[index]
        errorPanel?.visibility = View.GONE

        torrentJob?.cancel()
        torrentJob = null
        dismissTorrentDialog()
        torrentPrefetched[index]?.let { playable ->
            if (sources.getOrNull(index)?.url == src.url) {
                playConvertedTorrent(index, src, playable)
                return
            }
            torrentPrefetched.remove(index)
        }
        torrentPrefetched.entries.firstOrNull { (idx, _) ->
            idx != index && sources.getOrNull(idx)?.let { sib ->
                sib.isTorrent && (sib.infoHash != null || sib.url.startsWith("magnet:", ignoreCase = true))
            } == true
        }?.let { (sibIdx, playable) ->
            val sib = sources.getOrNull(sibIdx)
            if (sib != null) {
                com.hikari.app.data.Logs.log(
                    "Player",
                    "torrent row $index cold but sibling $sibIdx ready — playing first-ready",
                )
                playConvertedTorrent(sibIdx, sib, playable)
                return
            }
        }

        var self: Job? = null
        self = lifecycleScope.launch {
            val slowJob = launch {
                delay(1200)
                if (isActive && torrentDialog == null && currentIndex == index && torrentJob === self) {
                    torrentDialog = showGlassProgress(
                        "Torrent stream",
                        "Starting torrent engine…\nFirst play can take a few seconds.",
                        cancelable = true,
                    )
                }
            }
            val res = try {
                Result.success(withContext(Dispatchers.IO) { transformTorrent(src) })
            } catch (t: Throwable) {
                Result.failure(t)
            }
            slowJob.cancel()
            dismissTorrentDialog()
            if (torrentJob !== self) return@launch
            torrentJob = null

            res.onSuccess { playable ->
                if (currentIndex != index) return@onSuccess
                torrentPrefetched[index] = playable
                playConvertedTorrent(index, src, playable)
            }
            res.onFailure { e ->
                if (currentIndex != index) return@onFailure
                val msg = rootMessage(e)
                val hasNext = currentIndex + 1 < sources.size
                if (hasNext) {
                    noSubsRetry = false
                    Toast.makeText(this@PlayerActivity, I18n.t("Torrent failed — trying next"), Toast.LENGTH_SHORT).show()
                    playSource(currentIndex + 1)
                } else {
                    showError(I18n.t("Torrent playback failed:\n%s").replace("%s", msg), false)
                }
            }
        }
        torrentJob = self
    }

    private suspend fun transformTorrent(src: PlayerSource): com.lagradost.cloudstream3.utils.ExtractorLink {
        val magnet = buildMagnet(src)
        val link = com.lagradost.cloudstream3.utils.newExtractorLink(
            source = "Torrent",
            name = src.name,
            url = magnet,
        )
        val (playable, status) = com.lagradost.cloudstream3.ui.player.Torrent.transformLink(link)
        if (src.fileIdx == null) {
            val fixed = runCatching { retargetTorrentFile(playable.url, status, src) }.getOrNull()
            if (!fixed.isNullOrBlank() && fixed != playable.url) {
                return com.lagradost.cloudstream3.utils.newExtractorLink(
                    source = playable.source,
                    name = playable.name,
                    url = fixed,
                ) {
                    this.referer = playable.referer
                    this.quality = playable.quality
                }
            }
        }
        return playable
    }

    private fun retargetTorrentFile(
        playableUrl: String,
        status: com.lagradost.cloudstream3.ui.player.Torrent.TorrentStatus,
        src: PlayerSource,
    ): String {
        val stats = status.fileStats?.mapNotNull { it?.takeIf { !it.path.isNullOrBlank() } }
            ?: return playableUrl
        if (stats.size < 2) return playableUrl
        var want: Int? = null
        val hint = src.torrentFileHint?.trim().orEmpty()
        if (hint.isNotBlank()) {
            val pos = stats.indexOfFirst { s ->
                val p = s.path!!.trim()
                p.equals(hint, ignoreCase = true) ||
                    p.endsWith("/$hint", ignoreCase = true) ||
                    p.endsWith(hint, ignoreCase = true)
            }
            if (pos >= 0) want = stats[pos].id ?: pos
            if (want == null && src.torrentFileSize > 0) {
                val bySize = stats.indexOfFirst { (it.length ?: -1L) == src.torrentFileSize }
                if (bySize >= 0) want = stats[bySize].id ?: bySize
            }
        }
        if (want == null) {
            val vid = setOf(
                "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "m2ts",
                "wmv", "flv", "mpg", "mpeg", "3gp", "ogv", "m4s",
            )
            val best = stats.withIndex().filter { (_, s) ->
                s.path!!.substringAfterLast('.', "").lowercase() in vid
            }.maxByOrNull { (_, s) -> s.length ?: 0L }
            if (best != null) want = best.value.id ?: best.index
        }
        if (want == null || want == 0) return playableUrl
        val idxRe = Regex("[?&]index=\\d+")
        val out = if (idxRe.containsMatchIn(playableUrl)) {
            playableUrl.replace(idxRe) { m -> "${m.value[0]}index=$want" }
        } else {
            playableUrl + (if (playableUrl.contains("?")) "&" else "?") + "index=$want"
        }
        val who = stats.firstOrNull { (it.id ?: stats.indexOf(it)) == want }
            ?.path?.substringAfterLast('/') ?: "file $want"
        com.hikari.app.data.Logs.log(
            "Player",
            "torrent file auto-pick: index $want ($who) — addon gave no fileIdx",
        )
        return out
    }

    private fun buildMagnet(src: PlayerSource): String {
        if (src.url.startsWith("magnet:", true)) {
            return if (src.fileIdx != null && !src.url.contains("index=")) {
                src.url + (if (src.url.contains("?")) "&" else "?") + "index=" + src.fileIdx
            } else src.url
        }
        val hash = src.infoHash ?: return ""
        val sb = StringBuilder("magnet:?xt=urn:btih:$hash")
        if (src.name.isNotBlank()) {
            sb.append("&dn=").append(java.net.URLEncoder.encode(src.name, "UTF-8"))
        }
        val trackers = (src.trackers + TORRENT_TRACKERS).distinct()
        for (t in trackers) {
            val clean = t.removePrefix("tracker:")
            if (clean.startsWith("http://") || clean.startsWith("https://") || clean.startsWith("udp://")) {
                sb.append("&tr=").append(java.net.URLEncoder.encode(clean, "UTF-8"))
            }
        }
        src.fileIdx?.let { sb.append("&index=").append(it) }
        return sb.toString()
    }

    private fun rootMessage(e: Throwable): String {
        var t: Throwable? = e
        val sb = StringBuilder()
        var depth = 0
        while (t != null && depth < 4) {
            val m = t.message
            if (!m.isNullOrBlank()) {
                if (sb.isNotEmpty()) sb.append(" → ")
                sb.append(m)
            }
            t = t.cause
            depth++
        }
        return sb.toString().ifBlank { e.javaClass.simpleName }
    }

    private fun parseDrmSpec(o: JSONObject?): DrmSpec? {
        o ?: return null
        val paramsObj = o.optJSONObject("keyRequestParameters") ?: JSONObject()
        val params = HashMap<String, String>()
        val keys = paramsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            params[k] = paramsObj.optString(k)
        }
        val spec = DrmSpec(
            kid = o.optString("kid").ifBlank { null },
            key = o.optString("key").ifBlank { null },
            uuid = o.optString("uuid").ifBlank { null },
            kty = o.optString("kty").ifBlank { null },
            licenseUrl = o.optString("licenseUrl").ifBlank { null },
            keyRequestParameters = params,
        )
        if (spec.kid == null && spec.key == null && spec.uuid == null &&
            spec.licenseUrl == null && spec.keyRequestParameters.isEmpty()
        ) return null
        return spec
    }

    private fun drmSchemeUuid(uuid: String?): java.util.UUID? {
        val u = uuid?.trim()?.lowercase()?.removePrefix("urn:uuid:") ?: return null
        return when (u) {
            C.CLEARKEY_UUID.toString().lowercase() -> C.CLEARKEY_UUID
            C.WIDEVINE_UUID.toString().lowercase() -> C.WIDEVINE_UUID
            C.PLAYREADY_UUID.toString().lowercase() -> C.PLAYREADY_UUID
            else -> null
        }
    }

    private fun buildDrmSessionManager(
        drm: DrmSpec?,
        dataSourceFactory: DataSource.Factory,
    ): DefaultDrmSessionManager? {
        drm ?: return null
        val declared = drmSchemeUuid(drm.uuid)
        val hasKey = !drm.key.isNullOrBlank()
        val hasLicense = !drm.licenseUrl.isNullOrBlank()
        if (!hasKey && !hasLicense) return null
        val uuid = declared ?: if (hasKey) C.CLEARKEY_UUID else C.WIDEVINE_UUID
        val callback: MediaDrmCallback = if (uuid == C.CLEARKEY_UUID && hasKey) {
            val kty = drm.kty?.takeIf { it.isNotBlank() } ?: "oct"
            val json = "{\"keys\":[{\"kty\":\"$kty\",\"k\":\"${drm.key}\",\"kid\":\"${drm.kid.orEmpty()}\"}]," +
                "\"type\":\"temporary\"}"
            LocalMediaDrmCallback(json.toByteArray(Charsets.UTF_8))
        } else if (hasLicense) {
            HttpMediaDrmCallback(drm.licenseUrl!!, dataSourceFactory)
        } else {
            return null
        }
        return runCatching {
            DefaultDrmSessionManager.Builder()
                .setMultiSession(true)
                .setKeyRequestParameters(drm.keyRequestParameters)
                .setUuidAndExoMediaDrmProvider(uuid, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(callback)
        }.onFailure {
            android.util.Log.e("HikariPlayer", "DRM session setup failed (uuid=$uuid)", it)
        }.getOrNull()
    }

    private fun buildLoadControl(isTd: Boolean = false): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                if (isTd) 90_000 else 60_000,   // minBufferMs — the steady-state bank to keep topped up
                if (isTd) 180_000 else 150_000, // maxBufferMs — ceiling when the link can outrun playback
                1_000,    // bufferForPlaybackMs — how little we need to start
                if (isTd) 8_000 else 2_000,     // bufferForPlaybackAfterRebufferMs — how little to resume
            )
            .setTargetBufferBytes(
                (Runtime.getRuntime().maxMemory() / 8)
                    .coerceIn(24L * 1024 * 1024, 64L * 1024 * 1024)
                    .toInt()
            )
            .build()

    private fun playDirect(index: Int) {
        try {
            val src = sources[index]
            com.hikari.app.data.Logs.log(
                "Player",
                "playDirect server ${index + 1}/${sources.size} \"${src.name}\" " +
                    "host=${runCatching { java.net.URI(src.url).host ?: "-" }.getOrDefault("-")} " +
                    "archive=${com.hikari.app.net.StreamProbe.isArchive(src.url)} " +
                    "knownBad=${com.hikari.app.net.StreamProbe.knownBad(src.url)} " +
                    "needProbe=${com.hikari.app.net.StreamProbe.needsResolve(src.url, src.isTorrent, src.isM3u8, src.isMpd)}",
            )
            if (src.local) {
                playDirectInner(index)
                return
            }
            if (!src.torrentStream && !src.isM3u8 && !src.isMpd &&
                StreamProbe.isArchive(src.url)
            ) {
                triedUrls.add(src.url)
                if (index + 1 < sources.size) {
                    Toast.makeText(this, I18n.t("Archive link (not a video) — trying next server"), Toast.LENGTH_SHORT).show()
                    noSubsRetry = false
                    playSource(index + 1)
                } else if (!refreshSources(index)) {
                    showError(I18n.t("Only archive links (.zip) were found for this title — no playable video."), false)
                }
                return
            }
            if (!src.torrentStream && !src.local && !downloadPickMode &&
                (src.url in triedUrls || mirrorHostOf(src.url) in deadHosts)
            ) {
                if (refreshSources(index)) return
            }
            if (!src.torrentStream && !src.local && StreamProbe.knownBad(src.url)) {
                val next = nextUntriedIndex()
                if (next >= 0) {
                    triedUrls.add(src.url)
                    noSubsRetry = false
                    playSource(next)
                    return
                }
            }
            val needsProbe = !src.torrentStream && !isLoopbackHost(src.url) &&
                StreamProbe.needsResolve(src.url, src.isTorrent, src.isM3u8, src.isMpd)
            if (needsProbe) {
                probeAndPlay(index)
                return
            }
            playDirectInner(index)
        } catch (t: Throwable) {
            android.util.Log.e("HikariPlayer", "playDirect failed", t)
            if (index + 1 < sources.size) {
                noSubsRetry = false
                playSource(index + 1)
            } else {
                showError(I18n.t("Playback failed to start:\n%s").replace("%s", rootMessage(t)), false)
            }
        }
    }

    private fun resolveAniyomiAndPlay(index: Int) {
        val src = sources.getOrNull(index) ?: run { playDirectInner(index); return }
        var dialog: Dialog? = null
        val slowJob = lifecycleScope.launch {
            delay(1200)
            if (isActive && currentIndex == index) {
                dialog = showGlassProgress(src.name, "Preparing stream…", cancelable = false)
            }
        }
        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching {
                    com.hikari.app.aniyomi.AniyomiProvider.resolveForPlay(src.providerId, src.url)
                }.getOrNull()
            }
            slowJob.cancel()
            dialog?.let { runCatching { it.dismiss() } }
            if (currentIndex != index) return@launch
            if (resolved != null) {
                val list = sources.toMutableList()
                list[index] = src.copy(
                    url = resolved.url,
                    headers = resolved.headers,
                    subtitles = resolved.subtitles,
                    isM3u8 = resolved.isM3u8,
                    isMpd = resolved.isMpd,
                )
                sources = list
                notifySourcesChanged()
                playDirect(index)
            } else {
                triedUrls.add(src.url)
                val next = nextUntriedIndex()
                if (next >= 0) {
                    noSubsRetry = false
                    playSource(next)
                } else {
                    showError(I18n.t("No playable sources found for this episode."), false)
                }
            }
        }
    }

    private fun probeAndPlay(index: Int) {
        if (index < 0 || index >= sources.size) {
            playDirectInner(index)
            return
        }
        val src = sources[index]
        val cached = StreamProbe.cached(src.url)
        com.hikari.app.data.Logs.log(
            "Player",
            "probe start \"${src.name}\" cached=${cached != null} " +
                "host=${runCatching { java.net.URI(src.url).host ?: "-" }.getOrDefault("-")}",
        )
        if (cached != null) {
            applyProbe(index, src, cached)
            playDirectInner(index)
            return
        }
        if (loadingBanner?.visibility != View.VISIBLE) {
            probeDialog = showGlassProgress(src.name, "Preparing stream…", cancelable = false)
        }
        lifecycleScope.launch {
            val isCs3Probe = src.providerId.startsWith("cs3|")
            val clean = if (isCs3Probe) sanitizeHeaders(src.headers)
                else withKnownHotlinkReferer(src.url, sanitizeHeaders(src.headers))
            val base = if (isCs3Probe) clean
                else loopbackQueryHeaders(src.url).let { if (it.isEmpty() || !isLoopbackHost(src.url)) clean else it + clean }
            val mandatoryRef = runCatching {
                com.hikari.app.cs3.Cs3MainApiProvider.isRefererMandatory(src.url)
            }.getOrDefault(false)
            if (isCs3Probe) {
                try {
                    com.hikari.app.cs3.Cs3MainApiProvider.warmPlaybackSession(src.url, clean)
                } catch (_: Throwable) { }
            }
            val headers = if (isCs3Probe) clean else when (headerVariant) {
                1 -> if (mandatoryRef) base else base.filterKeys { !it.equals("Referer", ignoreCase = true) }
                2 -> if (mandatoryRef) base.filterKeys { it.equals("Referer", ignoreCase = true) || it.equals("User-Agent", ignoreCase = true) } else emptyMap()
                else -> base
            }
            val ua = uaFor(headers)
            val probing = async { StreamProbe.resolve(src.url, headers + mapOf("User-Agent" to ua)) }
            val probeT0 = android.os.SystemClock.elapsedRealtime()
            var resolved = withTimeoutOrNull(firstProbeWaitMs) { probing.await() }
            if (resolved == null && !StreamProbe.knownBad(src.url) && currentIndex == index &&
                android.os.SystemClock.elapsedRealtime() - probeT0 < 500L
            ) {
                com.hikari.app.data.Logs.log(
                    "Player",
                    "probe fast-miss \"${src.name}\" — retrying once before condemning",
                )
                resolved = withTimeoutOrNull(firstProbeWaitMs) {
                    StreamProbe.resolve(src.url, headers + mapOf("User-Agent" to ua))
                }
            }
            com.hikari.app.data.Logs.log(
                "Player",
                "probe end \"${src.name}\" in ${android.os.SystemClock.elapsedRealtime() - probeT0}ms " +
                    "resolved=${resolved != null} mime=${resolved?.mime ?: "-"} " +
                    (if (resolved != null) "host=${runCatching { java.net.URI(resolved.url).host ?: "-" }.getOrDefault("-")} " else "") +
                    "knownBad=${StreamProbe.knownBad(src.url)}",
            )
            probeDialog?.let { runCatching { it.dismiss() } }
            probeDialog = null
            if (currentIndex != index) return@launch
            if (resolved == null && StreamProbe.knownBad(src.url)) {
                triedUrls.add(src.url)
                val next = nextUntriedIndex()
                if (next >= 0) {
                    noSubsRetry = false
                    playSource(next)
                    return@launch
                }
            }
            if (resolved != null) applyProbe(index, src, resolved)
            playDirectInner(index)
            if (resolved != null) return@launch
            val late = runCatching { probing.await() }.getOrNull() ?: return@launch
            com.hikari.app.data.Logs.log(
                "Player",
                "probe late \"${src.name}\" resolved=true mime=${late.mime ?: "-"}",
            )
            if (currentIndex != index || renderedFirstFrame) return@launch
            applyProbe(index, sources.getOrNull(index) ?: return@launch, late)
            playDirectInner(index)
        }
    }

    private fun applyProbe(index: Int, src: PlayerSource, resolved: StreamProbe.Resolved) {
        val list = sources.toMutableList()
        list[index] = StreamProbe.apply(src.toStreamSource(), resolved).toPlayerSource()
        sources = list
        notifySourcesChanged()
    }

    private fun playDirectInner(index: Int) {
        if (index < 0 || index >= sources.size) {
            showError(I18n.t("No more servers to try."), false)
            return
        }
        dismissSlowDialog()
        currentIndex = index
        val src = sources[index]
        com.hikari.app.data.Logs.log(
            "Player",
            "play start server ${index + 1}/${sources.size} \"${src.name}\" " +
                "host=${runCatching { java.net.URI(src.url).host ?: "-" }.getOrDefault("-")} " +
                "m3u8=${src.isM3u8} mpd=${src.isMpd} cs3=${src.providerId.startsWith("cs3|")} " +
                "hdrVar=$headerVariant uaVar=$uaVariant mime=${mainMimeOf(src) ?: "-"}",
        )
        if (src.url != lastPlayedUrl) liveFailoverSpentUrl = ""
        if (src.url.startsWith("hikari-td:")) {
            runCatching {
                val id = com.hikari.app.telegram.TdFileDataSource.fileIdOf(src.url)
                if (id != 0) com.hikari.app.telegram.Td.prewarm(id)
            }
        }
        triedUrls.add(src.url)

        val sourceBadge = src.name.substringBefore("|").trim().ifBlank { src.name }
        if (sourceBadge.isNotBlank()) {
            badgeSource?.text = sourceBadge
            badgeSource?.visibility = View.VISIBLE
        }
        errorPanel?.visibility = View.GONE
        dismissTorrentDialog()
        val coverName = sourceBadge.ifBlank { "server" }
        coverPlaybackLine = I18n.t("Starting %s…").replace("%s", coverName)
        if (!silentEffectsRebuild) {
            if (loadingBanner?.visibility != View.VISIBLE && loadingSpinner?.visibility != View.VISIBLE) {
                showLoadingCover()
            } else {
                loadingStatus?.text = coverPlaybackLine
                loadingSpinnerStatus?.text = coverPlaybackLine
            }
        }

        player?.let { old ->
            old.removeListener(listener)
            old.removeAnalyticsListener(dropWatcher)
            old.release()
        }
        if (lastPlayedUrl.isNotBlank() && lastPlayedUrl != src.url) {
            releaseTelegramFile(lastPlayedUrl)
        }
        playerView?.player = null
        firstFrameTask?.let { bufferingWatchdog.removeCallbacks(it) }
        firstFrameTask = null
        renderedFirstFrame = false
        noVideoPolls = 0
        noVideoSince = 0L
        noVideoLastPosition = -1L
        dropCount = 0
        lastLoggedDrops = 0
        decoderShiftPromptShown = false
        videoDecoderName = null
        if (src.url != hwOnlyAttemptUrl) hwOnlyDecode = false
        if (src.url != swPreferAttemptUrl) swPreferDecode = false
        if (src.url != compatDownshiftAttemptUrl) compatDownshift = false
        videoSinkArmed = false

        val isCs3Source = src.providerId.startsWith("cs3|")
        val cleanHeaders = if (isCs3Source) sanitizeHeaders(src.headers)
            else withKnownHotlinkReferer(src.url, sanitizeHeaders(src.headers))
        val baseHeaders = if (isCs3Source) cleanHeaders
            else loopbackQueryHeaders(src.url).let { if (it.isEmpty() || !isLoopbackHost(src.url)) cleanHeaders else it + cleanHeaders }
        val mandatoryRef2 = runCatching {
            com.hikari.app.cs3.Cs3MainApiProvider.isRefererMandatory(src.url)
        }.getOrDefault(false)
        val sourceHeaders = if (isCs3Source) cleanHeaders else when (headerVariant) {
            1 -> if (mandatoryRef2) baseHeaders else baseHeaders.filterKeys { !it.equals("Referer", ignoreCase = true) }
            2 -> if (mandatoryRef2) baseHeaders.filterKeys { it.equals("Referer", ignoreCase = true) || it.equals("User-Agent", ignoreCase = true) } else emptyMap()
            else -> baseHeaders
        }
        val ua = uaFor(sourceHeaders)
        val isLoopbackUrl = isLoopbackHost(src.url)
        var playbackClient = when {
            isCs3Source -> com.hikari.app.cs3.Cs3MainApiProvider.cs3BaseClient()
            isLoopbackUrl -> PlayerHttp.loopbackClient
            else -> client
        }
        if (isCs3Source) {
            runCatching {
                com.hikari.app.cs3.Cs3MainApiProvider.videoInterceptorFor(src.url)
            }.getOrNull()?.let { inter ->
                playbackClient = playbackClient.newBuilder().addInterceptor(inter).build()
            }
        }
        val networkFactory: DataSource.Factory = OkHttpDataSource.Factory(playbackClient)
            .setUserAgent(ua)
            .setDefaultRequestProperties(sourceHeaders)
        val dataSourceFactory: DataSource.Factory = com.hikari.app.telegram.TdDataSourceFactory(
            DefaultDataSource.Factory(this, networkFactory)
        )

        val drmManager = buildDrmSessionManager(src.drm, dataSourceFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(RetryFriendlyLoadErrorPolicy())
        if (drmManager != null) {
            val manager: DefaultDrmSessionManager = drmManager
            mediaSourceFactory.setDrmSessionManagerProvider { manager }
        }

        val boostProcessor = VolumeBoostProcessor()
        boostProcessor.gain = if (volumeBoostOn) 2f else 1f
        volumeBoostProcessor = boostProcessor
        val player = ExoPlayer.Builder(this)
            .setRenderersFactory(
                BoostRenderersFactory(this, boostProcessor)
                    .setEnableDecoderFallback(!decoderForbidsSoftware())
                    .setExtensionRendererMode(
                        when {
                            decoderForbidsSoftware() -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                            decoderMode == "sw" || swPreferDecode -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                            else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        },
                    )
            )
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(buildLoadControl(src.url.startsWith("hikari-td:")))
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        this.player = player
        lastPlayedUrl = src.url
        player.addAnalyticsListener(dropWatcher)
        if (!batterySaverOn &&
            (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
        ) {
            batterySaverOn = true
        }
        if (noSubsRetry) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else if (!subsDefaultOn && !userPickedSubs) {
            textOff = true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        val trackSel = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
        if (compatDownshift) {
            trackSel.setMaxVideoSize(854, 480)
            trackSel.setMaxVideoBitrate(1_200_000)
        }
        player.trackSelectionParameters = trackSel.build()
        player.addListener(listener)
        player.addListener(aiDubListener)
        dubAfterPlayerRebuilt()
        ensureHardSub()
        playerView?.player = player
        if (dualPlayer != null) runCatching { player.volume = 0f }

        val mime = mainMimeOf(src)
        val itemBuilder = MediaItem.Builder().setUri(src.url)
        if (mime != null) itemBuilder.setMimeType(mime)
        if (userSubs.isNotEmpty()) {
            runCatching { itemBuilder.setSubtitleConfigurations(userSubConfigs()) }
        }

        if (!enhanceUnsupported) {
            runCatching {
                player.setVideoEffects(effectiveEnhanceEffects(enhancePresetKey, hdr = true))
                videoSinkArmed = true
            }.onFailure {
                videoSinkArmed = false
                com.hikari.app.data.Logs.logError(
                    "Player",
                    "could not arm the video effects pipeline",
                    it
                )
                android.util.Log.w("HikariPlayer", "could not arm video effects", it)
            }
        }

        player.setMediaItem(itemBuilder.build())
        player.prepare()
        player.playWhenReady = true
        applySpeed(SPEEDS[speedIndex])
        firstFrameTask?.let { bufferingWatchdog.removeCallbacks(it) }
        val frameTask = object : Runnable {
            override fun run() {
                firstFrameTask = null
                val p = player ?: return
                if (renderedFirstFrame || currentIndex != index) return
                val state = p.playbackState
                if (state != Player.STATE_READY) {
                    if (state == Player.STATE_ENDED) return
                    firstFrameTask = this
                    bufferingWatchdog.postDelayed(this, firstFramePollMs)
                    return
                }
                val hasVideo = p.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                if (!hasVideo) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (noVideoSince == 0L) noVideoSince = now
                    val pos = p.currentPosition
                    val audioProgressing = pos != noVideoLastPosition
                    noVideoLastPosition = pos
                    if (noVideoPolls < 3 ||
                        (audioProgressing && now - noVideoSince < 60_000L)
                    ) {
                        noVideoPolls++
                        firstFrameTask = this
                        bufferingWatchdog.postDelayed(this, firstFramePollMs)
                    } else {
                        com.hikari.app.data.Logs.log(
                            "Player",
                            "audio-only source \"${sources.getOrNull(index)?.name ?: "?"}\" " +
                                "(server ${index + 1}/${sources.size}): no video track " +
                                "after ${noVideoPolls + 1} checks over " +
                                "${(now - noVideoSince) / 1000}s — leaving it playing",
                        )
                    }
                    return
                }
                recoverNoPicture(index)
            }
        }
        firstFrameTask = frameTask
        bufferingWatchdog.postDelayed(frameTask, firstFrameMs)
        scheduleBufferingWatchdog()

        if (noSubsRetry) return@playDirectInner

        val playedIndex = index
        lifecycleScope.launch {
            try {
                val configs = buildSubtitleConfigs(src)
                if (configs.isEmpty()) return@launch
                if (currentIndex != playedIndex) return@launch
                val p = player ?: return@launch
                val keepPos = p.currentPosition.takeIf { it > 2_000L } ?: 0L
                p.setMediaItem(mediaItemWithSubtitles(src, configs), false)
                p.prepare()
                if (keepPos > 0L) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        {
                            runCatching {
                                if (currentIndex == playedIndex) {
                                    player?.seekTo(keepPos)
                                    dualPlayer?.seekTo(keepPos)
                                }
                            }
                        },
                        300L,
                    )
                }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    { applyStickyPicks(C.TRACK_TYPE_TEXT) },
                    800L,
                )
            } catch (t: Throwable) {
                android.util.Log.e("HikariPlayer", "subtitle attach failed", t)
            }
        }
    }

    private fun isLiveSource(src: PlayerSource?): Boolean {
        if (src == null) return false
        if (src.isTorrent) return false
        if (src.providerId.startsWith(com.hikari.app.data.IptvMark.ID_PREFIX)) {
            val netStream = runCatching {
                val cfg = com.hikari.app.HikariApp.instance.providers.byId(src.providerId)?.config
                cfg != null && com.hikari.app.data.NetworkStream.isStream(cfg)
            }.getOrDefault(false)
            if (!netStream) return true
        }
        return runCatching { player?.isCurrentMediaItemLive == true }.getOrDefault(false)
    }

    private var liveStartRetryIndex = -1

    private var liveStartRetries = 0

    private fun retryLiveStart(budgetMs: Long) {
        val src = sources.getOrNull(currentIndex) ?: return
        if (liveStartRetryIndex != currentIndex) {
            liveStartRetryIndex = currentIndex
            liveStartRetries = 0
        }
        liveStartRetries++
        if (liveStartRetries > maxLiveStartRetries) {
            if (maybePreferSoftwareDecode(currentIndex)) return
            if (maybeDownshiftRendition(currentIndex)) return
            com.hikari.app.data.Logs.log(
                "Player",
                "live stream \"${src.name}\" did not start after " +
                    "$liveStartRetries re-opens (${budgetMs / 1000}s each) — giving up",
            )
            if (audioOnlyPlayback()) {
                offerExternalPlayback()
                return
            }
            showError(
                I18n.t("This live channel is not responding. It may be offline right now."),
                false,
            )
            return
        }
        com.hikari.app.data.Logs.log(
            "Player",
            "live stream \"${src.name}\" has not started — re-opening " +
                "($liveStartRetries/$maxLiveStartRetries)",
        )
        if (loadingBanner?.visibility != View.VISIBLE &&
            loadingSpinner?.visibility != View.VISIBLE
        ) {
            Toast.makeText(this, I18n.t("Reconnecting to the live stream…"), Toast.LENGTH_SHORT).show()
        }
        playSource(currentIndex)
        val line = I18n.t("Reconnecting to the live stream…")
        coverPlaybackLine = line
        loadingStatus?.text = line
        loadingSpinnerStatus?.text = line
    }

    private fun scheduleLiveReconnect(reason: String) {
        val src = sources.getOrNull(currentIndex)
        com.hikari.app.data.Logs.log(
            "Player",
            "live stream \"${src?.name ?: "?"}\" $reason — re-opening, not re-searching",
        )
        val line = I18n.t("Reconnecting to the live stream…")
        coverPlaybackLine = line
        loadingStatus?.text = line
        loadingSpinnerStatus?.text = line
        if (loadingBanner?.visibility != View.VISIBLE &&
            loadingSpinner?.visibility != View.VISIBLE
        ) {
            showLoadingCover()
        }
        liveReconnectTask?.let { bufferingWatchdog.removeCallbacks(it) }
        val task = Runnable {
            liveReconnectTask = null
            retryLiveStart(liveStartBudgetMs)
        }
        liveReconnectTask = task
        val done = if (liveStartRetryIndex == currentIndex) liveStartRetries else 0
        val delay = liveReconnectDelayMs * (done + 1).coerceAtMost(4)
        bufferingWatchdog.postDelayed(task, delay)
    }

    private var liveFailoverSpentUrl: String = ""

    private var liveAskDialog: android.app.AlertDialog? = null

    private fun dismissLiveAskDialog() {
        runCatching { liveAskDialog?.dismiss() }
        liveAskDialog = null
    }

    private fun failoverLiveChannel(details: String, code: Int) {
        val src = sources.getOrNull(currentIndex)
        if (src == null) {
            scheduleLiveReconnect("failed (code $code)")
            return
        }
        val httpStatus = httpStatusOf(details)
        val dnsDead = details.contains("UnknownHostException", true) ||
            details.contains("Unable to resolve host", true) ||
            details.contains("No address associated", true)
        val httpDead = httpStatus != null &&
            (httpStatus == 401 || httpStatus == 403 || httpStatus == 404 ||
                httpStatus == 410 || httpStatus == 451 || httpStatus >= 500)
        val connDead = code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        if (!dnsDead && !httpDead && !connDead) {
            scheduleLiveReconnect("failed (code $code)")
            return
        }
        if (liveFailoverSpentUrl == src.url) {
            showError(
                liveDeadMessage(httpStatus, dnsDead, src.name),
                false,
            )
            return
        }
        liveFailoverSpentUrl = src.url
        val deadMessage = liveDeadMessage(httpStatus, dnsDead, src.name)
        com.hikari.app.data.Logs.log(
            "Player",
            "live stream \"${src.name}\" link is dead " +
                "(http=${httpStatus ?: "?"}, dns=$dnsDead) — asking before any sibling hunt",
        )
        lifecycleScope.launch {
            val siblings = withContext(Dispatchers.IO) {
                runCatching { (applicationContext as HikariApp).store.providers() }
                    .getOrDefault(emptyList())
                    .count {
                        it.type == com.hikari.app.data.ProviderType.IPTV &&
                            it.enabled && it.id != src.providerId
                    }
            }
            if (isFinishing || isDestroyed) return@launch
            val cur = sources.getOrNull(currentIndex)
            if (cur == null || cur.url != src.url) return@launch
            if (siblings <= 0) {
                showError(deadMessage, false)
                return@launch
            }
            askLiveSiblingSearch(src, deadMessage, httpStatus, dnsDead)
        }
    }

    private fun askLiveSiblingSearch(
        src: PlayerSource,
        deadMessage: String,
        httpStatus: Int?,
        dnsDead: Boolean,
    ) {
        dismissLiveAskDialog()
        hideLoadingBanner(immediate = true)
        var answered = false
        fun answerYes() {
            if (answered) return
            answered = true
            dismissLiveAskDialog()
            runLiveAlternativeHunt(src, httpStatus, dnsDead)
        }
        fun answerNo() {
            if (answered) return
            answered = true
            dismissLiveAskDialog()
            if (!isFinishing && !isDestroyed) showError(deadMessage, false)
        }
        val question = I18n.t("Search for this channel in your other playlists?")
        liveAskDialog = android.app.AlertDialog.Builder(this)
            .setTitle(src.name)
            .setMessage(deadMessage + "\n\n" + question)
            .setPositiveButton(I18n.t("Search")) { _, _ -> answerYes() }
            .setNegativeButton(I18n.t("Close")) { _, _ -> answerNo() }
            .setOnCancelListener { answerNo() }
            .create()
        liveAskDialog?.show()
    }

    private fun runLiveAlternativeHunt(src: PlayerSource, httpStatus: Int?, dnsDead: Boolean) {
        val line = I18n.t("Searching other playlists for this channel…")
        coverPlaybackLine = line
        loadingStatus?.text = line
        loadingSpinnerStatus?.text = line
        if (loadingBanner?.visibility != View.VISIBLE &&
            loadingSpinner?.visibility != View.VISIBLE
        ) {
            showLoadingCover()
        }
        lifecycleScope.launch {
            val alt = withContext(Dispatchers.IO) {
                withTimeoutOrNull(75_000L) { findLiveAlternative(src) }
            }
            if (isFinishing || isDestroyed) return@launch
            val cur = sources.getOrNull(currentIndex)
            if (cur == null || cur.url != src.url) return@launch
            if (alt == null) {
                showError(liveDeadMessage(httpStatus, dnsDead, src.name), false)
                return@launch
            }
            val list = sources.toMutableList()
            if (currentIndex !in list.indices) return@launch
            triedUrls.add(src.url)
            val u = alt.url
            list[currentIndex] = src.copy(
                url = u,
                headers = src.headers + alt.headers,
                isM3u8 = u.contains(".m3u8", true) || u.contains(".m3u", true),
                isMpd = u.contains(".mpd", true),
            )
            sources = list
            notifySourcesChanged()
            liveStartRetryIndex = -1
            liveStartRetries = 0
            noSubsRetry = false
            resetHeaderWalk()
            com.hikari.app.data.Logs.log(
                "Player",
                "live stream \"${src.name}\" continuing on sibling feed ${alt.providerName}",
            )
            playSource(currentIndex)
        }
    }

    private fun liveDeadMessage(httpStatus: Int?, dnsDead: Boolean, name: String): String =
        when {
            dnsDead -> I18n.t(
                "“%s” can't be reached — its server address doesn't resolve. " +
                    "The channel may be geo-blocked or offline; try another playlist."
            ).replace("%s", name)
            httpStatus == 404 || httpStatus == 410 ->
                I18n.t(
                    "“%s” is offline — its stream link is gone (404). " +
                        "Refresh the playlist and try again later."
                ).replace("%s", name)
            httpStatus == 401 || httpStatus == 403 ->
                I18n.t(
                    "“%s” refused to play (forbidden). Its link likely expired — " +
                        "refresh the playlist and try again."
                ).replace("%s", name)
            else -> I18n.t(
                "“%s” is not responding. It may be offline right now."
            ).replace("%s", name)
        }

    private suspend fun findLiveAlternative(src: PlayerSource): AltFeed? {
        val store = (applicationContext as HikariApp).store
        val all = runCatching { store.providers() }.getOrDefault(emptyList())
            .filter { it.type == com.hikari.app.data.ProviderType.IPTV && it.enabled }
        if (all.isEmpty()) return null
        val want = liveChannelKey(src.name)
        if (want.isEmpty()) return null
        val own = all.firstOrNull { it.id == src.providerId }
        if (own != null) {
            matchLiveChannel(own.id, want, src.url, force = true)?.let { return it }
        }
        for (cfg in all) {
            if (cfg.id == src.providerId) continue
            matchLiveChannel(cfg.id, want, src.url, force = false)?.let { return it }
        }
        return null
    }

    private data class AltFeed(
        val url: String,
        val headers: Map<String, String>,
        val providerName: String,
    )

    private suspend fun matchLiveChannel(
        providerId: String,
        want: String,
        deadUrl: String,
        force: Boolean,
    ): AltFeed? {
        val cfg = runCatching { (applicationContext as HikariApp).store.providers() }
            .getOrDefault(emptyList()).firstOrNull { it.id == providerId } ?: return null
        val provider = com.hikari.app.providers.IptvProvider(cfg)
        val channels = runCatching { provider.channels(force) }.getOrDefault(emptyList())
        val hit = channels.firstOrNull {
            liveChannelKey(it.name) == want && it.url.isNotBlank() && it.url != deadUrl
        } ?: channels.firstOrNull {
            val k = liveChannelKey(it.name)
            k.isNotEmpty() && k != want && (k.contains(want) || want.contains(k)) &&
                it.url.isNotBlank() && it.url != deadUrl
        } ?: return null
        return AltFeed(hit.url, hit.headers, provider.displayName)
    }

    private fun liveChannelKey(name: String): String {
        var s = name.lowercase()
        s = s.replace(Regex("\\[[^\\]]*\\]"), " ")
        s = s.replace(Regex("\\([^\\)]*\\)"), " ")
        s = s.replace(Regex("\\b(uhd|fhd|hd|hq|hdtc|hdcam|cam|sd|4k|8k|live|tv|channel|plus|\\+|1080p|720p|480p|2160p)\\b"), " ")
        s = s.replace(Regex("[^a-z0-9]+"), " ")
        return s.trim().replace(Regex("\\s+"), " ")
    }

    private fun installPlayerFocusRings() {
        val root = playerView ?: return
        val tv = playerTvRemote()
        try {
            (findViewById<android.view.View>(R.id.player_pill_scroll) as? android.view.ViewGroup)
                ?.descendantFocusability = if (tv) android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
                else android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
        } catch (_: Throwable) {}
        applyFocusRings(root)
        try {
            root.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: android.view.View, child: android.view.View) {
                    (parent as? android.view.ViewGroup)?.let { applyFocusRings(it) }
                }
                override fun onChildViewRemoved(parent: android.view.View, child: android.view.View) {}
            })
        } catch (_: Throwable) {}
    }


    private fun isTestingSkin(): Boolean = PlayerSkins.normalize(skin) == PlayerSkins.TESTING

    private fun setClassicChromeVisible(v: Boolean) {
        val vis = if (v) View.VISIBLE else View.GONE
        findViewById<View>(R.id.player_top_bar)?.visibility = vis
        exoView("exo_bottom_bar")?.visibility = vis
        findViewById<View>(R.id.player_pill_scroll)?.visibility = vis
        exoView("exo_center_controls")?.visibility = vis
        exoView("exo_minimal_controls")?.visibility = vis
        exoView("exo_controls_background")?.visibility = vis
        findViewById<View>(R.id.play_hint)?.visibility = vis
    }

    private fun syncTestingOverlay() {
        val testing = isTestingSkin() && !inPip
        setClassicChromeVisible(!testing)
        playerView?.controllerShowTimeoutMs = if (testing) 5000 else 3000
        testingOverlay?.visibility =
            if (testing && controllerVisible && !controlsLocked) View.VISIBLE else View.GONE
    }

    private fun setupTestingOverlay() {
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return
        val root = (content.getChildAt(0) as? ViewGroup) ?: content
        val cv = ComposeView(this)
        cv.visibility = View.GONE
        cv.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TestingPlayerOverlay(::testingState, testingActions())
            }
        }
        val cover = (0 until root.childCount).firstOrNull { root.getChildAt(it)?.id == R.id.loading_banner }
        root.addView(
            cv,
            (cover ?: (root.childCount - 1).coerceAtLeast(0)),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        testingOverlay = cv
        syncTestingOverlay()
    }

    private fun pokeTesting() {
        if (isTestingSkin() && !inPip) {
            playerView?.controllerShowTimeoutMs = 5000
            playerView?.showController()
        }
    }

    private fun testingState(): TState {
        lastTestingState?.let { fb ->
            return try {
                buildTestingState().also { lastTestingState = it }
            } catch (_: Throwable) { fb }
        }
        return try {
            buildTestingState().also { lastTestingState = it }
        } catch (_: Throwable) {
            TState(
                title = "",
                serverLine = "",
                badge = null,
                posMs = 0L,
                durMs = 0L,
                endsAt = "--:--",
                playing = false,
                locked = true,
                captionsOn = false,
                servers = emptyList(),
                qualities = emptyList(),
                audioCurrent = null,
                audioTracks = emptyList(),
                audioOthers = emptyList(),
                soundRows = emptyList(),
                subOff = TOption(label = "Off", sub = null, badge = null, selected = true, key = 0),
                subAuto = TOption(label = "Auto", sub = null, badge = null, selected = false, key = 1),
                subTracks = emptyList(),
                subStyle = TSubStyle(sizePct = 100, colorArgb = 0xFFFFFFFF.toInt(), bold = false),
                subGenActive = false,
                hasUserSubs = false,
                autoSitesOn = false,
                subPosPct = 14,
                captionSummary = "",
                subBgArgb = 0,
                subEdge = 1,
                subItalic = false,
                speeds = emptyList(),
                aspects = emptyList(),
                zoomPct = 100,
                enhance = emptyList(),
                statsOn = false,
            )
        }
    }

    private fun buildTestingState(): TState {
        val p = player
        val pos = p?.currentPosition ?: 0L
        val dur = p?.duration?.takeIf { it > 0L } ?: 0L
        val speed = SPEEDS.getOrNull(speedIndex) ?: 1f
        val endsAt = if (dur > 0L) {
            val remainMs = ((dur - pos).coerceAtLeast(0L) / speed).toLong()
            runCatching {
                SimpleDateFormat("h:mm a", Locale.getDefault())
                    .format(Date(System.currentTimeMillis() + remainMs))
            }.getOrDefault("--:--")
        } else "--:--"
        val src = sources.getOrNull(currentIndex)
        val height = p?.videoSize?.height ?: 0

        val servers = sources.mapIndexed { i, s ->
            TServer(
                name = serverLabel(s),
                detail = s.providerName.trim().takeIf { it.isNotBlank() } ?: hostOf(s.url),
                quality = ServerMeta.sizeOf(s.name, s.details) ?: when {
                    s.local -> "Offline"
                    s.torrentStream || s.isTorrent -> "Torrent"
                    s.isM3u8 -> "HLS"
                    s.isMpd -> "DASH"
                    else -> null
                },
                selected = isSelectedRow(i),
                index = i,
            )
        }

        testingQualityTargets.clear()
        val qrows = ArrayList<TrackRow>()
        var qOverride = false
        for (group in p?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_VIDEO } ?: emptyList()) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val label = listOfNotNull(
                    f.height.takeIf { it > 0 }?.let { "${it}p" },
                    f.width.takeIf { it > 0 }?.let { "${it}px" },
                ).joinToString(" · ").ifBlank { "Track ${i + 1}" }
                val bitrate = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).toLong()
                if (p != null && overrideSelects(p, group, i)) qOverride = true
                qrows.add(
                    TrackRow(
                        label = label,
                        sub = null,
                        badge = bitrateBadge(bitrate),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val qualities = ArrayList<TOption>()
        qrows.forEachIndexed { i, row ->
            val key = i + 1
            testingQualityTargets[key] = row.group to row.index
            qualities.add(
                TOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = p != null && overrideSelects(p, row.group, row.index),
                    key = key,
                )
            )
        }
        qualities.add(
            0,
            TOption(
                label = I18n.t("Auto (adaptive)"),
                sub = I18n.t("Automatically adjusts to your connection"),
                badge = null,
                selected = !qOverride,
                key = 0,
            ),
        )

        testingAudioTargets.clear()
        testingAudioVariantTargets.clear()
        val arows = ArrayList<TrackRow>()
        var aOverride = false
        for (group in p?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO } ?: emptyList()) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val lang = languageOf(f.language)
                val name = lang ?: trackLabel(f.label ?: f.id, i)
                val extra = listOfNotNull(
                    channelsBadge(f.channelCount),
                    codecBadge(f.sampleMimeType),
                ).joinToString(" · ").takeIf { it.isNotBlank() }
                val sub = trackSub(name, f.label, f.id) ?: extra
                val badge = if (trackSub(name, f.label, f.id) != null) {
                    channelsBadge(f.channelCount) ?: codecBadge(f.sampleMimeType)
                } else null
                if (p != null && overrideSelects(p, group, i)) aOverride = true
                arows.add(
                    TrackRow(
                        label = name,
                        sub = if (sub == name) extra else (sub ?: extra),
                        badge = badge ?: extra?.let { null },
                        group = group,
                        index = i,
                    )
                )
            }
        }
        if (arows.isEmpty()) {
            runCatching {
                val af = p?.audioFormat
                if (af != null) {
                    val lang = languageOf(af.language)
                    if (lang != null || !af.sampleMimeType.isNullOrBlank() || af.channelCount > 0) {
                        val name = lang ?: trackLabel(af.label ?: af.id, 0)
                        val extra = listOfNotNull(
                            channelsBadge(af.channelCount),
                            codecBadge(af.sampleMimeType),
                        ).joinToString(" · ").takeIf { it.isNotBlank() }
                        arows.add(
                            TrackRow(
                                label = name,
                                sub = extra ?: I18n.t("Playing now"),
                                badge = null,
                                group = p!!.currentTracks.groups.firstOrNull()
                                    ?: throw IllegalStateException("no group"),
                                index = -99,
                            )
                        )
                    }
                }
            }
        }
        val aPickRow = pickedRow(arows.filter { it.index >= 0 }, pickAudio)
        if (aPickRow != null) aOverride = true
        val atrack = HashMap<Int, TOption>()
        atrack[0] = TOption(
            label = I18n.t("Default (adaptive)"),
            sub = I18n.t("Use the track this stream marks as default"),
            badge = null,
            selected = !aOverride && arows.none { it.index == -99 },
            key = 0,
        )
        arows.forEachIndexed { i, row ->
            if (row.index == -99) {
                atrack[-99] = TOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = true,
                    key = -99,
                )
            } else {
                val key = i + 1
                testingAudioTargets[key] = row.group to row.index
                atrack[key] = TOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = (p != null && overrideSelects(p, row.group, row.index)) || row === aPickRow,
                    key = key,
                )
            }
        }
        if (arows.isEmpty() && p != null && p.playbackState != Player.STATE_READY) {
            atrack[-98] = TOption(
                label = I18n.t("Loading audio tracks…"),
                sub = I18n.t("Reading the stream's languages"),
                badge = null,
                selected = false,
                key = -98,
            )
        }
        val audioCurrent = atrack.entries.sortedBy { it.key }.firstOrNull { it.value.selected }?.value
            ?: atrack[0]
        val audioOthers = ArrayList<TOption>()
        for ((label, index, tagged) in audioVariantsFor(currentIndex)) {
            val key = 1000 + index
            testingAudioVariantTargets[key] = index
            val donorActive = index == dualAudioIndex
            audioOthers.add(
                TOption(
                    label = label,
                    sub = if (index == currentIndex) {
                        I18n.t("Playing now — %s").replace("%s", sources[index].name)
                    } else if (donorActive) {
                        I18n.t("Sound playing — tap to stop")
                    } else if (tagged) {
                        sources[index].name
                    } else {
                        I18n.t("Audio language unknown — tap for its sound")
                    },
                    badge = if (donorActive) I18n.t("Sound") else I18n.t("Server"),
                    selected = index == currentIndex || donorActive,
                    key = key,
                )
            )
        }
        val soundRows = ArrayList<TOption>()
        soundRows.add(
            TOption(
                label = I18n.t("Dual-server audio"),
                sub = if (dualAudioOn) I18n.t("On — a server below plays only its sound")
                else I18n.t("Off — a server switch moves picture and sound together"),
                badge = if (dualAudioOn) I18n.t("On") else I18n.t("Off"),
                selected = dualAudioOn,
                key = -1,
            )
        )
        if (dualAudioIndex >= 0) {
            soundRows.add(
                TOption(
                    label = I18n.t("Stop paired sound"),
                    sub = sources.getOrNull(dualAudioIndex)?.name,
                    badge = null,
                    selected = false,
                    key = -2,
                )
            )
        }
        soundRows.add(
            TOption(
                label = I18n.t("AI Dub"),
                sub = aiDubStatus(),
                badge = if (aiDub.enabled) I18n.t("On") else I18n.t("Off"),
                selected = aiDub.enabled,
                key = -3,
            )
        )
        soundRows.add(
            TOption(
                label = I18n.t("Dub audio"),
                sub = dubAudioStatus(),
                badge = if (dubEngineRunning()) I18n.t("On") else I18n.t("Off"),
                selected = dubEngineRunning(),
                key = -4,
            )
        )

        testingSubTargets.clear()
        val tgroups = p?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT } ?: emptyList()
        val textDisabled = p?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        val trows = ArrayList<TrackRow>()
        var tOverride = false
        for (group in tgroups) {
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val lang = languageOf(f.language)
                val userFile = f.label?.takeIf { isUserSubLabel(it) }?.removePrefix(USER_SUB_PREFIX)
                val primary = when {
                    userFile != null -> userFile
                    else -> lang ?: trackLabel(f.label ?: f.id, i)
                }
                val sub = if (userFile != null) lang else trackSub(primary, f.label, f.id)
                if (!textDisabled && p != null && overrideSelects(p, group, i)) tOverride = true
                trows.add(
                    TrackRow(
                        label = primary,
                        sub = sub,
                        badge = codecBadge(f.sampleMimeType),
                        group = group,
                        index = i,
                    )
                )
            }
        }
        val tPickRow = pickedRow(trows, pickText)
        if (!textDisabled && tPickRow != null) tOverride = true
        val subOff = TOption(
            label = I18n.t("Off"),
            sub = I18n.t("Hide captions completely"),
            badge = null,
            selected = textDisabled,
            key = 0,
        )
        val subAuto = TOption(
            label = I18n.t("Auto"),
            sub = I18n.t("Follow the stream's default captions"),
            badge = null,
            selected = !textDisabled && !tOverride,
            key = 1,
        )
        val subTracks = ArrayList<TOption>()
        trows.forEachIndexed { i, row ->
            val key = 10 + i
            testingSubTargets[key] = row.group to row.index
            subTracks.add(
                TOption(
                    label = row.label,
                    sub = row.sub,
                    badge = row.badge,
                    selected = !textDisabled &&
                        ((p != null && overrideSelects(p, row.group, row.index)) || row === tPickRow),
                    key = key,
                )
            )
        }

        val speeds = SPEEDS.mapIndexed { i, s ->
            TOption(
                label = if (s % 1f == 0f) "${s.toInt()}×" else "${s}×",
                sub = null,
                badge = null,
                selected = i == speedIndex,
                key = i,
            )
        }
        val aspects = listOf(I18n.t("Fit"), I18n.t("Crop"), I18n.t("Fill")).mapIndexed { i, name ->
            TOption(label = name, sub = null, badge = null, selected = resizeIndex == i, key = i)
        }

        testingEnhanceKeys.clear()
        val enhance = ArrayList<TOption>()
        for (ep in EnhancePreset.entries) {
            testingEnhanceKeys.add(ep.key)
            enhance.add(
                TOption(
                    label = ep.label,
                    sub = ep.desc,
                    badge = null,
                    selected = ep.key == enhancePresetKey,
                    key = enhance.size,
                )
            )
        }
        for (c in customEnhanceList) {
            testingEnhanceKeys.add(c.key())
            enhance.add(
                TOption(
                    label = c.displayName(),
                    sub = c.summary(),
                    badge = I18n.t("Custom"),
                    selected = c.key() == enhancePresetKey,
                    key = enhance.size,
                )
            )
        }
        enhance.add(
            TOption(
                label = I18n.t("Create custom preset"),
                sub = I18n.t("Brightness, saturation, contrast, gamma and hue sliders"),
                badge = null,
                selected = false,
                key = -1,
            )
        )

        return TState(
            title = intent.getStringExtra("title").orEmpty(),
            serverLine = src?.let { serverLabel(it) }.orEmpty(),
            badge = height.takeIf { it > 0 }?.let { "${it}p" },
            posMs = pos,
            durMs = dur,
            endsAt = endsAt,
            playing = p?.isPlaying == true,
            locked = controlsLocked,
            captionsOn = !textOff,
            servers = servers,
            qualities = qualities,
            audioCurrent = audioCurrent,
            audioTracks = atrack.entries.sortedBy { it.key }.map { it.value },
            audioOthers = audioOthers,
            soundRows = soundRows,
            subOff = subOff,
            subAuto = subAuto,
            subTracks = subTracks,
            subStyle = TSubStyle(
                sizePct = (subtitleScale * 100).roundToInt(),
                colorArgb = subtitleStyle.textColor,
                bold = subtitleStyle.bold,
            ),
            subGenActive = subtitleGenJob?.isActive == true,
            hasUserSubs = userSubs.isNotEmpty(),
            autoSitesOn = autoSubtitleSites,
            subPosPct = (subtitlePosition * 100).roundToInt(),
            captionSummary = subtitleStyle.summary(),
            subBgArgb = subtitleStyle.background,
            subEdge = subtitleStyle.edge,
            subItalic = subtitleStyle.italic,
            speeds = speeds,
            aspects = aspects,
            zoomPct = (videoZoom * 100).roundToInt(),
            enhance = enhance,
            statsOn = codecOverlay != null,
        )
    }

    private fun testingActions(): TActions = testingActionsCached ?: TActions(
        back = {
            silencePlaybackForExit()
            finish()
        },
        collapse = { playerView?.hideController() },
        toggleLock = { if (controlsLocked) unlockControls() else lockControls() },
        togglePlay = {
            player?.let { pl -> if (pl.isPlaying) pl.pause() else pl.play() }
            pokeTesting()
        },
        back10 = {
            player?.let { pl ->
                val dur = pl.duration.takeIf { it > 0L }
                seekBoth((pl.currentPosition - 10_000L).coerceIn(0L, dur ?: Long.MAX_VALUE))
            }
            showSeekFeedback(-10_000L)
            pokeTesting()
        },
        fwd10 = {
            player?.let { pl ->
                val dur = pl.duration.takeIf { it > 0L }
                seekBoth((pl.currentPosition + 10_000L).coerceIn(0L, dur ?: Long.MAX_VALUE))
            }
            showSeekFeedback(10_000L)
            pokeTesting()
        },
        toggleControls = { toggleController() },
        seekTo = { ms ->
            seekBoth(ms)
            pokeTesting()
        },
        selectServer = { i ->
            if (i in sources.indices) {
                playSource(i)
                pickedByUser = true
            }
            pokeTesting()
        },
        selectQuality = { key ->
            val pl = player
            if (pl != null) {
                userPickedQuality = true
                if (key == 0) {
                    pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                        .build()
                } else {
                    testingQualityTargets[key]?.let { target ->
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                            .setOverrideForType(
                                TrackSelectionOverride(
                                    target.first.mediaTrackGroup,
                                    ImmutableList.of(target.second),
                                )
                            )
                            .build()
                    }
                }
            }
            pokeTesting()
        },
        selectAudio = { key ->
            if (key == -99 || key == -98) {
                pokeTesting()
            } else {
            val pl = player
            if (pl != null) {
                val variant = testingAudioVariantTargets[key]
                if (variant != null) {
                    userPickedAudio = true
                    if (dualAudioOn) showDualAudioChoice(variant) else switchAudioVariant(variant)
                } else if (key == 0) {
                    userPickedAudio = true
                    stopDualAudio()
                    pickAudio = null
                    pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .build()
                } else {
                    testingAudioTargets[key]?.let { target ->
                        userPickedAudio = true
                        stopDualAudio()
                        val format = target.first.mediaTrackGroup.getFormat(target.second)
                        pickAudio = TrackPick(
                            C.TRACK_TYPE_AUDIO,
                            format.language,
                            format.label,
                            target.second,
                        )
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                            .setOverrideForType(
                                TrackSelectionOverride(
                                    target.first.mediaTrackGroup,
                                    ImmutableList.of(target.second),
                                )
                            )
                            .build()
                        Toast.makeText(
                            this,
                            I18n.t("Audio: %s").replace(
                                "%s",
                                languageOf(format.language) ?: trackLabel(format.label ?: format.id, target.second),
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                        confirmTrackPick(C.TRACK_TYPE_AUDIO)
                    }
                }
            }
            pokeTesting()
            }
        },
        toggleSound = { key ->
            when (key) {
                -1 -> toggleDualAudio(reopenSheet = false)
                -2 -> {
                    stopDualAudio()
                    Toast.makeText(
                        this,
                        I18n.t("Dual audio off — sound back on video"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                -3 -> showAiDubSheet()
                -4 -> showDubDialog()
                else -> {
                    if (key in sources.indices) {
                        if (key == dualAudioIndex || key == currentIndex) stopDualAudio()
                        else if (dualAudioOn) startDualAudio(key)
                        else showDualAudioChoice(key)
                    }
                }
            }
            pokeTesting()
        },
        subOff = {
            testingCaptions(false)
            pokeTesting()
        },
        subAuto = {
            testingCaptions(true)
            pokeTesting()
        },
        selectSub = { key ->
            val target = testingSubTargets[key]
            val pl = player
            if (target != null && pl != null) {
                val format = runCatching {
                    target.first.mediaTrackGroup.getFormat(target.second)
                }.getOrNull()
                if (format != null) {
                    userPickedSubs = true
                    textOff = false
                    val pick = TrackPick(C.TRACK_TYPE_TEXT, format.language, format.label, target.second)
                    pickText = pick
                    val liveGroups = pl.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                    var tg: Tracks.Group? = null
                    var ti = -1
                    outer@ for (loose in listOf(false, true)) {
                        for (g in liveGroups) {
                            val mg = g.mediaTrackGroup
                            for (i in 0 until mg.length) {
                                if (!pick.matches(mg.getFormat(i), i, loose)) continue
                                tg = g
                                ti = i
                                break@outer
                            }
                        }
                    }
                    val live = tg
                    if (live != null) {
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .setOverrideForType(
                                TrackSelectionOverride(live.mediaTrackGroup, ImmutableList.of(ti))
                            )
                            .build()
                        Toast.makeText(
                            this,
                            I18n.t("Subtitle: %s").replace(
                                "%s",
                                format.label ?: trackLabel(format.id, ti),
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                        confirmTrackPick(C.TRACK_TYPE_TEXT)
                    } else {
                        Toast.makeText(
                            this,
                            I18n.t("Subtitle will apply when tracks load"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            pokeTesting()
        },
        openSubSearch = {
            showSubtitleSearchDialog()
            pokeTesting()
        },
        openSubAdd = {
            externalSubLauncher?.launch(arrayOf("*/*"))
            pokeTesting()
        },
        openSubStyle = {
            showSubtitleStyleDialog()
            pokeTesting()
        },
        genSub = {
            if (subtitleGenJob?.isActive == true) stopSubtitleGen() else generateSubtitleFromVoice()
            pokeTesting()
        },
        removeSubs = {
            removeUserSubs()
            pokeTesting()
        },
        toggleAutoSites = {
            autoSubtitleSites = !autoSubtitleSites
            subsPrefs.edit().putBoolean("sub_auto_sites", autoSubtitleSites).apply()
            if (autoSubtitleSites && addonSubs.isEmpty()) startAddonSubtitleFetch(force = true)
            pokeTesting()
        },
        subSyncMinus = {
            subtitleOffsetMs = (subtitleOffsetMs - 500L).coerceIn(-30_000L, 30_000L)
            applyTestingSubSync()
            pokeTesting()
        },
        subSyncPlus = {
            subtitleOffsetMs = (subtitleOffsetMs + 500L).coerceIn(-30_000L, 30_000L)
            applyTestingSubSync()
            pokeTesting()
        },
        subSyncReset = {
            subtitleOffsetMs = 0L
            applyTestingSubSync()
            pokeTesting()
        },
        subSizeMinus = {
            subtitleScale = (subtitleScale - 0.1f).coerceIn(0.5f, 2.5f)
            applyTestingSubSize()
            pokeTesting()
        },
        subSizePlus = {
            subtitleScale = (subtitleScale + 0.1f).coerceIn(0.5f, 2.5f)
            applyTestingSubSize()
            pokeTesting()
        },
        subColor = { c ->
            subtitleStyle = subtitleStyle.copy(textColor = c, enabled = true).copySaved(subsPrefs)
            applySubtitleStyle()
            pokeTesting()
        },
        subBold = {
            subtitleStyle = subtitleStyle.copy(bold = !subtitleStyle.bold, enabled = true).copySaved(subsPrefs)
            applySubtitleStyle()
            pokeTesting()
        },
        subItalicToggle = {
            subtitleStyle = subtitleStyle.copy(italic = !subtitleStyle.italic, enabled = true).copySaved(subsPrefs)
            applySubtitleStyle()
            pokeTesting()
        },
        subBgCycle = {
            val next = if (subtitleStyle.background == 0) 0xCC000000.toInt() else 0
            subtitleStyle = subtitleStyle.copy(background = next, enabled = true).copySaved(subsPrefs)
            applySubtitleStyle()
            pokeTesting()
        },
        subEdgeCycle = {
            val next = when (subtitleStyle.edge) {
                1 -> 2
                2 -> 0
                else -> 1
            }
            subtitleStyle = subtitleStyle.copy(edge = next, enabled = true).copySaved(subsPrefs)
            applySubtitleStyle()
            pokeTesting()
        },
        subPosMinus = {
            subtitlePosition = (subtitlePosition - 0.02f).coerceIn(0.02f, 0.60f)
            subsPrefs.edit().putFloat("sub_pos", subtitlePosition).apply()
            applySubtitlePosition(subtitlePosition)
            pokeTesting()
        },
        subPosPlus = {
            subtitlePosition = (subtitlePosition + 0.02f).coerceIn(0.02f, 0.60f)
            subsPrefs.edit().putFloat("sub_pos", subtitlePosition).apply()
            applySubtitlePosition(subtitlePosition)
            pokeTesting()
        },
        selectSpeed = { key ->
            SPEEDS.getOrNull(key)?.let { s ->
                speedIndex = key
                applySpeed(s)
                speedChip?.text = "${s}x"
            }
            pokeTesting()
        },
        selectAspect = { key ->
            if (key in 0..2) {
                resizeIndex = key
                playerView?.resizeMode = when (key) {
                    1 -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                }
                updateResizeButton()
                anchorSubtitlesToScreen()
            }
            pokeTesting()
        },
        zoomMinus = {
            videoZoom = (videoZoom - 0.25f).coerceIn(1f, 4f)
            applyVideoZoom()
            pokeTesting()
        },
        zoomPlus = {
            videoZoom = (videoZoom + 0.25f).coerceIn(1f, 4f)
            applyVideoZoom()
            pokeTesting()
        },
        selectEnhance = { key ->
            if (key == -1) {
                showCustomEnhanceEditor(null)
            } else {
                testingEnhanceKeys.getOrNull(key)?.let { ekey ->
                    if (CustomEnhancePreset.isCustomKey(ekey)) {
                        if (ekey == enhancePresetKey) {
                            showCustomEnhanceEditor(customEnhanceList.firstOrNull { it.key() == ekey })
                        } else {
                            setEnhanceKey(ekey)
                        }
                    } else {
                        setEnhancePreset(EnhancePreset.fromKey(ekey))
                    }
                }
            }
            pokeTesting()
        },
        pip = { enterPip() },
        rotate = {
            cycleRotation()
            pokeTesting()
        },
        toggleCaptions = {
            testingCaptions(textOff)
            pokeTesting()
        },
        toggleStats = {
            if (codecOverlay != null) hideCodecOverlay() else showCodecOverlay()
            pokeTesting()
        },
        openDecoder = {
            showDecoderDialog()
            pokeTesting()
        },
    ).also { testingActionsCached = it }

    private fun testingCaptions(on: Boolean) {
        val pl = player ?: return
        userPickedSubs = true
        if (!on) {
            textOff = true
            pickText = null
            pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else {
            textOff = false
            pickText = null
            pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
        }
    }

    private fun applyTestingSubSync() {
        subsPrefs.edit().putLong("sub_offset", subtitleOffsetMs).apply()
        attachExternalSubtitles()
        if (subtitleOffsetMs != 0L && pickText != null &&
            !(pickText?.label?.startsWith(USER_SUB_PREFIX) == true)
        ) {
            Toast.makeText(
                this,
                I18n.t("Sync moves downloaded subtitles — this one is part of the stream"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun applyTestingSubSize() {
        subsPrefs.edit().putFloat("sub_scale", subtitleScale).apply()
        applySubtitleSize(subtitleScale)
    }

    private fun applyFocusRings(root: android.view.ViewGroup) {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i) ?: continue
            if (v is android.view.ViewGroup) {
                applyFocusRings(v)
                continue
            }
            val pill = v is android.widget.TextView && v.hasOnClickListeners()
            if (v is android.widget.ImageButton || pill) {
                try {
                    v.isFocusable = true
                    v.isFocusableInTouchMode = playerTvRemote()
                    v.setDefaultFocusHighlightEnabled(false)
                    v.foreground = getDrawable(
                        if (v is android.widget.ImageButton) R.drawable.focus_ring_circle
                        else R.drawable.focus_ring_pill
                    )
                    v.onFocusChangeListener = android.view.View.OnFocusChangeListener { view, hasFocus ->
                        runCatching {
                            val s = if (hasFocus) 1.14f else 1f
                            view.scaleX = s
                            view.scaleY = s
                        }
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    private fun startAddonSubtitleFetch(force: Boolean = false) {
        val item = favouriteItem ?: AppMediaItem(
            providerId = originProviderId,
            id = intent.getStringExtra("histMediaId").orEmpty(),
            title = playingTitle,
            type = runCatching {
                MediaType.valueOf(intent.getStringExtra("histType").orEmpty())
            }.getOrDefault(MediaType.UNKNOWN),
        )
        if (item.title.isBlank()) return
        if (com.hikari.app.data.IptvMark.of(item)) return
        if (force) {
            addonSubsFetched = false
            addonSubsRunning = false
        }
        if (addonSubsFetched || addonSubsRunning) return
        addonSubsRunning = true
        val episode = currentEpisode()
        lifecycleScope.launch {
            val addons = runCatching {
                (applicationContext as HikariApp).providers.providers.value
                    .filterIsInstance<com.hikari.app.providers.StremioAddon>()
                    .filter { it.config.enabled }
            }.getOrDefault(emptyList())
            val wanted = com.hikari.app.i18n.I18n.currentTag.substringBefore('-').lowercase()
            var definitive = true
            val tracks = withContext(Dispatchers.IO) {
                val lookups = kotlinx.coroutines.coroutineScope {
                    addons.map { addon ->
                        async {
                            runCatching {
                                withTimeoutOrNull(ADDON_SUBTITLE_MS) {
                                    addon.subtitlesForDetailed(item, episode)
                                }
                            }.getOrNull()
                        }
                    }.awaitAll()
                }
                val fromAddons = lookups.flatMapIndexed { i, lookup ->
                    if (lookup == null) {
                        definitive = false
                        return@flatMapIndexed emptyList()
                    }
                    if (lookup.tracks.isEmpty() && lookup.note.isNotBlank() &&
                        (lookup.note.contains("manifest") || lookup.note.contains("resource"))
                    ) {
                        definitive = false
                    }
                    lookup.tracks
                }
                val fromSites = if (autoSubtitleSites) autoSiteTracks(item, episode, wanted) else emptyList()
                (fromAddons + fromSites)
                    .distinctBy { it.url }
                    .sortedByDescending { s ->
                        val lang = s.lang.lowercase()
                        when {
                            wanted.isNotBlank() && lang.startsWith(wanted) -> 2
                            lang.startsWith("en") -> 1
                            else -> 0
                        }
                    }
                    .take(MAX_ADDON_SUBS)
            }
            addonSubsRunning = false
            if (definitive) addonSubsFetched = true
            if (isFinishing || isDestroyed) return@launch
            if (tracks.isEmpty()) {
                autoTranslateSubtitleIfWanted()
                return@launch
            }
            addonSubs = tracks
            com.hikari.app.data.Logs.log(
                "Player",
                "subtitles: ${tracks.size} track(s) — " +
                    tracks.joinToString(", ") { it.name.ifBlank { it.lang } }.take(220),
            )
            if (!textOff) reattachSubtitles(null)
            if (subsDialog != null) showSubsDialog(waitedForTracks = true)
            autoTranslateSubtitleIfWanted()
        }
    }

    private suspend fun autoSiteTracks(
        item: AppMediaItem,
        episode: Episode?,
        wanted: String,
    ): List<SubtitleSource> = withContext(Dispatchers.IO) {
        runCatching {
            val isSeries = episode != null || item.type == MediaType.SERIES
            val title = item.searchTitle.trim()
            if (title.isBlank()) return@withContext emptyList()
            val imdb = if (item.id.startsWith("tt")) item.id else withContext(Dispatchers.IO) {
                com.hikari.app.subtitles.SubtitleIds.imdb(item, title, item.year, isSeries)
            }
            val q = com.hikari.app.subtitles.SubtitleQuery(
                title = title,
                year = item.year,
                imdbId = imdb,
                isSeries = isSeries,
                season = episode?.season ?: 0,
                episode = episode?.number ?: 0,
                locale = wanted,
            )
            val found = coroutineScope {
                com.hikari.app.subtitles.SubtitleSites.ALL.map { site ->
                    async {
                        runCatching {
                            withTimeoutOrNull(SITE_SUBTITLE_MS) { site.search(q) }
                        }.getOrNull().orEmpty()
                    }
                }.awaitAll().flatten()
            }
            found.withIndex()
                .sortedWith(
                    compareBy(
                        { com.hikari.app.subtitles.SubtitleLang.rank(it.value.lang, wanted) },
                        { -it.value.downloads },
                        { it.index },
                    )
                )
                .map { it.value }
                .filter { com.hikari.app.subtitles.SubtitleLang.rank(it.lang, wanted) <= 2 }
                .distinctBy { it.langLabel }
                .take(MAX_AUTO_SITE_SUBS)
                .map { com.hikari.app.subtitles.SubtitleSites.toSource(it) }
        }.getOrDefault(emptyList())
    }

    private fun scheduleBufferingWatchdog(waitBudget: Long? = null) {
        watchdogTask?.let { bufferingWatchdog.removeCallbacks(it) }
        watchdogTask = null
        val torrent = currentIndex in sources.indices && sources[currentIndex].torrentStream
        val telegram = currentIndex in sources.indices &&
            sources[currentIndex].url.startsWith(com.hikari.app.telegram.TdFileDataSource.SCHEME + "://")
        val liveHint = isLiveSource(sources.getOrNull(currentIndex))
        val budget = waitBudget ?: when {
            liveHint -> liveStartBudgetMs
            torrent -> 50_000L
            telegram -> com.hikari.app.telegram.TdFileDataSource.PLAYER_START_BUDGET_MS
            else -> 20_000L
        }
        val task = Runnable {
            watchdogTask = null
            val p = player ?: return@Runnable
            if (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE) {
                if (p.currentPosition > 0) return@Runnable
                val src = sources.getOrNull(currentIndex)
                if (isLiveSource(src)) {
                    retryLiveStart(budget)
                    return@Runnable
                }
                promptSlowServer(torrent, budget / 1000)
            }
        }
        watchdogTask = task
        bufferingWatchdog.postDelayed(task, budget)
    }

    private fun recoverNoPicture(index: Int) {
        val src = sources.getOrNull(index)
        if (videoSinkArmed && !firstFrameRetried) {
            firstFrameRetried = true
            videoSinkArmed = false
            enhanceUnsupported = true
            appliedEnhanceKey = null
            appliedEnhanceHdr = null
            com.hikari.app.data.Logs.log(
                "Player",
                "FAILSAFE: no picture with effects armed — disarming pipeline and replaying same server",
            )
            Toast.makeText(this, I18n.t("Turning off video effects…"), Toast.LENGTH_SHORT).show()
            noSubsRetry = false
            playSource(index)
            return
        }
        if (isLiveSource(src)) {
            com.hikari.app.data.Logs.log(
                "Player",
                "FAILSAFE: live stream \"${src?.name ?: "?"}\" drew no picture after " +
                    "${firstFrameMs / 1000}s — re-opening instead of walking the list",
            )
            retryLiveStart(firstFrameMs)
            return
        }
        com.hikari.app.data.Logs.log(
            "Player",
            "FAILSAFE: no picture from server ${index + 1}/${sources.size} " +
                "(\"${src?.name ?: "?"}\") after ${firstFrameMs / 1000}s " +
                "(searchDone=$liveSearchDone, rendered=$renderedFirstFrame) — moving on",
        )
        src?.let { s ->
            if (!s.isTorrent && !s.local && s.url.isNotBlank()) {
                triedUrls.add(s.url)
                mirrorHostOf(s.url).takeIf { it.isNotBlank() }?.let { deadHosts.add(it) }
            }
        }
        if (renderedFirstFrame || currentIndex != index) return
        val next = nextUntriedIndex()
        if (next >= 0) {
            noSubsRetry = false
            Toast.makeText(this, I18n.t("Video stuck — trying next server"), Toast.LENGTH_SHORT).show()
            playSource(next)
            return
        }
        if (!firstFrameRetried) {
            firstFrameRetried = true
            noSubsRetry = false
            Toast.makeText(this, I18n.t("Video stuck — restarting"), Toast.LENGTH_SHORT).show()
            playSource(index)
            return
        }
        if (maybePreferSoftwareDecode(index)) return
        if (maybeDownshiftRendition(index)) return
        if (liveSessionId != null && !liveSearchDone && src?.isTorrent != true) {
            awaitReplacementForStalledServer(src)
            return
        }
        if (audioOnlyPlayback()) {
            offerExternalPlayback()
            return
        }
        showError(I18n.t("Playback started but no video frame was rendered."), false)
    }

    private fun promptSlowServer(torrent: Boolean, waitedSeconds: Long = 20L) {
        com.hikari.app.data.Logs.log(
            "Player",
            "slow path \"${sources.getOrNull(currentIndex)?.name ?: "?"}\" " +
                "waited=${waitedSeconds}s rendered=$renderedFirstFrame " +
                "silentSkips=$silentSkips liveDone=$liveSearchDone servers=${sources.size}",
        )
        if (isLiveSource(sources.getOrNull(currentIndex))) {
            retryLiveStart(liveStartBudgetMs)
            return
        }
        sources.getOrNull(currentIndex)?.let { src ->
            if (!src.isTorrent && !src.local && src.url.isNotBlank()) {
                triedUrls.add(src.url)
                val h = mirrorHostOf(src.url)
                if (h.isNotBlank()) deadHosts.add(h)
            }
        }
        if (currentIndex + 1 >= sources.size) {
            if (!torrent && liveSessionId != null && !liveSearchDone) {
                awaitReplacementForStalledServer(sources.getOrNull(currentIndex))
                return
            }
            showError(
                if (torrent) I18n.t("Torrent did not start streaming (no peers?)")
                else I18n.t("Server is not responding (still buffering after %ss).")
                    .replace("%s", waitedSeconds.toString()),
                false
            )
            return
        }
        if (!torrent && !renderedFirstFrame && liveSessionId != null &&
            !liveSearchDone && silentSkips < maxSilentSkips
        ) {
            val next = nextUntriedIndex()
            if (next >= 0) {
                silentSkips++
                noSubsRetry = false
                Toast.makeText(this, I18n.t("Video stuck — trying next server"), Toast.LENGTH_SHORT).show()
                com.hikari.app.data.Logs.log(
                    "Player",
                    "silent skip \"${sources.getOrNull(currentIndex)?.name ?: "?"}\" -> " +
                        "\"${sources.getOrNull(next)?.name ?: "?"}\" (skip $silentSkips/$maxSilentSkips)",
                )
                playSource(next)
                return
            }
        }
        if (slowDialog != null) return
        var countdown: TextView? = null
        val dialog = showGlassMenu(
            I18n.t("Server too slow"),
            listOf(
                GlassOption(
                    I18n.t("Switch now"),
                    I18n.t("Jump to the next server"),
                    iconRes = R.drawable.ic_server,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Wait 30s"),
                    I18n.t("Give this server more time"),
                    iconRes = R.drawable.ic_speed,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
            ),
            hint = I18n.t("Switching to the next server in 3s…"),
            iconRes = R.drawable.ic_server,
            cancelable = false,
            onHint = { countdown = it },
        ) { which ->
            dismissSlowDialog()
            noSubsRetry = false
            if (which == 0) {
                Toast.makeText(this@PlayerActivity, I18n.t("Switching server"), Toast.LENGTH_SHORT).show()
                playSource(currentIndex + 1)
            } else {
                scheduleBufferingWatchdog(30_000L)
            }
        }
        slowDialog = dialog
        val start = System.currentTimeMillis()
        val ticker = object : Runnable {
            override fun run() {
                if (slowDialog != dialog) return
                val remaining = 3_000 - (System.currentTimeMillis() - start)
                if (remaining <= 0) {
                    dismissSlowDialog()
                    noSubsRetry = false
                    Toast.makeText(
                        this@PlayerActivity,
                        I18n.t("Server too slow — switching to next"),
                        Toast.LENGTH_SHORT
                    ).show()
                    playSource(currentIndex + 1)
                    return
                }
                countdown?.text = I18n.t("Switching to the next server in %ss…")
                    .replace("%s", ((remaining / 1000) + 1).toString())
                bufferingWatchdog.postDelayed(this, 250)
            }
        }
        slowDialogTicker = ticker
        bufferingWatchdog.post(ticker)
    }

    private fun dismissSlowDialog() {
        slowDialogTicker?.let { bufferingWatchdog.removeCallbacks(it) }
        slowDialogTicker = null
        slowDialog?.let { runCatching { it.dismiss() } }
        slowDialog = null
    }

    private val stalledReplacementWaitMs: Long = 180_000L

    private val firstProbeWaitMs: Long = 2_500L

    private val firstFrameMs: Long = 20_000L

    private val firstFramePollMs: Long = 4_000L

    private val maxSilentSkips: Int = 6

    private val liveStartBudgetMs: Long = 30_000L

    private val maxLiveStartRetries: Int = 6

    private var liveReconnectTask: Runnable? = null

    private val liveReconnectDelayMs: Long = 3_000L

    @Volatile
    private var awaitingReplacement = false

    private var awaitingReplacementAtSize = 0

    private fun awaitReplacementForStalledServer(stalled: PlayerSource?) {
        if (awaitingReplacement) return
        awaitingReplacement = true
        awaitingReplacementAtSize = sources.size
        val name = stalled?.name?.substringBefore("|")?.trim().orEmpty()
        val line = if (name.isBlank()) {
            I18n.t("That server isn't responding — looking for another one…")
        } else {
            I18n.t("%s isn't responding — looking for another server…").replace("%s", name)
        }
        loadingStatusBase = line
        loadingStatus?.text = line
        loadingSpinnerStatus?.text = line
        coverPlaybackLine = line
        if (loadingBanner?.visibility != View.VISIBLE &&
            loadingSpinner?.visibility != View.VISIBLE
        ) {
            showLoadingCover()
        }
        Toast.makeText(this, line, Toast.LENGTH_LONG).show()
        liveSessionId?.let { StreamsLive.requestRefresh(it) }
        lifecycleScope.launch {
            val deadline = System.currentTimeMillis() + stalledReplacementWaitMs
            while (System.currentTimeMillis() < deadline) {
                delay(400)
                if (!awaitingReplacement) return@launch
                val idx = replacementIndexOf(stalled)
                if (idx >= 0) {
                    playReplacement(idx)
                    return@launch
                }
                if (liveSearchDone && sources.size == awaitingReplacementAtSize) break
            }
            if (!awaitingReplacement) return@launch
            awaitingReplacement = false
            hideLoadingBanner(immediate = true)
            showError(
                I18n.t("Server is not responding (still buffering after %ss).")
                    .replace("%s", (stalledReplacementWaitMs / 1000).toString()),
                false,
            )
        }
    }

    private fun replacementIndexOf(stalled: PlayerSource?): Int {
        val stalledUrl = stalled?.url.orEmpty()
        for (i in sources.indices) {
            val s = sources[i]
            if (i == currentIndex && sources.size > 1) continue
            if (s.url.isBlank()) continue
            if (s.url == stalledUrl) continue
            if (s.url in triedUrls) continue
            if (!s.isTorrent && mirrorHostOf(s.url) in deadHosts) continue
            return i
        }
        return -1
    }

    private fun playReplacementIfWaiting(): Boolean {
        if (!awaitingReplacement) return false
        val idx = replacementIndexOf(sources.getOrNull(currentIndex))
        if (idx < 0) return false
        playReplacement(idx)
        return true
    }

    private fun playReplacement(idx: Int) {
        awaitingReplacement = false
        noSubsRetry = false
        val name = sources.getOrNull(idx)?.name?.substringBefore("|")?.trim().orEmpty()
        Toast.makeText(
            this,
            if (name.isBlank()) I18n.t("Trying another server")
            else I18n.t("Trying another server — %s").replace("%s", name),
            Toast.LENGTH_SHORT,
        ).show()
        playSource(idx)
    }

    private fun advanceToServer(nextIndex: Int) {
        noSubsRetry = false
        SlowNetTip.onServerFailed()
        coverPlaybackLine = I18n.t("Server failed — trying next")
        Toast.makeText(this, I18n.t("Server failed — trying next"), Toast.LENGTH_SHORT).show()
        playSource(nextIndex)
    }

    private fun promptServerFailed(nextIndex: Int, details: String) {
        if (failDialog != null) return
        val nextName = sources.getOrNull(nextIndex)?.name
            ?: I18n.t("Next server")
        val count = sources.size
        var countdown: TextView? = null
        val dialog = showGlassMenu(
            I18n.t("Server failed"),
            listOf(
                GlassOption(
                    I18n.t("Try next server"),
                    nextName,
                    iconRes = R.drawable.ic_server,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Choose another server"),
                    I18n.t("All servers found so far (%s)").replace("%s", count.toString()),
                    iconRes = R.drawable.ic_server,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Always switch automatically"),
                    I18n.t("Never ask again — switch servers on its own"),
                    iconRes = R.drawable.ic_speed,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
            ),
            hint = I18n.t("Nothing switches on its own — pick the next step."),
            iconRes = R.drawable.ic_server,
            message = details,
            cancelable = true,
            onHint = { countdown = it },
        ) { which ->
            dismissFailDialog()
            when (which) {
                1 -> {
                    pickedByUser = false
                    noSubsRetry = false
                    if (downloadFlowActive) openDownloadPending = true
                    showServerChooser(forceHorizontal = com.hikari.app.tv.TvMode.isTv)
                }
                2 -> {
                    failoverAskOnFailure = false
                    failoverAskPrefLoaded = true
                    lifecycleScope.launch {
                        runCatching {
                            (applicationContext as HikariApp).store.setFailoverAskOnFailure(false)
                        }
                    }
                    advanceToServer(nextIndex)
                }
                else -> {
                    pickedByUser = true
                    if (downloadFlowActive) openDownloadPending = true
                    advanceToServer(nextIndex)
                }
            }
        }
        failDialog = dialog
        dialog.setOnDismissListener {
            if (failDialog == dialog) {
                failDialog = null
                failDialogTicker = null
                pickedByUser = false
                showError(details, sources.indices.any { it != currentIndex })
            }
        }
    }

    private fun dismissFailDialog() {
        failDialogTicker?.let { bufferingWatchdog.removeCallbacks(it) }
        failDialogTicker = null
        val dlg = failDialog
        failDialog = null
        dlg?.let { runCatching { it.dismiss() } }
    }

    private fun fetchSubtitleText(s: SubtitleSource, headers: Map<String, String>): String? {
        subtitleRawCache[s.url]?.let { return it }
        val attempts = ArrayList<Map<String, String>>(3)
        for (candidate in listOf(headers + s.headers, s.headers, emptyMap())) {
            if (attempts.none { it == candidate }) attempts += candidate
        }
        for (h in attempts) {
            val bytes = Http.getBytes(s.url, h) ?: continue
            val text = decodeSubtitleBytes(bytes) ?: continue
            if (!isSubtitleText(text)) continue
            subtitleRawCache[s.url] = text
            return text
        }
        return null
    }

    private fun decodeSubtitleBytes(bytes: ByteArray): String? {
        if (bytes.size < 4 || bytes.size > 8 * 1024 * 1024) return null
        if (bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            val inner = runCatching {
                java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            }.getOrNull() ?: return null
            return decodeSubtitleBytes(inner)
        }
        if (bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val inner = runCatching {
                java.util.zip.ZipInputStream(bytes.inputStream()).use { zin ->
                    var entry = zin.nextEntry
                    while (entry != null && entry.isDirectory) entry = zin.nextEntry
                    if (entry == null) ByteArray(0) else zin.readBytes()
                }
            }.getOrNull() ?: return null
            return decodeSubtitleBytes(inner)
        }
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val charset = when {
            b0 == 0xFF && b1 == 0xFE -> Charsets.UTF_16LE
            b0 == 0xFE && b1 == 0xFF -> Charsets.UTF_16BE
            bytes.take(64).count { it == 0.toByte() } > 24 ->
                if (b0 == 0) Charsets.UTF_16BE else Charsets.UTF_16LE
            else -> Charsets.UTF_8
        }
        return String(bytes, charset).trimStart('\uFEFF', '\u0000', ' ', '\n', '\r')
    }

    private fun isSubtitleText(text: String): Boolean {
        if (text.isBlank()) return false
        val cue = Regex("\\d{1,2}:\\d{2}(:\\d{2})?[,.]\\d{1,3}\\s*-->").containsMatchIn(text)
        return when {
            text.contains("WEBVTT", true) -> cue
            text.contains("Dialogue:", true) -> true
            text.contains("Script Info", true) -> false
            text.contains("<tt", true) -> Regex("<p[ >]").containsMatchIn(text)
            cue -> true
            else -> false
        }
    }

    private fun shiftSubtitleText(text: String, offsetMs: Long, url: String): String {
        if (offsetMs == 0L) return text
        val isAss = text.contains("Dialogue:", true) ||
            url.contains(".ass", true) || url.contains(".ssa", true)
        if (isAss) {
            return Regex("(Dialogue:\\s*[^,]*,\\s*)(\\d+:\\d{2}:\\d{2}\\.\\d{2})(,)(\\s*\\d+:\\d{2}:\\d{2}\\.\\d{2})")
                .replace(text) { m ->
                    m.groupValues[1] + shiftAssClock(m.groupValues[2], offsetMs) +
                        m.groupValues[3] + shiftAssClock(m.groupValues[4], offsetMs)
                }
        }
        val isVtt = text.contains("WEBVTT", true) && !text.contains("X-TIMESTAMP-MAP", true)
        return if (isVtt) {
            Regex("(\\d{1,2}):(\\d{2}):(\\d{2})\\.(\\d{3})").replace(text) { m ->
                formatClock(shiftClock(m, offsetMs), ".")
            }
        } else {
            Regex("(\\d{1,2}):(\\d{2}):(\\d{2}),(\\d{3})").replace(text) { m ->
                formatClock(shiftClock(m, offsetMs), ",")
            }
        }
    }

    private fun shiftClock(m: MatchResult, offsetMs: Long): Long {
        val ms = m.groupValues[1].toLong() * 3_600_000L +
            m.groupValues[2].toLong() * 60_000L +
            m.groupValues[3].toLong() * 1000L +
            m.groupValues[4].toLong()
        return (ms + offsetMs).coerceAtLeast(0L)
    }

    private fun formatClock(ms: Long, sep: String): String = String.format(
        "%d:%02d:%02d%s%03d",
        ms / 3_600_000L, (ms % 3_600_000L) / 60_000L, (ms % 60_000L) / 1000L, sep, ms % 1000L
    )

    private fun shiftAssClock(clock: String, offsetMs: Long): String {
        val m = Regex("(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2})").find(clock) ?: return clock
        val ms = m.groupValues[1].toLong() * 3_600_000L +
            m.groupValues[2].toLong() * 60_000L +
            m.groupValues[3].toLong() * 1000L +
            m.groupValues[4].toLong() * 10L
        val shifted = (ms + offsetMs).coerceAtLeast(0L)
        return String.format(
            "%d:%02d:%02d.%02d",
            shifted / 3_600_000L, (shifted % 3_600_000L) / 60_000L,
            (shifted % 60_000L) / 1000L, (shifted % 1000L) / 10L
        )
    }

    private fun attachExternalSubtitles() {
        val p = player ?: return
        if (noSubsRetry && userSubs.isEmpty()) return
        val src = sources.getOrNull(currentIndex) ?: return
        if (src.subtitles.isEmpty()) {
            if (userSubs.isEmpty()) {
                Toast.makeText(this, I18n.t("Sync applies to downloaded subtitles"), Toast.LENGTH_SHORT).show()
                return
            }
            reattachSubtitles(null)
            return
        }
        val playedIndex = currentIndex
        lifecycleScope.launch {
            try {
                val configs = buildSubtitleConfigs(src)
                if (configs.isEmpty() && userSubs.isEmpty()) return@launch
                if (currentIndex != playedIndex) return@launch
                p.setMediaItem(mediaItemWithSubtitles(src, configs), false)
                p.prepare()
            } catch (t: Throwable) {
                android.util.Log.e("HikariPlayer", "subtitle sync attach failed", t)
            }
        }
    }


    private fun displayNameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        }
    }.getOrNull().orEmpty()

    private fun langFromFileName(fileName: String): String? {
        val base = fileName.substringBeforeLast('.', fileName).substringAfterLast('.', "")
        if (base.isBlank()) return null
        val token = base.lowercase().trim()
        FULL_LANG_NAMES[token]?.let { return it }
        return token.takeIf { it.length in 2..3 && it.all { ch -> ch in 'a'..'z' } }
    }

    private fun isUserSubLabel(label: String?): Boolean =
        label != null && label.startsWith(USER_SUB_PREFIX)

    private fun userSubConfig(sub: UserSubtitle): MediaItem.SubtitleConfiguration? {
        val uri = if (sub.uri != null && sub.forOffset == subtitleOffsetMs) {
            sub.uri
        } else {
            writeSubtitleFile(
                shiftSubtitleText(sub.text, subtitleOffsetMs, "user:" + sub.label),
                "user:" + sub.label,
                sub.mime,
            )?.also {
                sub.uri = it
                sub.forOffset = subtitleOffsetMs
            }
        } ?: return null
        val language = sub.lang.takeIf { it.isNotBlank() } ?: langFromFileName(sub.fileName)
        return if (language != null) {
            MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(sub.mime)
                .setLanguage(language)
                .setLabel(sub.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        } else {
            MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(sub.mime)
                .setLabel(sub.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
    }

    private fun userSubConfigs(): List<MediaItem.SubtitleConfiguration> =
        userSubs.mapNotNull { runCatching { userSubConfig(it) }.getOrNull() }

    private suspend fun addUserSubtitle(uri: Uri) {
        val name = displayNameOf(uri)
        val checked = withContext(Dispatchers.IO) {
            val bytes = runCatching {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            val decoded = bytes?.let { decodeSubtitleBytes(it) }
            if (decoded != null && isSubtitleText(decoded)) decoded else null
        }
        if (checked == null) {
            Toast.makeText(
                this, I18n.t("That file doesn't look like a subtitle file"), Toast.LENGTH_LONG
            ).show()
            return
        }
        val label = USER_SUB_PREFIX + name.ifBlank { "subtitle" }
        val mime = subtitleMimeOf(checked, name.ifBlank { uri.toString() })
        val written = withContext(Dispatchers.IO) {
            writeSubtitleFile(
                shiftSubtitleText(checked, subtitleOffsetMs, "user:" + label), "user:" + label, mime
            )
        }
        if (written == null) {
            Toast.makeText(this, I18n.t("Couldn't read that file"), Toast.LENGTH_LONG).show()
            return
        }
        userSubs.removeAll { it.label == label }
        userSubs.add(UserSubtitle(label, name, checked, mime).also {
            it.uri = written
            it.forOffset = subtitleOffsetMs
        })
        textOff = false
        noSubsRetry = false
        Toast.makeText(this, I18n.t("Subtitle added"), Toast.LENGTH_SHORT).show()
        reattachSubtitles(label)
    }

    private suspend fun addGeneratedSubtitle(srt: String, name: String, lang: String, partial: Boolean) {
        val label = USER_SUB_PREFIX + name
        val mime = subtitleMimeOf(srt, "voice.srt")
        val written = withContext(Dispatchers.IO) {
            writeSubtitleFile(
                shiftSubtitleText(srt, subtitleOffsetMs, "user:" + label), "user:" + label, mime
            )
        }
        if (written == null) {
            Toast.makeText(this, I18n.t("Couldn't read that file"), Toast.LENGTH_LONG).show()
            return
        }
        userSubs.removeAll { it.label == label }
        userSubs.add(UserSubtitle(label, name, srt, mime, lang).also {
            it.uri = written
            it.forOffset = subtitleOffsetMs
        })
        textOff = false
        noSubsRetry = false
        val msg = if (partial) {
            I18n.t("Subtitle added (only the first part of the video was written)")
        } else {
            I18n.t("Subtitle added")
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        reattachSubtitles(label)
    }


    private var subtitleTranslateJob: Job? = null

    private val translatedName = "Translated · "

    private class TrCandidate(val title: String, val lang: String, val load: () -> String?)

    private fun translateCandidates(): List<TrCandidate> {
        val out = ArrayList<TrCandidate>()
        for (u in userSubs) {
            if (u.fileName.startsWith(translatedName)) continue
            val lang = u.lang.ifBlank { langFromFileName(u.fileName).orEmpty() }
            out.add(TrCandidate(u.fileName, lang) { u.text })
        }
        val src = sources.getOrNull(currentIndex)
        val headers: Map<String, String> = src?.headers ?: emptyMap()
        val all = (src?.subtitles.orEmpty() + addonSubs).distinctBy { it.url }
        for (s in all) {
            val langName = languageOf(s.lang) ?: s.lang.ifBlank { "Subtitle" }
            val title = if (s.name.isNotBlank()) langName + " · " + s.name else langName
            out.add(TrCandidate(title, s.lang) { fetchSubtitleText(s, headers) })
        }
        return out
    }

    private fun shownSubtitleText(): String? {
        val plan = runCatching { dubPlan() }.getOrNull() ?: return null
        if (plan.label.contains(translatedName)) return null
        return plan.raw
    }

    private fun showSubtitleTranslateDialog() {
        if (subtitleTranslateJob?.isActive == true) {
            Toast.makeText(this, I18n.t("A subtitle is already being translated."), Toast.LENGTH_SHORT).show()
            return
        }
        val cands = translateCandidates()
        if (cands.isEmpty()) {
            Toast.makeText(
                this,
                I18n.t("No subtitle file to translate yet. Use \"Load from internet\" or add a file first."),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        com.hikari.app.subtitles.SubtitleTranslateUi.pick(this, cands.map { it.title }) { code, index ->
            startSubtitleTranslate(code, if (index > 0) cands.getOrNull(index - 1) else null, cands, false)
        }
    }

    private fun startSubtitleTranslate(
        code: String,
        chosen: TrCandidate?,
        cands: List<TrCandidate>,
        silent: Boolean,
    ) {
        if (subtitleTranslateJob?.isActive == true) return
        val langName = com.hikari.app.subtitles.SubtitleTranslate.nameOf(code)
        val shownRaw = if (chosen == null && !silent) shownSubtitleText() else null
        val progress = if (silent) {
            Toast.makeText(
                this,
                I18n.t("Translating the subtitle to %s…").replace("%s", I18n.t(langName)),
                Toast.LENGTH_SHORT,
            ).show()
            null
        } else {
            com.hikari.app.subtitles.SubtitleTranslateUi.progress(
                this,
                I18n.t("Translating subtitle to %s").replace("%s", I18n.t(langName)),
            ) { subtitleTranslateJob?.cancel() }
        }
        subtitleTranslateJob = lifecycleScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { pickTranslateSource(code, chosen, shownRaw, cands) }
                if (raw == null) {
                    Toast.makeText(
                        this@PlayerActivity,
                        I18n.t("Couldn't get a subtitle file to translate."),
                        Toast.LENGTH_LONG,
                    ).show()
                    return@launch
                }
                val out = withContext(Dispatchers.IO) {
                    com.hikari.app.subtitles.SubtitleTranslate.translate(raw, code) { done, total ->
                        progress?.update(done, total)
                    }
                }
                val srt = out.srt
                if (srt == null) {
                    val msg = if (out.reason == "format") {
                        I18n.t("This subtitle can't be read for translation.")
                    } else {
                        I18n.t("Couldn't reach the translator. Check the internet and try again.")
                    }
                    Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch
                addTranslatedSubtitle(
                    srt,
                    translatedName + langName,
                    com.hikari.app.subtitles.SubtitleTranslate.trackLang(code),
                )
                Toast.makeText(
                    this@PlayerActivity,
                    I18n.t("Subtitle translated to %s").replace("%s", I18n.t(langName)),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("HikariPlayer", "subtitle translate failed", e)
                Toast.makeText(
                    this@PlayerActivity,
                    I18n.t("Couldn't translate this subtitle."),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                progress?.close()
            }
        }
    }

    private fun pickTranslateSource(
        code: String,
        chosen: TrCandidate?,
        shownRaw: String?,
        cands: List<TrCandidate>,
    ): String? {
        if (chosen != null) return chosen.load()
        if (shownRaw != null) return shownRaw
        val ordered = cands
            .filter { !com.hikari.app.subtitles.SubtitleTranslate.sameLanguage(it.lang, code) }
            .sortedBy { if (com.hikari.app.subtitles.SubtitleTranslate.sameLanguage(it.lang, "en")) 0 else 1 }
        var tries = 0
        for (c in ordered) {
            if (tries >= 4) break
            tries++
            val text = c.load()
            if (text != null) return text
        }
        return null
    }

    private suspend fun addTranslatedSubtitle(srt: String, name: String, lang: String) {
        val label = USER_SUB_PREFIX + name
        val mime = subtitleMimeOf(srt, "translated.srt")
        val written = withContext(Dispatchers.IO) {
            writeSubtitleFile(
                shiftSubtitleText(srt, subtitleOffsetMs, "user:" + label), "user:" + label, mime
            )
        }
        if (written == null) {
            Toast.makeText(this, I18n.t("Couldn't read that file"), Toast.LENGTH_LONG).show()
            return
        }
        userSubs.removeAll { it.label == label }
        userSubs.add(UserSubtitle(label, name, srt, mime, lang).also {
            it.uri = written
            it.forOffset = subtitleOffsetMs
        })
        textOff = false
        noSubsRetry = false
        reattachSubtitles(label)
    }

    private fun autoTranslateSubtitleIfWanted() {
        if (isFinishing || isDestroyed) return
        if (!com.hikari.app.subtitles.SubtitleTranslatePrefs.auto(this)) return
        if (textOff || userPickedSubs) return
        if (subtitleTranslateJob?.isActive == true) return
        val code = com.hikari.app.subtitles.SubtitleTranslatePrefs.lang(this)
        val name = translatedName + com.hikari.app.subtitles.SubtitleTranslate.nameOf(code)
        if (userSubs.any { it.fileName == name }) return
        val cands = translateCandidates()
        if (cands.isEmpty()) return
        if (cands.any { com.hikari.app.subtitles.SubtitleTranslate.sameLanguage(it.lang, code) }) return
        startSubtitleTranslate(code, null, cands, true)
    }

    private fun removeUserSubs() {
        if (userSubs.isEmpty()) return
        userSubs.clear()
        pickText = null
        Toast.makeText(this, I18n.t("Added subtitles removed"), Toast.LENGTH_SHORT).show()
        reattachSubtitles(null)
    }

    private fun reattachSubtitles(selectLabel: String?) {
        val src = sources.getOrNull(currentIndex) ?: return
        val playedIndex = currentIndex
        if (selectLabel != null) {
            pickText = TrackPick(C.TRACK_TYPE_TEXT, null, selectLabel, 0)
        }
        lifecycleScope.launch {
            val configs = runCatching { buildSubtitleConfigs(src) }.getOrDefault(emptyList())
            if (currentIndex != playedIndex) return@launch
            val p = player ?: return@launch
            runCatching {
                p.setMediaItem(mediaItemWithSubtitles(src, configs), false)
                p.prepare()
            }.onFailure {
                android.util.Log.e("HikariPlayer", "user subtitle attach failed", it)
            }
        }
    }

    private fun mainMimeOf(src: PlayerSource): String? = when {
        src.isM3u8 || src.url.contains(".m3u8", true) || src.url.contains("master.txt", true) ->
            MimeTypes.APPLICATION_M3U8
        src.isMpd || src.url.contains(".mpd", true) -> MimeTypes.APPLICATION_MPD
        else -> null
    }

    private fun mediaItemWithSubtitles(
        src: PlayerSource,
        configs: List<MediaItem.SubtitleConfiguration>,
    ): MediaItem {
        val all = if (userSubs.isEmpty()) configs else configs + userSubConfigs()
        val item = MediaItem.Builder().setUri(src.url).setSubtitleConfigurations(all)
        mainMimeOf(src)?.let { item.setMimeType(it) }
        return item.build()
    }

    private suspend fun buildSubtitleConfigs(src: PlayerSource): List<MediaItem.SubtitleConfiguration> =
        withContext(Dispatchers.IO) {
            (src.subtitles + addonSubs).distinctBy { it.url }.mapNotNull { s ->
                val raw = fetchSubtitleText(s, src.headers)
                if (raw == null) {
                    android.util.Log.w(
                        "HikariPlayer",
                        "subtitle dropped (unfetchable or no cues): ${s.lang} ${s.url}"
                    )
                    return@mapNotNull null
                }
                val shifted = shiftSubtitleText(raw, subtitleOffsetMs, s.url)
                val mime = subtitleMimeOf(shifted, s.url)
                val uri = writeSubtitleFile(shifted, s.url, mime) ?: return@mapNotNull null
                if (s.name.isNotBlank()) {
                    MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(mime)
                        .setLanguage(s.lang)
                        .setLabel(s.name)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                } else {
                    MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(mime)
                        .setLanguage(s.lang)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                }
            }
        }

    private fun subtitleMimeOf(text: String, url: String): String {
        val head = text.take(4000)
        return when {
            head.contains("WEBVTT", true) -> MimeTypes.TEXT_VTT
            head.contains("Script Info", true) || head.contains("Dialogue:", true) -> MimeTypes.TEXT_SSA
            head.contains("<tt", true) && head.contains("<p", true) -> MimeTypes.APPLICATION_TTML
            Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}\\s*-->").containsMatchIn(head) ->
                if (url.contains(".vtt", true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            else -> mimeFor(url)
        }
    }

    private fun writeSubtitleFile(text: String, url: String, mime: String): Uri? = runCatching {
        val ext = when (mime) {
            MimeTypes.TEXT_VTT -> "vtt"
            MimeTypes.TEXT_SSA -> "ass"
            MimeTypes.APPLICATION_TTML -> "ttml"
            else -> "srt"
        }
        val dir = java.io.File(cacheDir, "subs").apply { mkdirs() }
        val stamp = Integer.toHexString((url + "|" + subtitleOffsetMs + "|" + text.length).hashCode())
        val file = java.io.File(dir, "sub_$stamp.$ext")
        file.writeText(text, Charsets.UTF_8)
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { f ->
            if (f != file && f.lastModified() < cutoff) runCatching { f.delete() }
        }
        Uri.fromFile(file)
    }.getOrNull()

    private var lastFormatLogUrl: String = ""

    private fun logVideoFormat(tracks: Tracks) {
        val url = sources.getOrNull(currentIndex)?.url.orEmpty()
        if (url.isBlank() || url == lastFormatLogUrl) return
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || group.length == 0) continue
            val fmts = (0 until group.length).mapNotNull {
                runCatching { group.getTrackFormat(it) }.getOrNull()
            }
            if (fmts.isEmpty()) continue
            lastFormatLogUrl = url
            val codecs = fmts.mapNotNull { it.codecs ?: it.sampleMimeType }.distinct()
            val w = fmts.maxOfOrNull { it.width } ?: 0
            val h = fmts.maxOfOrNull { it.height } ?: 0
            val range = fmts.firstOrNull()?.let { rangeLabel(it) }.orEmpty()
            com.hikari.app.data.Logs.log(
                "Player",
                "video track \"${sources.getOrNull(currentIndex)?.name ?: "?"}\" " +
                    "codecs=${codecs.ifEmpty { listOf("?") }} ${w}x$h " +
                    "range=$range decoder=${videoDecoderName ?: "?"}",
            )
            return
        }
    }

    private fun videoFormatSize(tracks: Tracks): Pair<Int, Int>? {
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || group.length == 0) continue
            val fmt = runCatching { group.getTrackFormat(0) }.getOrNull() ?: continue
            var w = fmt.width
            var h = fmt.height
            if (w <= 0 || h <= 0) continue
            if (fmt.rotationDegrees == 90 || fmt.rotationDegrees == 270) {
                val t = w
                w = h
                h = t
            }
            return w to h
        }
        return null
    }

    private fun onKnownVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val q = qualityBadgeFor(height)
        if (q.isNotBlank()) {
            badgeQuality?.text = q
            badgeQuality?.visibility = View.VISIBLE
        }
        runCatching {
            (exoView("exo_content_frame") as? AspectRatioFrameLayout)
                ?.setAspectRatio(width.toFloat() / height.toFloat())
        }
        if (autoRotated || userRotated) return
        autoRotated = true
        val landscape = width > height
        requestedOrientation = if (landscape) {
            SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            onKnownVideoSize(videoSize.width, videoSize.height)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            applyVolumeBoost()
        }

        override fun onTracksChanged(tracks: Tracks) {
            videoFormatSize(tracks)?.let { (w, h) -> onKnownVideoSize(w, h) }
            logVideoFormat(tracks)
            applyVideoEnhance()
            applyVolumeBoost()
            applyDefaultQuality()
            applyDefaultAudio(allowServerSwitch = false)
            applyStickyPicks(C.TRACK_TYPE_AUDIO)
            applySubtitlePosition(subtitlePosition)
            if (noSubsRetry) return
            val textApplied = applyStickyPicks(C.TRACK_TYPE_TEXT)
            selectFirstTextTrack(player ?: return, tracks, textApplied)
        }

        override fun onRenderedFirstFrame() {
            renderedFirstFrame = true
            applySubtitlePosition(subtitlePosition)
            swPreferDecode = false
            swPreferAttemptUrl = null
            compatDownshift = false
            compatDownshiftAttemptUrl = null
            SlowNetTip.onFirstFrame()
            releaseSweepThrottled()
            firstFrameTask?.let { bufferingWatchdog.removeCallbacks(it) }
            firstFrameTask = null
            liveStartRetries = 0
            liveStartRetryIndex = -1
            hideLoadingBanner()
            dismissTorrentDialog()
            sources.getOrNull(currentIndex)?.let { rememberPlayedSource(currentIndex, it) }
            com.hikari.app.data.Logs.log(
                "Player",
                "playing ${sources.getOrNull(currentIndex)?.name ?: "?"} " +
                    "(server ${currentIndex + 1}/${sources.size}) " +
                    "in ${(android.os.SystemClock.elapsedRealtime() - serverStartAtMs) / 1000L}s " +
                    "decoder=${videoDecoderName ?: "-"}",
            )
            if (audioSwitchDeadline == 0L) {
                audioSwitchDeadline = android.os.SystemClock.elapsedRealtime() + 30_000L
            }
            applyDefaultAudio(allowServerSwitch = true)
            maybeOfferResume()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playHint?.visibility = if (isPlaying) View.GONE else View.VISIBLE
            syncDualAudio()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && dualPlayer != null) {
                runCatching {
                    val target = player?.currentPosition ?: return@runCatching
                    dualPlayer?.seekTo(target)
                }
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) applyHeldSeek()
        }

        override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                onPlaybackEnded()
                return
            }
            if (playbackState == Player.STATE_READY) {
                val durBadge = formatDurationBadge(this@PlayerActivity.player?.duration ?: 0L)
                if (durBadge.isNotBlank()) {
                    badgeDuration?.text = durBadge
                    badgeDuration?.visibility = View.VISIBLE
                }
                dismissSlowDialog()
                dismissFailDialog()
                if (openDownloadPending) {
                    openDownloadPending = false
                    showDownloadDialog()
                }
                SlowNetTip.onFirstFrame()
                releaseSweepThrottled()
                bufferingWatchdog.postDelayed({ hideLoadingBanner() }, 1200L)
                watchdogTask?.let { bufferingWatchdog.removeCallbacks(it) }
                watchdogTask = null
                if (seekPending && startPositionMs > 0L) {
                    seekPending = false
                    val p = player ?: return
                    val dur = p.duration
                    val target = if (dur > 0L) {
                        startPositionMs.coerceAtMost(dur - 1000L).coerceAtLeast(0L)
                    } else startPositionMs
                    if (target > 0L) {
                        p.seekTo(target)
                        runCatching { dualPlayer?.seekTo(target) }
                    }
                }
                applyHeldSeek()
                if (heldSeekMs != null && holdSinceMs != 0L && seekWarnedFor != currentIndex) {
                    val pp = player
                    if (pp != null && pp.playbackState == Player.STATE_READY && !seekableNow(pp) &&
                        android.os.SystemClock.elapsedRealtime() - holdSinceMs > 20_000L &&
                        !runCatching { isLiveSource(sources.getOrNull(currentIndex)) }.getOrDefault(false)
                    ) {
                        seekWarnedFor = currentIndex
                        com.hikari.app.data.Logs.log(
                            "Player",
                            "seek unsupported by this link — holds kept, timeline never seekable; try another server",
                        )
                        runCatching {
                            Toast.makeText(
                                this@PlayerActivity,
                                I18n.t("This link doesn't support seeking — try another server"),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
                maybeOfferResume()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            hideLoadingBanner(immediate = true)
            liveSessionId?.let { StreamsLive.releaseSweep(it) }
            firstFrameTask?.let { bufferingWatchdog.removeCallbacks(it) }
            firstFrameTask = null
            val details = buildString {
                append(error.javaClass.simpleName)
                append(" [").append(PlaybackException.getErrorCodeName(error.errorCode)).append("]")
                var cause = error.cause
                var depth = 0
                while (cause != null && depth < 4) {
                    val m = cause.message
                    if (!m.isNullOrBlank()) append("\n").append(m)
                    cause = cause.cause
                    depth++
                }
                if (currentIndex in sources.indices) {
                    append("\nURL: ").append(sources[currentIndex].url)
                }
            }
            com.hikari.app.data.Logs.log(
                "Player",
                "playback error on ${sources.getOrNull(currentIndex)?.name ?: "?"} " +
                    "(server ${currentIndex + 1}/${sources.size}): " +
                    details.replace("\n", " | ").take(600) +
                    " hdrVar=$headerVariant uaVar=$uaVariant tried=${triedUrls.size}",
            )
            val diagUrl = sources.getOrNull(currentIndex)?.url.orEmpty()
            val diagLoopback400 = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                httpStatusOf(details) == 400 && isLoopbackHost(diagUrl)
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED || diagLoopback400) {
                val failedUrl = sources.getOrNull(currentIndex)?.url.orEmpty()
                val failedLoopback = isLoopbackHost(failedUrl)
                if (failedLoopback && failedUrl.isNotBlank()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val diag = runCatching {
                            withTimeoutOrNull(10_000L) {
                                val diagHeaders = loopbackQueryHeaders(failedUrl)
                                val diagReqB = okhttp3.Request.Builder().url(failedUrl).get()
                                for ((k, v) in diagHeaders) {
                                    runCatching { diagReqB.header(k, v) }
                                }
                                runCatching {
                                    diagReqB.header(
                                        "User-Agent",
                                        diagHeaders["User-Agent"]?.takeIf { it.isNotBlank() } ?: Http.UA,
                                    )
                                }
                                val req = diagReqB.build()
                                PlayerHttp.plainClient.newCall(req).execute().use { resp ->
                                    val head = resp.body?.source()?.let { bufSrc ->
                                        bufSrc.request(32)
                                        val raw = bufSrc.buffer.clone()
                                            .readByteArray(32L.coerceAtMost(bufSrc.buffer.size))
                                        raw.joinToString("") { "%02x".format(it) }
                                    }.orEmpty()
                                    resp.code.toString() + " " +
                                        (resp.header("Content-Type") ?: "-") + " | " + head
                                }
                            }
                        }.getOrNull() ?: "no answer"
                        com.hikari.app.data.Logs.log("Player", "loopback diag: $diag".take(400))
                    }
                }
            }
            val code = error.errorCode
            val httpStatus = httpStatusOf(details)
            val terminalHostFailure = (httpStatus != null && httpStatus >= 500) ||
                httpStatus == 404 || httpStatus == 410 ||
                code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
            if (terminalHostFailure) {
                val h = mirrorHostOf(sources.getOrNull(currentIndex)?.url.orEmpty())
                if (h.isNotBlank()) deadHosts.add(h)
            }
            val effectsIssue =
                code == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED ||
                    code == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
            if (effectsIssue && videoSinkArmed) {
                videoSinkArmed = false
                enhanceUnsupported = true
                appliedEnhanceKey = null
                appliedEnhanceHdr = null
                enhancePresetKey = EnhancePreset.NATURAL.key
                com.hikari.app.data.Logs.logError(
                    "Player",
                    "video effects failed on this device — enhance disabled",
                    error
                )
                lifecycleScope.launch {
                    runCatching {
                        val store = (applicationContext as HikariApp).store
                        store.setEnhanceUnsupported(true)
                        store.setEnhancePreset(EnhancePreset.NATURAL.key)
                    }
                }
                Toast.makeText(
                    this@PlayerActivity,
                    I18n.t("This device can't apply video effects — turning them off."),
                    Toast.LENGTH_LONG
                ).show()
                noSubsRetry = false
                playSource(currentIndex)
                return
            }
            val subtitleIssue = !noSubsRetry &&
                (code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) &&
                (details.contains("WEBVTT", true) || details.contains("Expected", true) ||
                    details.contains("subtitle", true) || details.contains("TextDecoder", true))
            if (subtitleIssue) {
                noSubsRetry = true
                playSource(currentIndex)
                return
            }
            val loopback400Rescue = code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                httpStatus == 400 && isLoopbackHost(sources.getOrNull(currentIndex)?.url.orEmpty())
            if ((code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                loopback400Rescue) &&
                !terminalHostFailure
            ) {
                val cur = sources.getOrNull(currentIndex)
                val rescue = if (cur != null) loopbackUpstream(cur) else null
                if (rescue != null) {
                    triedUrls.add(rescue.url)
                    sources = sources.toMutableList().also { it[currentIndex] = rescue }
                    com.hikari.app.data.Logs.log(
                        "Player",
                        "loopback proxy unusable — playing its upstream directly",
                    )
                    noSubsRetry = false
                    resetHeaderWalk()
                    playDirect(currentIndex)
                    return
                }
            }
            val isCs3Failed = sources.getOrNull(currentIndex)?.providerId?.startsWith("cs3|") == true
            val headerIssue = details.contains("Unexpected char", true) ||
                (details.contains("IllegalArgumentException", true) &&
                    (details.contains("User-Agent", true) || details.contains("Header", true)))
            if (!isCs3Failed && (code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS || headerIssue) &&
                headerVariant < 2 && !terminalHostFailure
            ) {
                headerVariant++
                noSubsRetry = false
                playSource(currentIndex)
                return
            }
            val failedSrc = sources.getOrNull(currentIndex)
            if (!isCs3Failed && uaVariant < 1 && !terminalHostFailure && failedSrc != null &&
                !failedSrc.torrentStream && !failedSrc.local && !isLoopbackHost(failedSrc.url) &&
                (failedSrc.url.startsWith("http://", ignoreCase = true) ||
                    failedSrc.url.startsWith("https://", ignoreCase = true)) &&
                (code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            ) {
                uaVariant++
                noSubsRetry = false
                playSource(currentIndex)
                return
            }

            val loopback400Refresh = httpStatus == 400 &&
                isLoopbackHost(sources.getOrNull(currentIndex)?.url.orEmpty())
            val stale5xxRefresh = httpStatus == 502 || httpStatus == 503 || httpStatus == 504
            val staleGoneRefresh = httpStatus == 404 || httpStatus == 410
            if ((httpStatus == 403 || loopback400Refresh || stale5xxRefresh || staleGoneRefresh) &&
                liveSessionId != null &&
                signedLinkRefreshes < 2 &&
                !isLiveSource(sources.getOrNull(currentIndex))
            ) {
                signedLinkRefreshes++
                sources.getOrNull(currentIndex)?.url
                    ?.takeIf { it.isNotBlank() }
                    ?.let { triedUrls.add(it) }
                noSubsRetry = false
                resetHeaderWalk()
                if (refreshSources(currentIndex, details)) return
            }
            val hasOtherUntried = sources.indices.any { i ->
                i != currentIndex && sources[i].url.isNotBlank() &&
                    sources[i].url !in triedUrls
            }
            if (startedWhileSearching && !liveSearchDone && !sameServerRelinkUsed &&
                !hasOtherUntried && !terminalHostFailure && !isLiveSource(sources.getOrNull(currentIndex)) &&
                refreshAttempts < MAX_REFRESH_ATTEMPTS && isIoFailure(code, headerIssue) &&
                currentIndex < sources.size
            ) {
                sameServerRelinkUsed = true
                refreshAttempts++
                noSubsRetry = false
                errorPanel?.visibility = View.GONE
                val wantName = sources[currentIndex].name
                val wantUrl = sources[currentIndex].url
                loadingStatusBase = "Reconnecting — $wantName"
                loadingStatus?.text = loadingStatusBase
                loadingSpinnerStatus?.text = loadingStatusBase
                coverPlaybackLine = loadingStatusBase
                if (loadingBanner?.visibility != View.VISIBLE &&
                    loadingSpinner?.visibility != View.VISIBLE
                ) showLoadingCover()
                val keepPosition = player?.currentPosition?.takeIf { it > 2_000L } ?: 0L
                Toast.makeText(
                    this@PlayerActivity,
                    I18n.t("Reconnecting — %s").replace("%s", wantName),
                    Toast.LENGTH_SHORT
                ).show()
                liveSessionId?.let { StreamsLive.requestRefresh(it) }
                lifecycleScope.launch {
                    val deadline = System.currentTimeMillis() + RELINK_WAIT_MS
                    while (System.currentTimeMillis() < deadline) {
                        delay(350)
                        val fresh = sources.indexOfFirst { s ->
                            s.url.isNotBlank() && s.url != wantUrl && s.url !in triedUrls &&
                                s.name.equals(wantName, ignoreCase = true)
                        }
                        if (fresh >= 0) {
                            if (keepPosition > 0L) {
                                startPositionMs = keepPosition
                                seekPending = true
                            }
                            playSource(fresh)
                            return@launch
                        }
                        if (liveSearchDone) break
                    }
                    failoverFromCurrent(details, code, headerIssue)
                }
                return
            }
            failoverFromCurrent(details, code, headerIssue)
        }
    }

    private fun nextUntriedIndex(): Int {
        val untried = { i: Int ->
            i != currentIndex && run {
                val s = sources[i]
                (s.isTorrent || s.url.isNotBlank()) && !(s.url.isNotEmpty() && s.url in triedUrls)
            }
        }
        for (i in sources.indices) {
            if (!untried(i)) continue
            val s = sources[i]
            val h = mirrorHostOf(s.url)
            if (h.isNotBlank() && h in deadHosts) continue
            if (s.probeVerified()) return i
        }
        var fallback = -1
        for (i in sources.indices) {
            if (!untried(i)) continue
            val s = sources[i]
            if (fallback < 0) fallback = i
            val h = mirrorHostOf(s.url)
            if (h.isBlank() || h !in deadHosts) return i
        }
        if (fallback >= 0) return fallback
        return if (currentIndex + 1 < sources.size) currentIndex + 1 else -1
    }

    private fun failoverFromCurrent(details: String, code: Int, headerIssue: Boolean) {
        val nextIndex = nextUntriedIndex()
        if (nextIndex >= 0) {
            if (pickedByUser) {
                lifecycleScope.launch {
                    if (shouldAskOnFailure()) promptServerFailed(nextIndex, details)
                    else advanceToServer(nextIndex)
                }
            } else {
                advanceToServer(nextIndex)
            }
            return
        }
        if (isLiveSource(sources.getOrNull(currentIndex))) {
            failoverLiveChannel(details, code)
            return
        }
        val ioLike = isIoFailure(code, headerIssue)
        val canRefresh = ioLike || liveSessionId != null
        if (!(canRefresh && refreshSources(currentIndex, details))) {
            showError(details, false)
        }
    }

    private fun isIoFailure(code: Int, headerIssue: Boolean): Boolean =
        headerIssue ||
            code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED

    private fun sanitizeHeaderValue(v: String): String = v.filter { it.code < 128 }

    private fun sanitizeHeaders(h: Map<String, String>): Map<String, String> =
        h.mapNotNull { (k, v) ->
            val c = sanitizeHeaderValue(v)
            if (c.isBlank()) null else k to c
        }.toMap()

    private fun withKnownHotlinkReferer(url: String, h: Map<String, String>): Map<String, String> {
        if (h.keys.any { it.equals("Referer", ignoreCase = true) }) return h
        if (url.contains("fastream", ignoreCase = true)) return h + ("Referer" to "https://fastream.to")
        return h
    }

    private fun isLoopbackHost(u: String): Boolean = runCatching { java.net.URI(u).host?.lowercase() }
        .getOrNull()?.let { it == "localhost" || it == "127.0.0.1" || it == "::1" || it == "[::1]" } == true

    private fun uaFor(headers: Map<String, String>): String =
        if (uaVariant == 1) exoPlayerUa
        else headers["User-Agent"]?.takeIf { it.isNotBlank() } ?: Http.UA

    private fun loopbackQueryHeaders(proxyUrl: String): Map<String, String> {
        val q = runCatching { java.net.URI(proxyUrl).query }.getOrNull().orEmpty()
        if (q.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in q.split('&')) {
            val k = part.substringBefore('=').trim().lowercase()
            val v = runCatching {
                java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
            }.getOrDefault("").trim()
            if (v.isBlank()) continue
            when (k) {
                "referer", "referrer" -> out.putIfAbsent("Referer", v)
                "useragent", "user-agent" -> out.putIfAbsent("User-Agent", v)
            }
        }
        return out
    }

    private fun loopbackUpstream(src: PlayerSource): PlayerSource? {
        if (src.torrentStream || src.local || !isLoopbackHost(src.url)) return null
        val q = runCatching { java.net.URI(src.url).query }.getOrNull().orEmpty()
        var up: String? = null
        for (part in q.split('&')) {
            if (!part.substringBefore('=').trim().equals("url", ignoreCase = true)) continue
            val v = runCatching {
                java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
            }.getOrDefault("").trim()
            if (v.startsWith("http://") || v.startsWith("https://")) {
                up = v
                break
            }
        }
        val upstream = up ?: return null
        if (upstream in triedUrls) return null
        val headers = sanitizeHeaders(loopbackQueryHeaders(src.url) + src.headers)
        return src.copy(
            url = upstream,
            headers = headers,
            isM3u8 = upstream.contains(".m3u8", ignoreCase = true) || src.isM3u8,
            isMpd = upstream.contains(".mpd", ignoreCase = true) || src.isMpd,
        )
    }

    private fun showLoadingCover() {
        val line = coverPlaybackLine ?: loadingStatusBase ?: DEFAULT_LOADING_STATUS
        loadingStatus?.text = line
        loadingSpinnerStatus?.text = line
        startLoadingTicker()
        if (bannerMode) showLoadingBanner() else showLoadingSpinner()
    }

    private fun startLoadingTicker() {
        stopLoadingTicker()
        val startedAt = android.os.SystemClock.elapsedRealtime()
        loadingTickerJob = lifecycleScope.launch {
            while (true) {
                delay(1000L)
                val secs = (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000
                val line = (coverPlaybackLine ?: loadingStatusBase ?: DEFAULT_LOADING_STATUS) +
                    "  ($secs" + "s)"
                loadingStatus?.text = line
                loadingSpinnerStatus?.text = line
            }
        }
    }

    private fun stopLoadingTicker() {
        loadingTickerJob?.cancel()
        loadingTickerJob = null
    }

    private fun showLoadingSpinner() {
        val spin = loadingSpinner ?: return
        spin.animate().cancel()
        spin.alpha = 1f
        spin.visibility = View.VISIBLE
    }

    private fun showLoadingBanner() {
        val banner = loadingBanner ?: return
        val box = loadingTitleBox ?: return
        val tvLayout = com.hikari.app.tv.TvMode.isTv
        val style = if (tvLayout) com.hikari.app.ui.LoadingStyles.CINEMATIC
            else com.hikari.app.ui.LoadingStyles.normalize(loadingStyle)
        loadingTitle?.text = intent.getStringExtra("title").orEmpty().ifBlank { "Loading" }.uppercase()

        loadingLogoPercent = intent.getIntExtra("titleLogoSize", 100).coerceIn(50, 160)
        val logoModel = PosterLoader.model(
            intent.getStringExtra("titleLogo")?.takeIf { it.isNotBlank() }
        )
        loadingLogo?.apply {
            if (logoModel != null) {
                val widthFrac = ((if (tvLayout) 0.36f else 0.78f) * (loadingLogoPercent / 100f)).coerceIn(0.2f, 1f)
                val screenW = resources.displayMetrics.widthPixels
                visibility = View.VISIBLE
                if (tvLayout) {
                    adjustViewBounds = true
                    maxHeight = (200 * resources.displayMetrics.density).toInt()
                }
                val lp = layoutParams
                if (lp != null) {
                    lp.width = (screenW * widthFrac).toInt()
                    lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                    layoutParams = lp
                }
                load(logoModel)
            } else {
                setImageDrawable(null)
                visibility = View.GONE
            }
        }
        loadingTitle?.visibility = if (logoModel != null) View.GONE else View.VISIBLE

        val epText = findViewById<TextView>(R.id.subtitle_text)?.text?.toString().orEmpty()
        loadingEpisode?.apply {
            text = epText
            visibility = if (epText.isBlank()) View.GONE else View.VISIBLE
        }
        val epName = intent.getStringExtra("histEpisodeName").orEmpty()
        loadingDetail?.apply {
            val show = epName.isNotBlank() && !epText.contains(epName)
            text = epName
            visibility = if (show) View.VISIBLE else View.GONE
        }

        val bannerSource = if (tvLayout) {
            intent.getStringExtra("bannerBackdrop")?.takeIf { it.isNotBlank() }
        } else {
            intent.getStringExtra("bannerBackdrop")?.takeIf { it.isNotBlank() }
                ?: intent.getStringExtra("histPoster")
        }
        val bannerModel = PosterLoader.model(bannerSource)
        val posterModel = PosterLoader.model(
            intent.getStringExtra("histPoster")?.takeIf { it.isNotBlank() }
                ?: intent.getStringExtra("bannerBackdrop")
        )

        var backdropAlpha = 1f
        var backdropVisible = true
        var breath = true
        var artShown = false
        if (tvLayout) {
            loadingGlow?.visibility = View.GONE
            loadingCardPoster?.apply {
                setImageDrawable(null)
                visibility = View.GONE
            }
            loadingTitle?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
            loadingEpisode?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            loadingDetail?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            backdropAlpha = 1f
        } else when (style) {
            com.hikari.app.ui.LoadingStyles.MINIMAL -> {
                backdropVisible = false
                breath = false
                loadingGlow?.visibility = View.GONE
                loadingCardPoster?.apply {
                    setImageDrawable(null)
                    visibility = View.GONE
                }
                loadingTitle?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            }
            com.hikari.app.ui.LoadingStyles.SPOTLIGHT -> {
                backdropVisible = false
                loadingGlow?.visibility = View.VISIBLE
                loadingCardPoster?.apply {
                    setImageDrawable(null)
                    visibility = View.GONE
                }
                loadingTitle?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            }
            com.hikari.app.ui.LoadingStyles.POSTER -> {
                loadingGlow?.visibility = View.GONE
                backdropAlpha = 0.22f
                if (posterModel != null) {
                    loadingCardPoster?.apply {
                        visibility = View.VISIBLE
                        load(posterModel)
                    }
                } else {
                    loadingCardPoster?.visibility = View.GONE
                }
                loadingTitle?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            }
            else -> {
                loadingGlow?.visibility = View.GONE
                loadingCardPoster?.apply {
                    setImageDrawable(null)
                    visibility = View.GONE
                }
                loadingTitle?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
            }
        }

        val effects = com.hikari.app.ui.LoadingEffects.normalizeSet(loadingEffects)
        loadingEffectRing?.visibility =
            if (com.hikari.app.ui.LoadingEffects.AURA in effects) View.VISIBLE else View.GONE
        if (com.hikari.app.ui.LoadingEffects.AURA in effects) {
            val ringColor = if (auraRingColor != 0) auraRingColor else accentMidColor
            loadingEffectRing?.background = auraRingDrawable(ringColor)
        }
        loadingEffectSheen?.visibility =
            if (com.hikari.app.ui.LoadingEffects.SHEEN in effects) View.VISIBLE else View.GONE
        loadingEffectFrame?.visibility =
            if (com.hikari.app.ui.LoadingEffects.FRAME in effects) View.VISIBLE else View.GONE
        if (com.hikari.app.ui.LoadingEffects.usesGlow(effects)) {
            loadingGlow?.visibility = View.VISIBLE
        }

        loadingBackdrop?.let { iv ->
            if (backdropVisible && bannerModel != null) {
                artShown = true
                iv.alpha = backdropAlpha
                iv.scaleType = if (tvLayout) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER_CROP
                iv.visibility = View.VISIBLE
                iv.load(bannerModel)
            } else if (backdropVisible && posterModel != null) {
                artShown = true
                iv.alpha = backdropAlpha
                iv.visibility = View.VISIBLE
                iv.load(posterModel)
            } else {
                iv.setImageDrawable(null)
                iv.visibility = View.GONE
            }
        }

        loadingScrim?.alpha = if (artShown) 1f else 0.35f

        stopBannerAnimators()
        val titleScale = if (breath) ObjectAnimator.ofPropertyValuesHolder(
            box,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.06f, 0.94f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.06f, 0.94f)
        ).apply {
            duration = 2600L
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            repeatCount = android.animation.ValueAnimator.INFINITE
        } else {
            box.scaleX = 1f
            box.scaleY = 1f
            null
        }
        val backdropScale = if (backdropVisible) loadingBackdrop?.let { iv ->
            ObjectAnimator.ofPropertyValuesHolder(
                iv,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f, 1f)
            ).apply {
                duration = 12_000L
                interpolator = android.view.animation.LinearInterpolator()
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
        } else {
            loadingBackdrop?.scaleX = 1f
            loadingBackdrop?.scaleY = 1f
            null
        }
        val glowPulse = loadingGlow?.takeIf { it.visibility == View.VISIBLE }?.let { g ->
            ObjectAnimator.ofPropertyValuesHolder(
                g,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.06f, 0.92f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.06f, 0.92f)
            ).apply {
                duration = 3600L
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
        }
        val sheenSweep = loadingEffectSheen?.takeIf { it.visibility == View.VISIBLE }?.let { v ->
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2600L
                interpolator = android.view.animation.LinearInterpolator()
                repeatCount = android.animation.ValueAnimator.INFINITE
                addUpdateListener { a ->
                    val w = v.width.coerceAtLeast(1).toFloat()
                    v.translationX = -w + ((a.animatedValue as Float) * w * 2f)
                }
            }
        }
        val auraRing = loadingEffectRing?.takeIf { it.visibility == View.VISIBLE }?.let { v ->
            ObjectAnimator.ofPropertyValuesHolder(
                v,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.35f, 1f, 0.35f),
            ).apply {
                duration = 3400L
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
        }
        bannerAnimators = listOfNotNull(titleScale, backdropScale, glowPulse, sheenSweep, auraRing)
        bannerAnimators.forEach { runCatching { it.start() } }
        banner.animate().cancel()
        banner.alpha = 1f
        banner.visibility = View.VISIBLE
    }

    private fun hideLoadingBanner(immediate: Boolean = false) {
        stopLoadingTicker()
        hideLoadingSpinner(immediate)
        val banner = loadingBanner ?: return
        if (banner.visibility != View.VISIBLE) return
        stopBannerAnimators()
        banner.animate().cancel()
        if (immediate || isFinishing || isDestroyed) {
            banner.alpha = 0f
            banner.visibility = View.GONE
        } else {
            banner.animate().alpha(0f).setDuration(320L).withEndAction {
                banner.visibility = View.GONE
            }.start()
        }
    }

    private fun stopBannerAnimators() {
        bannerAnimators.forEach { runCatching { it.cancel() } }
        bannerAnimators = emptyList()
    }

    private fun hideLoadingSpinner(immediate: Boolean = false) {
        val spin = loadingSpinner ?: return
        if (spin.visibility != View.VISIBLE) return
        stopLoadingTicker()
        spin.animate().cancel()
        if (immediate || isFinishing || isDestroyed) {
            spin.alpha = 0f
            spin.visibility = View.GONE
        } else {
            spin.animate().alpha(0f).setDuration(320L).withEndAction {
                spin.visibility = View.GONE
            }.start()
        }
    }

    private fun openExternalPlayer() {
        val src = sources.getOrNull(currentIndex)
        val url = src?.url.orEmpty()
        if (src == null || url.isBlank()) {
            Toast.makeText(this, I18n.t("Nothing is playing yet"), Toast.LENGTH_SHORT).show()
            return
        }
        if (src.isTorrent || url.startsWith("magnet:", true)) {
            Toast.makeText(this, I18n.t("Torrents play inside Hikari"), Toast.LENGTH_SHORT).show()
            return
        }
        if (src.drm != null) {
            Toast.makeText(this, I18n.t("Protected videos play inside Hikari"), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            runCatching { player?.pause() }
            val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
            val mime = when {
                url.contains(".m3u8", true) -> "application/x-mpegURL"
                url.contains(".mpd", true) -> "application/dash+xml"
                ext == "mp4" || ext == "m4v" || ext == "mov" -> "video/mp4"
                ext == "mkv" -> "video/x-matroska"
                ext == "avi" -> "video/x-msvideo"
                ext == "webm" -> "video/webm"
                else -> "video/*"
            }
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(url), mime)
                intent.getStringExtra("title")?.takeIf { it.isNotBlank() }?.let {
                    putExtra("title", it)
                }
                src.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                    ?.takeIf { it.isNotBlank() }?.let { putExtra("Referer", it) }
                src.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                    ?.takeIf { it.isNotBlank() }?.let { putExtra("User-Agent", it) }
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, I18n.t("No video player is installed for this"), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, I18n.t("Could not open the external player"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSlowNetTip() {
        if (isFinishing || isDestroyed || renderedFirstFrame) return
        if (slowNetDialog?.isShowing == true) return
        val dialog = showGlassMenu(
            I18n.t("Your connection looks slow"),
            listOf(
                GlassOption(
                    I18n.t("Turn on"),
                    I18n.t("Keep waiting for slow sources"),
                    iconRes = R.drawable.ic_speed,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Not now"),
                    I18n.t("Ask me again later"),
                    iconRes = R.drawable.ic_skip,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Don't ask again"),
                    I18n.t("Only the Settings switch turns it back on"),
                    iconRes = R.drawable.ic_close,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
            ),
            message = I18n.t("Sources and video are taking a long time to answer. Slow connection mode lets Hikari keep waiting for them instead of giving up."),
            hint = I18n.t("You can change this any time in Settings."),
            iconRes = R.drawable.ic_settings,
            onDialog = { it.setOnCancelListener { dismissSlowNetTip(remember = true) } },
        ) { which ->
            when (which) {
                0 -> enableSlowModeFromTip()
                1 -> dismissSlowNetTip(remember = true)
                else -> dismissSlowNetTip(remember = true, always = true)
            }
        }
        slowNetDialog = dialog
    }

    private fun enableSlowModeFromTip() {
        dismissSlowNetTip()
        val app = applicationContext as HikariApp
        NetTuning.setSlowConnection(true)
        app.appScope.launch {
            runCatching { app.store.setSlowConnection(true) }
        }
        Toast.makeText(this, I18n.t("Slow connection mode on"), Toast.LENGTH_SHORT).show()
        if (!renderedFirstFrame && sources.isEmpty()) refreshSources(-1)
    }

    private fun dismissSlowNetTip(remember: Boolean = false, always: Boolean = false) {
        val dialog = slowNetDialog
        slowNetDialog = null
        runCatching { dialog?.dismiss() }
        SlowNetTip.clear()
        if (!remember && !always) return
        val app = applicationContext as HikariApp
        app.appScope.launch {
            runCatching { app.store.setSlowTipLastDismiss(System.currentTimeMillis()) }
            if (always) runCatching { app.store.setSlowTipDontAsk(true) }
        }
    }

    private fun applyLiveEpisode(ep: Episode) {
        val label = when {
            ep.season > 1 && ep.number > 0 ->
                "S${ep.season} E${ep.number}" + episodeNameSuffix(ep.name)
            ep.number > 0 ->
                "Episode ${ep.number}" + episodeNameSuffix(ep.name)
            else -> ep.name.orEmpty()
        }
        findViewById<TextView>(R.id.subtitle_text)?.apply {
            text = label
            visibility = if (label.isBlank()) View.GONE else View.VISIBLE
        }
        loadingEpisode?.apply {
            text = label
            visibility = if (label.isBlank()) View.GONE else View.VISIBLE
        }
        if (historyEntry != null) {
            historyEntry = historyEntry?.copy(
                episodeId = ep.id,
                episodeName = ep.name.orEmpty(),
                episodeNumber = ep.number,
                seasonNumber = ep.season,
            )
            historyEntry?.let { historyKey = it.uniqueKey }
        }
    }

    private fun refreshSources(failedIndex: Int, originalError: String? = null): Boolean {
        val session = liveSessionId ?: return false
        if (refreshAttempts >= MAX_REFRESH_ATTEMPTS) return false
        refreshAttempts++
        resetHeaderWalk()
        noSubsRetry = false
        val failedName = sources.getOrNull(failedIndex)?.name.orEmpty()
        errorPanel?.visibility = View.GONE
        if (loadingBanner?.visibility != View.VISIBLE &&
            loadingSpinner?.visibility != View.VISIBLE
        ) showLoadingCover()
        Toast.makeText(this, I18n.t("Looking for other servers…"), Toast.LENGTH_SHORT).show()
        StreamsLive.releaseSweep(session)
        StreamsLive.requestRefresh(session)
        lifecycleScope.launch {
            val deadline = System.currentTimeMillis() + REFRESH_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                delay(300)
                val idx = freshIndex(failedName)
                if (idx < 0) continue
                if (!pickedByUser ||
                    sources.getOrNull(idx)?.name.equals(failedName, ignoreCase = true)
                ) {
                    playSource(idx)
                    return@launch
                }
                break
            }
            if (pickedByUser) {
                showError(
                    originalError
                        ?: I18n.t("That server failed. Pick another server."),
                    sources.indices.any { it != currentIndex },
                )
            } else if (liveSessionId != null && !liveSearchDone) {
                awaitReplacementForStalledServer(sources.getOrNull(currentIndex))
            } else {
                showError(
                    originalError
                        ?: I18n.t("Servers expired and no fresh sources were found.\nTry again in a moment."),
                    false
                )
            }
        }
        return true
    }

    private fun freshIndex(preferredName: String): Int {
        var fallback = -1
        for (i in sources.indices) {
            val s = sources[i]
            if (!s.isTorrent && s.url.isBlank()) continue
            if (s.url.isNotEmpty() && s.url in triedUrls) continue
            if (preferredName.isNotBlank() && s.name.equals(preferredName, ignoreCase = true)) return i
            if (fallback < 0) fallback = i
        }
        return fallback
    }


    private fun showDownloadDialog() {
        if (isFinishing || isDestroyed) return
        val src = sources.getOrNull(currentIndex)
        if (src == null || src.url.isBlank() || src.isTorrent || src.torrentStream) {
            Toast.makeText(this, I18n.t("This server can't be downloaded."), Toast.LENGTH_SHORT).show()
            leaveAfterDownloadPick()
            return
        }
        val label = episodeLabel()
        var picked = false
        showGlassMenu(
            I18n.t("Download"),
            listOf(
                GlassOption(
                    I18n.t("In Hikari"), I18n.t("Kept offline inside the app"),
                    iconRes = R.drawable.ic_download, marker = RowMarker.ICON, chevron = true,
                ),
                GlassOption(
                    I18n.t("Phone storage"), I18n.t("Saved to your device's Downloads folder"),
                    iconRes = R.drawable.ic_download, marker = RowMarker.ICON, chevron = true,
                ),
                GlassOption(
                    I18n.t("External manager"), I18n.t("Open in 1DM or another download app"),
                    iconRes = R.drawable.ic_download, marker = RowMarker.ICON, chevron = true,
                ),
            ),
            message = (if (label.isBlank()) "" else "$label\n") +
                I18n.t("Where do you want to save this video?"),
            hint = I18n.t("The in-app copy plays without internet."),
            iconRes = R.drawable.ic_download,
            onDialog = { dlg ->
                dlg.setOnDismissListener { if (!picked && downloadPickMode) leaveAfterDownloadPick() }
            },
        ) { which ->
            picked = true
            if (which == 2) openInExternalManager()
            else chooseQualityThenDownload(if (which == 0) DownloadKind.OFFLINE else DownloadKind.EXPORT)
        }
    }

    private data class VideoQuality(val height: Int, val bandwidth: Long)

    private fun availableVideoQualities(): List<VideoQuality> {
        val p = player ?: return emptyList()
        val byKey = LinkedHashMap<Int, VideoQuality>()
        for (group in p.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                val f = mediaGroup.getFormat(i)
                val bw = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).toLong()
                val key = if (f.height > 0) f.height else bw.toInt()
                if (key != 0 && !byKey.containsKey(key)) byKey[key] = VideoQuality(f.height, bw)
            }
        }
        return byKey.values.sortedByDescending { if (it.height > 0) it.height else it.bandwidth.toInt() }
    }

    private fun chooseQualityThenDownload(kind: DownloadKind) {
        val src = sources.getOrNull(currentIndex)
        val isHls = src != null &&
            (src.isM3u8 || src.url.substringBefore('?').lowercase().contains(".m3u8"))
        val known = availableVideoQualities()
        if (known.isEmpty() && isHls && src != null) {
            val progress = showGlassProgress(
                I18n.t("Choose quality"),
                I18n.t("Asking the server which qualities it has\u2026"),
                cancelable = true,
            ) { leaveAfterDownloadPick() }
            lifecycleScope.launch {
                val fromPlaylist = withContext(Dispatchers.IO) {
                    runCatching { DownloadEngine.hlsQualities(src.url, src.headers) }
                        .getOrDefault(emptyList())
                }
                runCatching { progress.dismiss() }
                offerQualitiesThenDownload(kind, fromPlaylist.map { VideoQuality(it.first, it.second) })
            }
            return
        }
        offerQualitiesThenDownload(kind, known)
    }

    private fun offerQualitiesThenDownload(kind: DownloadKind, qualities: List<VideoQuality>) {
        if (qualities.size <= 1) {
            offerAudioThenDownload(kind, 0, 0L)
            return
        }
        val options = mutableListOf(
            GlassOption(
                I18n.t("Highest quality"),
                I18n.t("The best this server offers"),
                selected = true
            )
        )
        qualities.forEach { q ->
            options.add(
                GlassOption(
                    label = if (q.height > 0) "${q.height}p" else I18n.t("Default quality"),
                    badge = bitrateBadge(q.bandwidth),
                )
            )
        }
        var picked = false
        showGlassMenu(
            I18n.t("Choose quality"),
            options,
            hint = I18n.t("Used only for this download."),
            iconRes = R.drawable.ic_quality,
            onDialog = { dlg ->
                dlg.setOnDismissListener { if (!picked && downloadPickMode) leaveAfterDownloadPick() }
            },
        ) { which ->
            picked = true
            if (which == 0) {
                offerAudioThenDownload(kind, 0, 0L)
            } else {
                qualities.getOrNull(which - 1)?.let { offerAudioThenDownload(kind, it.height, it.bandwidth) }
            }
        }
    }

    private fun offerAudioThenDownload(kind: DownloadKind, preferredHeight: Int, preferredBandwidth: Long) {
        val src = sources.getOrNull(currentIndex)
        val isHls = src != null &&
            (src.isM3u8 || src.url.substringBefore('?').lowercase().contains(".m3u8"))
        if (!isHls || src == null) {
            startDownload(kind, preferredHeight, preferredBandwidth, "")
            return
        }
        val progress = showGlassProgress(
            I18n.t("Choose audio"),
            I18n.t("Asking the server which audio tracks it has\u2026"),
            cancelable = true,
        ) { leaveAfterDownloadPick() }
        lifecycleScope.launch {
            val audios = withContext(Dispatchers.IO) {
                runCatching { DownloadEngine.hlsAudios(src.url, src.headers) }
                    .getOrDefault(emptyList())
            }
            runCatching { progress.dismiss() }
            if (audios.size <= 1) {
                startDownload(kind, preferredHeight, preferredBandwidth, "")
                return@launch
            }
            val options = mutableListOf(
                GlassOption(
                    I18n.t("Original audio"),
                    I18n.t("The server's own default track"),
                    selected = true
                )
            )
            audios.forEach { a -> options.add(GlassOption(label = a)) }
            var picked = false
            showGlassMenu(
                I18n.t("Choose audio"),
                options,
                hint = I18n.t("Used only for this download."),
                iconRes = R.drawable.ic_audio,
                onDialog = { dlg ->
                    dlg.setOnDismissListener { if (!picked && downloadPickMode) leaveAfterDownloadPick() }
                },
            ) { which ->
                picked = true
                startDownload(
                    kind, preferredHeight, preferredBandwidth,
                    if (which == 0) "" else audios.getOrNull(which - 1).orEmpty()
                )
            }
        }
    }

    private fun leaveAfterDownloadPick() {
        if (!downloadPickMode) return
        downloadPickMode = false
        window?.decorView?.postDelayed({ if (!isFinishing && !isDestroyed) finish() }, 1200L)
    }

    private fun episodeNameSuffix(name: String?): String {
        val n = name?.trim().orEmpty()
        if (n.isEmpty() || com.hikari.app.nuvio.EpisodeTitles.isGeneric(n)) return ""
        return " · $n"
    }

    private fun episodeLabel(): String =
        findViewById<TextView>(R.id.subtitle_text)?.text?.toString().orEmpty()

    private fun startDownload(kind: DownloadKind, preferredHeight: Int, preferredBandwidth: Long, preferredAudio: String = "") {
        val src = sources.getOrNull(currentIndex) ?: return
        if (src.url.isBlank() || src.isTorrent || src.torrentStream) {
            Toast.makeText(this, I18n.t("This server can't be downloaded."), Toast.LENGTH_SHORT).show()
            leaveAfterDownloadPick()
            return
        }
        val providerId = historyEntry?.providerId.orEmpty()
        val mediaId = historyEntry?.mediaId ?: src.url
        val episodeId = historyEntry?.episodeId.orEmpty()
        val task = DownloadTask(
            id = DownloadTask.idFor(providerId.ifBlank { "player" }, mediaId, episodeId, kind),
            title = historyEntry?.title
                ?: intent.getStringExtra("title").orEmpty().ifBlank { "Video" },
            episodeLabel = episodeLabel(),
            poster = historyEntry?.posterUrl,
            providerId = providerId,
            mediaId = mediaId,
            episodeId = episodeId,
            sourceName = src.name,
            url = src.url,
            headers = src.headers,
            isM3u8 = src.isM3u8 ||
                src.url.substringBefore('?').lowercase().contains(".m3u8"),
            subtitles = src.subtitles,
            preferredHeight = preferredHeight,
            preferredBandwidth = preferredBandwidth,
            preferredAudio = preferredAudio,
            kind = kind,
            status = DownloadStatus.QUEUED,
            createdAt = System.currentTimeMillis(),
            resumePartial = false,
        )
        val queued = runCatching { DownloadsRepository.enqueue(this, task) }
        if (queued.isFailure) {
            Toast.makeText(this, I18n.t("Could not start the download."), Toast.LENGTH_SHORT).show()
            leaveAfterDownloadPick()
            return
        }
        requestNotificationPermission()
        Toast.makeText(
            this,
            if (kind == DownloadKind.EXPORT) I18n.t("Downloading to phone storage…")
            else I18n.t("Downloading for offline watch…"),
            Toast.LENGTH_SHORT,
        ).show()
        leaveAfterDownloadPick()
    }

    private fun openInExternalManager() {
        val src = sources.getOrNull(currentIndex)
        if (src == null || src.url.isBlank() || src.isTorrent || src.torrentStream) {
            leaveAfterDownloadPick()
            return
        }
        runCatching {
            val uri = android.net.Uri.parse(src.url)
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            view.addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            startActivity(android.content.Intent.createChooser(view, src.url.substringAfterLast("/").take(80)))
        }.onFailure {
            runCatching {
                Toast.makeText(this, I18n.t("No app can open this link."), Toast.LENGTH_SHORT).show()
            }
        }
        leaveAfterDownloadPick()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            runCatching {
                notificationPermLauncher?.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun showError(message: String, hasNext: Boolean) {
        hideLoadingBanner(immediate = true)
        var text = message
        if (message.contains("No playable sources", true)) {
            val why = intent.getStringExtra("streamsLiveId")
                ?.let { StreamsLive.statusFlow(it).value }
                ?.trim()
                ?: loadingStatusBase?.trim()
            if (!why.isNullOrBlank() && !text.contains(why)) text += "\n\n" + why
        }
        if (message.contains("Unable to resolve host", true) ||
            message.contains("Failed to resolve", true) ||
            message.contains("UnknownHost", true) ||
            message.contains("0.0.0.0", true) ||
            message.contains("network is unreachable", true)
        ) {
            text += "\n\nThis server's CDN is blocked or unreachable from your network " +
                "(a system-level ad-blocker or DNS filter may be resolving it to 0.0.0.0). " +
                "Pick another server, or retry."
        }
        errorText?.text = text
        nextBtn?.text = if (hasNext) "Try next server" else "Retry all"
        errorPanel?.visibility = View.VISIBLE
    }

    private fun selectFirstTextTrack(player: ExoPlayer, tracks: Tracks, pickApplied: Boolean = false) {
        if (userPickedSubs) return
        if (!subsDefaultOn) return
        if (pickApplied || textOff) return
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            val mediaGroup = group.mediaTrackGroup
            val best = (0 until mediaGroup.length).firstOrNull { i ->
                val f = mediaGroup.getFormat(i)
                (f.language ?: "").startsWith("en", true) ||
                    (f.language ?: "").contains("english", true) ||
                    (f.label ?: "").contains("english", true)
            } ?: 0
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setOverrideForType(
                    TrackSelectionOverride(mediaGroup, ImmutableList.of(best))
                )
                .build()
            return
        }
    }

    private fun confirmTrackPick(type: Int, attempts: Int = 16) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var left = attempts
        fun tick() {
            if (isFinishing || isDestroyed) return
            if (player == null) return
            if (applyStickyPicks(type)) return
            if (--left <= 0) return
            handler.postDelayed({ tick() }, 500L)
        }
        handler.postDelayed({ tick() }, 400L)
    }

    private fun applyDefaultQuality() {
        val p = player ?: return
        val wanted = defaultQualityH
        if (wanted <= 0 || userPickedQuality || compatDownshift) return
        val rows = ArrayList<Pair<Tracks.Group, Int>>()
        val heights = ArrayList<Int>()
        for (group in p.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            val mediaGroup = group.mediaTrackGroup
            for (i in 0 until mediaGroup.length) {
                if (!group.isTrackSupported(i)) continue
                val f = mediaGroup.getFormat(i)
                rows.add(group to i)
                heights.add(DefaultPlayback.effectiveHeight(f.width, f.height))
            }
        }
        if (rows.size < 2) return
        val at = DefaultPlayback.pickQuality(heights, wanted)
        if (at < 0) return
        val group = rows[at].first
        val ti = rows[at].second
        val params = p.trackSelectionParameters
        if (params.overrides[group.mediaTrackGroup]?.trackIndices?.contains(ti) == true) return
        p.trackSelectionParameters = params.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, ImmutableList.of(ti)))
            .build()
    }

    private fun applyDefaultAudio(allowServerSwitch: Boolean) {
        val p = player ?: return
        if (userPickedAudio || dualPlayer != null) return
        val wanted = listOf(defaultAudio, defaultAudio2).filter { it.isNotBlank() }.distinct()
        if (wanted.isEmpty()) return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        for (code in wanted) {
            for (group in groups) {
                val mediaGroup = group.mediaTrackGroup
                for (i in 0 until mediaGroup.length) {
                    if (!group.isTrackSupported(i)) continue
                    val f = mediaGroup.getFormat(i)
                    if (!DefaultPlayback.trackMatches(code, f.language, f.label)) continue
                    if (pickAudio?.matches(f, i) != true) {
                        pickAudio = TrackPick(C.TRACK_TYPE_AUDIO, f.language, f.label, i)
                    }
                    applyStickyPicks(C.TRACK_TYPE_AUDIO)
                    return
                }
            }
            if (serverHasVoice(currentIndex, code)) return
            if (allowServerSwitch && !audioServerSwitched &&
                android.os.SystemClock.elapsedRealtime() <= audioSwitchDeadline
            ) {
                val at = serverWithVoice(code)
                if (at >= 0) {
                    audioServerSwitched = true
                    switchAudioVariant(at)
                    return
                }
            }
        }
    }

    private fun serverHasVoice(index: Int, code: String): Boolean {
        val tag = sources.getOrNull(index)?.let { audioTagOf(it.name) }
        return DefaultPlayback.tagMatches(code, tag)
    }

    private fun serverWithVoice(code: String): Int {
        audioVariantsFor(currentIndex)
            .firstOrNull { it.second != currentIndex && DefaultPlayback.tagMatches(code, it.first) }
            ?.let { return it.second }
        for (i in sources.indices) {
            if (i == currentIndex) continue
            val s = sources[i]
            if (s.isTorrent || s.url.isBlank()) continue
            if (mirrorHostOf(s.url) in deadHosts || StreamProbe.knownBad(s.url)) continue
            if (DefaultPlayback.tagMatches(code, audioTagOf(s.name))) return i
        }
        return -1
    }

    private fun applyStickyPicks(type: Int): Boolean {
        val p = player ?: return false
        val pick = if (type == C.TRACK_TYPE_TEXT) pickText else pickAudio
        if (pick == null) return false
        if (type == C.TRACK_TYPE_TEXT && textOff) return false
        val groups = p.currentTracks.groups.filter { it.type == type }
        if (groups.isEmpty()) return false
        for (loose in listOf(false, true)) {
            for (group in groups) {
                val mediaGroup = group.mediaTrackGroup
                for (i in 0 until mediaGroup.length) {
                    if (!pick.matches(mediaGroup.getFormat(i), i, loose)) continue
                    val params = p.trackSelectionParameters
                    if (params.overrides[mediaGroup]?.trackIndices?.contains(i) == true) return true
                    p.trackSelectionParameters = params.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .clearOverridesOfType(type)
                        .setOverrideForType(TrackSelectionOverride(mediaGroup, ImmutableList.of(i)))
                        .build()
                    return true
                }
            }
        }
        return false
    }

    private fun mimeFor(url: String): String = when {
        url.contains(".vtt", true) -> MimeTypes.TEXT_VTT
        url.contains(".ass", true) -> MimeTypes.TEXT_SSA
        url.contains(".srt", true) -> MimeTypes.APPLICATION_SUBRIP
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    private fun recordProgress() {
        val entry = historyEntry ?: return
        val p = player ?: return
        val pos = p.currentPosition
        if (pos < WatchProgress.STARTED_MS) return
        if (kotlin.math.abs(pos - lastSavedPos) < 5_000) return
        lastSavedPos = pos
        val dur = p.duration.takeIf { it > 0 } ?: 0L
        val h = entry.copy(positionMs = pos, durationMs = dur, watchedAt = System.currentTimeMillis())
        val app = applicationContext as HikariApp
        app.appScope.launch {
            try {
                if (!app.store.historyPaused()) app.store.addHistory(h)
            } catch (_: Throwable) {
            }
            try {
                if (WatchProgress.isWatched(pos, dur)) {
                    TrackerSync.pushWatched(app.store, TrackerSync.mediaOf(h), h.uniqueKey)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun maybeOfferResume() {
        if (resumeOffered || historyKey.isBlank()) return
        if (startPositionMs > 0L || !intent.getBooleanExtra("histAskResume", true)) return
        resumeOffered = true
        val key = historyKey
        val he = historyEntry
        val hintPos = resumeHintMs
        val hintDur = resumeHintDurMs
        if (hintPos > 0L && resumable(hintPos, hintDur)) {
            showResumeDialog(hintPos)
            return
        }
        val snap = historySnapshot
        if (snap != null) {
            (applicationContext as HikariApp).appScope.launch {
                offerResumeFrom(snap, key, he, hintPos, hintDur)
            }
        } else {
            (applicationContext as HikariApp).appScope.launch {
                val all = runCatching {
                    (applicationContext as HikariApp).store.history()
                }.getOrDefault(emptyList())
                historySnapshot = all
                offerResumeFrom(all, key, he, hintPos, hintDur)
            }
        }
    }

    private suspend fun offerResumeFrom(
        all: List<HistoryEntry>,
        key: String,
        he: HistoryEntry?,
        hintPos: Long,
        hintDur: Long,
    ) {
        val h = all.firstOrNull { it.uniqueKey == key }
            ?: he?.let { e ->
                all.filter { it.mediaId == e.mediaId && it.episodeId == e.episodeId }
                    .maxByOrNull { it.watchedAt }
            }
        var pos = h?.positionMs ?: 0L
        var dur = h?.durationMs ?: 0L
        if (pos <= 0L && hintPos > 0L) {
            pos = hintPos
            dur = hintDur
        }
        if (!resumable(pos, dur)) return
        if (isFinishing || isDestroyed) return
        runOnUiThread { showResumeDialog(pos) }
    }

    private fun resumable(pos: Long, dur: Long): Boolean =
        pos >= 2_000L && (dur <= 0L || !WatchProgress.isWatched(pos, dur))

    private fun showResumeDialog(positionMs: Long) {
        if (isFinishing || isDestroyed) return
        val clock = fmtResumeClock(positionMs)
        showGlassMenu(
            I18n.t("Continue from where you left off?"),
            listOf(
                GlassOption(
                    I18n.t("Resume"),
                    I18n.t("Pick up at %s").replace("%s", clock),
                    iconRes = R.drawable.hikari_play,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
                GlassOption(
                    I18n.t("Start over"),
                    I18n.t("Play this video from the beginning"),
                    iconRes = R.drawable.ic_back,
                    chevron = true,
                    marker = RowMarker.ICON,
                ),
            ),
            hint = I18n.t("You can seek to %s any time.").replace("%s", clock),
            iconRes = R.drawable.ic_skip,
        ) { which ->
            if (which == 0) applyResume(positionMs)
        }
    }

    private fun applyResume(positionMs: Long) {
        val p = player ?: return
        val dur = p.duration
        val target = if (dur > 0L) {
            positionMs.coerceAtMost(dur - 1000L).coerceAtLeast(0L)
        } else positionMs.coerceAtLeast(0L)
        seekBoth(target)
    }

    private fun fmtResumeClock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0L)
        return if (s >= 3600) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        } else {
            String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
        }
    }

    private fun hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        pipDismissCheck?.let { bufferingWatchdog.removeCallbacks(it) }
        pipDismissCheck = null
        pipExitSilenceArmed = false
        pipExitPending = false
        if (pipStoppedWithPending) {
            pipStoppedWithPending = false
            pipRestoreAfterExpand()
        }
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                setPictureInPictureParams(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .setAutoEnterEnabled(isPipAllowedNow())
                        .build()
                )
            }
        }
        hideSystemUi()
        applyTvFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) TvInput.noteTouch()
        if (isTestingSkin() && !inPip && !controlsLocked && controllerVisible &&
            (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                ev.actionMasked == android.view.MotionEvent.ACTION_MOVE)
        ) {
            runCatching {
                playerView?.controllerShowTimeoutMs = 5000
                playerView?.showController()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onStart() {
        super.onStart()
        com.lagradost.cloudstream3.CommonActivity.setActivityInstance(this)
    }

    private fun silencePlaybackForExit() {
        stopDualAudio()
        val p = player ?: return
        runCatching { p.volume = 0f }
        runCatching { p.playWhenReady = false }
        runCatching { p.pause() }
    }

    override fun onPause() {
        if (isFinishing) silencePlaybackForExit()
        if (::aiDub.isInitialized) aiDub.onActivityPause()
        super.onPause()
    }

    override fun onStop() {
        recordProgress()
        flushWatchSeconds()
        if (pipExitSilenceArmed || pipExitPending) pipSilenceForPossibleExpand()
        pipStoppedWithPending = pipExitPending
        if (com.lagradost.cloudstream3.CommonActivity.activity === this) {
            com.lagradost.cloudstream3.CommonActivity.setActivityInstance(null)
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (dubEngineLazy.isInitialized()) runCatching { dubEngineLazy.value.release() }
        dubResumeJob?.cancel()
        dubScanJob?.cancel()
        subtitleGenJob?.cancel()
        stopBannerAnimators()
        recordProgress()
        flushWatchSeconds()
        stopStatsTicker()
        stopCodecTicker()
        unlockHideTask?.let { unlockHandler.removeCallbacks(it) }
        unlockHideTask = null
        liveStreamsJob?.cancel()
        liveStreamsJob = null
        liveEpisodeJob?.cancel()
        liveEpisodeJob = null
        liveStatusJob?.cancel()
        liveStatusJob = null
        stopLoadingTicker()
        intent.getStringExtra("streamsLiveId")?.let {
            if (isChangingConfigurations) StreamsLive.remove(it, holdSweep = true)
            else StreamsLive.abandon(it)
        }
        saveTask?.let { saveHandler.removeCallbacks(it) }
        saveTask = null
        dismissSlowDialog()
        dismissFailDialog()
        dismissSlowNetTip()
        dismissLiveAskDialog()
        hudHideTask?.let { hudHandler.removeCallbacks(it) }
        hudHideTask = null
        SlowNetTip.onPlaybackEnd()
        stopDualAudio()
        if (::aiDub.isInitialized) aiDub.release()
        hardSubDub?.release()
        hardSubDub = null
        watchdogTask?.let { bufferingWatchdog.removeCallbacks(it) }
        watchdogTask = null
        liveReconnectTask?.let { bufferingWatchdog.removeCallbacks(it) }
        liveReconnectTask = null
        sweepReleaseTask?.let { bufferingWatchdog.removeCallbacks(it) }
        sweepReleaseTask = null
        firstFrameTask?.let { bufferingWatchdog.removeCallbacks(it) }
        firstFrameTask = null
        torrentDialog?.let { runCatching { it.dismiss() } }
        torrentDialog = null
        probeDialog?.let { runCatching { it.dismiss() } }
        probeDialog = null
        player?.let { p ->
            p.removeListener(listener)
            p.removeAnalyticsListener(dropWatcher)
            p.release()
        }
        player = null
        if (lastPlayedUrl.isNotBlank()) {
            releaseTelegramFile(lastPlayedUrl)
            lastPlayedUrl = ""
        }
        volumeBoostProcessor = null
        super.onDestroy()
    }

    companion object {
        private const val LIVE_WAIT_TIMEOUT_MS = 30_000L

        private const val LIVE_WAIT_EXTENSION_MS = 120_000L

        private const val START_FAILSAFE_MS = 2_500L

        private const val START_FAILSAFE_POLL_MS = 1_000L
        private const val SEARCH_RESCUE_MS = 5_000L

        private const val DEFAULT_LOADING_STATUS = "Finding the best server…"

        private const val NO_RESULT_PREFIX = "No playable server found"

        private fun isNoResultVerdict(s: String): Boolean =
            s.startsWith(NO_RESULT_PREFIX) ||
                s.startsWith("No playback extension is switched on") ||
                (s.startsWith("Found ") && s.contains("could be turned into a video"))

        private const val MAX_REFRESH_ATTEMPTS = 2

        private const val REFRESH_WAIT_MS = 40_000L

        private const val RELINK_WAIT_MS = 12_000L

        private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        private const val TV_SEEK_STEP_MS = 10_000L
        private const val TV_SEEK_LONG_MS = 30_000L

        private const val GESTURE_SWIPE_GAIN = 4f

        private const val STATS_TICK_SECONDS = 10L
        private const val STATS_FLUSH_SECONDS = 60L

        private val TORRENT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://exodus.desync.com:6969/announce",
            "https://tracker.gbitt.info:443/announce",
            "http://tracker.openbittorrent.com:80/announce",
            "udp://open.tracker.cl:1337/announce",
            "udp://opentracker.i2p.rocks:6969/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.tiny-vps.com:6969/announce",
            "udp://tracker.theoks.net:6969/announce",
            "udp://tracker.dump.cl:6969/announce",
            "udp://tracker.bittor.pw:1337/announce",
            "udp://explodie.org:6969/announce",
            "udp://uploads.gamecoast.net:6969/announce",
            "udp://tracker1.bt.moack.co.kr:80/announce",
            "https://tracker2.ctix.cn/announce",
            "https://tracker1.520.jp:443/announce",
            "udp://tracker-udp.gbitt.info:80/announce",
            "http://tracker.gbitt.info:80/announce",
        )
    }
}

private class SidewaysScrollView(context: android.content.Context) : HorizontalScrollView(context) {

    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(ev.x - downX)
                val dy = kotlin.math.abs(ev.y - downY)
                if (dx > slop && dx > dy) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.dispatchTouchEvent(ev)
    }
}

private class RetryFriendlyLoadErrorPolicy :
    DefaultLoadErrorHandlingPolicy(TRANSIENT_RETRIES) {

    private val firstErrorAt = ConcurrentHashMap<Long, Long>()

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (isTerminal(loadErrorInfo.exception)) return C.TIME_UNSET
        val now = android.os.SystemClock.elapsedRealtime()
        val startedAt = firstErrorAt.getOrPut(loadErrorInfo.loadEventInfo.loadTaskId) { now }
        if (now - startedAt > MAX_RETRY_WINDOW_MS) {
            firstErrorAt.remove(loadErrorInfo.loadEventInfo.loadTaskId)
            return C.TIME_UNSET
        }
        return minOf(loadErrorInfo.errorCount * 500L, 2_000L)
    }

    override fun onLoadTaskConcluded(loadTaskId: Long) {
        firstErrorAt.remove(loadTaskId)
    }

    private fun isTerminal(e: java.io.IOException): Boolean = when (e) {
        is HttpDataSource.CleartextNotPermittedException -> true
        is FileNotFoundException -> true
        is ParserException -> true
        is HttpDataSource.InvalidResponseCodeException ->
            e.responseCode in 400..499 && e.responseCode != 408 && e.responseCode != 429
        else -> DataSourceException.isCausedByPositionOutOfRange(e)
    }
}

private const val TRANSIENT_RETRIES = 8

private const val MAX_RETRY_WINDOW_MS = 15_000L

private const val SEARCH_QUIET_MS = 60_000L
