package com.hikari.app.web

import com.hikari.app.i18n.I18n
import android.app.AlertDialog
import android.widget.Button
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.app.DownloadManager
import android.os.Build
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.lang.ref.WeakReference
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.hikari.app.HikariApp
import com.hikari.app.net.AdBlocker
import com.hikari.app.net.Http
import com.hikari.app.net.PromoGuard
import com.hikari.app.player.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

class WebViewActivity : ComponentActivity() {

    /** In-app UI scale: keeps this View-based screen on the same interface size
     *  as the rest of the app (and off the phone's own font/display size when
     *  the in-app scale is enabled). */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.hikari.app.ui.UiScale.wrap(newBase))
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var videoChip: TextView
    private lateinit var rootView: LinearLayout
    private var contentFrame: FrameLayout? = null
    private var mouseMode = false
    @Volatile private var desktopSiteMode = false
    private var userManuallyZoomed = false
    private var docStartScriptsRegistered = false
    private val docStartHandlers = ArrayList<ScriptHandler>(6)
    private var oauthPromptedHost: String? = null
    private val detectedChromeFullVersion: String by lazy { resolveInstalledChromeVersion() }
    private val detectedChromeMajorVersion: String by lazy {
        detectedChromeFullVersion.substringBefore('.').ifBlank { "134" }
    }
    private var cursorView: View? = null
    private var cursorX = 0f
    private var cursorY = 0f
    private data class CapturedStream(
        val url: String,
        val headers: Map<String, String>,
        val isM3u8: Boolean,
        val isMpd: Boolean,
        val isMaster: Boolean,
        val isDrmHint: Boolean,
        val isSuspectedJunk: Boolean,
        val qualityLabel: String,
        val sizeBytes: Long,
        val capturedAtMs: Long,
        val groupKey: String,
    )

    private data class CapturedSubtitle(
        val url: String,
        val lang: String,
        val capturedAtMs: Long,
        val groupKey: String,
    )

    private data class PlaybackSnapshot(
        val src: String,
        val durationSec: Double,
        val width: Int,
        val height: Int,
        val muted: Boolean,
        val loop: Boolean,
        val autoplay: Boolean,
        val playing: Boolean,
        val atMs: Long,
    ) {
        fun isLikelyPreview(): Boolean =
            (muted && loop) ||
                (durationSec > 0.0 && durationSec < 120.0 && (muted || autoplay)) ||
                (width in 1..260 && height in 1..180)
    }

    private data class ProbeResult(
        val isM3u8: Boolean,
        val isMpd: Boolean,
        val isMaster: Boolean,
        val isDrmHint: Boolean,
        val sizeBytes: Long,
        val qualityLabel: String,
    )

    private data class VideoGroup(
        val groupKey: String,
        val streams: List<CapturedStream>,
        val subtitles: List<CapturedSubtitle>,
        val score: Int,
        val isJunkGroup: Boolean,
    )

    private val captureLock = Any()
    private val capturedStreams = LinkedHashMap<String, CapturedStream>()
    private val capturedSubtitles = LinkedHashMap<String, CapturedSubtitle>()
    private val probedUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val probeExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newFixedThreadPool(3) { r ->
            Thread(r, "hikari-web-probe").apply { isDaemon = true }
        }
    @Volatile private var activePlayback: PlaybackSnapshot? = null
    @Volatile private var lastMainPlayAtMs: Long = 0L
    @Volatile private var captureArmed: Boolean = false
    @Volatile private var captureArmedAtMs: Long = 0L
    @Volatile private var armedGroupKey: String? = null
    @Volatile private var armedLockUntilMs: Long = 0L
    private var armedDisarmRunnable: Runnable? = null
    @Volatile private var detectedSeason: Int = 0
    @Volatile private var detectedEpisode: Int = 0
    private var pageUrl: String? = null
    private var pageTitle: String = ""
    private var startUrl: String = ""

    private var providerId: String? = null

    @Volatile
    private var translateEnabled = false

    // "Verify for Cloudflare" mode (opened from the Home tab): the site is
    // shown so the user can complete a CF challenge; once a challenge was seen
    // and the page turns into real content, the activity finishes by itself so
    // the caller can reload the extension catalog with the now-valid cookies.
    private var autoCloseWhenCloudflarePassed = false
    private var challengeSeen = false
    private var verifyDone = false
    private var blockedCount = 0
    private var noChallengePolls = 0
    // Set when this view was opened to pass a Cloudflare challenge for a host
    // (intent extra "verifyHost"). CloudflareVerifier is NOT the launcher — it
    // never opens a visible view (see its class doc); the host is passed so the
    // verifier can wake its waiters the moment this view closes and retry
    // immediately.
    private var verifyHost: String? = null
    // Renderer-crash recoveries already spent by this view (carried across the
    // relaunch via the intent, see onRenderProcessGone).
    private var renderRestarts = 0
    @Volatile
    private var verifyAllowRedirects = false
    @Volatile
    private var addonConfig = false
    private val verifyHandler = Handler(Looper.getMainLooper())
    private var verifyRunnable: Runnable? = null

    private val blockedSelectors = java.util.LinkedHashSet<String>()

    // Ad blocking (WebView requests only) — resolved from the user's lists on
    // launch, and never applied to the ExoPlayer's own network I/O.
    @Volatile
    private var blockedDomains: Set<String> = emptySet()
    @Volatile
    private var whitelistDomains: Set<String> = emptySet()

    // WebView safety toggles (Settings → Privacy & Browsing → WebView safety). Default ON:
    //  - redirectProtection: the main frame can only navigate within the site
    //    it was opened for — ad-hijack redirects (ad.twinrdengine.com & co)
    //    are cancelled before they load.
    //  - popupProtection: window.open() popups are only relayed into the view
    //    when they belong to the same site; a popup the user's own tap opened
    //    to a foreign site asks (Allow once / Always / Cancel) instead of
    //    being dropped, and automatic popunders are still dropped unasked.
    @Volatile
    private var redirectProtection = true
    @Volatile
    private var popupProtection = true
    @Volatile private var blockedToastShown = false
    @Volatile
    private var allowedRedirectHosts: Set<String> = com.hikari.app.data.RedirectAllow.now()

    @Volatile
    private var lastBlockedRedirectUrl: String? = null
    @Volatile
    private var lastBlockedRedirectHost: String? = null

    /** The user's allowed redirect hosts, mirror included. */
    private fun allowedNow(): Set<String> =
        allowedRedirectHosts + com.hikari.app.data.RedirectAllow.now()

    private fun isRedirectAllowed(url: String?): Boolean =
        com.hikari.app.data.RedirectAllow.allowsIn(url, allowedNow())

    /** Records a refused main-frame navigation so the ⋯ menu can allow it (see
     *  [allowBlockedRedirect]). */
    private fun rememberBlockedRedirect(url: String) {
        lastBlockedRedirectUrl = url
        lastBlockedRedirectHost =
            runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
    }

    private fun blockedRedirectToast(url: Uri): String =
        "Blocked redirect to " + (url.host ?: "unknown") + " — open the menu to allow it"

    private var autoLaunched = false

    @Volatile
    private var videoPlaying = false


    // Fullscreen HTML5 video support
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    // File uploads (sites with <input type=file>)
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    // Periodic re-scan for SPA players that add <video> without a navigation
    private val scanHandler = Handler(Looper.getMainLooper())
    private var scanRunnable: Runnable? = null

    private var popupChild: WebView? = null

    private val popupAllowPrefs by lazy {
        getSharedPreferences("webview_popup_allow", MODE_PRIVATE)
    }

    private val desktopSitePrefs by lazy {
        getSharedPreferences("webview_desktop_hosts", MODE_PRIVATE)
    }

    private fun normalizedHost(rawUrl: String?): String? {
        val h = runCatching {
            val u = rawUrl?.trim().orEmpty()
            if (u.isBlank()) null else java.net.URI(u).host
        }.getOrNull()?.trim()?.trimEnd('.')?.lowercase()
        return h?.takeIf { it.isNotBlank() }
    }

    private fun isDesktopHostSaved(rawUrl: String?): Boolean {
        val h = normalizedHost(rawUrl) ?: return false
        val saved = desktopSitePrefs.getStringSet("hosts", emptySet()).orEmpty()
        return saved.any { d -> h == d || h.endsWith(".$d") }
    }

    private fun setDesktopHostSaved(rawUrl: String?, enabled: Boolean) {
        val h = normalizedHost(rawUrl) ?: return
        val cur = desktopSitePrefs.getStringSet("hosts", emptySet()).orEmpty().toMutableSet()
        if (enabled) cur.add(h) else cur.removeAll { d -> h == d || h.endsWith(".$d") }
        desktopSitePrefs.edit().putStringSet("hosts", cur).apply()
    }

    private fun resolveInstalledChromeVersion(): String {
        val pkgVer = runCatching {
            WebViewCompat.getCurrentWebViewPackage(this)?.versionName
        }.getOrNull()
        if (!pkgVer.isNullOrBlank() && CHROME_VER_NUM_RE.matches(pkgVer.trim())) {
            return pkgVer.trim()
        }
        val stockUa = runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull().orEmpty()
        CHROME_IN_UA_RE.find(stockUa)?.groupValues?.getOrNull(1)?.let { return it }
        return FALLBACK_CHROME_VERSION
    }

    private fun cleanMobileUa(): String {
        val base = (application as HikariApp).effectiveWebViewUa()
        return base
            .replace("; wv", "")
            .replace(WEBVIEW_VERSION_TOKEN_RE, "")
            .replace(MULTI_SPACE_RE, " ")
            .trim()
    }

    private fun buildDesktopUa(): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$detectedChromeFullVersion Safari/537.36"

    private fun effectiveUaFor(desktop: Boolean): String =
        if (desktop) buildDesktopUa() else cleanMobileUa()

    @Suppress("DEPRECATION")
    private fun applyBrowserIdentity(target: WebView, desktop: Boolean) {
        val ws = target.settings
        ws.userAgentString = effectiveUaFor(desktop)
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(ws, emptySet())
            }
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val major = detectedChromeMajorVersion
                val full = detectedChromeFullVersion
                val brands = listOf(
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Google Chrome")
                        .setMajorVersion(major)
                        .setFullVersion(full)
                        .build(),
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Chromium")
                        .setMajorVersion(major)
                        .setFullVersion(full)
                        .build(),
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Not_A Brand")
                        .setMajorVersion("24")
                        .setFullVersion("24.0.0.0")
                        .build(),
                )
                val meta = UserAgentMetadata.Builder()
                    .setBrandVersionList(brands)
                    .setFullVersion(full)
                    .setPlatform(if (desktop) "Windows" else "Android")
                    .setPlatformVersion(
                        if (desktop) "10.0.0" else Build.VERSION.RELEASE.orEmpty().ifBlank { "14.0.0" }
                    )
                    .setArchitecture(if (desktop) "x86" else "")
                    .setModel(if (desktop) "" else Build.MODEL.orEmpty())
                    .setMobile(!desktop)
                    .setBitness(if (desktop) 64 else UserAgentMetadata.BITNESS_DEFAULT)
                    .setWow64(false)
                    .build()
                WebSettingsCompat.setUserAgentMetadata(ws, meta)
            }
        }
    }

    private fun registerDocumentStartScripts() {
        docStartHandlers.forEach { runCatching { it.remove() } }
        docStartHandlers.clear()
        docStartScriptsRegistered = false
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val allOrigins = setOf("*")
        runCatching {
            // Browser compat shim runs on every page (including CF verification) before <head> JS
            docStartHandlers += WebViewCompat.addDocumentStartJavaScript(webView, BROWSER_COMPAT_SHIM_JS, allOrigins)
            if (!autoCloseWhenCloudflarePassed) {
                docStartHandlers += WebViewCompat.addDocumentStartJavaScript(webView, SMART_SHIELD_JS, allOrigins)
                docStartHandlers += WebViewCompat.addDocumentStartJavaScript(webView, AD_CLEAN_JS, allOrigins)
                docStartHandlers += WebViewCompat.addDocumentStartJavaScript(webView, STREAM_HOOK_JS, allOrigins)
                docStartHandlers += WebViewCompat.addDocumentStartJavaScript(webView, PLAY_TRACKER_JS, allOrigins)
            }
            docStartScriptsRegistered = true
        }.onFailure {
            docStartHandlers.forEach { h -> runCatching { h.remove() } }
            docStartHandlers.clear()
            docStartScriptsRegistered = false
        }
    }

    private fun installServiceWorkerAdFilter() {
        activeSwActivity = WeakReference(this)
        runCatching {
            ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    val act = activeSwActivity?.get() ?: return null
                    val u = request.url.toString()
                    val host = request.url.host ?: return null
                    if (act.isCloudflareInfra(u)) return null
                    if (AdBlocker.matches(host, act.whitelistDomains)) return null
                    if (act.isMediaRequest(request)) return null
                    if (AdBlocker.matches(host, act.blockedDomains) ||
                        AdBlocker.matchesPattern(request, act.currentPageHost()) ||
                        act.isKnownAdNetworkRequest(u, host, false)
                    ) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return null
                }
            })
        }
    }

    private fun installDownloadHandler() {
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            if (url.isNullOrBlank() || !url.startsWith("http", ignoreCase = true)) return@setDownloadListener
            if (isAdOrBlockedMediaUrl(url) || PromoGuard.isDonationUrl(url)) return@setDownloadListener
            val low = url.lowercase()
            val mimeLow = mimeType?.lowercase().orEmpty()
            val isStream = mimeLow.startsWith("video/") || mimeLow.contains("mpegurl") ||
                mimeLow.contains("dash+xml") || VIDEO_URL_RE.containsMatchIn(low)
            if (isStream) {
                val hdrs = buildMap {
                    pageUrl?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
                    userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                }
                addConfirmedVideo(
                    url = url,
                    headers = hdrs,
                    isM3u8 = mimeLow.contains("mpegurl") || low.contains(".m3u8"),
                    isMpd = mimeLow.contains("dash+xml") || low.contains(".mpd"),
                    sizeBytes = contentLength,
                )
                playVideo()
                return@setDownloadListener
            }
            val fileName = runCatching {
                URLUtil.guessFileName(url, contentDisposition, mimeType)
            }.getOrDefault("download")
            val sizeNote = if (contentLength >= 1024L * 1024L) {
                " (${contentLength / (1024L * 1024L)} MB)"
            } else if (contentLength >= 1024L) {
                " (${contentLength / 1024L} KB)"
            } else ""
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this@WebViewActivity)
                    .setTitle(I18n.t("Download file?"))
                    .setMessage("$fileName$sizeNote")
                    .setPositiveButton(I18n.t("Download")) { _, _ ->
                        enqueueSystemDownload(url, fileName, userAgent, mimeType)
                    }
                    .setNegativeButton(I18n.t("Cancel"), null)
                    .show()
            }
        }
    }

    private fun enqueueSystemDownload(
        url: String,
        fileName: String,
        userAgent: String?,
        mimeType: String?,
    ) {
        runCatching {
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription(urlHost(url))
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                val ua = userAgent?.takeIf { it.isNotBlank() } ?: effectiveUaFor(desktopSiteMode)
                addRequestHeader("User-Agent", ua)
                pageUrl?.takeIf { it.isNotBlank() }?.let { addRequestHeader("Referer", it) }
                runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { addRequestHeader("Cookie", it) }
                runCatching {
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }.onFailure {
                    setDestinationInExternalFilesDir(
                        this@WebViewActivity,
                        Environment.DIRECTORY_DOWNLOADS,
                        fileName,
                    )
                }
            }
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            Toast.makeText(this, I18n.t("Downloading $fileName…"), Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, I18n.t("Download failed to start"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleNonHttpScheme(request: WebResourceRequest): Boolean {
        val rawUrl = request.url.toString()
        val scheme = request.url.scheme?.lowercase().orEmpty()
        if (scheme == "http" || scheme == "https") return false
        if (scheme == "about" || scheme == "javascript" || scheme == "blob" || scheme == "data") {
            return false
        }
        if (scheme == "intent") {
            runCatching {
                val parsed = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
                val fallback = parsed.getStringExtra("browser_fallback_url")
                if (!fallback.isNullOrBlank() && fallback.startsWith("http", ignoreCase = true)) {
                    val fbHost = normalizedHost(fallback).orEmpty()
                    if (!PromoGuard.isDonationUrl(fallback) && !isSilentAdRedirect(fallback, fbHost)) {
                        val cur = currentPageHost()
                        if (cur == null || isSameSite(fbHost, cur) || !redirectProtection) {
                            runOnUiThread { runCatching { webView.loadUrl(fallback) } }
                        } else if (request.hasGesture()) {
                            askRedirectPermission(fallback, fbHost)
                        }
                    }
                    return true
                }
                val pkg = parsed.`package`.orEmpty().lowercase()
                // Never let ad scripts silently hijack into Play Store
                if (pkg == "com.android.vending" || pkg.contains("ad")) return true
                if (request.hasGesture() && !redirectProtection) {
                    parsed.addCategory(Intent.CATEGORY_BROWSABLE)
                    parsed.component = null
                    parsed.selector = null
                    startActivity(parsed)
                }
            }
            return true
        }
        if (scheme == "mailto" || scheme == "tel" || scheme == "sms" || scheme == "magnet") {
            if (request.hasGesture()) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
            }
            return true
        }
        // Swallow unknown custom schemes cleanly instead of showing ERR_UNKNOWN_URL_SCHEME
        return true
    }

    private fun maybeOfferExternalOAuth(url: String?) {
        val u = url ?: return
        val host = normalizedHost(u) ?: return
        if (host != "accounts.google.com") return
        if (oauthPromptedHost == host) return
        if (!u.contains("oauth", true) && !u.contains("signin", true) && !u.contains("ServiceLogin", true)) return
        oauthPromptedHost = host
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            AlertDialog.Builder(this@WebViewActivity)
                .setTitle(I18n.t("Google Sign-In"))
                .setMessage(
                    I18n.t("Google often blocks sign-in inside in-app WebViews. If it shows an error, open this login in your external browser.")
                )
                .setPositiveButton(I18n.t("Open in browser")) { _, _ ->
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
                }
                .setNegativeButton(I18n.t("Stay here"), null)
                .show()
        }
    }

    private fun applyDesktopUaForUrl(rawUrl: String?, reloadIfChanged: Boolean = false) {
        val wantDesktop = desktopSiteMode || isDesktopHostSaved(rawUrl)
        val prevDesktop = desktopSiteMode
        desktopSiteMode = wantDesktop
        val targetUa = effectiveUaFor(wantDesktop)
        val uaChanged = webView.settings.userAgentString != targetUa || prevDesktop != wantDesktop
        applyBrowserIdentity(webView, wantDesktop)
        popupChild?.let { runCatching { applyBrowserIdentity(it, wantDesktop) } }
        applyDesktopScale()
        if (reloadIfChanged && uaChanged) {
            webView.reload()
        }
    }

    private fun applyDesktopScale() {
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        webView.settings.textZoom = 100
        // Keep WebView at native MATCH_PARENT bounds (scale 1:1) so Chromium paints
        // 100% of the screen height all the way to the bottom when scrolling.
        val lp = (webView.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
            lp.height != ViewGroup.LayoutParams.MATCH_PARENT
        ) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            webView.layoutParams = lp
        }
        webView.pivotX = 0f
        webView.pivotY = 0f
        webView.scaleX = 1f
        webView.scaleY = 1f

        webView.setInitialScale(0)
        if (desktopSiteMode) {
            runCatching { webView.evaluateJavascript(DESKTOP_VIEWPORT_JS, null) }
            zoomOutDesktopToFit()
        } else {
            runCatching { webView.evaluateJavascript(DESKTOP_VIEWPORT_CLEANUP_JS, null) }
        }
    }

    private fun zoomOutDesktopToFit(force: Boolean = false) {
        val isPortrait = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_PORTRAIT
        if (!desktopSiteMode || !isPortrait) return
        if (userManuallyZoomed && !force) return
        fun performZoomOut() {
            if (!desktopSiteMode || isFinishing || isDestroyed) return
            if (userManuallyZoomed && !force) return
            val nowPortrait = resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_PORTRAIT
            if (!nowPortrait) return
            var steps = 0
            while (steps < 12 && webView.canZoomOut()) {
                if (!webView.zoomOut()) break
                steps++
            }
        }
        webView.post { performZoomOut() }
        webView.postDelayed({ performZoomOut() }, 250L)
    }

    /** Popup allow/block hosts for this view (Settings → Privacy & Browsing → WebView safety). */
    @Volatile
    private var popupAllowHosts: Set<String> = emptySet()
    @Volatile
    private var popupBlockHosts: Set<String> = emptySet()

    /** Last popup URL/host the page tried to open (for the ⋯ "block this ad" offer). */
    @Volatile
    private var lastPopupUrl: String? = null
    @Volatile
    private var lastPopupHost: String? = null

    private fun isPopupHostAllowed(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase()
        if (popupAllowHosts.contains(h)) return true
        return popupAllowPrefs.getStringSet("hosts", emptySet()).orEmpty()
            .contains(h)
    }

    private fun isPopupHostBlocked(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        return popupBlockHosts.contains(host.lowercase())
    }

    private fun rememberPopupHost(host: String) {
        val norm = host.lowercase()
        val allow = popupAllowPrefs.getStringSet("hosts", emptySet()).orEmpty()
            .toMutableSet()
        if (allow.add(norm)) {
            popupAllowPrefs.edit().putStringSet("hosts", allow).apply()
        }
        popupAllowHosts = popupAllowHosts + norm
        popupBlockHosts = popupBlockHosts - norm
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            runCatching {
                val cur = app.store.webviewPopupAllow().toMutableSet()
                if (cur.add(norm)) app.store.setWebviewPopupAllow(cur.toList())
                val blk = app.store.webviewPopupBlock().toMutableSet()
                if (blk.remove(norm)) app.store.setWebviewPopupBlock(blk.toList())
            }
        }
    }

    /** "Block always": popups from this host are dropped silently, never asked again. */
    private fun rememberPopupBlocked(host: String) {
        val norm = host.lowercase()
        popupBlockHosts = popupBlockHosts + norm
        popupAllowHosts = popupAllowHosts - norm
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            runCatching {
                val cur = app.store.webviewPopupBlock().toMutableSet()
                if (cur.add(norm)) app.store.setWebviewPopupBlock(cur.toList())
                val allow = app.store.webviewPopupAllow().toMutableSet()
                if (allow.remove(norm)) app.store.setWebviewPopupAllow(allow.toList())
            }
        }
        val prefsAllow = popupAllowPrefs.getStringSet("hosts", emptySet()).orEmpty().toMutableSet()
        if (prefsAllow.remove(norm)) popupAllowPrefs.edit().putStringSet("hosts", prefsAllow).apply()
    }

    private fun askPopupPermission(url: String, host: String?, onAllow: (String) -> Unit) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val label = host ?: url
            val dlg = AlertDialog.Builder(this@WebViewActivity)
                .setTitle(I18n.t("Open this popup?"))
                .setMessage(
                    I18n.t("This page tried to open a popup:") + "\n" + label
                )
                .create()
            dlg.setView(choiceBox(
                I18n.t("Allow once") to { onAllow(url) },
                (I18n.t("Always allow") + (if (!host.isNullOrBlank()) " $host" else "")) to {
                    if (!host.isNullOrBlank()) {
                        rememberPopupHost(host)
                        Toast.makeText(
                            this@WebViewActivity,
                            "Popups from $host will always open — change it in Settings → Privacy & Browsing",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    onAllow(url)
                },
                (I18n.t("Block always") + (if (!host.isNullOrBlank()) " $host" else "")) to {
                    if (!host.isNullOrBlank()) {
                        rememberPopupBlocked(host)
                        Toast.makeText(
                            this@WebViewActivity,
                            "Popups from $host will always be blocked — change it in Settings → Privacy & Browsing",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                I18n.t("Cancel") to { },
            ) { dlg.dismiss() })
            dlg.show()
        }
    }

    private fun choiceBox(vararg options: Pair<String, () -> Unit>, onPick: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, dp(4), pad, pad)
        }
        for ((text, action) in options) {
            box.addView(Button(this).apply {
                this.text = text
                setOnClickListener { onPick(); action() }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        return box
    }

    /** When the last choice dialog (popup or redirect) was shown for a URL, by
     *  URL: asking twice for one tap — once from shouldOverrideUrlLoading and
     *  once from the request backup — would stack two dialogs. */
    @Volatile
    private var lastChoiceAt = 0L
    @Volatile
    private var lastChoiceUrl: String? = null

    private fun choiceDue(url: String): Boolean {
        val now = System.currentTimeMillis()
        if (url == lastChoiceUrl && now - lastChoiceAt < 5_000L) return false
        lastChoiceUrl = url
        lastChoiceAt = now
        return true
    }

    private fun askRedirectPermission(url: String, host: String?) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (!choiceDue(url)) return@runOnUiThread
            rememberBlockedRedirect(url)
            val label = host ?: url
            val dlg = AlertDialog.Builder(this@WebViewActivity)
                .setTitle(I18n.t("Open this link?"))
                .setMessage(
                    I18n.t("This page tried to open a link:") + "\n" + label
                )
                .create()
            dlg.setView(choiceBox(
                I18n.t("Allow once") to {
                    runCatching { webView.loadUrl(url) }
                },
                (I18n.t("Always allow") + (if (!host.isNullOrBlank()) " $host" else "")) to {
                    allowRedirectTo(url, host)
                },
                (I18n.t("Block always") + (if (!host.isNullOrBlank()) " $host" else "")) to {
                    if (!host.isNullOrBlank()) blockHostForever(host)
                },
                I18n.t("Cancel") to { },
            ) { dlg.dismiss() })
            dlg.show()
        }
    }

    private fun allowRedirectTo(url: String, host: String?) {
        val entry = host?.takeIf { it.isNotBlank() } ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            val current = runCatching { app.store.webviewRedirectAllow() }.getOrDefault(emptyList())
            val next = (current + entry).distinct()
            runCatching { app.store.setWebviewRedirectAllow(next) }
            runOnUiThread {
                allowedRedirectHosts = allowedRedirectHosts + entry
                Toast.makeText(
                    this@WebViewActivity,
                    "Allowed redirect to $entry",
                    Toast.LENGTH_SHORT,
                ).show()
                runCatching { webView.loadUrl(url) }
            }
        }
    }

    private fun blockHostForever(host: String) {
        val norm = AdBlocker.normalizeDomain(host.trim().trimEnd('.').lowercase())
        if (norm.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            runCatching {
                val cur = app.store.adBlock()
                if (cur.none { AdBlocker.normalizeDomain(it) == norm }) {
                    runCatching { app.store.setAdBlock((cur + norm).distinct()) }
                }
                val blk = app.store.webviewPopupBlock().toMutableSet()
                if (blk.add(norm)) app.store.setWebviewPopupBlock(blk.toList())
                val allow = app.store.webviewPopupAllow().toMutableSet()
                if (allow.remove(norm)) app.store.setWebviewPopupAllow(allow.toList())
            }
            val (blocked, white) = runCatching {
                AdBlocker.resolve(app, app.store.adLists(), app.store.adBlock(), app.store.adWhite())
            }.getOrDefault(blockedDomains to whitelistDomains)
            blockedDomains = blocked
            whitelistDomains = white
            popupBlockHosts = popupBlockHosts + norm
            popupAllowHosts = popupAllowHosts - norm
            runOnUiThread {
                Toast.makeText(
                    this@WebViewActivity,
                    "Blocked $host — ads and popups from it will not load. Revert in Settings → Privacy.",
                    Toast.LENGTH_LONG,
                ).show()
                runCatching { webView.reload() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Never allow a window title bar — the app draws no header anywhere.
        window.requestFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK
        showSystemBars()

        val startUrl = intent.getStringExtra("url") ?: "https://www.google.com"
        this.startUrl = startUrl
        pageTitle = intent.getStringExtra("title").orEmpty().ifBlank { startUrl }
        autoCloseWhenCloudflarePassed = intent.getBooleanExtra("autoCloseWhenCloudflarePassed", false)
        verifyHost = intent.getStringExtra("verifyHost")
        verifyAllowRedirects = intent.getBooleanExtra("verifyAllowRedirects", false)
        addonConfig = intent.getBooleanExtra("stremioConfig", false)
        providerId = intent.getStringExtra("providerId")
        renderRestarts = intent.getIntExtra("renderRestarts", 0)
        val forceTranslate = intent.getBooleanExtra("translate", false)
        // Record every open (and why) so a "the site opened by itself" report
        // can be traced in Settings › Logs & diagnostics.
        com.hikari.app.data.Logs.log(
            "WebView",
            "open \"$startUrl\" (title=\"$pageTitle\", verifyHost=${verifyHost ?: "-"}, " +
                "autoClose=$autoCloseWhenCloudflarePassed, provider=${providerId ?: "-"}, " +
                "addonConfig=$addonConfig)"
        )

        if (PromoGuard.isDonationUrl(startUrl)) {
            com.hikari.app.data.Logs.log("WebView", "refused donation page $startUrl")
            Toast.makeText(this, "Blocked a donation page", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
        }

        videoChip = TextView(this).apply {
            text = I18n.t("\uD83C\uDFAF Grab")
            visibility = if (autoCloseWhenCloudflarePassed) View.GONE else View.VISIBLE
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 13f
            minHeight = dp(40)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xD91E2433.toInt())
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), 0x55FFFFFF)
            }
            setPadding(dp(16), dp(9), dp(16), dp(9))
            elevation = dp(5).toFloat()
            isClickable = true
            isLongClickable = true
            setOnClickListener { playVideo() }
            setOnLongClickListener {
                if (captureArmed) {
                    disarmManualCapture(showToast = true)
                } else {
                    armManualCapture()
                }
                true
            }
        }

        webView = try {
            WebView(this)
        } catch (t: Throwable) {
            com.hikari.app.data.Logs.log(
                "WebView",
                "this device has no usable WebView ($t) — cannot open $startUrl",
            )
            Toast.makeText(
                this,
                I18n.t("This device has no web browser (WebView), so this page can't be opened"),
                Toast.LENGTH_LONG,
            ).show()
            finish()
            return
        }
        webView.addJavascriptInterface(HikariJsBridge(), "HikariBridge")
        webView.setOnTouchListener { _, ev ->
            if (ev.pointerCount >= 2) {
                userManuallyZoomed = true
            }
            false
        }

        val togglePill = TextView(this).apply {
            text = I18n.t("\u22EF")
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(40)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xB31A1A1A.toInt())
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), 0x44FFFFFF)
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            elevation = dp(4).toFloat()
            isClickable = true
            setOnClickListener { showMenu(it) }
        }

        val content = FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(
                togglePill,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = dp(8)
                    rightMargin = dp(10)
                }
            )
            addView(
                videoChip,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply {
                    bottomMargin = dp(24)
                    rightMargin = dp(12)
                }
            )
        }

        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)))
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            if (customView != null) {
                v.setPadding(0, 0, 0, 0)
            } else {
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        setContentView(rootView)
        androidx.core.view.ViewCompat.requestApplyInsets(rootView)
        contentFrame = (rootView.getChildAt(1) as? FrameLayout)?.apply {
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                    applyDesktopScale()
                }
            }
        }
        mouseMode = com.hikari.app.tv.MouseMode.enabled
        if (mouseMode) showCursor(center = true)
        val pillLp = togglePill.layoutParams as FrameLayout.LayoutParams
        var pillDownX = 0f
        var pillDownY = 0f
        var pillStartRight = 0
        var pillStartTop = 0
        var pillDragging = false
        val pillTouchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        togglePill.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    pillDownX = e.rawX
                    pillDownY = e.rawY
                    pillStartRight = pillLp.rightMargin
                    pillStartTop = pillLp.topMargin
                    pillDragging = false
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - pillDownX
                    val dy = e.rawY - pillDownY
                    if (!pillDragging &&
                        (kotlin.math.abs(dx) > pillTouchSlop || kotlin.math.abs(dy) > pillTouchSlop)
                    ) {
                        pillDragging = true
                    }
                    if (pillDragging) {
                        val maxRight = (content.width - v.width).coerceAtLeast(0)
                        val maxTop = (content.height - v.height).coerceAtLeast(0)
                        pillLp.rightMargin = (pillStartRight - dx.toInt()).coerceIn(0, maxRight)
                        pillLp.topMargin = (pillStartTop + dy.toInt()).coerceIn(0, maxTop)
                        v.layoutParams = pillLp
                    }
                    pillDragging
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (pillDragging) {
                        pillDragging = false
                        true
                    } else {
                        v.performClick()
                        false
                    }
                }
                else -> false
            }
        }

        val chipLp = videoChip.layoutParams as FrameLayout.LayoutParams
        var chipDownX = 0f
        var chipDownY = 0f
        var chipStartRight = 0
        var chipStartBottom = 0
        var chipDragging = false
        var chipLongPressed = false
        val chipLongPressRunnable = Runnable {
            if (!chipDragging) {
                chipLongPressed = true
                videoChip.performLongClick()
            }
        }
        videoChip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    chipDownX = e.rawX
                    chipDownY = e.rawY
                    chipStartRight = chipLp.rightMargin
                    chipStartBottom = chipLp.bottomMargin
                    chipDragging = false
                    chipLongPressed = false
                    verifyHandler.postDelayed(
                        chipLongPressRunnable,
                        android.view.ViewConfiguration.getLongPressTimeout().toLong(),
                    )
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - chipDownX
                    val dy = e.rawY - chipDownY
                    if (!chipDragging &&
                        (kotlin.math.abs(dx) > pillTouchSlop || kotlin.math.abs(dy) > pillTouchSlop)
                    ) {
                        chipDragging = true
                        verifyHandler.removeCallbacks(chipLongPressRunnable)
                    }
                    if (chipDragging) {
                        val maxRight = (content.width - v.width).coerceAtLeast(0)
                        val maxBottom = (content.height - v.height).coerceAtLeast(0)
                        chipLp.rightMargin = (chipStartRight - dx.toInt()).coerceIn(0, maxRight)
                        chipLp.bottomMargin = (chipStartBottom - dy.toInt()).coerceIn(0, maxBottom)
                        v.layoutParams = chipLp
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    verifyHandler.removeCallbacks(chipLongPressRunnable)
                    if (chipDragging) {
                        chipDragging = false
                    } else if (!chipLongPressed) {
                        v.performClick()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    verifyHandler.removeCallbacks(chipLongPressRunnable)
                    chipDragging = false
                    chipLongPressed = false
                    true
                }
                else -> false
            }
        }

        // Load the user's ad-blocking config (hosts lists are cached on disk;
        // lists the user never downloaded get fetched lazily here). Blocking
        // applies to WebView requests only — the ExoPlayer is untouched.
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            // Safety toggles from Settings.
            redirectProtection = app.store.webviewRedirect()
            popupProtection = app.store.webviewPopup()
            allowedRedirectHosts = app.store.webviewRedirectAllow().toSet() +
                com.hikari.app.data.RedirectAllow.now()
            popupAllowHosts = runCatching { app.store.webviewPopupAllow() }.getOrDefault(emptyList())
                .map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotBlank() }.toSet()
            popupBlockHosts = runCatching { app.store.webviewPopupBlock() }.getOrDefault(emptyList())
                .map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotBlank() }.toSet()
            runCatching {
                val legacy = getSharedPreferences("webview_popup_allow", MODE_PRIVATE)
                    .getStringSet("hosts", emptySet()).orEmpty()
                    .map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotBlank() }.toSet()
                if (legacy.isNotEmpty() && popupAllowHosts.isEmpty() && popupBlockHosts.isEmpty()) {
                    popupAllowHosts = legacy
                    app.store.setWebviewPopupAllow(legacy.toList())
                } else if (legacy.isNotEmpty()) {
                    val merged = (popupAllowHosts + legacy) - popupBlockHosts
                    if (merged != popupAllowHosts) {
                        popupAllowHosts = merged
                        app.store.setWebviewPopupAllow(merged.toList())
                    }
                }
            }
            val enabled = app.store.adEnabled()
            if (enabled) {
                val lists = app.store.adLists()
                for (l in lists) {
                    // Lazy first download of any list the user added but never
                    // updated from Settings.
                    if (AdBlocker.loadCached(l.url, app).isEmpty()) {
                        runCatching { AdBlocker.download(l.url, app) }
                    }
                }
                val (blocked, white) = AdBlocker.resolve(app, lists, app.store.adBlock(), app.store.adWhite())
                blockedDomains = blocked
                whitelistDomains = white
            } else {
                blockedDomains = emptySet()
                whitelistDomains = emptySet()
            }
            // Userscripts (Tampermonkey-style, WebView only). Loaded here so
            // they're ready before the first page finishes; if the page already
            // started loading, inject the document-start scripts for it now.
            // pageUrl is read INSTEAD of webView.url: reading WebView state off
            // the main thread crashes (checkThread) — this coroutine runs on IO.
            UserscriptManager.reload(app)
            val startUrlNow = pageUrl
            if (startUrlNow != null) {
                val inject = UserscriptManager.scriptsFor(startUrlNow, atStart = true)
                if (inject.isNotEmpty()) {
                    runOnUiThread {
                        for (js in inject) runCatching { webView.evaluateJavascript(js, null) }
                    }
                }
            }
            // Persisted element-block selectors, applied by ELEMENT_BLOCK_JS on
            // every page load (see injectElementBlocker). The app-level cache
            // (HikariApp.elementBlocks) is already synced from disk at startup,
            // so blocks are ready BEFORE the first page loads — this is what
            // previously made them look "reset" after closing and reopening the
            // WebView (the async store read was racing the first onPageFinished).
            // The store re-read below is a safety net for a cold-start race; once
            // it lands we re-inject so an already-finished page still gets its
            // blocks applied.
            blockedSelectors.clear()
            blockedSelectors += app.elementBlocks
            runCatching { blockedSelectors += app.store.elementBlocks() }
            runOnUiThread { injectElementBlocker(webView) }
            translateEnabled = forceTranslate ||
                (providerId != null && providerId in app.store.translateProviders())
            if (translateEnabled) {
                runOnUiThread { runCatching { webView.evaluateJavascript(TRANSLATE_JS, null) } }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    webView.canGoBack() -> webView.goBack()
                    else -> finish()
                }
            }
        })

        setupWebView(startUrl)
    }

    @Suppress("DEPRECATION")
    private fun setupWebView(startUrl: String) {
        val ws = webView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.databaseEnabled = true
        ws.setSupportMultipleWindows(true)
        ws.javaScriptCanOpenWindowsAutomatically = true
        ws.allowFileAccess = true
        ws.allowContentAccess = true
        ws.allowFileAccessFromFileURLs = false
        ws.allowUniversalAccessFromFileURLs = false
        ws.setGeolocationEnabled(false)
        ws.setSupportZoom(true)
        ws.builtInZoomControls = true
        ws.displayZoomControls = false
        ws.loadWithOverviewMode = true
        ws.useWideViewPort = true
        ws.mediaPlaybackRequiresUserGesture = false
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        ws.cacheMode = WebSettings.LOAD_DEFAULT
        ws.offscreenPreRaster = true

        // Apply saved Desktop mode + matching Client Hints BEFORE the very first request
        desktopSiteMode = isDesktopHostSaved(startUrl)
        applyBrowserIdentity(webView, desktopSiteMode)
        registerDocumentStartScripts()
        installServiceWorkerAdFilter()
        installDownloadHandler()

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.setWebViewClient(object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest
            ): Boolean {
                if (addonConfig) {
                    val install = addonInstallUrl(request.url.toString())
                    if (install != null) {
                        finishWithManifest(install)
                        return true
                    }
                }
                if (handleNonHttpScheme(request)) return true
                if (PromoGuard.isDonationUrl(request.url.toString())) {
                    showBlockedToast("Blocked a donation page")
                    return true
                }
                if (!verifyAllowRedirects && !addonConfig) {
                    if (autoCloseWhenCloudflarePassed && request.isForMainFrame &&
                        !isVerifyAllowed(request.url.toString())
                    ) {
                        showBlockedToast(blockedRedirectToast(request.url))
                        rememberBlockedRedirect(request.url.toString())
                        return true
                    }
                    if (redirectProtection && request.isForMainFrame) {
                        val host = request.url.host
                        val cur = currentPageHost()
                        if (host != null && cur != null && host != cur &&
                            !AdBlocker.matches(host, whitelistDomains) &&
                            !isRedirectAllowed(request.url.toString()) &&
                            !isSameSite(host, cur)
                        ) {
                            val reqUrl = request.url.toString()
                            if (isSilentAdRedirect(reqUrl, host)) {
                                rememberBlockedRedirect(reqUrl)
                                return true
                            }
                            if (request.hasGesture()) {
                                askRedirectPermission(reqUrl, host)
                            } else {
                                showBlockedToast(blockedRedirectToast(request.url))
                                rememberBlockedRedirect(reqUrl)
                            }
                            return true
                        }
                    }
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val u = request.url.toString()
                val host = request.url.host ?: ""
                if (isCloudflareInfra(u)) return null
                if (request.isForMainFrame && PromoGuard.isDonationUrl(u)) {
                    showBlockedToast("Blocked a donation page")
                    return WebResourceResponse(
                        "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                    )
                }
                if (host.isNotBlank()) {
                    // Whitelist wins first — a site the user unblocked keeps
                    // all its subdomains usable.
                    if (AdBlocker.matches(host, whitelistDomains)) {
                        return null
                    }
                    if (AdBlocker.matches(host, blockedDomains)) {
                        if (!isMediaRequest(request)) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                    }
                    if (!isMediaRequest(request) &&
                        (AdBlocker.matchesPattern(request, currentPageHost()) ||
                            isKnownAdNetworkRequest(u, host, request.isForMainFrame))
                    ) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                if (!autoCloseWhenCloudflarePassed && !request.isForMainFrame) {
                    if (looksLikeSubtitleUrl(u, request.requestHeaders)) {
                        addCapturedSubtitle(u, guessSubtitleLang(u))
                    } else if (!isAdOrBlockedMediaUrl(u) &&
                        (VIDEO_URL_RE.containsMatchIn(u) || looksLikeCandidateStream(request, u))
                    ) {
                        maybeAddVideo(u, request.requestHeaders)
                    }
                }
                if (!verifyAllowRedirects) {
                    // Cloudflare-verification mode: never let a redirect land on a
                    // foreign page while the view is just passing a challenge.
                    if (autoCloseWhenCloudflarePassed && request.isForMainFrame &&
                        !isVerifyAllowed(u)
                    ) {
                        showBlockedToast(blockedRedirectToast(request.url))
                        rememberBlockedRedirect(u)
                        return WebResourceResponse(
                            "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    // Redirect protection: never let an ad hijack navigate the main
                    // frame away to a foreign domain (the twinrdengine.com-class
                    // redirects). Same-site pages, subdomains, whitelisted hosts and
                    // user-allowed redirect hosts still navigate normally; turning
                    // the toggle off disables this entirely.
                    if (redirectProtection && request.isForMainFrame) {
                        val host = request.url.host
                        val cur = currentPageHost()
                        if (host != null && cur != null && host != cur &&
                            !AdBlocker.matches(host, whitelistDomains) &&
                            !isRedirectAllowed(u) &&
                            !isSameSite(host, cur)
                        ) {
                            if (isSilentAdRedirect(u, host)) {
                                rememberBlockedRedirect(u)
                            } else if (request.hasGesture()) {
                                askRedirectPermission(u, host)
                            } else {
                                showBlockedToast(blockedRedirectToast(request.url))
                                rememberBlockedRedirect(u)
                            }
                            return WebResourceResponse(
                                "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                            )
                        }
                    }
                }
                return null
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                if (desktopSiteMode) {
                    runCatching { view?.evaluateJavascript(DESKTOP_VIEWPORT_JS, null) }
                    zoomOutDesktopToFit()
                }
                if (!docStartScriptsRegistered) {
                    runCatching { view?.evaluateJavascript(BROWSER_COMPAT_SHIM_JS, null) }
                    if (!autoCloseWhenCloudflarePassed && !isSiteAdWhitelisted(url)) {
                        runCatching { view?.evaluateJavascript(SMART_SHIELD_JS, null) }
                        runCatching { view?.evaluateJavascript(AD_CLEAN_JS, null) }
                    }
                }
            }

            override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
                super.onScaleChanged(view, oldScale, newScale)
                if (!desktopSiteMode) return
                val isPortrait = resources.configuration.orientation ==
                    android.content.res.Configuration.ORIENTATION_PORTRAIT
                if (!isPortrait) return
                val widthPx = (contentFrame?.width ?: view?.width ?: 0).toFloat()
                if (widthPx <= 0f) return
                val fitScale = widthPx / 980f
                if (newScale > fitScale * 1.15f && !userManuallyZoomed) {
                    zoomOutDesktopToFit()
                } else if (newScale <= fitScale * 1.15f) {
                    userManuallyZoomed = false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                pageUrl = url
                userManuallyZoomed = false
                videoPlaying = false
                val savedForHost = isDesktopHostSaved(url)
                if (savedForHost != desktopSiteMode) {
                    desktopSiteMode = savedForHost
                    applyBrowserIdentity(webView, desktopSiteMode)
                    applyDesktopScale()
                }
                clearCapturedMedia(keepArmed = false)
                detectedSeason = 0
                detectedEpisode = 0
                updateEpisodeFromUrl(url)
                autoLaunched = false
                if (desktopSiteMode) {
                    runCatching { view?.evaluateJavascript(DESKTOP_VIEWPORT_JS, null) }
                }
                if (!docStartScriptsRegistered) {
                    runCatching { view?.evaluateJavascript(BROWSER_COMPAT_SHIM_JS, null) }
                    if (!autoCloseWhenCloudflarePassed) {
                        if (!isSiteAdWhitelisted(url)) {
                            runCatching { view?.evaluateJavascript(SMART_SHIELD_JS, null) }
                            runCatching { view?.evaluateJavascript(AD_CLEAN_JS, null) }
                        }
                        runCatching { view?.evaluateJavascript(STREAM_HOOK_JS, null) }
                        runCatching { view?.evaluateJavascript(PLAY_TRACKER_JS, null) }
                    }
                }
                scanHandler.removeCallbacksAndMessages(null)
                progressBar.visibility = View.VISIBLE
                blockedToastShown = false
                lastBlockedRedirectUrl = null
                lastBlockedRedirectHost = null
                if (UserscriptManager.isLoaded() && url != null) {
                    for (js in UserscriptManager.scriptsFor(url, atStart = true)) {
                        runCatching { view?.evaluateJavascript(js, null) }
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                pageUrl = url
                progressBar.visibility = View.GONE
                popupChild?.let { runCatching { it.destroy() } }
                popupChild = null
                maybeOfferExternalOAuth(url)
                if (UserscriptManager.isLoaded() && url != null) {
                    for (js in UserscriptManager.scriptsFor(url, atStart = false)) {
                        runCatching { view?.evaluateJavascript(js, null) }
                    }
                }
                if (desktopSiteMode) {
                    view?.evaluateJavascript(DESKTOP_VIEWPORT_JS, null)
                    zoomOutDesktopToFit()
                }
                if (!docStartScriptsRegistered) {
                    view?.evaluateJavascript(BROWSER_COMPAT_SHIM_JS, null)
                    if (!autoCloseWhenCloudflarePassed && !isSiteAdWhitelisted(url)) {
                        view?.evaluateJavascript(SMART_SHIELD_JS, null)
                        view?.evaluateJavascript(AD_CLEAN_JS, null)
                    }
                }
                if (!isSiteAdWhitelisted(url)) {
                    view?.evaluateJavascript(PROMO_CLEAN_JS, null)
                }
                if (autoCloseWhenCloudflarePassed) {
                    videoChip.visibility = View.GONE
                    if (translateEnabled) view?.evaluateJavascript(TRANSLATE_JS, null)
                    injectElementBlocker(view)
                    pollCloudflarePass()
                    return
                }
                if (!docStartScriptsRegistered) {
                    view?.evaluateJavascript(STREAM_HOOK_JS, null)
                    view?.evaluateJavascript(PLAY_TRACKER_JS, null)
                }
                view?.evaluateJavascript(VIDEO_POLYFILL_JS, null)
                view?.evaluateJavascript(STUCK_MONITOR_JS, null)
                updateVideoChipUi()
                if (translateEnabled) view?.evaluateJavascript(TRANSLATE_JS, null)
                injectElementBlocker(view)
                // Single lightweight post-load scan (replaces the old 2.5s infinite polling loop;
                // active video/subtitle/playback state is now event-driven via PLAY_TRACKER_JS & STREAM_HOOK_JS).
                scanRunnable?.let { scanHandler.removeCallbacks(it) }
                val r = Runnable {
                    if (isFinishing || isDestroyed) return@Runnable
                    updateEpisodeFromUrl(pageUrl ?: webView.url)
                    webView.evaluateJavascript(SUBTITLE_SCAN_JS) { subRes ->
                        extractSubtitlePairs(subRes).forEach { (sUrl, sLang) ->
                            addCapturedSubtitle(sUrl, sLang)
                        }
                    }
                    if (!captureArmed) {
                        webView.evaluateJavascript(VIDEO_SCAN_JS) { res ->
                            for (u in extractUrls(res)) maybeAddVideo(u)
                        }
                    }
                }
                runCatching { view?.evaluateJavascript(CLIENT_ERROR_GUARD_JS, null) }
                scanRunnable = r
                scanHandler.postDelayed(r, 1200)
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                if (autoCloseWhenCloudflarePassed) {
                    verifyDone = true
                    runCatching { finish() }
                    return true
                }
                if (renderRestarts >= MAX_RENDER_RESTARTS) {
                    runCatching { finish() }
                    return true
                }
                renderRestarts++
                runCatching {
                    finish()
                    startActivity(Intent(intent).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra("renderRestarts", renderRestarts)
                    })
                }
                return true
            }
        })

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val resources = request.resources ?: run {
                    runCatching { request.deny() }
                    return
                }
                // Auto-grant Widevine / EME DRM so OTT sites (Hotstar, Disney+, Prime, Zee5, etc.) play cleanly
                if (resources.size == 1 && resources[0] == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID) {
                    runCatching { request.grant(resources) }
                    return
                }
                val drmRes = resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                val sensitive = resources.filter {
                    it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                }
                if (sensitive.isEmpty()) {
                    runCatching {
                        if (drmRes.isNotEmpty()) request.grant(drmRes.toTypedArray()) else request.deny()
                    }
                    return
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        runCatching { request.deny() }
                        return@runOnUiThread
                    }
                    val host = request.origin?.host ?: currentPageHost() ?: "This site"
                    val what = sensitive.joinToString(" & ") {
                        if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) "Camera" else "Microphone"
                    }
                    AlertDialog.Builder(this@WebViewActivity)
                        .setTitle(I18n.t("Allow $what?"))
                        .setMessage(I18n.t("$host wants to access your $what."))
                        .setPositiveButton(I18n.t("Allow")) { _, _ ->
                            runCatching { request.grant((drmRes + sensitive).toTypedArray()) }
                        }
                        .setNegativeButton(I18n.t("Deny")) { _, _ ->
                            runCatching {
                                if (drmRes.isNotEmpty()) request.grant(drmRes.toTypedArray()) else request.deny()
                            }
                        }
                        .setOnCancelListener {
                            runCatching {
                                if (drmRes.isNotEmpty()) request.grant(drmRes.toTypedArray()) else request.deny()
                            }
                        }
                        .show()
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                if (autoCloseWhenCloudflarePassed) return false
                if (popupProtection && !isUserGesture && !addonConfig) {
                    showBlockedToast("Blocked popup")
                    return false
                }
                if (videoPlaying) {
                    showBlockedToast("Blocked popup during playback")
                    return false
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val child = WebView(this@WebViewActivity).apply {
                    setBackgroundColor(0xFF000000.toInt())
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccessFromFileURLs = false
                    settings.allowUniversalAccessFromFileURLs = false
                    applyBrowserIdentity(this, desktopSiteMode)
                    runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
                    webViewClient = object : WebViewClient() {
                        private var relayed = false

                        private fun relay(url: String?) {
                            if (relayed || url.isNullOrBlank()) return
                            relayed = true
                            runCatching {
                                lastPopupUrl = url
                                lastPopupHost = runCatching { java.net.URI(url).host }
                                    .getOrNull()?.trim()?.trimEnd('.')?.lowercase()
                            }
                            if (addonConfig) {
                                addonInstallUrl(url)?.let { finishWithManifest(it) }
                                return
                            }
                            // A popup to a donation page is an ad-style popup
                            // with a cause: never relayed into the main view.
                            if (PromoGuard.isDonationUrl(url)) {
                                showBlockedToast("Blocked a donation page")
                                return
                            }
                            if (popupProtection && !addonConfig) {
                                val ph = runCatching { java.net.URI(url).host }
                                    .getOrNull()?.trim()?.trimEnd('.').orEmpty()
                                if (ph.isNotEmpty() &&
                                    !AdBlocker.matches(ph, whitelistDomains) &&
                                    AdBlocker.matchesPatternUrl(url, currentPageHost())
                                ) {
                                    showBlockedToast("Blocked ad popup")
                                    return
                                }
                            }
                            if (popupProtection && !addonConfig) {
                                val host = runCatching { java.net.URI(url).host }.getOrNull()
                                val cur = currentPageHost()
                                if (!host.isNullOrBlank() && isPopupHostBlocked(host)) {
                                    showBlockedToast("Blocked popup from $host")
                                    return
                                }
                                if (host == null || cur == null ||
                                    (host != cur && !AdBlocker.matches(host, whitelistDomains) && !isSameSite(host, cur))
                                ) {
                                    if (isPopupHostAllowed(host)) {
                                        runOnUiThread { webView.loadUrl(url) }
                                    } else {
                                        askPopupPermission(url, host) { allowed ->
                                            runOnUiThread { webView.loadUrl(allowed) }
                                        }
                                    }
                                    return
                                }
                            }
                            runOnUiThread { webView.loadUrl(url) }
                        }

                        override fun shouldOverrideUrlLoading(
                            v: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            relay(request?.url?.toString())
                            return true
                        }

                        override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                            relay(url)
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            // The throwaway popup renderer died — reclaim it and
                            // keep the browsing activity (and the app) alive.
                            runCatching { if (popupChild === view) popupChild = null }
                            runCatching { view?.destroy() }
                            return true
                        }
                    }
                }
                popupChild = child
                transport.webView = child
                resultMsg?.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileChooserCallback = filePathCallback
                val intent = runCatching { fileChooserParams?.createIntent() }.getOrNull()
                return if (intent != null) {
                    try {
                        startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                        true
                    } catch (e: Exception) {
                        fileChooserCallback = null
                        false
                    }
                } else {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onShowCustomView(
                view: View?,
                callback: CustomViewCallback?
            ) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                view?.let { v ->
                    rootView.addView(
                        v,
                        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    )
                }
                videoChip.visibility = View.GONE
                hideSystemBars()
                androidx.core.view.ViewCompat.requestApplyInsets(rootView)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }

        webView.loadUrl(startUrl)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_CHOOSER_REQUEST) return
        val cb = fileChooserCallback ?: return
        fileChooserCallback = null
        if (resultCode == RESULT_OK && data != null) {
            val results = if (data.clipData != null) {
                (0 until data.clipData!!.itemCount).mapNotNull { data.clipData!!.getItemAt(it).uri }
            } else {
                data.data?.let { listOf(it) }.orEmpty()
            }
            cb.onReceiveValue(results.toTypedArray())
        } else {
            cb.onReceiveValue(null)
        }
    }

    private fun hideCustomView() {
        customView?.let { v -> rootView.removeView(v) }
        customView = null
        customViewCallback?.let { runCatching { it.onCustomViewHidden() } }
        customViewCallback = null
        showSystemBars()
        updateVideoChipUi()
        androidx.core.view.ViewCompat.requestApplyInsets(rootView)
    }

    // The ⋯ pill opens this tiny menu — the app draws NO header bar, so the
    // site's own header/search stay fully visible.
    private fun showMenu(anchor: View) {
        val menu = android.widget.PopupMenu(this, anchor, Gravity.END)
        menu.menu.add(0, 1, 0, "\u2190 Back")
        menu.menu.add(0, 2, 0, "\u2192 Forward")
        menu.menu.add(0, 3, 0, "\u21BB Reload")
        menu.menu.add(0, 4, 0, "\u2302 Go to app home")
        menu.menu.add(0, 5, 0, "\u25B6 Video grabber / Open in player")
        menu.menu.add(
            0, 16, 1,
            if (captureArmed) "\u2716 Cancel next-Play grab" else "\uD83C\uDFAF Arm grabber (next Play)",
        )
        menu.menu.add(0, 6, 0, "Open in browser")
        val blockedHost = lastBlockedRedirectHost
        if (blockedHost != null && blockedHost.isNotBlank()) {
            menu.menu.add(0, 11, 6, "✔ Allow redirect to $blockedHost")
        }
        val adHost = (lastPopupHost?.takeIf { it.isNotBlank() }
            ?: lastBlockedRedirectHost?.takeIf { it.isNotBlank() })
            ?.trim()?.trimEnd('.')?.lowercase()
        val curHost = currentPageHost()?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        if (!adHost.isNullOrBlank() && adHost != curHost) {
            menu.menu.add(0, 14, 6, "⛔ Block this ad site ($adHost)")
        }
        menu.menu.add(0, 7, 7, "\u2298 Element blocker")
        menu.menu.add(0, 8, 8, "\u21A9 Undo last block")
        menu.menu.add(0, 9, 9, "\u2715 Clear all blocks")
        if (translateEnabled) menu.menu.add(0, 10, 10, "\u2716 Translation off")
        menu.menu.add(0, 12, 12, if (mouseMode) "\u2716 Mouse cursor off" else "\u2316 Mouse cursor on")
        menu.menu.add(0, 15, 13, if (desktopSiteMode) "\u2716 Desktop site off" else "\uD83D\uDDA5 Desktop site")
        val menuHost = currentPageHost()?.trim()?.trimEnd('.').orEmpty()
        if (menuHost.isNotBlank()) {
            val siteOpen = AdBlocker.matches(menuHost, whitelistDomains)
            menu.menu.add(
                0, 13, 11,
                if (siteOpen) "\u2714 Ads allowed on $menuHost — tap to block"
                else "\u2298 Allow ads on $menuHost",
            )
        }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> if (webView.canGoBack()) webView.goBack()
                2 -> if (webView.canGoForward()) webView.goForward()
                3 -> webView.reload()
                4 -> {
                    // Leave the site view and jump the app back to its Home tab
                    // (NOT the website's home page — AppRoot watches this).
                    HikariApp.instance.homeTabRequest.value += 1
                    finish()
                }
                5 -> playVideo()
                6 -> runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl ?: webView.url)))
                }
                7 -> enableElementBlocker()
                8 -> undoLastBlock()
                9 -> clearAllBlocks()
                10 -> {
                    // Per-extension auto-translate off (menu is only offered
                    // while a translation is active on this page).
                    translateEnabled = false
                    val pid = providerId
                    if (pid != null) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            runCatching { com.hikari.app.data.Translator.enable(pid, false) }
                        }
                    }
                    Toast.makeText(this, I18n.t("Translation off"), Toast.LENGTH_SHORT).show()
                }
                11 -> allowBlockedRedirect()
                12 -> toggleMouse()
                13 -> toggleSiteAdblock()
                14 -> blockAdSite()
                15 -> toggleDesktopSite()
                16 -> if (captureArmed) disarmManualCapture(showToast = true) else armManualCapture()
            }
            true
        }
        menu.show()
    }

    private fun blockAdSite() {
        val host = (lastPopupHost?.takeIf { it.isNotBlank() }
            ?: lastBlockedRedirectHost?.takeIf { it.isNotBlank() })
            ?.trim()?.trimEnd('.')?.lowercase()
        if (host.isNullOrBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            val norm = AdBlocker.normalizeDomain(host)
            runCatching {
                val cur = app.store.adBlock()
                if (cur.none { AdBlocker.normalizeDomain(it) == norm }) {
                    runCatching { app.store.setAdBlock((cur + norm).distinct()) }
                }
                val blk = app.store.webviewPopupBlock().toMutableSet()
                if (blk.add(norm)) app.store.setWebviewPopupBlock(blk.toList())
                val allow = app.store.webviewPopupAllow().toMutableSet()
                if (allow.remove(norm)) app.store.setWebviewPopupAllow(allow.toList())
            }
            val (blocked, white) = runCatching {
                AdBlocker.resolve(app, app.store.adLists(), app.store.adBlock(), app.store.adWhite())
            }.getOrDefault(blockedDomains to whitelistDomains)
            blockedDomains = blocked
            whitelistDomains = white
            popupBlockHosts = popupBlockHosts + norm
            popupAllowHosts = popupAllowHosts - norm
            runOnUiThread {
                Toast.makeText(
                    this@WebViewActivity,
                    "Blocked $host — ads and popups from it will not load. Revert in Settings → Privacy.",
                    Toast.LENGTH_LONG,
                ).show()
                webView.reload()
            }
        }
    }

    private fun toggleSiteAdblock() {
        val host = currentPageHost()?.trim()?.trimEnd('.')?.lowercase()
        if (host.isNullOrBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            val norm = AdBlocker.normalizeDomain(host)
            val cur = app.store.adWhite()
            val has = cur.any { AdBlocker.normalizeDomain(it) == norm }
            val next = if (has) cur.filterNot { AdBlocker.normalizeDomain(it) == norm }
            else cur + norm
            runCatching { app.store.setAdWhite(next) }
            whitelistDomains =
                next.map { AdBlocker.normalizeDomain(it) }.filter { it.isNotBlank() }.toSet()
            runOnUiThread {
                Toast.makeText(
                    this@WebViewActivity,
                    if (has) "Blocking ads on $host" else "Ads allowed on $host",
                    Toast.LENGTH_SHORT,
                ).show()
                webView.reload()
            }
        }
    }

    private fun toggleDesktopSite() {
        val nextState = !desktopSiteMode
        desktopSiteMode = nextState
        userManuallyZoomed = false
        val activeUrl = pageUrl ?: webView.url ?: startUrl
        val hostLabel = normalizedHost(activeUrl)
        setDesktopHostSaved(activeUrl, nextState)
        applyBrowserIdentity(webView, nextState)
        applyDesktopScale()
        popupChild?.let { runCatching { applyBrowserIdentity(it, nextState) } }
        val msg = if (nextState) {
            if (hostLabel != null) "Desktop site ON for $hostLabel (remembered)"
            else I18n.t("Desktop site ON")
        } else {
            if (hostLabel != null) "Desktop site OFF for $hostLabel"
            else I18n.t("Desktop site OFF")
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        webView.reload()
    }

    private fun toggleMouse() {
        mouseMode = !mouseMode
        com.hikari.app.tv.MouseMode.enabled = mouseMode
        if (mouseMode) {
            showCursor(center = true)
            Toast.makeText(this, I18n.t("Mouse on — arrows move the ring, OK taps the page"), Toast.LENGTH_SHORT).show()
        } else {
            hideCursor()
        }
    }

    private fun cursorStep(): Int = dp(44)

    private fun showCursor(center: Boolean) {
        val frame = contentFrame ?: return
        hideCursor()
        val ring = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setStroke(dp(3), 0xFFFF5252.toInt())
            setColor(android.graphics.Color.TRANSPARENT)
        }
        val size = dp(52)
        val v = View(this).apply { background = ring }
        if (center) {
            cursorX = (frame.width / 2f).takeIf { it > 0 } ?: dp(400).toFloat()
            cursorY = (frame.height / 3f).takeIf { it > 0 } ?: dp(400).toFloat()
        }
        cursorX = cursorX.coerceIn(0f, (frame.width - size).coerceAtLeast(0).toFloat())
        cursorY = cursorY.coerceIn(0f, (frame.height - size).coerceAtLeast(0).toFloat())
        frame.addView(v, FrameLayout.LayoutParams(size, size).apply {
            leftMargin = cursorX.toInt()
            topMargin = cursorY.toInt()
        })
        cursorView = v
    }

    private fun hideCursor() {
        cursorView?.let { runCatching { contentFrame?.removeView(it) } }
        cursorView = null
    }

    private fun moveCursor(dx: Int, dy: Int) {
        val frame = contentFrame ?: return
        val v = cursorView ?: run { showCursor(center = true); return }
        val size = dp(52)
        cursorX = (cursorX + dx * cursorStep()).coerceIn(0f, (frame.width - size).coerceAtLeast(0).toFloat())
        cursorY = (cursorY + dy * cursorStep()).coerceIn(0f, (frame.height - size).coerceAtLeast(0).toFloat())
        (v.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.leftMargin = cursorX.toInt()
            lp.topMargin = cursorY.toInt()
            v.layoutParams = lp
        }
    }

    private fun tapCursor() {
        val v = cursorView ?: return
        val size = dp(52) / 2f
        val x = cursorX + size
        val y = cursorY + size
        val down = android.os.SystemClock.uptimeMillis()
        val downEv = android.view.MotionEvent.obtain(down, down, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
        val upEv = android.view.MotionEvent.obtain(down, down + 90, android.view.MotionEvent.ACTION_UP, x, y, 0)
        runCatching { webView.dispatchTouchEvent(downEv) }
        runCatching { webView.dispatchTouchEvent(upEv) }
        downEv.recycle()
        upEv.recycle()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (mouseMode && event.action == android.view.KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_UP -> { moveCursor(0, -1); return true }
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { moveCursor(0, 1); return true }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { moveCursor(-1, 0); return true }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { moveCursor(1, 0); return true }
                android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                android.view.KeyEvent.KEYCODE_ENTER,
                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> { tapCursor(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun allowBlockedRedirect() {
        val url = lastBlockedRedirectUrl ?: return
        // The list names HOSTS or words; a link with no host (a data:/blob:
        // navigation, a bare path) has nothing that can be expressed on it.
        val entry = lastBlockedRedirectHost?.takeIf { it.isNotBlank() } ?: return
        lastBlockedRedirectUrl = null
        lastBlockedRedirectHost = null
        lifecycleScope.launch(Dispatchers.IO) {
            val app = applicationContext as HikariApp
            val current = runCatching { app.store.webviewRedirectAllow() }.getOrDefault(emptyList())
            val next = (current + entry).distinct()
            runCatching { app.store.setWebviewRedirectAllow(next) }
            runOnUiThread {
                allowedRedirectHosts = allowedRedirectHosts + entry
                Toast.makeText(
                    this@WebViewActivity,
                    "Allowed redirect to $entry",
                    Toast.LENGTH_SHORT,
                ).show()
                runCatching { webView.loadUrl(url) }
            }
        }
    }

    // ---- Element blocker ----

    private fun enableElementBlocker() {
        // Toggle: ON selects (red highlight), a 2nd tap on the same element
        // blocks it; OFF clears the highlight. Reads the state back so the
        // toast always matches reality.
        webView.evaluateJavascript(
            "(window.__hikariBlockerToggle?window.__hikariBlockerToggle():null);" +
                "(window.__hikariBlockerActive?'true':'false')"
        ) { res ->
            val active = res?.trim()?.trim('"') == "true"
            Toast.makeText(
                this@WebViewActivity,
                if (active) I18n.t("Blocker ON — tap an element to select it, tap it again to block")
                else I18n.t("Element blocker OFF"),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun undoLastBlock() {
        lifecycleScope.launch(Dispatchers.IO) {
            val sel = runCatching { (applicationContext as HikariApp).store.removeLastElementBlock() }
                .getOrNull()
            runOnUiThread {
                if (sel == null) {
                    Toast.makeText(this@WebViewActivity, I18n.t("Nothing to undo"), Toast.LENGTH_SHORT).show()
                } else {
                    blockedSelectors.remove(sel)
                    (applicationContext as HikariApp).elementBlocks = blockedSelectors.toList()
                    webView.evaluateJavascript(
                        "window.__hikariRestoreSelector?window.__hikariRestoreSelector(" +
                            jsString(sel) + "):null",
                        null
                    )
                    Toast.makeText(this@WebViewActivity, I18n.t("Last block reverted"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun clearAllBlocks() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { (applicationContext as HikariApp).store.clearElementBlocks() }
            runOnUiThread {
                blockedSelectors.clear()
                (applicationContext as HikariApp).elementBlocks = emptyList()
                webView.evaluateJavascript(
                    "window.__hikariRestoreAll?window.__hikariRestoreAll():null",
                    null
                )
                Toast.makeText(this@WebViewActivity, I18n.t("All element blocks cleared"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** A JS string literal (for embedding a selector into evaluateJavascript). */
    private fun jsString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun fetchTranslation(text: String): String {
        if (text.isBlank()) return text
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx" +
            "&sl=auto&tl=en&dt=t&q=" + java.net.URLEncoder.encode(text, "UTF-8")
        return try {
            val body = Http.get(url).use { it.body?.string() } ?: return text
            JSONArray(body).optJSONArray(0)?.optJSONArray(0)?.optString(0) ?: text
        } catch (e: Exception) {
            text
        }
    }

    /** Injects the blocker script + the persisted selectors into the page. */
    private fun injectElementBlocker(view: WebView?) {
        if (autoCloseWhenCloudflarePassed) return
        view?.evaluateJavascript(ELEMENT_BLOCK_JS, null)
        val arr = JSONArray().apply { blockedSelectors.forEach { put(it) } }
        view?.evaluateJavascript(
            "window.__hikariBlocks=" + arr.toString() +
                ";window.__hikariHideAll&&window.__hikariHideAll();",
            null
        )
    }

    /** Host of the page currently shown (or being loaded). */
    private fun currentPageHost(): String? = runCatching {
        java.net.URI(pageUrl ?: webView.url).host
    }.getOrNull()

    /** Same host or one being a subdomain of the other (registrable-domain-ish). */
    private fun isSameSite(host: String, current: String): Boolean =
        host == current || host.endsWith("." + current) || current.endsWith("." + host)

    private fun isCloudflareInfra(url: String?): Boolean {
        if (url == null) return false
        if (url.contains("/cdn-cgi/")) return true
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "challenges.cloudflare.com" || host.endsWith(".challenges.cloudflare.com") ||
            host == "cloudflare.com" || host.endsWith(".cloudflare.com") ||
            host == "cloudflareinsights.com" || host.endsWith(".cloudflareinsights.com")
    }

    /** In Cloudflare-verification mode ONLY the challenge may be shown: the
     *  site we started on plus Cloudflare's own challenge infra. Anything else
     *  (ad-hijack redirects, parked/redirect pages, trackers) is blocked —
     *  the auto-opened view must never land on a random site. */
    private fun isVerifyAllowed(url: String?): Boolean {
        if (url == null) return false
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
        if (isRedirectAllowed(url)) return true
        val orig = runCatching { java.net.URI(startUrl).host?.lowercase() }.getOrNull() ?: return true
        if (host == orig) return true
        return host == "challenges.cloudflare.com" || host.endsWith(".challenges.cloudflare.com") ||
            host == "cloudflare.com" || host.endsWith(".cloudflare.com") ||
            host == "cloudflareinsights.com" || host.endsWith(".cloudflareinsights.com")
    }

    /** One toast per page so ad spam doesn't toast-spam the user. Thread-safe:
     *  shouldInterceptRequest runs on a WebView background thread (no Looper),
     *  so the Toast itself must be posted to the main looper. */
    private fun showBlockedToast(msg: String) {
        if (blockedToastShown) return
        blockedToastShown = true
        verifyHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun addonInstallUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return null
        val lower = url.lowercase()
        if (lower.startsWith("stremio://")) {
            val rest = url.substring("stremio://".length)
            val decoded = runCatching { java.net.URLDecoder.decode(rest, "UTF-8") }
                .getOrDefault(rest)
            val absolute =
                if (decoded.startsWith("http://") || decoded.startsWith("https://")) decoded
                else "https://" + decoded
            return manifestUrlOf(absolute)
        }
        if ((lower.startsWith("http://") || lower.startsWith("https://")) &&
            lower.substringBefore('?').endsWith("/manifest.json")
        ) {
            return url
        }
        return null
    }

    /** A manifest URL for [url], adding `/manifest.json` when it names a base. */
    private fun manifestUrlOf(url: String): String =
        if (url.substringBefore('?').endsWith("/manifest.json")) url
        else url.substringBefore('?').trimEnd('/') + "/manifest.json"

    /** The addon's config page handed back an install URL: give it to the caller
     *  (the Extensions screen installs/replaces the addon) and close. */
    private fun finishWithManifest(url: String) {
        com.hikari.app.data.Logs.log("WebView", "addon config page returned $url")
        setResult(RESULT_OK, Intent().putExtra("manifestUrl", url))
        finish()
    }

    private fun pollCloudflarePass() {
        verifyHandler.removeCallbacksAndMessages(null)
        val r = object : Runnable {
            override fun run() {
                if (!autoCloseWhenCloudflarePassed || verifyDone) return
                val v = webView
                if (v == null) return
                v.evaluateJavascript(
                    "(function(){" +
                        "var t=(document.title||'').toLowerCase();" +
                        "var h=location.href.toLowerCase();" +
                        "var b=document.body?document.body.innerText.slice(0,3000).toLowerCase():'';" +
                        "var chal=(t.indexOf('just a moment')>=0||t.indexOf('attention required')>=0||" +
                        "h.indexOf('cdn-cgi/challenge')>=0||h.indexOf('challenge-platform')>=0||" +
                        "b.indexOf('verify you are human')>=0||b.indexOf('performing security verification')>=0||" +
                        "b.indexOf('checking your browser')>=0||b.indexOf('cf-chl')>=0||" +
                        "b.indexOf('turnstile')>=0);" +
                        "var block=(t.indexOf('you have been blocked')>=0||t.indexOf('access denied')>=0||" +
                        "h.indexOf('cf-error')>=0||b.indexOf('you have been blocked')>=0||" +
                        "b.indexOf('access denied')>=0||b.indexOf('request blocked')>=0||" +
                        "b.indexOf('cf-error-details')>=0);" +
                        "return chal?1:(block?2:0);" +
                        "})();"
                ) { res ->
                    when (res?.trim()?.trim('"')) {
                        "1" -> {
                            challengeSeen = true
                            blockedCount = 0
                            noChallengePolls = 0
                        }
                        "2" -> {
                            blockedCount++
                            noChallengePolls = 0
                            if (blockedCount >= 3) {
                                verifyDone = true
                                finish()
                            }
                        }
                        else -> if (challengeSeen) {
                            // Challenge present → gone = verification complete.
                            verifyDone = true
                            finish()
                        } else {
                            // No challenge ever appeared and no hard block — the
                            // page loaded as ordinary content (e.g. the SVG
                            // namespace page a URL scanner mistook for a stream).
                            // The verify view has nothing to do; close it instead
                            // of lingering on screen forever.
                            noChallengePolls++
                            if (noChallengePolls >= VERIFY_NO_CHALLENGE_POLLS) {
                                verifyDone = true
                                finish()
                            }
                        }
                    }
                    if (!verifyDone && autoCloseWhenCloudflarePassed) {
                        verifyHandler.postDelayed(this, 1200)
                    }
                }
            }
        }
        verifyRunnable = r
        verifyHandler.postDelayed(r, 1200)
    }

    private fun showSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            show(WindowInsetsCompat.Type.systemBars())
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        if (customView != null) hideSystemBars() else showSystemBars()
        // Pair with onPause's media stop: a WebView left paused never runs its
        // scripts again, which would freeze the page for the rest of the session.
        runCatching { webView.onResume() }
        runCatching { popupChild?.onResume() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            if (customView != null) hideSystemBars() else showSystemBars()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        userManuallyZoomed = false
        applyDesktopScale()
    }

    private fun clearCapturedMedia(keepArmed: Boolean) {
        synchronized(captureLock) {
            capturedStreams.clear()
            capturedSubtitles.clear()
        }
        probedUrls.clear()
        activePlayback = null
        lastMainPlayAtMs = 0L
        if (!keepArmed) {
            armedDisarmRunnable?.let { verifyHandler.removeCallbacks(it) }
            armedDisarmRunnable = null
            captureArmed = false
            captureArmedAtMs = 0L
            armedGroupKey = null
            armedLockUntilMs = 0L
        }
        updateVideoChipUi()
    }

    private fun armManualCapture() {
        if (autoCloseWhenCloudflarePassed) return
        clearCapturedMedia(keepArmed = false)
        captureArmed = true
        captureArmedAtMs = System.currentTimeMillis()
        armedGroupKey = null
        armedLockUntilMs = 0L
        updateVideoChipUi()
        Toast.makeText(
            this,
            I18n.t("Grabber armed — tap Play on the video you want"),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun disarmManualCapture(showToast: Boolean) {
        armedDisarmRunnable?.let { verifyHandler.removeCallbacks(it) }
        armedDisarmRunnable = null
        captureArmed = false
        armedGroupKey = null
        armedLockUntilMs = 0L
        updateVideoChipUi()
        if (showToast) {
            Toast.makeText(this, I18n.t("Manual grabber cancelled"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun scheduleArmedAutoDisarm() {
        armedDisarmRunnable?.let { verifyHandler.removeCallbacks(it) }
        val task = Runnable {
            armedDisarmRunnable = null
            if (!captureArmed) return@Runnable
            captureArmed = false
            armedLockUntilMs = 0L
            updateVideoChipUi()
        }
        armedDisarmRunnable = task
        verifyHandler.postDelayed(task, ARMED_GRACE_WINDOW_MS)
    }

    private fun updateVideoChipUi() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (autoCloseWhenCloudflarePassed || customView != null) {
                videoChip.visibility = View.GONE
                return@runOnUiThread
            }
            val groups = buildRankedGroups()
            val primaryGroup = groups.firstOrNull { !it.isJunkGroup }
            val primaryCount = primaryGroup?.streams?.size ?: 0
            val totalClean = groups.filterNot { it.isJunkGroup }.sumOf { it.streams.size }
            val totalAll = groups.sumOf { it.streams.size }
            val bgColor: Int
            val label: String
            when {
                captureArmed && primaryCount > 0 -> {
                    bgColor = 0xE62E7D32.toInt()
                    label = "\u25B6 Grab ($primaryCount) \u2713"
                }
                captureArmed -> {
                    bgColor = 0xE6EF6C00.toInt()
                    label = "\uD83C\uDFAF Tap Play on video\u2026"
                }
                primaryCount > 0 -> {
                    bgColor = 0xE63D5AFE.toInt()
                    val subCnt = primaryGroup?.subtitles?.size ?: 0
                    label = if (subCnt > 0) "\u25B6 Grab ($primaryCount \u00B7 ${subCnt} sub)"
                    else "\u25B6 Grab ($primaryCount)"
                }
                totalClean > 0 -> {
                    bgColor = 0xE63D5AFE.toInt()
                    label = "\u25B6 Grab ($totalClean)"
                }
                totalAll > 0 -> {
                    bgColor = 0xD937474F.toInt()
                    label = "\uD83C\uDFAF Grab ($totalAll)"
                }
                else -> {
                    bgColor = 0xCC1E2433.toInt()
                    label = "\uD83C\uDFAF Grab"
                }
            }
            videoChip.text = label
            videoChip.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), 0x55FFFFFF)
            }
            videoChip.visibility = View.VISIBLE
        }
    }

    private fun isSiteAdWhitelisted(url: String?): Boolean {
        val host = normalizedHost(url ?: pageUrl) ?: return false
        return AdBlocker.matches(host, whitelistDomains)
    }

    private fun isKnownAdNetworkRequest(u: String, host: String, isMainFrame: Boolean): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.isBlank() || SAFE_CDN_HOST_RE.containsMatchIn(h)) return false
        val cur = currentPageHost()?.trim()?.trimEnd('.')?.lowercase()
        if (cur != null && AdBlocker.matches(cur, whitelistDomains)) return false
        if (AD_HOST_RE.containsMatchIn(h)) return true
        if (!isMainFrame && (cur == null || !isSameSite(h, cur))) {
            val low = u.lowercase()
            if (AD_SCRIPT_PATH_RE.containsMatchIn(low) || AD_MEDIA_URL_RE.containsMatchIn(low)) {
                return true
            }
        }
        return false
    }

    private fun isSilentAdRedirect(u: String, host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.isBlank()) return false
        if (AdBlocker.matches(h, blockedDomains)) return true
        if (AD_HOST_RE.containsMatchIn(h)) return true
        val low = u.lowercase()
        return AD_MEDIA_URL_RE.containsMatchIn(low) || AD_SCRIPT_PATH_RE.containsMatchIn(low)
    }

    private fun isAdOrBlockedMediaUrl(u: String): Boolean {
        val low = u.lowercase()
        val host = runCatching { java.net.URI(u).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host.isNotBlank() && !AdBlocker.matches(host, whitelistDomains)) {
            if (AD_HOST_RE.containsMatchIn(host)) return true
        }
        return AD_MEDIA_URL_RE.containsMatchIn(low)
    }

    private fun isSuspectedTrailerOrPreview(u: String): Boolean {
        val low = u.lowercase()
        val activeSrc = activePlayback?.takeIf { !it.isLikelyPreview() }?.src
        if (!activeSrc.isNullOrBlank() && activeSrc == u) return false
        return TRAILER_PREVIEW_RE.containsMatchIn(low)
    }

    private fun looksLikeSubtitleUrl(u: String, reqHeaders: Map<String, String>? = null): Boolean {
        if (!u.startsWith("http", ignoreCase = true)) return false
        if (isAdOrBlockedMediaUrl(u)) return false
        val path = u.substringBefore('?').substringBefore('#').lowercase()
        if (SUBTITLE_EXT_RE.containsMatchIn(path)) return true
        val accept = reqHeaders?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
            ?.lowercase().orEmpty()
        return accept.contains("text/vtt") || accept.contains("application/ttml+xml")
    }

    private fun guessSubtitleLang(u: String, hint: String = ""): String {
        val h = hint.trim()
        if (h.isNotBlank() && !h.equals("sub", ignoreCase = true)) return h
        val seg = u.substringBefore('?').substringAfterLast('/').lowercase()
        val m = SUB_LANG_RE.find(seg)
        return m?.groupValues?.getOrNull(1)?.replaceFirstChar { it.uppercase() } ?: "Sub"
    }

    private fun streamGroupKey(url: String): String = runCatching {
        val uri = java.net.URI(url)
        val scheme = (uri.scheme ?: "https").lowercase()
        val host = (uri.host ?: "").lowercase()
        val rawPath = uri.path.orEmpty()
        val dir = rawPath.substringBeforeLast('/', "")
            .replace(GROUP_TAIL_RE, "")
        "$scheme://$host$dir"
    }.getOrElse { url.substringBefore('?').substringBeforeLast('/') }

    private fun inferQualityLabel(url: String, isMaster: Boolean, isM3u8: Boolean, isMpd: Boolean): String {
        val low = url.lowercase()
        if (isMaster) return if (isMpd) "Master \u00B7 DASH" else "Master \u00B7 HLS"
        val res = when {
            Q_4K_RE.containsMatchIn(low) -> "4K"
            Q_1440_RE.containsMatchIn(low) -> "1440p"
            Q_1080_RE.containsMatchIn(low) -> "1080p"
            Q_720_RE.containsMatchIn(low) -> "720p"
            Q_480_RE.containsMatchIn(low) -> "480p"
            Q_360_RE.containsMatchIn(low) -> "360p"
            Q_240_RE.containsMatchIn(low) -> "240p"
            else -> ""
        }
        val kind = when {
            isM3u8 -> "HLS"
            isMpd -> "DASH"
            low.substringBefore('?').endsWith(".mkv") -> "MKV"
            low.substringBefore('?').endsWith(".webm") -> "WebM"
            else -> "MP4"
        }
        return if (res.isNotBlank()) "$res \u00B7 $kind" else kind
    }

    private fun looksLikeCandidateStream(request: WebResourceRequest, u: String): Boolean {
        if (request.isForMainFrame) return false
        if (isAdOrBlockedMediaUrl(u)) return false
        val low = u.lowercase()
        val path = low.substringBefore('?').substringBefore('#')
        if (IGNORED_ASSET_EXT_RE.containsMatchIn(path)) return false
        // Skip raw HLS/DASH media chunks & encryption keys so only playable playlists/files enter the buffer.
        if (SEGMENT_EXT_RE.containsMatchIn(path)) return false
        val h = request.requestHeaders
        val accept = h?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
            ?.lowercase().orEmpty()
        if (accept.contains("video/") || accept.contains("mpegurl") || accept.contains("dash+xml")) {
            return true
        }
        val hasMediaHint = low.contains("m3u8") || low.contains(".mpd") || low.contains(".mp4") ||
            low.contains(".mkv") || low.contains(".webm") || low.contains("master.txt") ||
            low.contains("m3u8-proxy") || low.contains("videoplayback") ||
            low.contains("/hls/") || low.contains("/dash/") || low.contains("index.m3u8") ||
            low.contains("chunklist") || low.contains("playlist.m3u8") || low.contains("manifest.mpd")
        if (hasMediaHint) return true
        if (h?.keys?.any { it.equals("Range", true) } == true &&
            (accept.contains("application/octet-stream") || low.contains("/video") || low.contains("/stream") || low.contains("/media/"))
        ) {
            return true
        }
        return false
    }

    private fun addCapturedSubtitle(url: String, lang: String) {
        if (autoCloseWhenCloudflarePassed) return
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http", ignoreCase = true)) return
        if (isAdOrBlockedMediaUrl(cleanUrl)) return
        val now = System.currentTimeMillis()
        val sub = CapturedSubtitle(
            url = cleanUrl,
            lang = guessSubtitleLang(cleanUrl, lang),
            capturedAtMs = now,
            groupKey = streamGroupKey(cleanUrl),
        )
        synchronized(captureLock) {
            capturedSubtitles[cleanUrl] = sub
            while (capturedSubtitles.size > MAX_CAPTURED_SUBS) {
                val first = capturedSubtitles.keys.firstOrNull() ?: break
                capturedSubtitles.remove(first)
            }
        }
        updateVideoChipUi()
    }

    private fun addConfirmedVideo(
        url: String,
        headers: Map<String, String>? = null,
        isM3u8: Boolean = false,
        isMpd: Boolean = false,
        isMaster: Boolean = false,
        isDrmHint: Boolean = false,
        sizeBytes: Long = -1L,
        qualityLabel: String = "",
    ) {
        if (autoCloseWhenCloudflarePassed) return
        if (!url.startsWith("http", ignoreCase = true)) return
        if (isAdOrBlockedMediaUrl(url)) return
        val now = System.currentTimeMillis()
        val grpKey = streamGroupKey(url)
        val tinyDirect = !isM3u8 && !isMpd && sizeBytes in 1L until MIN_DIRECT_VIDEO_BYTES
        val junk = tinyDirect || isSuspectedTrailerOrPreview(url)

        // In manual Armed mode, ignore junk and lock onto the first real stream group
        // triggered after arming, allowing a short grace window for its qualities + subs.
        if (captureArmed) {
            if (junk) return
            val locked = armedGroupKey
            if (locked == null) {
                armedGroupKey = grpKey
                armedLockUntilMs = now + ARMED_GRACE_WINDOW_MS
                scheduleArmedAutoDisarm()
            } else if (grpKey != locked && now > armedLockUntilMs) {
                return
            }
        }

        val label = qualityLabel.ifBlank { inferQualityLabel(url, isMaster, isM3u8, isMpd) }
        val entry = CapturedStream(
            url = url,
            headers = headers?.let { HashMap(it) } ?: emptyMap(),
            isM3u8 = isM3u8,
            isMpd = isMpd,
            isMaster = isMaster,
            isDrmHint = isDrmHint,
            isSuspectedJunk = junk,
            qualityLabel = label,
            sizeBytes = sizeBytes,
            capturedAtMs = now,
            groupKey = grpKey,
        )
        var changed = false
        synchronized(captureLock) {
            val prev = capturedStreams[url]
            if (prev == null) {
                capturedStreams[url] = entry
                changed = true
                while (capturedStreams.size > MAX_CAPTURED_STREAMS) {
                    val oldest = capturedStreams.entries
                        .sortedBy { if (it.value.isSuspectedJunk) 0L else it.value.capturedAtMs }
                        .firstOrNull()?.key ?: break
                    capturedStreams.remove(oldest)
                }
            } else {
                val merged = prev.copy(
                    headers = if (entry.headers.isNotEmpty()) entry.headers else prev.headers,
                    isM3u8 = prev.isM3u8 || entry.isM3u8,
                    isMpd = prev.isMpd || entry.isMpd,
                    isMaster = prev.isMaster || entry.isMaster,
                    isDrmHint = prev.isDrmHint || entry.isDrmHint,
                    isSuspectedJunk = prev.isSuspectedJunk && entry.isSuspectedJunk,
                    qualityLabel = if (entry.isMaster || prev.qualityLabel.isBlank()) entry.qualityLabel else prev.qualityLabel,
                    sizeBytes = maxOf(prev.sizeBytes, entry.sizeBytes),
                    capturedAtMs = now,
                )
                capturedStreams[url] = merged
                if (merged != prev) changed = true
            }
        }
        if (changed) updateVideoChipUi()
    }

    /** Adds [url] to the captured buffer ONLY after confirming it serves real video. */
    private fun maybeAddVideo(url: String, reqHeaders: Map<String, String>? = null) {
        if (autoCloseWhenCloudflarePassed) return
        if (!url.startsWith("http", ignoreCase = true)) return
        if (isAdOrBlockedMediaUrl(url)) return
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (SEGMENT_EXT_RE.containsMatchIn(path) || IGNORED_ASSET_EXT_RE.containsMatchIn(path)) return
        synchronized(captureLock) {
            if (capturedStreams.containsKey(url)) return
        }
        if (probedUrls.size > MAX_PROBED_URLS) probedUrls.clear()
        if (!probedUrls.add(url)) return
        val capturedHeaders = reqHeaders?.let { HashMap(it) }
        runCatching {
            probeExecutor.execute {
                val probe = probeRealVideo(url, capturedHeaders)
                if (probe != null) {
                    addConfirmedVideo(
                        url = url,
                        headers = capturedHeaders,
                        isM3u8 = probe.isM3u8,
                        isMpd = probe.isMpd,
                        isMaster = probe.isMaster,
                        isDrmHint = probe.isDrmHint,
                        sizeBytes = probe.sizeBytes,
                        qualityLabel = probe.qualityLabel,
                    )
                }
            }
        }
    }

    private fun isMediaRequest(request: WebResourceRequest): Boolean {
        val u = request.url.toString()
        if (isAdOrBlockedMediaUrl(u)) return false
        val h = request.requestHeaders
        if (h?.keys?.any { it.equals("Range", true) } == true) return true
        val accept = h?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
            ?.lowercase().orEmpty()
        if (accept.contains("video/") || accept.contains("application/octet-stream") ||
            accept.contains("mpegurl") || accept.contains("dash+xml")
        ) return true
        val low = u.lowercase()
        return low.contains(".mp4") || low.contains(".m3u8") || low.contains(".mpd") ||
            low.contains(".ts?") || low.contains("videoplayback") || low.contains("/videos/") ||
            low.contains("/media/") || low.contains("phncdn") || low.contains("streamable")
    }

    /** Fetches the first 2 KiB and inspects headers/bytes to confirm real video,
     *  detect master vs variant playlists, total file size, and DRM markers. */
    private fun probeRealVideo(url: String, reqHeaders: Map<String, String>? = null): ProbeResult? {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val ref = reqHeaders?.entries?.firstOrNull { it.key.equals("Referer", true) }?.value
            ?.takeIf { it.isNotBlank() } ?: pageUrl ?: url
        val origin = reqHeaders?.entries?.firstOrNull { it.key.equals("Origin", true) }?.value
            ?.takeIf { it.isNotBlank() }
        val ua = reqHeaders?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value
            ?.takeIf { it.isNotBlank() } ?: (application as HikariApp).effectiveWebViewUa()
        val headers = buildMap {
            put("Range", "bytes=0-2047")
            put("Referer", ref)
            if (origin != null) put("Origin", origin)
            put("User-Agent", ua)
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }
        val r = runCatching { Http.get(url, headers) }.getOrNull() ?: return null
        r.use { resp ->
            if (!resp.isSuccessful) return null
            val ct = resp.header("Content-Type")?.lowercase().orEmpty()
            val contentRange = resp.header("Content-Range").orEmpty()
            val totalSize = contentRange.substringAfter('/', "").trim().toLongOrNull()
                ?: resp.header("Content-Length")?.trim()?.toLongOrNull()
                ?: -1L
            val body = resp.body?.bytes() ?: return null
            val head = String(body, 0, minOf(body.size, 2048), Charsets.ISO_8859_1).trimStart()
            val headLow = head.lowercase()
            val lowUrl = url.lowercase()

            // Sidecar subtitle disguised under a generic endpoint
            if (head.startsWith("WEBVTT") || ct.contains("text/vtt") || ct.contains("application/ttml+xml")) {
                addCapturedSubtitle(url, guessSubtitleLang(url))
                return null
            }

            val isHls = head.startsWith("#EXTM3U") || ct.contains("mpegurl") ||
                head.contains("#EXT-X-STREAM-INF") || head.contains("#EXT-X-TARGETDURATION") ||
                lowUrl.substringBefore('?').endsWith(".m3u8")
            val isDash = !isHls && (ct.contains("application/dash+xml") ||
                headLow.contains("<mpd") || lowUrl.substringBefore('?').endsWith(".mpd"))
            val isDirect = !isHls && !isDash && (ct.contains("video/") ||
                (ct.contains("application/octet-stream") && (looksLikeMp4(body) || looksLikeMkvOrWebm(body))))
            if (!isHls && !isDash && !isDirect) return null

            val isMaster = when {
                isHls -> head.contains("#EXT-X-STREAM-INF", ignoreCase = true) ||
                    lowUrl.contains("master.m3u8") || lowUrl.contains("playlist.m3u8")
                isDash -> true
                else -> false
            }
            val isDrm = DRM_HINT_RE.containsMatchIn(headLow) || DRM_URL_HINT_RE.containsMatchIn(lowUrl)
            val qLabel = inferQualityLabel(url, isMaster, isHls, isDash)
            return ProbeResult(
                isM3u8 = isHls,
                isMpd = isDash,
                isMaster = isMaster,
                isDrmHint = isDrm,
                sizeBytes = totalSize,
                qualityLabel = qLabel,
            )
        }
    }

    private fun looksLikeMkvOrWebm(b: ByteArray): Boolean {
        if (b.size < 4) return false
        // EBML header for Matroska (.mkv) / WebM: 1A 45 DF A3
        return b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() && b[2] == 0xDF.toByte() && b[3] == 0xA3.toByte()
    }

    private fun looksLikeMp4(b: ByteArray): Boolean {
        if (b.size < 12) return false
        // MP4 boxes start with a size then "ftyp" / "moov" / "mdat" / "styp"
        return b.size >= 12 &&
            ((b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() && b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()) ||
                (b[4] == 'm'.code.toByte() && b[5] == 'o'.code.toByte() && b[6] == 'o'.code.toByte() && b[7] == 'v'.code.toByte()) ||
                (b[4] == 'm'.code.toByte() && b[5] == 'd'.code.toByte() && b[6] == 'a'.code.toByte() && b[7] == 't'.code.toByte()))
    }

    private fun buildRankedGroups(): List<VideoGroup> {
        val streamsCopy: List<CapturedStream>
        val subsCopy: List<CapturedSubtitle>
        synchronized(captureLock) {
            streamsCopy = capturedStreams.values.toList()
            subsCopy = capturedSubtitles.values.toList()
        }
        if (streamsCopy.isEmpty()) return emptyList()

        val pb = activePlayback
        val playTs = lastMainPlayAtMs
        val activeSrc = pb?.src.orEmpty()
        val activeGroup = if (activeSrc.startsWith("http", true)) streamGroupKey(activeSrc) else ""
        val lockedKey = armedGroupKey

        val byGroup = streamsCopy.groupBy { it.groupKey }
        val out = ArrayList<VideoGroup>(byGroup.size)
        for ((gKey, members) in byGroup) {
            val sortedMembers = members.sortedWith(
                compareByDescending<CapturedStream> { if (it.isMaster) 1 else 0 }
                    .thenByDescending { if (it.isM3u8 || it.isMpd) 1 else 0 }
                    .thenByDescending { qualityRank(it.qualityLabel) }
                    .thenByDescending { it.sizeBytes }
                    .thenByDescending { it.capturedAtMs }
            )
            val allJunk = sortedMembers.all { it.isSuspectedJunk }
            val newestAt = sortedMembers.maxOf { it.capturedAtMs }
            val oldestAt = sortedMembers.minOf { it.capturedAtMs }
            var score = 0
            if (!allJunk) score += 200
            if (lockedKey != null && gKey == lockedKey) score += 500
            if (activeGroup.isNotBlank() && gKey == activeGroup) score += 450
            if (activeSrc.startsWith("http", true) && sortedMembers.any { it.url == activeSrc }) score += 500
            if (playTs > 0L) {
                val nearPlay = sortedMembers.any {
                    it.capturedAtMs in (playTs - 5_000L)..(playTs + 10_000L)
                }
                if (nearPlay) score += 320
            }
            if (sortedMembers.any { it.isMaster }) score += 120
            if (sortedMembers.any { it.isM3u8 || it.isMpd }) score += 60
            if (sortedMembers.any { it.sizeBytes >= 15L * 1024L * 1024L }) score += 80
            if (sortedMembers.all { it.isDrmHint }) score -= 90
            score += ((newestAt - oldestAt).coerceAtMost(5_000L) / 1000L).toInt()

            val matchedSubs = subsCopy.filter { sub ->
                sub.groupKey == gKey ||
                    (playTs > 0L && sub.capturedAtMs in (playTs - 6_000L)..(playTs + 15_000L)) ||
                    (kotlin.math.abs(sub.capturedAtMs - newestAt) <= 12_000L)
            }.distinctBy { it.url }

            out.add(
                VideoGroup(
                    groupKey = gKey,
                    streams = sortedMembers,
                    subtitles = matchedSubs,
                    score = score,
                    isJunkGroup = allJunk,
                )
            )
        }
        return out.sortedWith(
            compareBy<VideoGroup> { if (it.isJunkGroup) 1 else 0 }
                .thenByDescending { it.score }
                .thenByDescending { it.streams.maxOf { s -> s.capturedAtMs } }
        )
    }

    private fun qualityRank(label: String): Int = when {
        label.contains("4K", true) || label.contains("2160", true) -> 7
        label.contains("1440", true) -> 6
        label.contains("1080", true) -> 5
        label.contains("720", true) -> 4
        label.contains("480", true) -> 3
        label.contains("360", true) -> 2
        label.contains("240", true) -> 1
        else -> 0
    }

    private fun playVideo() {
        val groups = buildRankedGroups()
        if (groups.isEmpty()) {
            // On-demand scan: active DOM players first, then HTML/Performance fallback only if still empty
            webView.evaluateJavascript(VIDEO_SCAN_JS) { res ->
                val urls = extractUrls(res).filterNot(::isAdOrBlockedMediaUrl)
                if (urls.isNotEmpty()) {
                    urls.forEach { maybeAddVideo(it) }
                    launchPlayer(urls, pageUrl ?: webView.url)
                } else {
                    webView.evaluateJavascript(VIDEO_SCAN_FALLBACK_JS) { fbRes ->
                        val fbUrls = extractUrls(fbRes).filterNot(::isAdOrBlockedMediaUrl)
                        if (fbUrls.isEmpty()) {
                            showEmptyCaptureDialog()
                        } else {
                            launchPlayer(fbUrls, pageUrl ?: webView.url)
                        }
                    }
                }
            }
            return
        }
        showCaptureSheet(groups)
    }

    private fun showEmptyCaptureDialog() {
        val dlg = AlertDialog.Builder(this)
            .setTitle(I18n.t("No active video captured yet"))
            .setMessage(
                I18n.t("Start playing the video on the page, or arm the grabber so it locks onto the next Play tap.")
            )
            .create()
        dlg.setView(
            choiceBox(
                I18n.t("\uD83C\uDFAF Arm grabber for next Play") to { armManualCapture() },
                I18n.t("Cancel") to {},
            ) { dlg.dismiss() }
        )
        dlg.show()
    }

    private fun showCaptureSheet(groups: List<VideoGroup>) {
        val ref = pageUrl ?: webView.url
        val primary = groups.firstOrNull { !it.isJunkGroup } ?: groups.first()
        val others = groups.filter { it !== primary }
        val otherCount = others.sumOf { it.streams.size }

        val dlg = AlertDialog.Builder(this)
            .setTitle(
                if (primary.isJunkGroup) I18n.t("Captured streams")
                else I18n.t("Playing video (${primary.streams.size} link" +
                    (if (primary.streams.size == 1) "" else "s") +
                    (if (primary.subtitles.isNotEmpty()) " \u00B7 ${primary.subtitles.size} sub" else "") + ")")
            )
            .create()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(14)
            setPadding(pad, dp(8), pad, pad)
        }

        // Primary one-tap action: send the active video's master + all its qualities + matched subtitles
        val allActiveLabel = if (primary.streams.size > 1) {
            "\u25B6 Play all qualities (${primary.streams.size})" +
                if (primary.subtitles.isNotEmpty()) " + ${primary.subtitles.size} sub" else ""
        } else {
            "\u25B6 Play ${primary.streams.first().qualityLabel}" +
                if (primary.subtitles.isNotEmpty()) " + ${primary.subtitles.size} sub" else ""
        }
        root.addView(Button(this).apply {
            text = allActiveLabel
            setOnClickListener {
                dlg.dismiss()
                if (captureArmed) disarmManualCapture(showToast = false)
                launchPlayerFromStreams(primary.streams, primary.subtitles, ref)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun addStreamButton(container: LinearLayout, s: CapturedStream, subs: List<CapturedSubtitle>) {
            val host = urlHost(s.url)
            val sizeTag = if (s.sizeBytes >= 1024L * 1024L) {
                " \u00B7 ${s.sizeBytes / (1024L * 1024L)} MB"
            } else ""
            val drmTag = if (s.isDrmHint) " \u00B7 DRM" else ""
            val junkTag = if (s.isSuspectedJunk) " \u00B7 Preview/Trailer" else ""
            container.addView(Button(this).apply {
                text = "${s.qualityLabel}$sizeTag$drmTag$junkTag\n$host"
                textSize = 12f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    dlg.dismiss()
                    if (captureArmed) disarmManualCapture(showToast = false)
                    launchPlayerFromStreams(listOf(s), subs, ref)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Individual quality/variant links for the active video
        if (primary.streams.size > 1) {
            primary.streams.forEach { s -> addStreamButton(root, s, primary.subtitles) }
        }

        // Collapsed bucket for trailers, previews, and other page links
        if (otherCount > 0) {
            val othersBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            others.forEach { grp ->
                grp.streams.forEach { s -> addStreamButton(othersBox, s, grp.subtitles) }
            }
            val toggleOthers = Button(this).apply {
                text = "\u25BE Show other links / trailers ($otherCount)"
                isAllCaps = false
                setOnClickListener {
                    if (othersBox.visibility == View.GONE) {
                        othersBox.visibility = View.VISIBLE
                        text = "\u25B4 Hide other links ($otherCount)"
                    } else {
                        othersBox.visibility = View.GONE
                        text = "\u25BE Show other links / trailers ($otherCount)"
                    }
                }
            }
            root.addView(toggleOthers, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(othersBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Manual arm & clear controls
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        actionsRow.addView(Button(this).apply {
            text = if (captureArmed) I18n.t("Stop arm") else I18n.t("\uD83C\uDFAF Arm next Play")
            isAllCaps = false
            setOnClickListener {
                dlg.dismiss()
                if (captureArmed) disarmManualCapture(showToast = true) else armManualCapture()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionsRow.addView(Button(this).apply {
            text = I18n.t("Clear")
            isAllCaps = false
            setOnClickListener {
                dlg.dismiss()
                clearCapturedMedia(keepArmed = false)
                Toast.makeText(this@WebViewActivity, I18n.t("Cleared captured links"), Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(actionsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = android.widget.ScrollView(this).apply { addView(root) }
        dlg.setView(scroll)
        dlg.show()
    }

    private fun extractUrls(jsonArrayLiteral: String): List<String> {
        val t = jsonArrayLiteral.trim()
        val start = t.indexOf('[')
        val end = t.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        return runCatching {
            val arr = JSONArray(t.substring(start, end + 1))
            (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
        }.getOrDefault(emptyList())
    }

    private fun launchPlayer(urls: List<String>, referer: String?) {
        val unique = urls.distinct().filter { it.startsWith("http", ignoreCase = true) }
        if (unique.isEmpty()) {
            Toast.makeText(this, I18n.t("No playable video found"), Toast.LENGTH_SHORT).show()
            return
        }
        val streams: List<CapturedStream>
        val subs: List<CapturedSubtitle>
        synchronized(captureLock) {
            streams = unique.map { u ->
                capturedStreams[u] ?: CapturedStream(
                    url = u,
                    headers = emptyMap(),
                    isM3u8 = u.contains(".m3u8", true),
                    isMpd = u.contains(".mpd", true),
                    isMaster = u.contains("master.m3u8", true) || u.contains(".mpd", true),
                    isDrmHint = false,
                    isSuspectedJunk = false,
                    qualityLabel = inferQualityLabel(u, false, u.contains(".m3u8", true), u.contains(".mpd", true)),
                    sizeBytes = -1L,
                    capturedAtMs = System.currentTimeMillis(),
                    groupKey = streamGroupKey(u),
                )
            }
            subs = capturedSubtitles.values.toList()
        }
        launchPlayerFromStreams(streams, subs, referer)
    }

    private fun launchPlayerFromStreams(
        streams: List<CapturedStream>,
        subs: List<CapturedSubtitle>,
        referer: String?,
    ) {
        val unique = streams.distinctBy { it.url }.filter { it.url.startsWith("http", ignoreCase = true) }
        if (unique.isEmpty()) {
            Toast.makeText(this, I18n.t("No playable video found"), Toast.LENGTH_SHORT).show()
            return
        }
        val cookie = runCatching {
            unique.firstNotNullOfOrNull { CookieManager.getInstance().getCookie(it.url) }
        }.getOrNull()
        val defaultUa = (application as HikariApp).effectiveWebViewUa()
        val subsArray = JSONArray()
        subs.distinctBy { it.url }.forEach { s ->
            subsArray.put(JSONObject().put("lang", s.lang).put("url", s.url))
        }
        val epSuffix = if (detectedSeason > 0 && detectedEpisode > 0) {
            " \u00B7 S${detectedSeason}E${detectedEpisode}"
        } else if (detectedEpisode > 0) {
            " \u00B7 Ep ${detectedEpisode}"
        } else ""
        val sources = JSONArray()
        unique.forEach { s ->
            val u = s.url
            val reqH = s.headers
            val uRef = reqH.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                ?.takeIf { it.isNotBlank() } ?: referer
            val uOrigin = reqH.entries.firstOrNull { it.key.equals("Origin", true) }?.value
                ?.takeIf { it.isNotBlank() }
                ?: uRef?.let { r -> runCatching { val uri = java.net.URI(r); "${uri.scheme}://${uri.host}" }.getOrNull() }
            val uUa = reqH.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                ?.takeIf { it.isNotBlank() } ?: defaultUa
            val uCookie = runCatching { CookieManager.getInstance().getCookie(u) }.getOrNull() ?: cookie
            val headers = JSONObject()
            if (!uRef.isNullOrBlank()) headers.put("Referer", uRef)
            if (!uOrigin.isNullOrBlank()) headers.put("Origin", uOrigin)
            headers.put("User-Agent", uUa)
            if (!uCookie.isNullOrBlank()) headers.put("Cookie", uCookie)
            val isM3u8 = s.isM3u8 || u.contains(".m3u8", true)
            val isMpd = s.isMpd || u.contains(".mpd", true)
            val drmTag = if (s.isDrmHint) " [DRM]" else ""
            sources.put(
                JSONObject()
                    .put("name", "${s.qualityLabel}$drmTag \u00B7 ${urlHost(u)}$epSuffix")
                    .put("url", u)
                    .put("headers", headers)
                    .put("isM3u8", isM3u8)
                    .put("isMpd", isMpd)
                    .put("subtitles", subsArray)
            )
        }
        val fullTitle = if (detectedSeason > 0 && detectedEpisode > 0 &&
            !pageTitle.contains("S${detectedSeason}E${detectedEpisode}", ignoreCase = true)
        ) {
            "$pageTitle \u00B7 S${detectedSeason}E${detectedEpisode}"
        } else pageTitle
        startActivity(
            Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", fullTitle)
                putExtra("sources", sources.toString())
                if (detectedSeason > 0) putExtra("season", detectedSeason)
                if (detectedEpisode > 0) putExtra("episode", detectedEpisode)
            }
        )
    }

    private fun updateEpisodeFromUrl(rawUrl: String?) {
        val u = rawUrl.orEmpty()
        if (u.isBlank()) return
        Regex("""/watch/(?:tv|series)/[^/]+/(\d+)/(\d+)""", RegexOption.IGNORE_CASE).find(u)?.let { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { detectedSeason = it }
            m.groupValues[2].toIntOrNull()?.takeIf { it > 0 }?.let { detectedEpisode = it }
            return
        }
        Regex("""(?i)[?&/](?:s|season)[=_-]?(\d+)[&/_-]*(?:e|ep|episode)[=_-]?(\d+)""").find(u)?.let { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { detectedSeason = it }
            m.groupValues[2].toIntOrNull()?.takeIf { it > 0 }?.let { detectedEpisode = it }
            return
        }
        Regex("""(?i)(?:episode|ep)[=_-](\d+)""").find(u)?.let { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { detectedEpisode = it }
        }
    }

    private fun extractSubtitlePairs(jsonArrayLiteral: String): List<Pair<String, String>> {
        val t = jsonArrayLiteral.trim()
        val start = t.indexOf('[')
        val end = t.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        return runCatching {
            val arr = JSONArray(t.substring(start, end + 1))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val u = o.optString("url").trim()
                if (!u.startsWith("http", ignoreCase = true)) return@mapNotNull null
                val lang = o.optString("lang").trim().ifBlank { "Sub" }
                u to lang
            }
        }.getOrDefault(emptyList())
    }

    private fun urlHost(u: String): String = runCatching {
        java.net.URI(u).host ?: u.take(48)
    }.getOrDefault(u.take(48))

    private inner class HikariJsBridge {
        private inline fun <T> safe(tag: String, block: () -> T): T? =
            runCatching { block() }.onFailure {
                android.util.Log.w("HikariBridge", "$tag failed (swallowed)", it)
            }.getOrNull()

        @android.webkit.JavascriptInterface
        fun reportClientError(reason: String) {
            safe("reportClientError") {
                if (autoCloseWhenCloudflarePassed) return@safe
                runOnUiThread {
                    safe("reportClientError.ui") {
                        webView.evaluateJavascript(VIDEO_SCAN_JS) { res ->
                            for (u in extractUrls(res)) maybeAddVideo(u)
                        }
                    }
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun reportEpisode(season: Int, episode: Int) {
            safe("reportEpisode") {
                if (season > 0) detectedSeason = season
                if (episode > 0) detectedEpisode = episode
            }
        }

        @android.webkit.JavascriptInterface
        fun isDesktopMode(): Boolean = desktopSiteMode

        @android.webkit.JavascriptInterface
        fun chromeVersion(): String = detectedChromeFullVersion

        @android.webkit.JavascriptInterface
        fun isAdWhitelisted(host: String): Boolean {
            if (autoCloseWhenCloudflarePassed) return true
            val h = host.trim().trimEnd('.').lowercase()
            if (h.isBlank()) return false
            return AdBlocker.matches(h, whitelistDomains)
        }

        @android.webkit.JavascriptInterface
        fun reportPlayback(
            src: String,
            durationSec: Double,
            width: Int,
            height: Int,
            muted: Boolean,
            loop: Boolean,
            autoplay: Boolean,
            playing: Boolean,
        ) {
            safe("reportPlayback") {
                if (autoCloseWhenCloudflarePassed) return@safe
                videoPlaying = playing
                val now = System.currentTimeMillis()
                val snap = PlaybackSnapshot(
                    src = src.trim(),
                    durationSec = durationSec,
                    width = width,
                    height = height,
                    muted = muted,
                    loop = loop,
                    autoplay = autoplay,
                    playing = playing,
                    atMs = now,
                )
                val prev = activePlayback
                val replace = prev == null ||
                    !snap.isLikelyPreview() ||
                    (prev.isLikelyPreview() && snap.durationSec >= prev.durationSec)
                if (replace) {
                    activePlayback = snap
                    if (!snap.isLikelyPreview() && playing) {
                        lastMainPlayAtMs = now
                    }
                }
                if (snap.src.startsWith("http", ignoreCase = true) && !snap.isLikelyPreview()) {
                    maybeAddVideo(snap.src)
                }
                updateVideoChipUi()
            }
        }

        @android.webkit.JavascriptInterface
        fun foundSubtitle(url: String, lang: String) {
            safe("foundSubtitle") {
                if (autoCloseWhenCloudflarePassed || url.isBlank()) return@safe
                addCapturedSubtitle(url, lang)
            }
        }

        @android.webkit.JavascriptInterface
        fun foundVideo(
            url: String,
            referer: String,
            isM3u8: Boolean,
            isMpd: Boolean,
            isMaster: Boolean,
            isDrmHint: Boolean,
        ) {
            safe("foundVideo") {
                if (autoCloseWhenCloudflarePassed || url.isBlank()) return@safe
                if (isAdOrBlockedMediaUrl(url)) return@safe
                val hdrs = if (referer.isNotBlank()) mapOf("Referer" to referer) else null
                addConfirmedVideo(
                    url = url,
                    headers = hdrs,
                    isM3u8 = isM3u8,
                    isMpd = isMpd,
                    isMaster = isMaster,
                    isDrmHint = isDrmHint,
                )
            }
        }

        @android.webkit.JavascriptInterface
        fun stuckVideo(url: String) {
            safe("stuckVideo") {
                // Verification view exists only to pass the challenge — never
                // hand a video off to the external player from it.
                if (autoCloseWhenCloudflarePassed) return@safe
                if (autoLaunched || url.isBlank() || isAdOrBlockedMediaUrl(url)) return@safe
                autoLaunched = true
                addConfirmedVideo(
                    url = url,
                    headers = pageUrl?.let { mapOf("Referer" to it) },
                    isM3u8 = url.contains(".m3u8", true),
                    isMpd = url.contains(".mpd", true),
                )
                runOnUiThread {
                    safe("stuckVideo.ui") {
                        videoChip.text = "\u25B6 Opening external player…"
                        videoChip.visibility = View.VISIBLE
                        launchPlayer(listOf(url), pageUrl ?: webView.url)
                    }
                }
            }
        }

        // ---- Element blocker bridge ----
        @android.webkit.JavascriptInterface
        fun blockElement(selector: String) {
            safe("blockElement") {
                if (selector.isBlank()) return@safe
                runOnUiThread {
                    safe("blockElement.ui") {
                        blockedSelectors.add(selector)
                        (applicationContext as HikariApp).elementBlocks = blockedSelectors.toList()
                        Toast.makeText(this@WebViewActivity, I18n.t("Element blocked"), Toast.LENGTH_SHORT)
                            .show()
                        lifecycleScope.launch(Dispatchers.IO) {
                            runCatching {
                                (applicationContext as HikariApp).store.addElementBlock(selector)
                            }
                        }
                    }
                }
            }
        }

        // ---- Userscript GM_* value storage (WebView only) ----
        @android.webkit.JavascriptInterface
        fun userscriptGet(scriptId: String, key: String): String? =
            safe("userscriptGet") {
                UserscriptManager.getValue(applicationContext, scriptId, key)
            }

        @android.webkit.JavascriptInterface
        fun userscriptSet(scriptId: String, key: String, valueJson: String) {
            safe("userscriptSet") {
                UserscriptManager.setValue(applicationContext, scriptId, key, valueJson)
            }
        }

        @android.webkit.JavascriptInterface
        fun userscriptDelete(scriptId: String, key: String) {
            safe("userscriptDelete") {
                UserscriptManager.deleteValue(applicationContext, scriptId, key)
            }
        }

        @android.webkit.JavascriptInterface
        fun userscriptList(scriptId: String): String =
            safe("userscriptList") { UserscriptManager.listValues(applicationContext, scriptId) }
                ?: "{}"

        // ---- Auto-translate bridge ----
        // The page's TRANSLATE_JS calls this with a batch of unique text
        // strings; we fetch English translations (translate.googleapis.com —
        // no key needed) and hand them back via window.__hikariTransResult.
        @android.webkit.JavascriptInterface
        fun translate(id: String, textsJson: String) {
            safe("translate") {
                val arr = runCatching { JSONArray(textsJson) }.getOrNull() ?: return@safe
                val texts = (0 until arr.length()).map { arr.optString(it) }
                if (texts.isEmpty()) return@safe
                lifecycleScope.launch {
                    safe("translate.worker") {
                        val sem = java.util.concurrent.Semaphore(6)
                        val results = arrayOfNulls<String>(texts.size)
                        coroutineScope {
                            for (i in texts.indices) {
                                launch(Dispatchers.IO) {
                                    sem.acquire()
                                    try {
                                        results[i] = fetchTranslation(texts[i])
                                    } catch (e: Exception) {
                                        results[i] = ""
                                    } finally {
                                        sem.release()
                                    }
                                }
                            }
                        }
                        val out = JSONArray()
                        results.forEach { out.put(it ?: "") }
                        val js = "window.__hikariTransResult?window.__hikariTransResult(" +
                            jsString(id) + "," + out.toString() + "):null"
                        runOnUiThread { runCatching { webView.evaluateJavascript(js, null) } }
                    }
                }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onPause() {
        super.onPause()
        // Persist cookies/DOM-storage to disk the moment the WebView leaves the
        // foreground so logins and sessions survive even a force-kill.
        runCatching { CookieManager.getInstance().flush() }
        runCatching { webView.onPause() }
        runCatching { popupChild?.onPause() }
        runCatching {
            webView.evaluateJavascript(
                "(function(){try{document.querySelectorAll('video,audio')" +
                    ".forEach(function(m){try{m.pause()}catch(e){}})}catch(e){}})()",
                null,
            )
        }
    }

    override fun onDestroy() {
        armedDisarmRunnable?.let { verifyHandler.removeCallbacks(it) }
        armedDisarmRunnable = null
        verifyHandler.removeCallbacksAndMessages(null)
        scanHandler.removeCallbacksAndMessages(null)
        docStartHandlers.forEach { runCatching { it.remove() } }
        docStartHandlers.clear()
        if (activeSwActivity?.get() === this) activeSwActivity = null
        runCatching { probeExecutor.shutdownNow() }
        runCatching { popupChild?.destroy() }
        popupChild = null
        runCatching { CookieManager.getInstance().flush() }
        runCatching { webView.destroy() }
        // The verify WebView closed (challenge passed or dismissed) — wake any
        // CloudflareVerifier waiters so their retry runs immediately.
        com.hikari.app.net.CloudflareVerifier.onVerifyViewClosed(verifyHost)
        super.onDestroy()
    }

    companion object {
        private const val FILE_CHOOSER_REQUEST = 4001

        /** Verify polls (1.2s apart) with no challenge AND no hard block — the
         *  page loaded as normal content (e.g. the SVG-namespace page a URL
         *  scanner mistook for a stream), so the verify view is useless and
         *  should close itself instead of lingering (~14s). */
        private const val VERIFY_NO_CHALLENGE_POLLS = 12

        private const val MAX_RENDER_RESTARTS = 1

        private const val FALLBACK_CHROME_VERSION = "134.0.0.0"

        @Volatile
        private var activeSwActivity: WeakReference<WebViewActivity>? = null

        private val CHROME_VER_NUM_RE = Regex("""^\d+\.\d+\.\d+\.\d+$""")
        private val CHROME_IN_UA_RE = Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""")
        private val WEBVIEW_VERSION_TOKEN_RE = Regex("""\bVersion/\d+\.\d+\s*""")
        private val MULTI_SPACE_RE = Regex("""\s{2,}""")

        /** Runs at real document-start before page JS: exposes window.chrome, hides webdriver,
         *  and keeps navigator.platform + navigator.userAgentData aligned with Mobile/Desktop mode. */
        private val BROWSER_COMPAT_SHIM_JS = """
            (function(){
              if(window.__hikariBrowserCompat)return;
              window.__hikariBrowserCompat=true;
              try{
                if(!window.chrome){
                  Object.defineProperty(window,'chrome',{
                    value:{
                      runtime:{},
                      loadTimes:function(){return {};},
                      csi:function(){return {};},
                      app:{isInstalled:false}
                    },
                    configurable:true,
                    writable:true
                  });
                }
              }catch(_){}
              try{
                if(navigator.webdriver){
                  Object.defineProperty(navigator,'webdriver',{get:function(){return false;},configurable:true});
                }
              }catch(_){}
              try{
                var B=window.HikariBridge;
                var isDesk=!!(B&&B.isDesktopMode&&B.isDesktopMode());
                var full=(B&&B.chromeVersion&&B.chromeVersion())||'134.0.0.0';
                var maj=full.split('.')[0]||'134';
                if(isDesk){
                  Object.defineProperty(navigator,'platform',{get:function(){return 'Win32';},configurable:true});
                }
                var brands=[
                  {brand:'Google Chrome',version:maj},
                  {brand:'Chromium',version:maj},
                  {brand:'Not_A Brand',version:'24'}
                ];
                var fullList=[
                  {brand:'Google Chrome',version:full},
                  {brand:'Chromium',version:full},
                  {brand:'Not_A Brand',version:'24.0.0.0'}
                ];
                var plat=isDesk?'Windows':'Android';
                var uad={
                  brands:brands,
                  mobile:!isDesk,
                  platform:plat,
                  getHighEntropyValues:function(hints){
                    var res={
                      brands:brands,
                      mobile:!isDesk,
                      platform:plat,
                      platformVersion:isDesk?'10.0.0':'14.0.0',
                      architecture:isDesk?'x86':'arm',
                      bitness:isDesk?'64':'64',
                      model:'',
                      uaFullVersion:full,
                      fullVersionList:fullList,
                      wow64:false
                    };
                    return Promise.resolve(res);
                  },
                  toJSON:function(){return {brands:brands,mobile:!isDesk,platform:plat};}
                };
                Object.defineProperty(navigator,'userAgentData',{get:function(){return uad;},configurable:true});
              }catch(_){}
            })();
        """.trimIndent()

        private const val MAX_CAPTURED_STREAMS = 48
        private const val MAX_CAPTURED_SUBS = 40
        private const val MAX_PROBED_URLS = 200
        private const val MIN_DIRECT_VIDEO_BYTES = 2_500_000L
        private const val ARMED_GRACE_WINDOW_MS = 4_500L

        /** HLS/DASH/MP4 URLs ending the request path (optional query). */
        private val VIDEO_URL_RE =
            Regex("""\.(m3u8|mpd|mp4|mkv|webm)(\?[^\s"']*)?$""", RegexOption.IGNORE_CASE)

        private val IGNORED_ASSET_EXT_RE =
            Regex("""\.(js|mjs|css|png|jpg|jpeg|webp|gif|svg|woff|woff2|ttf|otf|ico|json|webmanifest|map|vtt|srt|ass|ssa|ttml|dfxp)$""", RegexOption.IGNORE_CASE)

        private val SEGMENT_EXT_RE =
            Regex("""\.(ts|m4s|m4f|cmfv|cmfa|f4s|aac|key)$""", RegexOption.IGNORE_CASE)

        private val SUBTITLE_EXT_RE =
            Regex("""\.(vtt|srt|ass|ssa|ttml|dfxp)$""", RegexOption.IGNORE_CASE)

        private val SUB_LANG_RE = Regex(
            """(?:^|[._-])(en|eng|english|hi|hin|hindi|ta|tam|tamil|te|tel|telugu|ml|mal|malayalam|kn|kan|kannada|bn|ben|bengali|es|spa|spanish|fr|fre|french|de|ger|german|ja|jpn|japanese|ko|kor|korean|zh|chi|chinese|ar|ara|arabic|pt|por|portuguese|ru|rus|russian|id|ind|indonesian|tr|tur|turkish)(?:[._-]|$)""",
        )

        private val GROUP_TAIL_RE = Regex(
            """/(?:v\d+|a\d+|video|audio|sub|subs|subtitles|captions|tracks|hls|dash|media|rendition|quality|1080p|720p|480p|360p|2160p|4k)$""",
            RegexOption.IGNORE_CASE,
        )

        private val Q_4K_RE = Regex("""(?i)(?:^|[^0-9])(2160p?|4k|uhd)(?:[^a-z0-9]|$)""")
        private val Q_1440_RE = Regex("""(?i)(?:^|[^0-9])(1440p?|2k)(?:[^a-z0-9]|$)""")
        private val Q_1080_RE = Regex("""(?i)(?:^|[^0-9])(1080p?|fhd)(?:[^a-z0-9]|$)""")
        private val Q_720_RE = Regex("""(?i)(?:^|[^0-9])(720p?|hd)(?:[^a-z0-9]|$)""")
        private val Q_480_RE = Regex("""(?i)(?:^|[^0-9])(540p|480p?|sd)(?:[^a-z0-9]|$)""")
        private val Q_360_RE = Regex("""(?i)(?:^|[^0-9])(360p?)(?:[^a-z0-9]|$)""")
        private val Q_240_RE = Regex("""(?i)(?:^|[^0-9])(240p?)(?:[^a-z0-9]|$)""")

        private val SAFE_CDN_HOST_RE = Regex(
            """(^|\.)(jsdelivr\.net|cdnjs\.cloudflare\.com|unpkg\.com|googleapis\.com|gstatic\.com|cloudflare\.com|challenges\.cloudflare\.com|hcaptcha\.com|recaptcha\.net|youtube\.com|youtu\.be|vimeo\.com|jwplatform\.com|jwpcdn\.com)$""",
            RegexOption.IGNORE_CASE,
        )

        private val AD_HOST_RE = Regex(
            """(^|\.)(doubleclick\.net|googlesyndication\.com|googleadservices\.com|imasdk\.googleapis\.com|pubads\.g\.doubleclick\.net|adsystem\.com|adnxs\.com|exoclick\.com|realsrv\.com|magsrv\.com|juicyads\.com|trafficjunky\.net|popads\.net|popcash\.net|propellerads\.com|propu\.sh|monetag\.com|alwingulla\.com|dolohen\.com|thubanoa\.com|acscdn\.com|adsterra\.com|adsterratools\.com|highperformanceformat\.com|topcreativeformat\.com|effectivegatecpm\.com|profitablecpmrate\.com|hilltopads\.net|clickadu\.com|clickadilla\.com|admaven\.com|galaksion\.com|pushame\.com|notix\.io|twinrdengine\.com|bidgear\.com|onclkds\.com|pubfuture\.com|adskeeper\.com|mgid\.com|revcontent\.com|a-ads\.com|bidvertiser\.com|springserve\.com|spotxchange\.com|spotx\.tv|fwmrm\.net|innovid\.com|teads\.tv|moatads\.com|2mdn\.net|adsrvr\.org|taboola\.com|outbrain\.com|rubiconproject\.com|openx\.net|criteo\.com)$""",
            RegexOption.IGNORE_CASE,
        )

        private val AD_SCRIPT_PATH_RE = Regex(
            """(?i)(?:/(?:popunder|popads|vignette|interstitial|inpagepush|sw-check-permissions|ntfc\.php|pfe/current/tag|invoke\.js|adclick|out\.php|go\.php)\b|[?&](?:zoneid|ad_zone|pub_id|aff_id|clickid)=)""",
        )

        private val AD_MEDIA_URL_RE = Regex(
            """(?i)(?:[/?&._-](?:vast|vmap|preroll|midroll|postroll|adbreak|adpod|adsource|adserver|adtag|ima3|bumper)[/?&._=-]|/(?:ads|ad|adverts|advertising)/)""",
        )

        private val TRAILER_PREVIEW_RE = Regex(
            """(?i)(?:[/?&._-](?:trailer|trailers|preview|previews|teaser|promo|promos|hover|sample|bumper|intro|recap|clip|clips|short|shorts)[/?&._=-])""",
        )

        private val DRM_HINT_RE = Regex(
            """(?i)(?:com\.widevine|com\.microsoft\.playready|edef8ba9-79d6-4ace-a3c8-27dcd51d21ed|contentprotection|cenc:pssh|#ext-x-key:.*(?:sample-aes|widevine|fairplay))""",
        )

        private val DRM_URL_HINT_RE = Regex(
            """(?i)(?:widevine|playready|license|drm|cenc)""",
        )

        /** Hides ad containers. HIDING (not removing) keeps page scripts that
         *  query these elements working, and videos are never touched — the
         *  site's own player stays intact. */
        private val DESKTOP_VIEWPORT_JS = """
            (function(){
              var W=980;
              function desired(){
                var sw=(window.screen&&window.screen.width)?window.screen.width:360;
                var sh=(window.screen&&window.screen.height)?window.screen.height:800;
                if(sh>=sw){
                  var sc=Math.max(0.25,Math.min(1,sw/W)).toFixed(3);
                  return 'width='+W+', initial-scale='+sc+', minimum-scale=0.25, maximum-scale=3.0, user-scalable=yes';
                }
                return 'width='+W+', user-scalable=yes';
              }
              function applyVp(){
                try{
                  var head=document.head||document.documentElement;
                  if(!head)return;
                  var target=desired();
                  var metas=document.querySelectorAll('meta[name="viewport"]');
                  var matched=false;
                  for(var i=0;i<metas.length;i++){
                    if(metas[i].getAttribute('content')===target&&!matched){
                      matched=true;
                    }else{
                      metas[i].parentNode&&metas[i].parentNode.removeChild(metas[i]);
                    }
                  }
                  if(!matched){
                    var m=document.createElement('meta');
                    m.name='viewport';
                    m.setAttribute('content',target);
                    head.appendChild(m);
                  }
                  if(!document.getElementById('hikari-desktop-vp')){
                    var st=document.createElement('style');
                    st.id='hikari-desktop-vp';
                    st.textContent='html,body{min-width:'+W+'px!important;width:100%!important;}';
                    head.appendChild(st);
                  }
                }catch(e){}
              }
              applyVp();
              window.__hikariDesktopActive=true;
              if(!window.__hikariVpObs){
                window.__hikariVpObs=true;
                try{
                  new MutationObserver(function(){
                    if(window.__hikariDesktopActive) applyVp();
                  }).observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['content']});
                }catch(e){}
              }
            })();
        """.trimIndent()

        private val DESKTOP_VIEWPORT_CLEANUP_JS = """
            (function(){
              try{
                window.__hikariDesktopActive=false;
                var st=document.getElementById('hikari-desktop-vp');
                if(st&&st.parentNode)st.parentNode.removeChild(st);
              }catch(e){}
            })();
        """.trimIndent()

        /** Pre-load ad-script/iframe blocker, first-click direct same-site link bypass,
         *  invisible click-shield peeler, popunder silencer, and scroll-hijack unlock. */
        private val SMART_SHIELD_JS = """
            (function(){
              if(window.__hikariSmartShield)return;
              try{if(window.HikariBridge&&window.HikariBridge.isAdWhitelisted&&window.HikariBridge.isAdWhitelisted(location.hostname||''))return;}catch(_){}
              window.__hikariSmartShield=true;
              var HOST=(location.hostname||'').toLowerCase();
              function baseDomain(h){
                if(!h)return '';
                var parts=h.toLowerCase().split('.');
                if(parts.length<=2)return h.toLowerCase();
                var last2=parts[parts.length-2]+'.'+parts[parts.length-1];
                if(/^(?:co|com|org|net|gov|edu)\.[a-z]{2}$/.test(last2)&&parts.length>=3){
                  return parts.slice(-3).join('.');
                }
                return last2;
              }
              var BASE=baseDomain(HOST);
              function isSameSite(h){
                if(!h)return true;
                var l=h.toLowerCase();
                return l===HOST||baseDomain(l)===BASE;
              }
              var SAFE_MEDIA_RE=/\.(?:m3u8|mpd|mp4|mkv|webm|ts|m4s|vtt|srt|ass|ttml)(?:\?|#|$)|\/(?:hls|dash|videoplayback|manifest|playlist)\b/i;
              var SAFE_HOST_RE=/(?:^|\.)(?:jsdelivr\.net|cdnjs\.cloudflare\.com|unpkg\.com|googleapis\.com|gstatic\.com|cloudflare\.com|challenges\.cloudflare\.com|hcaptcha\.com|recaptcha\.net|youtube\.com|youtu\.be|vimeo\.com|jwplatform\.com|jwpcdn\.com|accounts\.google\.com|google\.com)$/i;
              var AD_HOST_RE=/(?:^|\.)(?:monetag\.com|propellerads\.com|propu\.sh|alwingulla\.com|dolohen\.com|thubanoa\.com|acscdn\.com|highperformanceformat\.com|topcreativeformat\.com|effectivegatecpm\.com|profitablecpmrate\.com|adsterra\.com|adsterratools\.com|popads\.net|popcash\.net|exoclick\.com|realsrv\.com|magsrv\.com|juicyads\.com|trafficjunky\.net|hilltopads\.net|clickadu\.com|clickadilla\.com|admaven\.com|galaksion\.com|pushame\.com|notix\.io|doubleclick\.net|googlesyndication\.com|googleadservices\.com|imasdk\.googleapis\.com|adnxs\.com|taboola\.com|outbrain\.com|mgid\.com|revcontent\.com|criteo\.com|2mdn\.net|moatads\.com|teads\.tv|a-ads\.com|bidvertiser\.com|twinrdengine\.com|bidgear\.com|onclkds\.com|pubfuture\.com|adskeeper\.com)$/i;
              var AD_PATH_RE=/(?:\/(?:popunder|popads|vignette|interstitial|inpagepush|sw-check-permissions|ntfc\.php|pfe\/current\/tag|invoke\.js|vast|vmap|preroll|adserver|adslot|adclick|out\.php|go\.php)\b|[?&](?:zoneid|ad_zone|pub_id|aff_id|clickid)=)/i;
              var SKIP_EL_RE=/captcha|turnstile|cf-chl|jwplayer|video-js|vjs-|plyr|artplayer|dplayer|shaka/i;

              function isBlockedAdUrl(raw){
                if(!raw||typeof raw!=='string')return false;
                var s=raw.trim();
                if(!s||s.charCodeAt(0)===35||s.indexOf('data:')===0||s.indexOf('blob:')===0)return false;
                if(SAFE_MEDIA_RE.test(s))return false;
                var u;
                try{u=new URL(s,location.href);}catch(_){return false;}
                if(u.protocol!=='http:'&&u.protocol!=='https:')return false;
                var h=u.hostname.toLowerCase();
                if(SAFE_HOST_RE.test(h))return false;
                if(AD_HOST_RE.test(h))return true;
                if(!isSameSite(h)&&AD_PATH_RE.test(u.pathname+u.search))return true;
                return false;
              }

              // 1. Pre-load DOM insertion blocking for ad scripts & iframes
              function isBlockedNode(n){
                if(!n||n.nodeType!==1)return false;
                var t=n.tagName;
                if(t==='SCRIPT'||t==='IFRAME'){
                  var src=n.src||(n.getAttribute&&n.getAttribute('src'))||'';
                  if(src&&isBlockedAdUrl(src))return true;
                }
                return false;
              }
              try{
                var origAppend=Node.prototype.appendChild;
                Node.prototype.appendChild=function(c){
                  if(isBlockedNode(c))return c;
                  return origAppend.call(this,c);
                };
                var origInsert=Node.prototype.insertBefore;
                Node.prototype.insertBefore=function(c,r){
                  if(isBlockedNode(c))return c;
                  return origInsert.call(this,c,r);
                };
                var origSetAttr=Element.prototype.setAttribute;
                Element.prototype.setAttribute=function(name,val){
                  if((this.tagName==='SCRIPT'||this.tagName==='IFRAME')&&typeof name==='string'&&name.toLowerCase()==='src'&&isBlockedAdUrl(String(val))){
                    return;
                  }
                  return origSetAttr.call(this,name,val);
                };
              }catch(_){}

              // 2. Pre-load fetch/XHR ad abort (plays cleanly with STREAM_HOOK_JS)
              try{
                if(window.fetch){
                  var origFetch=window.fetch;
                  window.fetch=function(input,init){
                    var u=typeof input==='string'?input:(input&&input.url?input.url:'');
                    if(isBlockedAdUrl(u))return Promise.resolve(new Response(null,{status:204}));
                    return origFetch.apply(this,arguments);
                  };
                }
              }catch(_){}
              try{
                if(window.XMLHttpRequest){
                  var origOpen=XMLHttpRequest.prototype.open;
                  var origSend=XMLHttpRequest.prototype.send;
                  XMLHttpRequest.prototype.open=function(m,u){
                    this.__hikariAdBlock=isBlockedAdUrl(typeof u==='string'?u:'');
                    if(this.__hikariAdBlock)return;
                    return origOpen.apply(this,arguments);
                  };
                  XMLHttpRequest.prototype.send=function(){
                    if(this.__hikariAdBlock)return;
                    return origSend.apply(this,arguments);
                  };
                }
              }catch(_){}

              // 3. Disarm push-permission & popunder traps (stub window makes click counters think popunder succeeded)
              try{
                if(window.Notification&&Notification.requestPermission){
                  Notification.requestPermission=function(){return Promise.resolve('denied');};
                }
              }catch(_){}
              var noop=function(){};
              function stubWin(){
                return {closed:false,close:noop,focus:noop,blur:noop,postMessage:noop,
                  document:{open:noop,write:noop,close:noop},location:{href:'',assign:noop,replace:noop}};
              }
              try{
                var origWinOpen=window.open;
                window.open=function(url){
                  if(!url||url==='about:blank')return stubWin();
                  if(typeof url==='string'&&url.trim()){
                    try{
                      var u=new URL(url,location.href);
                      if((u.protocol==='http:'||u.protocol==='https:')&&!isSameSite(u.hostname)&&!SAFE_HOST_RE.test(u.hostname)){
                        return stubWin();
                      }
                      if(AD_PATH_RE.test(u.pathname+u.search))return stubWin();
                    }catch(_){return stubWin();}
                  }
                  return origWinOpen.apply(this,arguments);
                };
              }catch(_){}
              try{
                var origAClick=HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click=function(){
                  try{
                    var href=this.getAttribute('href')||'';
                    if(href){
                      var u=new URL(href,location.href);
                      var foreign=!isSameSite(u.hostname)&&!SAFE_HOST_RE.test(u.hostname);
                      if((foreign&&(!this.isConnected||this.target==='_blank'))||AD_PATH_RE.test(u.pathname+u.search)){
                        return;
                      }
                    }
                  }catch(_){}
                  return origAClick.apply(this,arguments);
                };
              }catch(_){}

              // 4. Scroll-hijack unlock (keeps vertical scrolling free unless a real form/dialog/fullscreen is open)
              function hasLegitModal(){
                try{
                  if(document.fullscreenElement||document.webkitFullscreenElement)return true;
                  var forms=document.querySelectorAll('input[type="password"],input[type="search"]');
                  for(var i=0;i<forms.length&&i<8;i++){
                    var r=forms[i].getBoundingClientRect();
                    if(r.width>40&&r.height>16&&forms[i].closest('[role="dialog"],dialog,[class*="modal"],[class*="drawer"],[class*="menu"]')){
                      return true;
                    }
                  }
                }catch(_){}
                return false;
              }
              function unlockScroll(){
                if(hasLegitModal())return;
                try{
                  var roots=[document.documentElement,document.body];
                  for(var i=0;i<roots.length;i++){
                    var n=roots[i];
                    if(!n)continue;
                    var cs=getComputedStyle(n);
                    if(cs.overflow==='hidden'||cs.overflowY==='hidden'){
                      n.style.setProperty('overflow','auto','important');
                      n.style.setProperty('overflow-y','auto','important');
                    }
                    if(cs.touchAction==='none'){
                      n.style.setProperty('touch-action','pan-y pinch-zoom','important');
                    }
                    if(n===document.body&&cs.position==='fixed'){
                      n.style.setProperty('position','static','important');
                    }
                    if(cs.filter&&cs.filter.indexOf('blur')!==-1){
                      n.style.setProperty('filter','none','important');
                    }
                  }
                }catch(_){}
              }
              window.__hikariUnlockScroll=unlockScroll;

              // 5. Smart first-click direct navigation + invisible click-shield peeler
              function isProtectedTapTarget(el){
                if(!el||el===document.documentElement||el===document.body)return true;
                var tag=el.tagName;
                if(tag==='VIDEO'||tag==='AUDIO'||tag==='INPUT'||tag==='TEXTAREA'||tag==='SELECT'||tag==='BUTTON')return true;
                var ic=(el.id||'')+' '+(typeof el.className==='string'?el.className:'');
                if(ic.trim()&&SKIP_EL_RE.test(ic))return true;
                if(el.querySelector&&el.querySelector('video,audio,input,textarea,select'))return true;
                return false;
              }
              function isInvisibleShield(el){
                if(!el||el.nodeType!==1||isProtectedTapTarget(el))return false;
                var cs;
                try{cs=getComputedStyle(el);}catch(_){return false;}
                if(cs.position!=='fixed'&&cs.position!=='absolute')return false;
                var op=parseFloat(cs.opacity);
                var bg=cs.backgroundColor||'';
                var transBg=bg==='transparent'||bg==='rgba(0, 0, 0, 0)'||/rgba\([^)]*,\s*0(?:\.0+)?\s*\)/.test(bg);
                var hasTxt=(el.textContent||'').trim().length>0;
                var hasMedia=!!(el.querySelector&&el.querySelector('img,svg,canvas,iframe'));
                if(!(op<=0.05||(transBg&&!hasTxt&&!hasMedia)))return false;
                var r=el.getBoundingClientRect();
                var z=parseInt(cs.zIndex,10)||0;
                return (r.width>=160&&r.height>=90)||z>=999;
              }
              function peelAt(x,y,startEl){
                var peeled=false,cur=startEl;
                for(var g=0;cur&&g<6;g++){
                  if(isInvisibleShield(cur)){
                    cur.style.setProperty('pointer-events','none','important');
                    cur.style.setProperty('display','none','important');
                    peeled=true;
                    var under=document.elementFromPoint(x,y);
                    if(!under||under===cur)break;
                    cur=under;
                  }else{
                    break;
                  }
                }
                return {target:cur||startEl,peeled:peeled};
              }
              function stripHash(u){var i=u.indexOf('#');return i>=0?u.slice(0,i):u;}
              function findDirectSameSiteLink(el){
                if(!el||!el.closest)return null;
                var a=el.closest('a[href]');
                if(!a||a.hasAttribute('download'))return null;
                if(a.hasAttribute('data-toggle')||a.hasAttribute('data-bs-toggle')||a.hasAttribute('aria-controls')||a.hasAttribute('aria-expanded'))return null;
                if(a.closest('video,audio,form'))return null;
                var raw=(a.getAttribute('href')||'').trim();
                if(!raw||raw.charCodeAt(0)===35||raw.indexOf('javascript:')===0||raw.indexOf('mailto:')===0||raw.indexOf('tel:')===0)return null;
                var u;
                try{u=new URL(raw,location.href);}catch(_){return null;}
                if(u.protocol!=='http:'&&u.protocol!=='https:')return null;
                if(!isSameSite(u.hostname))return null;
                if(AD_PATH_RE.test(u.pathname+u.search))return null;
                if(stripHash(u.href)===stripHash(location.href))return null;
                return u.href;
              }

              // Passive touch/pointer start: peel shields & unlock scroll BEFORE gesture moves (zero scroll lag)
              window.addEventListener('touchstart',function(){unlockScroll();},{capture:true,passive:true});
              window.addEventListener('pointerdown',function(e){
                if(!e.isTrusted||!e.target)return;
                peelAt(e.clientX,e.clientY,e.target);
              },{capture:true,passive:true});

              // First-click direct transfer to same-site subpage, bypassing popunder click counters
              window.addEventListener('click',function(e){
                if(!e.isTrusted||e.button!==0||e.metaKey||e.ctrlKey||e.shiftKey)return;
                var res=peelAt(e.clientX,e.clientY,e.target);
                var real=res.target;
                var direct=findDirectSameSiteLink(real);
                if(direct){
                  e.preventDefault();
                  e.stopImmediatePropagation();
                  window.location.assign(direct);
                  return;
                }
                if(res.peeled&&real&&real!==e.target){
                  e.preventDefault();
                  e.stopImmediatePropagation();
                  try{real.click();}catch(_){}
                }
              },true);
            })();
        """.trimIndent()

        /** Ultra-lightweight Shadow DOM + partial/full-screen overlay & in-page-push ad blocker.
         *  Static CSS rules run in Chromium's native C++ style engine; dynamic checks are delta-only,
         *  idle-sliced, read-then-write batched, and zero-polling. */
        private val AD_CLEAN_JS = """
            (function(){
              if(window.__hikariAdCleanV2)return;
              try{if(window.HikariBridge&&window.HikariBridge.isAdWhitelisted&&window.HikariBridge.isAdWhitelisted(location.hostname||''))return;}catch(_){}
              window.__hikariAdCleanV2=true;

              var CSS_RULES='[id^="google_ads"],.adsbygoogle,ins.adsbygoogle,[class*="adsense"],[class*="advert"],[id*="advert"],'+
                '[class*="ad-banner"],[id*="ad-banner"],div[data-ad],[class*="sponsored"],[class*="ad-placeholder"],'+
                'iframe[src*="doubleclick"],iframe[src*="googlesyndication"],iframe[src*="googleads"],'+
                'iframe[src*="advertising"],iframe[src*="adserver"],iframe[src*="2mdn"],'+
                '[class^="ad_"],[id^="ad_"],[class*="ad-pop"],[class*="popunder"],[id*="popunder"],'+
                '[class*="overlay-ad"],[id*="overlay-ad"],[class*="ad-overlay"],[id*="ad-overlay"],'+
                '[class*="ad_container"],[id*="ad_container"],[class*="ad-slot"],[id*="ad-slot"],'+
                '[class*="ads-container"],[id*="ads-container"],[class*="close-ad"],[id*="close-ad"],[class*="closead"],[id*="closead"],'+
                'iframe[src*="popads"],iframe[src*="popcash"],iframe[src*="propellerads"],iframe[src*="adnxs"],'+
                'iframe[src*="exoclick"],iframe[src*="juicyads"],iframe[src*="trafficjunky"],'+
                '[class*="chat-widget"],[id*="chat-widget"],[class*="chat-bubble"],[class*="message-from"],'+
                '[class*="fake-chat"],[class*="fake-message"],[class*="dating-widget"],[class*="meet-widget"]'+
                '{display:none!important;pointer-events:none!important;}';

              function ensureCss(){
                try{
                  if(document.getElementById('hikari-ad-css'))return;
                  var parent=document.head||document.documentElement;
                  if(!parent)return;
                  var st=document.createElement('style');
                  st.id='hikari-ad-css';
                  st.textContent=CSS_RULES;
                  parent.appendChild(st);
                }catch(_){}
              }
              ensureCss();

              var HOST=(location.hostname||'').toLowerCase();
              var DOT_HOST='.'+HOST;
              var MAX_PER_TICK=80;
              var MAX_SUBTREE=24;

              var shadowRoots=[];
              var seenShadows=typeof WeakSet!=='undefined'?new WeakSet():null;
              var nuked=typeof WeakSet!=='undefined'?new WeakSet():null;
              var pending=new Set();
              var pendingShadows=new Set();
              var flushScheduled=false;
              var lastClickScan=0;

              var SCAM_RE=/congratulations!?|claim\s+(?:your\s+)?(?:bonus|prize|reward|gift|money|free\s+spins?)|(?:get|collect)\s+(?:your\s+)?bonus|(?:welcome|deposit|exclusive)\s+bonus|available\s*[€£₹$]\s*[\d,.]+|balance\s*:?\s*[€£₹$]\s*[\d,.]+|transfer\s+money|withdraw\s+(?:money|now|funds|balance)|cash\s*out\s+now|you(?:'|\u2019)?ve\s+won|selected\s+as\s+a\s+winner|spin\s+(?:the\s+wheel|to\s+win)|(?:phone|device|android)\s+(?:is\s+infected|has\s+\d+\s+virus)|virus\s+(?:detected|found)|(?:system|critical|security)\s+(?:warning|alert)|tap\s+(?:allow|ok)\s+to\s+(?:continue|verify|watch)|(?:allow|enable|subscribe\s+to)\s+notifications?|install\s+(?:vpn|cleaner|antivirus)\s+now|browser\s+is\s+outdated|\b\d+\s*(?:new\s+)?messages?\s*from\b|message\s+from\s*:\s*\w+|loved\s+your\s+joke|hot\s+singles|meet\s+(?:hot\s+|lonely\s+|local\s+)?(?:singles|girls|women)|verify\s+you\s+are\s+(?:18|over\s+18)|\b(?:1xbet|melbet|parimatch|betway|mostbet|stake\.com|free\s+spins?)\b/i;
              var SAFE_IFRAME_RE=/embed|player|stream|video|watch|hls|mp4|m3u8|youtube|youtu\.be|vimeo|dailymotion|cloudflare|turnstile|hcaptcha|recaptcha|challenges\.|disqus|giscus/i;
              var SAFE_CLASS_RE=/jwplayer|video-js|vjs-|plyr|artplayer|dplayer|shaka|clappr|hls|player|captcha|turnstile|cf-chl|navbar|header|topbar|menubar|sidebar|drawer|cookie|consent/i;
              var CLOSE_RE=/^(\u00d7|\u2715|\u2716|x|close|close\s*ad|skip\s*ad|dismiss)$/i;
              var SKIP_TAGS={HTML:1,BODY:1,HEAD:1,SCRIPT:1,STYLE:1,LINK:1,META:1,NOSCRIPT:1,VIDEO:1,AUDIO:1,HEADER:1,NAV:1,FOOTER:1,SVG:1,PATH:1,IMG:1,PICTURE:1,SOURCE:1,TRACK:1,BR:1,HR:1};
              var BOX_TAGS={DIV:1,SECTION:1,ASIDE:1,DIALOG:1,ARTICLE:1};

              function isNuked(el){return nuked?nuked.has(el):el.getAttribute&&el.getAttribute('data-hikari-ad')==='1';}
              function markNuked(el){if(nuked)nuked.add(el);else try{el.setAttribute('data-hikari-ad','1');}catch(_){}}

              function isExternalUrl(raw){
                if(!raw||typeof raw!=='string')return false;
                var c0=raw.charCodeAt(0);
                if(c0===35||(c0===47&&raw.charCodeAt(1)!==47))return false;
                if(raw.indexOf('javascript:')===0||raw.indexOf('mailto:')===0||raw.indexOf('tel:')===0)return false;
                try{
                  var u=new URL(raw,location.href);
                  if(u.protocol!=='http:'&&u.protocol!=='https:')return false;
                  var h=u.hostname.toLowerCase();
                  if(h===HOST)return false;
                  if(h.length>DOT_HOST.length&&h.indexOf(DOT_HOST,h.length-DOT_HOST.length)!==-1)return false;
                  var d='.'+h;
                  if(HOST.length>d.length&&HOST.indexOf(d,HOST.length-d.length)!==-1)return false;
                  return true;
                }catch(_){return false;}
              }

              function isProtectedFast(el){
                if(!el||el.nodeType!==1||!el.isConnected||isNuked(el))return true;
                if(SKIP_TAGS[el.tagName])return true;
                var role=el.getAttribute('role');
                if(role==='navigation'||role==='banner'||role==='menubar')return true;
                var id=el.id||'',cls=typeof el.className==='string'?el.className:'';
                if((id||cls)&&SAFE_CLASS_RE.test(id+' '+cls))return true;
                return false;
              }

              function isProtectedDeep(el,rect,vw,vh){
                if(isProtectedFast(el))return true;
                try{
                  if(el.closest&&el.closest('video,audio,header,nav'))return true;
                  if(el.querySelector&&el.querySelector('video,audio,form,input[type="password"],input[type="email"],input[type="search"]'))return true;
                  if(rect&&rect.width>=vw*0.9&&rect.height<=85&&(rect.top<=6||rect.bottom>=vh-6)){
                    var links=el.getElementsByTagName('a');
                    if(links.length>=2){
                      for(var i=0;i<links.length&&i<15;i++){
                        if(isExternalUrl(links[i].getAttribute('href')))return false;
                      }
                      return true;
                    }
                  }
                }catch(_){}
                return false;
              }

              function hasExtLink(el){
                if(el.tagName==='A')return isExternalUrl(el.getAttribute('href'));
                var links=el.getElementsByTagName('a');
                for(var i=0;i<links.length&&i<12;i++){
                  if(isExternalUrl(links[i].getAttribute('href')))return true;
                }
                return false;
              }

              function hasClose(el){
                var els=el.querySelectorAll('button,a,span,div');
                for(var i=0;i<els.length&&i<24;i++){
                  var b=els[i];
                  var t=(b.textContent||'').trim();
                  if(t&&t.length<=12&&CLOSE_RE.test(t))return true;
                  var aria=b.getAttribute('aria-label')||b.getAttribute('title')||'';
                  if(aria&&/close|dismiss/i.test(aria))return true;
                }
                return false;
              }

              function hasBlur(cs){
                var bf=cs.backdropFilter||cs.webkitBackdropFilter;
                return !!bf&&bf.indexOf('blur(')!==-1;
              }

              function parseZ(cs){var z=parseInt(cs.zIndex,10);return z===z?z:0;}

              function isInsideFixed(el){
                var cur=el;
                for(var h=0;cur&&h<5;h++){
                  if(cur===document.body||cur===document.documentElement)return false;
                  try{if(getComputedStyle(cur).position==='fixed')return true;}catch(_){}
                  cur=cur.parentElement||(cur.parentNode&&cur.parentNode.host)||null;
                }
                return false;
              }

              function climbOverlay(el,vw,vh){
                var cur=el,best=el;
                for(var s=0;cur&&s<9;s++){
                  if(cur===document.body||cur===document.documentElement)break;
                  if(cur!==el&&isProtectedFast(cur))break;
                  try{
                    var cs=getComputedStyle(cur);
                    if(cs.position==='fixed'||cs.position==='absolute'){
                      var r=cur.getBoundingClientRect();
                      if(r.width>=100&&r.height>=40){
                        best=cur;
                        if(r.width>=vw*0.9&&r.height>=vh*0.9)break;
                      }
                    }
                  }catch(_){}
                  if(cur.parentElement){cur=cur.parentElement;}
                  else if(cur.parentNode&&cur.parentNode.host){
                    cur=cur.parentNode.host;
                    if(!isProtectedFast(cur))best=cur;
                  }else{break;}
                }
                return best;
              }

              function evalNode(el,inShadow,vw,vh,hits){
                if(isProtectedFast(el))return;
                if(el.shadowRoot)trackShadow(el.shadowRoot);
                var tag=el.tagName;

                if(tag==='IFRAME'){
                  var src=el.getAttribute('src')||'';
                  if(src&&SAFE_IFRAME_RE.test(src))return;
                  var cross=!src||src==='about:blank'||src.indexOf('javascript:')===0||isExternalUrl(src);
                  if(!cross)return;
                  var fcs;
                  try{fcs=getComputedStyle(el);}catch(_){return;}
                  if(fcs.display==='none'||fcs.visibility==='hidden')return;
                  var fz=parseZ(fcs);
                  var floating=inShadow||fcs.position==='fixed'||isInsideFixed(el);
                  if(!floating&&fz<99999)return;
                  var fr=el.getBoundingClientRect();
                  if(fr.width<110||fr.height<40)return;
                  var full=fr.width>=vw*0.85&&fr.height>=vh*0.85;
                  if(full||floating){
                    var rootEl=climbOverlay(el,vw,vh);
                    if(full||fz>=999||inShadow||hasClose(rootEl)){
                      hits.push({el:rootEl,rect:fr});
                    }
                  }
                  return;
                }

                if(!BOX_TAGS[tag])return;
                var cs;
                try{cs=getComputedStyle(el);}catch(_){return;}
                if(cs.display==='none'||cs.visibility==='hidden'||cs.opacity==='0')return;
                var pos=cs.position;
                var isFixed=pos==='fixed';
                var isPos=isFixed||pos==='absolute'||pos==='sticky';
                if(!isPos&&!inShadow)return;
                var z=parseZ(cs);
                var blur=hasBlur(cs);
                if(!isFixed&&!inShadow&&!blur&&z<50)return;

                var r=el.getBoundingClientRect();
                if(r.width<110||r.height<40)return;
                var fullScr=r.width>=vw*0.85&&r.height>=vh*0.85;

                var rawTxt=el.textContent||'';
                if(rawTxt.length>2500)return;
                var txt=rawTxt.replace(/\s+/g,' ').trim();

                // Rule 1: Scam / bonus / countdown / fake-alert / push card (any width: partial OR full-screen)
                if(txt.length>=8&&txt.length<=600&&SCAM_RE.test(txt)){
                  hits.push({el:climbOverlay(el,vw,vh),rect:r});
                  return;
                }

                // Rule 2: Explicit "Close Ad" floating wrapper
                if(txt.length>0&&txt.length<=22&&/^\s*close ad\s*[x\u2715\u00d7]?$/i.test(txt)){
                  hits.push({el:climbOverlay(el,vw,vh),rect:r});
                  return;
                }

                // Rule 3: Full-screen blurred / high-z vignette scrim
                if(isFixed&&fullScr&&(blur||z>=99999)){
                  var onlyFr=txt.length<40&&el.getElementsByTagName('iframe').length>0;
                  if(blur&&z>=99999&&(txt.length<250||onlyFr)){
                    hits.push({el:el,rect:r});
                    return;
                  }
                }

                // Rule 4: Partial floating popup / sticky corner or bottom sheet linking off-site
                if((isFixed||inShadow)&&!fullScr&&(z>=999||inShadow)&&txt.length<=180){
                  if(hasExtLink(el)){
                    var hasVis=el.getElementsByTagName('img').length>0||
                      el.getElementsByTagName('iframe').length>0||
                      el.getElementsByTagName('canvas').length>0||
                      el.getElementsByTagName('svg').length>0;
                    if(hasVis||z>=99999||inShadow||hasClose(el)){
                      hits.push({el:climbOverlay(el,vw,vh),rect:r});
                    }
                  }
                }
              }

              function applyNukes(hits,vw,vh){
                if(!hits.length)return;
                var any=false,seen=new Set();
                for(var i=0;i<hits.length;i++){
                  var t=hits[i].el;
                  if(!t||seen.has(t)||isNuked(t))continue;
                  seen.add(t);
                  if(isProtectedDeep(t,hits[i].rect,vw,vh))continue;
                  try{
                    if(t.tagName==='IFRAME'){t.removeAttribute('srcdoc');t.src='about:blank';}
                    else if(t.getElementsByTagName){
                      var frs=t.getElementsByTagName('iframe');
                      for(var j=0;j<frs.length&&j<6;j++){
                        var fSrc=frs[j].getAttribute('src')||'';
                        if(!fSrc||!SAFE_IFRAME_RE.test(fSrc)){frs[j].removeAttribute('srcdoc');frs[j].src='about:blank';}
                      }
                    }
                    t.style.setProperty('display','none','important');
                    t.style.setProperty('visibility','hidden','important');
                    t.style.setProperty('opacity','0','important');
                    t.style.setProperty('pointer-events','none','important');
                    t.style.setProperty('width','0','important');
                    t.style.setProperty('height','0','important');
                    t.style.setProperty('z-index','-1','important');
                    markNuked(t);
                    any=true;
                  }catch(_){}
                }
                if(any&&window.__hikariUnlockScroll)window.__hikariUnlockScroll();
              }

              function queueNode(el){
                if(!el||el.nodeType!==1)return;
                if(pending.size>250){queueTopLevel();return;}
                pending.add(el);
                scheduleFlush();
              }

              function queueTopLevel(){
                try{
                  var body=document.body;
                  if(body){
                    var ch=body.children;
                    for(var i=0;i<ch.length&&i<60;i++)pending.add(ch[i]);
                  }
                  var docEl=document.documentElement;
                  if(docEl){
                    var dch=docEl.children;
                    for(var j=0;j<dch.length&&j<20;j++){
                      if(dch[j]!==body&&dch[j].tagName!=='HEAD')pending.add(dch[j]);
                    }
                  }
                  var frs=document.getElementsByTagName('iframe');
                  for(var k=0;k<frs.length&&k<20;k++)pending.add(frs[k]);
                  for(var s=0;s<shadowRoots.length;s++)pendingShadows.add(shadowRoots[s]);
                }catch(_){}
                scheduleFlush();
              }

              function scheduleFlush(){
                if(flushScheduled)return;
                flushScheduled=true;
                var run=function(){
                  flushScheduled=false;
                  if(document.hidden)return;
                  flushQueue();
                };
                if(typeof window.requestIdleCallback==='function')window.requestIdleCallback(run,{timeout:160});
                else setTimeout(run,90);
              }

              function flushQueue(){
                var vw=window.innerWidth||0,vh=window.innerHeight||0;
                if(vw<=0||vh<=0)return;
                var hits=[],checked=0;
                if(pendingShadows.size>0){
                  var sArr=Array.from(pendingShadows);
                  pendingShadows.clear();
                  for(var si=0;si<sArr.length;si++){
                    var sr=sArr[si];
                    if(!sr||(sr.host&&!sr.host.isConnected))continue;
                    try{
                      var sNodes=sr.querySelectorAll('div,section,aside,dialog,article,iframe');
                      for(var sj=0;sj<sNodes.length&&sj<40;sj++)evalNode(sNodes[sj],true,vw,vh,hits);
                    }catch(_){}
                  }
                }
                if(pending.size>0){
                  var it=pending.values(),nx;
                  while(checked<MAX_PER_TICK&&!(nx=it.next()).done){
                    var el=nx.value;
                    pending.delete(el);
                    checked++;
                    if(!el||!el.isConnected||isNuked(el))continue;
                    evalNode(el,false,vw,vh,hits);
                    if(el.getElementsByTagName){
                      var subFr=el.getElementsByTagName('iframe');
                      for(var fi=0;fi<subFr.length&&fi<6;fi++)evalNode(subFr[fi],false,vw,vh,hits);
                      if(el.children&&el.children.length>0&&el.children.length<=MAX_SUBTREE){
                        var subBox=el.querySelectorAll('div,section,aside,dialog');
                        for(var di=0;di<subBox.length&&di<MAX_SUBTREE;di++)evalNode(subBox[di],false,vw,vh,hits);
                      }
                    }
                  }
                }
                for(var p=shadowRoots.length-1;p>=0;p--){
                  var r=shadowRoots[p];
                  if(!r||(r.host&&!r.host.isConnected))shadowRoots.splice(p,1);
                }
                applyNukes(hits,vw,vh);
                if(pending.size>0||pendingShadows.size>0)scheduleFlush();
              }

              function observeRoot(root,isShadow){
                try{
                  new MutationObserver(function(muts){
                    if(isShadow){pendingShadows.add(root);scheduleFlush();return;}
                    for(var i=0;i<muts.length;i++){
                      var added=muts[i].addedNodes;
                      for(var j=0;j<added.length;j++){
                        if(added[j].nodeType===1)queueNode(added[j]);
                      }
                    }
                  }).observe(root,{childList:true,subtree:true});
                }catch(_){}
              }

              function trackShadow(root){
                if(!root)return;
                if(seenShadows){if(seenShadows.has(root))return;seenShadows.add(root);}
                else if(shadowRoots.indexOf(root)!==-1)return;
                shadowRoots.push(root);
                observeRoot(root,true);
                pendingShadows.add(root);
                scheduleFlush();
              }

              try{
                var origAttach=Element.prototype.attachShadow;
                if(origAttach){
                  Element.prototype.attachShadow=function(init){
                    var root=origAttach.call(this,init);
                    trackShadow(root);
                    return root;
                  };
                }
              }catch(_){}

              function boot(){
                if(!document.documentElement)return;
                ensureCss();
                observeRoot(document.documentElement,false);
                queueTopLevel();
                setTimeout(queueTopLevel,900);
                setTimeout(queueTopLevel,2500);
              }
              if(document.documentElement)boot();
              else document.addEventListener('DOMContentLoaded',boot,{once:true});

              document.addEventListener('click',function(){
                var now=Date.now();
                if(now-lastClickScan<400)return;
                lastClickScan=now;
                setTimeout(queueTopLevel,160);
                setTimeout(queueTopLevel,650);
              },{capture:true,passive:true});
            })();
        """.trimIndent()

        private val PROMO_CLEAN_JS = """
            (function(){
              if(window.__hikariPromoClean)return;
              window.__hikariPromoClean=true;
              var SEL=[
                '[class*="donate"]','[id*="donate"]','[class*="donation"]','[id*="donation"]',
                '[class*="buymeacoffee"]','[id*="buymeacoffee"]','[class*="ko-fi"]','[id*="ko-fi"]',
                '[class*="kofi"]','[id*="kofi"]','[class*="patreon"]','[id*="patreon"]',
                '[class*="paypal"]','[id*="paypal"]','[class*="sponsor"]','[id*="sponsor"]',
                '[class*="funding"]','[id*="funding"]','[class*="fundrais"]','[id*="fundrais"]',
                '[class*="support-us"]','[class*="supportus"]','[class*="tip-jar"]','[class*="tipjar"]',
                '[class*="support-banner"]','[id*="support-banner"]','[class*="promo-card"]',
                'a[href*="ko-fi."]','a[href*="kofi."]','a[href*="buymeacoffee"]','a[href*="patreon."]',
                'a[href*="paypal."]','a[href*="opencollective"]','a[href*="liberapay"]',
                'a[href*="trakteer"]','a[href*="saweria."]','a[href*="sociabuzz"]','a[href*="donationalerts"]',
                'a[href*="github.com/sponsors"]','a[href*="gofundme"]','a[href*="kickstarter"]'
              ];
              var PROMO=/buy me a coffee|ko-?fi[.]?com|buymeacoffee|become a patron|become a sponsor|support (us|me|this|our) (on|via|through)|watch an ad to support|send extra love|make a donation|donate (now|today|to us|to this)|goal (achieved|completed)|supporters made this happen|sponsor (this|our) (repo|project|channel|extension)|fund (this|our) (repo|project|extension)|not affiliated with the cloudstream app|help (us )?keep [\w'\u2019 .-]{1,28}?(alive|free|running|online)|keep [\w'\u2019 .-]{1,28}?alive|keep it alive|zero support|extensions? die|no ads,? no (subscription|ads)|goal missed|monthly (goal|target)|active repo maintenance|maintain(ing)? \d+\+? (providers|repos|extensions)|can'?t donate|supporters? (this month|so far)|unlock (premium|ad-?free)|\$\s?\d{1,6}([,.]\d{3})?\s*\/\s*\$\s?\d{1,6}([,.]\d{3})?/i;
              var DISMISS=/^(maybe later|not now|no thanks|no, thanks|later|maybe next time|remind me later|skip|close|dismiss|\u2715|\u00d7|x)$/i;
              var lastDismiss=0;
              var MONEY=/ko-?fi[.]|buymeacoffee|patreon[.]com|paypal[.]|github[.]com\/sponsors|opencollective|liberapay|trakteer|saweria[.]|sociabuzz|donationalerts|gofundme|kickstarter|cash[.]app|venmo[.]com/i;
              function hide(e){
                try{
                  if(!e||!e.parentNode)return;
                  if(e.closest('video')||e.querySelector('video'))return;
                  e.style.setProperty('display','none','important');
                }catch(x){}
              }
              function clean(){
                var i,j,els;
                for(i=0;i<SEL.length;i++){
                  try{
                    els=document.querySelectorAll(SEL[i]);
                    for(j=0;j<els.length;j++)hide(els[j]);
                  }catch(x){}
                }
                try{
                  els=document.querySelectorAll('a,button,[role="button"]');
                  for(i=0;i<els.length;i++){
                    var a=els[i];
                    if(!a||!a.parentNode)continue;
                    var href=a.getAttribute('href')||a.getAttribute('data-url')||'';
                    if(!PROMO.test(a.textContent||'')&&!MONEY.test(href))continue;
                    hide(a);
                    var box=a.parentNode,up=0;
                    while(box&&up<6){
                      up++;
                      var t=(box.textContent||'').replace(/\s+/g,' ').trim();
                      if(t.length>0&&t.length<900&&PROMO.test(t)){hide(box);}
                      box=box.parentNode;
                    }
                  }
                }catch(x){}
                try{
                  els=document.querySelectorAll('div,section,aside,article,main,dialog');
                  var vw=window.innerWidth||0,vh=window.innerHeight||0;
                  for(i=0;i<els.length;i++){
                    var o=els[i];
                    if(!o||!o.parentNode)continue;
                    if(o.getAttribute('data-hikari-promo')==='1')continue;
                    if(o.closest('video')||o.querySelector('video'))continue;
                    var cs=getComputedStyle(o);
                    if(cs.position!=='fixed'&&cs.position!=='absolute')continue;
                    var r=o.getBoundingClientRect();
                    if(vw<=0||vh<=0)break;
                    if(r.width<vw*0.45||r.height<vh*0.35)continue;
                    var text=(o.textContent||'').replace(/\s+/g,' ').trim();
                    if(text.length===0||text.length>2500)continue;
                    if(!PROMO.test(text))continue;
                    o.setAttribute('data-hikari-promo','1');
                    var now=Date.now();
                    if(now-lastDismiss>1500){
                      var ctrls=o.querySelectorAll('button,a,[role="button"],span,div');
                      for(j=0;j<ctrls.length;j++){
                        var c=ctrls[j];
                        var ct=(c.textContent||'').replace(/\s+/g,' ').trim();
                        if(ct.length===0||ct.length>24)continue;
                        if(!DISMISS.test(ct))continue;
                        if(c.querySelector('button,a'))continue;
                        lastDismiss=now;
                        try{c.click();}catch(x){}
                        break;
                      }
                    }
                    hide(o);
                  }
                }catch(x){}
              }
              clean();
              var pending=false;
              function later(){
                if(pending)return;
                pending=true;
                setTimeout(function(){pending=false;clean();},400);
              }
              try{
                new MutationObserver(later).observe(document.documentElement,{childList:true,subtree:true});
              }catch(x){}
            })();
        """.trimIndent()

        /** Hooks fetch() and XMLHttpRequest to capture extensionless HLS/DASH
         *  manifests (e.g. #EXTM3U served via proxy URLs) and blob:/MSE streams. */
        private val STREAM_HOOK_JS = """
            (function(){
              if(window.__hikariStreamHook)return;
              window.__hikariStreamHook=true;
              var SEG_RE=/\.(ts|m4s|m4f|cmfv|cmfa|aac|key)(\?|#|$)/i;
              var SUB_RE=/\.(vtt|srt|ass|ssa|ttml|dfxp)(\?|#|$)/i;
              var DRM_RE=/com\.widevine|playready|contentprotection|cenc:pssh|#ext-x-key:.*(?:sample-aes|widevine|fairplay)/i;
              function report(url,ct,text){
                try{
                  if(!url||typeof url!=='string'||url.indexOf('http')!==0)return;
                  if(SEG_RE.test(url))return;
                  var c=(ct||'').toLowerCase();
                  var t=(text||'').trim();
                  if(SUB_RE.test(url)||c.indexOf('text/vtt')>=0||c.indexOf('ttml+xml')>=0||t.indexOf('WEBVTT')===0){
                    if(window.HikariBridge&&window.HikariBridge.foundSubtitle){
                      window.HikariBridge.foundSubtitle(url,'');
                    }
                    return;
                  }
                  var isM3u8=t.indexOf('#EXTM3U')===0||c.indexOf('mpegurl')>=0||/\.m3u8(\?|#|$)/i.test(url);
                  var isMpd=c.indexOf('dash+xml')>=0||t.indexOf('<MPD')>=0||t.indexOf('<mpd')>=0||/\.mpd(\?|#|$)/i.test(url);
                  var isVid=c.indexOf('video/')>=0||/\.(mp4|mkv|webm)(\?|#|$)/i.test(url);
                  if(isM3u8||isMpd||isVid){
                    var isMaster=(isM3u8&&(t.indexOf('#EXT-X-STREAM-INF')>=0||/master\.m3u8|playlist\.m3u8/i.test(url)))||isMpd;
                    var isDrm=DRM_RE.test(t);
                    try{
                      window.__hikariCapturedStreams=window.__hikariCapturedStreams||[];
                      if(window.__hikariCapturedStreams.indexOf(url)<0){
                        window.__hikariCapturedStreams.push(url);
                        if(window.__hikariCapturedStreams.length>40)window.__hikariCapturedStreams.shift();
                      }
                    }catch(x){}
                    if(window.HikariBridge&&window.HikariBridge.foundVideo){
                      window.HikariBridge.foundVideo(url,location.href||'',!!isM3u8,!!isMpd,!!isMaster,!!isDrm);
                    }
                  }
                }catch(e){}
              }
              if(window.fetch){
                var origFetch=window.fetch;
                window.fetch=function(input,init){
                  var reqUrl=typeof input==='string'?input:(input&&input.url?input.url:'');
                  return origFetch.apply(this,arguments).then(function(resp){
                    try{
                      var u=resp.url||reqUrl;
                      if(!u||SEG_RE.test(u))return resp;
                      var ct=resp.headers?resp.headers.get('content-type'):'';
                      var c=(ct||'').toLowerCase();
                      if(SUB_RE.test(u)||c.indexOf('text/vtt')>=0||c.indexOf('ttml+xml')>=0){
                        report(u,c,'');
                      }else if(c.indexOf('video/')>=0){
                        report(u,c,'');
                      }else if(c.indexOf('mpegurl')>=0||c.indexOf('dash+xml')>=0||c.indexOf('text/')>=0||c.indexOf('octet-stream')>=0||c===''||/m3u8|playlist|master|manifest|proxy|stream/i.test(u)){
                        resp.clone().text().then(function(txt){
                          if(txt&&txt.length<500000){
                            var head=txt.slice(0,2048);
                            if(head.indexOf('#EXTM3U')>=0||head.indexOf('<MPD')>=0||head.indexOf('<mpd')>=0||head.indexOf('WEBVTT')===0){
                              report(u,c,head);
                            }
                          }
                        }).catch(function(){});
                      }
                    }catch(e){}
                    return resp;
                  });
                };
              }
              if(window.XMLHttpRequest){
                var origOpen=XMLHttpRequest.prototype.open;
                var origSend=XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open=function(m,u){
                  this.__hikariUrl=typeof u==='string'?u:'';
                  return origOpen.apply(this,arguments);
                };
                XMLHttpRequest.prototype.send=function(){
                  var xhr=this;
                  xhr.addEventListener('load',function(){
                    try{
                      var u=xhr.responseURL||xhr.__hikariUrl||'';
                      if(!u||SEG_RE.test(u))return;
                      var ct=xhr.getResponseHeader('content-type')||'';
                      var txt='';
                      if(!xhr.responseType||xhr.responseType==='text'){
                        txt=(xhr.responseText||'').slice(0,2048);
                      }
                      report(u,ct,txt);
                    }catch(e){}
                  });
                  return origSend.apply(this,arguments);
                };
              }
            })();
        """.trimIndent()

        /** Capture-phase <video> playback listener so Kotlin knows which video the user
         *  actually started playing (duration, resolution, muted/loop preview flags, and <track> subs). */
        private val PLAY_TRACKER_JS = """
            (function(){
              if(window.__hikariPlayTracker)return;
              window.__hikariPlayTracker=true;
              function inspectVideo(v,isPlaying){
                try{
                  if(!v||v.tagName!=='VIDEO')return;
                  var src=v.currentSrc||v.src||(v.querySelector('source')&&v.querySelector('source').src)||'';
                  var dur=(typeof v.duration==='number'&&isFinite(v.duration))?v.duration:0;
                  var w=v.videoWidth||v.clientWidth||0;
                  var h=v.videoHeight||v.clientHeight||0;
                  var muted=!!v.muted;
                  var loop=!!v.loop;
                  var autoplay=!!v.autoplay;
                  if(window.HikariBridge&&window.HikariBridge.reportPlayback){
                    window.HikariBridge.reportPlayback(src,dur,w,h,muted,loop,autoplay,!!isPlaying);
                  }
                  if(window.HikariBridge&&window.HikariBridge.foundSubtitle){
                    v.querySelectorAll('track').forEach(function(t){
                      var tu=t.src||t.getAttribute('src')||'';
                      if(tu&&tu.indexOf('http')===0){
                        window.HikariBridge.foundSubtitle(tu,t.srclang||t.label||'Sub');
                      }
                    });
                  }
                }catch(e){}
              }
              ['play','playing','pause','ended','loadedmetadata','durationchange'].forEach(function(ev){
                document.addEventListener(ev,function(e){
                  if(e&&e.target&&e.target.tagName==='VIDEO'){
                    var playingNow=(ev==='play'||ev==='playing')||(!e.target.paused&&!e.target.ended&&ev!=='pause'&&ev!=='ended');
                    inspectVideo(e.target,playingNow);
                  }
                },true);
              });
            })();
        """.trimIndent()

        /** Lazy HLS polyfill: zero CDN traffic and zero polling unless an unplayable .m3u8 <video> appears. */
        private val VIDEO_POLYFILL_JS = """
            (function(){
              if(window.__hikariHlsInit)return;
              window.__hikariHlsInit=true;
              var loadingHls=false;
              function needsHls(v){
                try{
                  v.setAttribute('playsinline','');
                  v.setAttribute('webkit-playsinline','');
                  if(v.__hikariHlsAttached)return null;
                  var src=v.currentSrc||v.src||(v.querySelector('source')&&v.querySelector('source').src)||(v.getAttribute('data-src')||'');
                  if(!src||src.indexOf('.m3u8')<0||src.indexOf('blob:')===0)return null;
                  if(v.canPlayType&&v.canPlayType('application/vnd.apple.mpegurl'))return null;
                  return src;
                }catch(_){return null;}
              }
              function attach(v){
                var src=needsHls(v);
                if(!src)return;
                if(!window.Hls){ensureLib();return;}
                if(!window.Hls.isSupported())return;
                try{
                  var hls=new window.Hls({enableWorker:true,lowLatencyMode:true});
                  hls.loadSource(src);
                  hls.attachMedia(v);
                  v.__hikariHlsAttached=hls;
                }catch(_){}
              }
              function scan(){
                try{
                  var vs=document.getElementsByTagName('video');
                  for(var i=0;i<vs.length;i++)attach(vs[i]);
                }catch(_){}
              }
              function ensureLib(){
                if(loadingHls||window.Hls)return;
                loadingHls=true;
                var urls=[
                  'https://cdn.jsdelivr.net/npm/hls.js@1.5.13/dist/hls.min.js',
                  'https://unpkg.com/hls.js@1.5.13/dist/hls.min.js'
                ];
                var idx=0;
                function next(){
                  if(window.Hls||idx>=urls.length)return;
                  var s=document.createElement('script');
                  s.src=urls[idx++];
                  s.async=true;
                  s.onload=function(){scan();};
                  s.onerror=next;
                  (document.head||document.documentElement).appendChild(s);
                }
                next();
              }
              scan();
              var timer=null;
              try{
                new MutationObserver(function(muts){
                  for(var i=0;i<muts.length;i++){
                    var added=muts[i].addedNodes;
                    for(var j=0;j<added.length;j++){
                      var n=added[j];
                      if(n.nodeType===1&&(n.tagName==='VIDEO'||n.tagName==='SOURCE'||(n.getElementsByTagName&&n.getElementsByTagName('video').length>0))){
                        if(!timer)timer=setTimeout(function(){timer=null;scan();},150);
                        return;
                      }
                    }
                  }
                }).observe(document.body||document.documentElement,{childList:true,subtree:true});
              }catch(_){}
            })();
        """.trimIndent()

        /** Returns the current page's <video>/<source>/iframe/data-src stream URLs and episode hints. */
        private val VIDEO_SCAN_JS = """
            (function(){
              var out=[];
              var re=/https?:\/\/[^\s"'<>\\]+?(?:\.(?:m3u8|mp4|mpd|mkv|webm)(?:\?[^\s"'<>\\]*)?|(?:m3u8|playlist|master|manifest|stream|videoplayback)[^\s"'<>\\]*)/gi;
              function addUrl(u){
                if(!u||typeof u!=='string')return;
                u=u.replace(/\\u002F/gi,'/').replace(/\\\//g,'/').replace(/&amp;/g,'&').trim();
                if(u.indexOf('http')===0&&out.indexOf(u)<0)out.push(u);
              }
              function scanRoot(root){
                if(!root||!root.querySelectorAll)return;
                root.querySelectorAll('video').forEach(function(v){
                  var s=v.currentSrc||v.src||(v.querySelector('source')&&v.querySelector('source').src)||v.getAttribute('data-src')||v.getAttribute('data-video')||v.getAttribute('data-stream')||v.getAttribute('data-file')||'';
                  if(s&&s.indexOf('blob:')!==0)addUrl(s);
                  if(v.__hikariLastSrc&&v.__hikariLastSrc.indexOf('http')===0)addUrl(v.__hikariLastSrc);
                  if(v.shadowRoot)scanRoot(v.shadowRoot);
                });
                root.querySelectorAll('video source,source,[data-src],[data-video],[data-stream],[data-file]').forEach(function(el){
                  var cand=el.src||el.getAttribute('data-src')||el.getAttribute('data-video')||el.getAttribute('data-stream')||el.getAttribute('data-file')||'';
                  if(cand&&cand.indexOf('blob:')!==0)addUrl(cand);
                });
                root.querySelectorAll('iframe').forEach(function(f){
                  addUrl(f.src||f.getAttribute('data-src')||'');
                  try{
                    var doc=f.contentDocument;
                    if(doc)scanRoot(doc);
                  }catch(x){}
                });
              }
              try{
                var mUrl=location.href.match(/\/watch\/(?:tv|series)\/[^/]+\/(\d+)\/(\d+)/i);
                if(mUrl&&window.HikariBridge&&window.HikariBridge.reportEpisode){
                  window.HikariBridge.reportEpisode(parseInt(mUrl[1],10)||0,parseInt(mUrl[2],10)||0);
                }
                var activeEp=document.querySelector('[class*="episode"][class*="active"],[data-active="true"],[aria-selected="true"]');
                if(activeEp){
                  var txt=(activeEp.getAttribute('data-ep')||activeEp.getAttribute('data-episode')||activeEp.innerText||'');
                  var em=txt.match(/(?:s(\d+)\s*e|episode\s*|ep\.?\s*|^)(\d+)/i);
                  if(em&&window.HikariBridge&&window.HikariBridge.reportEpisode){
                    window.HikariBridge.reportEpisode(parseInt(em[1],10)||0,parseInt(em[2],10)||0);
                  }
                }
                scanRoot(document);
                try{
                  if(window.jwplayer&&typeof window.jwplayer==='function'){
                    var jw=window.jwplayer();
                    if(jw&&typeof jw.getPlaylist==='function'){
                      var pl=jw.getPlaylist()||[];
                      pl.forEach(function(it){
                        if(it&&it.file)addUrl(it.file);
                        if(it&&Array.isArray(it.sources))it.sources.forEach(function(sc){if(sc&&sc.file)addUrl(sc.file);});
                      });
                    }
                  }
                }catch(x){}
                if(Array.isArray(window.__hikariCapturedStreams)){
                  window.__hikariCapturedStreams.forEach(function(u){addUrl(u);});
                }
              }catch(e){}
              return JSON.stringify(out);
            })();
        """.trimIndent()

        /** On-demand fallback scan (only runs when user taps Grab with zero active captures). */
        private val VIDEO_SCAN_FALLBACK_JS = """
            (function(){
              var out=[];
              var re=/https?:\/\/[^\s"'<>\\]+?\.(?:m3u8|mpd|mp4|mkv|webm)(?:\?[^\s"'<>\\]*)?/gi;
              try{
                if(window.performance&&performance.getEntriesByType){
                  performance.getEntriesByType('resource').forEach(function(r){
                    var u=(r&&r.name)||'';
                    if(u.indexOf('http')===0&&re.test(u)&&out.indexOf(u)<0){
                      re.lastIndex=0;
                      out.push(u);
                    }
                    re.lastIndex=0;
                  });
                }
                if(out.length===0){
                  var html=(document.documentElement&&document.documentElement.innerHTML)||'';
                  var m=html.match(re)||[];
                  for(var i=0;i<m.length&&i<15;i++){
                    var u=m[i].replace(/\\u002F/gi,'/').replace(/\\\//g,'/').replace(/&amp;/g,'&').trim();
                    if(u.indexOf('http')===0&&out.indexOf(u)<0)out.push(u);
                  }
                }
              }catch(e){}
              return JSON.stringify(out);
            })();
        """.trimIndent()

        private val SUBTITLE_SCAN_JS = """
            (function(){
              var subs=[];
              try{
                document.querySelectorAll('track').forEach(function(t){
                  var u=t.src||t.getAttribute('src')||'';
                  if(u&&u.indexOf('http')===0){
                    subs.push({url:u,lang:t.srclang||t.label||'Sub'});
                  }
                });
              }catch(e){}
              return JSON.stringify(subs);
            })();
        """.trimIndent()


        /** Event-driven stuck-video detector (zero polling). */
        private val STUCK_MONITOR_JS = """
            (function(){
              if(window.__hikariStuckMon)return;
              window.__hikariStuckMon=true;
              var timers=new WeakMap();
              function clearT(v){
                var t=timers.get(v);
                if(t){clearTimeout(t);timers.delete(v);}
              }
              function arm(v,delay){
                if(!v||v.tagName!=='VIDEO')return;
                var src=v.currentSrc||v.src||(v.querySelector('source')&&v.querySelector('source').src)||'';
                if(!src||src.indexOf('http')!==0){clearT(v);return;}
                if(v.__hikariSrc!==src){v.__hikariSrc=src;v.__hikariStuckFired=false;clearT(v);}
                if(v.__hikariStuckFired||timers.has(v))return;
                timers.set(v,setTimeout(function(){
                  timers.delete(v);
                  if(v.__hikariStuckFired)return;
                  if(v.error!==null||(!v.paused&&v.readyState<2&&!v.videoWidth)){
                    v.__hikariStuckFired=true;
                    try{HikariBridge.stuckVideo(src);}catch(_){}
                  }
                },delay));
              }
              ['error','stalled','waiting'].forEach(function(ev){
                document.addEventListener(ev,function(e){
                  if(e&&e.target&&e.target.tagName==='VIDEO'){
                    arm(e.target,ev==='error'?2000:9000);
                  }
                },true);
              });
              ['playing','canplay','pause','ended'].forEach(function(ev){
                document.addEventListener(ev,function(e){
                  if(e&&e.target&&e.target.tagName==='VIDEO')clearT(e.target);
                },true);
              });
            })();
        """.trimIndent()

        private val CLIENT_ERROR_GUARD_JS = """
            (function(){
              if(window.__hikariClientErrGuard)return;
              window.__hikariClientErrGuard=true;
              var triggered=false;
              function check(){
                if(triggered)return;
                try{
                  var txt=(document.body&&(document.body.innerText||document.body.textContent)||'').toLowerCase();
                  if(!txt||txt.length<8)return;
                  var hit=/android.*error|client[ -]?side error|unsupported device|unsupported browser|not supported on android|player error|playback error|media source error|unable to play/i.test(txt);
                  if(hit){
                    triggered=true;
                    if(window.HikariBridge&&window.HikariBridge.reportClientError){
                      window.HikariBridge.reportClientError(txt.slice(0,120));
                    }
                  }
                }catch(e){}
              }
              setTimeout(check,1800);
              setTimeout(check,4200);
            })();
        """.trimIndent()

        private val ELEMENT_BLOCK_JS = """
            (function(){
              if(window.__hikariBlockerInit)return;
              window.__hikariBlockerInit=true;
              window.__hikariBlockerActive=false;
              window.__hikariBlocks=window.__hikariBlocks||[];
              window.__hikariBlockRegistry=[];
              window.__hikariPendingEl=null;
              function clearPending(){
                if(window.__hikariPendingEl){
                  try{
                    window.__hikariPendingEl.style.removeProperty('outline');
                    window.__hikariPendingEl.style.removeProperty('outline-offset');
                  }catch(e){}
                  window.__hikariPendingEl=null;
                }
              }
              function hideAll(){
                var sels=window.__hikariBlocks||[];
                for(var i=0;i<sels.length;i++){
                  try{
                    var els=document.querySelectorAll(sels[i]);
                    for(var j=0;j<els.length;j++){
                      var e=els[j];
                      if(!e||!e.parentNode)continue;
                      // Re-apply every pass: sites reset inline styles and the
                      // element would otherwise flicker back into view.
                      if(!e.__hikariBlocked){
                        e.__hikariBlocked=true;
                        window.__hikariBlockRegistry.push({el:e,sel:sels[i]});
                      }
                      e.style.setProperty('display','none','important');
                      e.style.setProperty('pointer-events','none','important');
                    }
                  }catch(e){}
                }
              }
              window.__hikariHideAll=hideAll;
              function restoreOne(sel){
                var rem=[];
                for(var i=0;i<window.__hikariBlockRegistry.length;i++){
                  var en=window.__hikariBlockRegistry[i];
                  if(en.sel===sel){
                    try{
                      en.el.__hikariBlocked=false;
                      en.el.style.removeProperty('display');
                      en.el.style.removeProperty('pointer-events');
                    }catch(e){}
                    rem.push(i);
                  }
                }
                for(var k=rem.length-1;k>=0;k--)window.__hikariBlockRegistry.splice(rem[k],1);
                var bi=window.__hikariBlocks.indexOf(sel);
                if(bi>=0)window.__hikariBlocks.splice(bi,1);
              }
              window.__hikariRestoreSelector=restoreOne;
              function restoreAll(){
                for(var i=0;i<window.__hikariBlockRegistry.length;i++){
                  var en=window.__hikariBlockRegistry[i];
                  try{
                    en.el.__hikariBlocked=false;
                    en.el.style.removeProperty('display');
                    en.el.style.removeProperty('pointer-events');
                  }catch(e){}
                }
                window.__hikariBlockRegistry=[];
                window.__hikariBlocks=[];
              }
              window.__hikariRestoreAll=restoreAll;
              window.__hikariBlockerToggle=function(){
                window.__hikariBlockerActive=!window.__hikariBlockerActive;
                if(!window.__hikariBlockerActive)clearPending();
                return window.__hikariBlockerActive;
              };
              function esc(s){return String(s).replace(/[^a-zA-Z0-9_-]/g,function(c){return '\\'+c;});}
              function buildSelector(el){
                if(!el||el===document.documentElement||el===document.body)return '';
                if(el.id){return '#'+esc(el.id);}
                var t=el;
                for(var k=0;k<4;k++){
                  var r=t.getBoundingClientRect?t.getBoundingClientRect():null;
                  if(r&&(r.width>=24&&r.height>=16))break;
                  if(!t.parentElement||t.parentElement===document.body)break;
                  t=t.parentElement;
                }
                var parts=[];
                var cur=t;
                while(cur&&cur!==document.documentElement&&parts.length<3){
                  var tag=(cur.tagName||'').toLowerCase();
                  if(!tag)break;
                  var seg=tag;
                  var cls=[].slice.call(cur.classList).filter(function(c){return c&&c.length>1&&!c.match(/^(css-|sc-|_)/);});
                  if(cls.length)seg+='.'+cls.slice(0,2).map(esc).join('.');
                  var parent=cur.parentElement;
                  if(parent){
                    var sameTag=[].slice.call(parent.children).filter(function(s){return (s.tagName||'').toLowerCase()===tag;});
                    if(sameTag.length>1)seg+=':nth-of-type('+(sameTag.indexOf(cur)+1)+')';
                  }
                  parts.unshift(seg);
                  cur=cur.parentElement;
                }
                return parts.join(' > ');
              }
              function highlight(el){
                clearPending();
                try{
                  el.style.setProperty('outline','3px solid #ff1744','important');
                  el.style.setProperty('outline-offset','2px','important');
                  el.scrollIntoView({block:'center',inline:'center',behavior:'smooth'});
                }catch(e){}
                window.__hikariPendingEl=el;
              }
              function block(el){
                clearPending();
                var sel=buildSelector(el);
                if(!sel){window.__hikariBlockerActive=false;return;}
                el.__hikariBlocked=true;
                el.style.setProperty('display','none','important');
                el.style.setProperty('pointer-events','none','important');
                window.__hikariBlockRegistry.push({el:el,sel:sel});
                window.__hikariBlocks.push(sel);
                window.__hikariBlockerActive=false;
                try{HikariBridge.blockElement(sel);}catch(e){}
              }
              document.addEventListener('pointerdown',function(e){
                if(!window.__hikariBlockerActive)return;
                e.stopImmediatePropagation();
                e.preventDefault();
              },true);
              document.addEventListener('click',function(e){
                if(!window.__hikariBlockerActive)return;
                e.stopImmediatePropagation();
                e.preventDefault();
                var el=e.target&&e.target.nodeType===3?e.target.parentElement:e.target;
                if(window.__hikariPendingEl===el){
                  block(el);
                }else{
                  highlight(el);
                }
              },true);
              var hideTimer=null;
              function scheduleHide(){
                if(!window.__hikariBlocks||window.__hikariBlocks.length===0)return;
                if(hideTimer)return;
                hideTimer=setTimeout(function(){hideTimer=null;hideAll();},150);
              }
              try{new MutationObserver(scheduleHide).observe(document.documentElement,{childList:true,subtree:true});}catch(e){}
              if(window.__hikariBlocks&&window.__hikariBlocks.length>0)hideAll();
            })();
        """.trimIndent()

        private val TRANSLATE_JS = """
            (function(){
              if(window.__hikariTranslateInit)return;
              window.__hikariTranslateInit=true;
              var cache={};        // original text -> translated text
              var done={};         // original text that can't be translated (skip forever)
              var texts={};        // original text -> [text nodes waiting]
              var pending={};      // request id -> {keys:[], nodes:[[]]}
              var inFlight=false;
              var reqCounter=0;
              var walker=null;
              var applied=new WeakSet();
              var EN_STOP=/^(the|and|of|to|in|is|are|was|were|for|with|on|at|by|this|that|these|those|you|your|we|our|they|their|them|it|its|a|an|or|but|as|from|not|be|have|has|had|i|me|my|do|does|did|what|which|who|when|where|why|there|here|can|will|would|should|could|then|than|so|if|up|out|about|just|more|most|all|any|some|also|only|into|over|under|no|yes)$/i;
              function looksEnglish(t){
                var m=t.match(/[A-Za-z]+/g);
                if(!m)return false;
                for(var i=0;i<m.length;i++){if(EN_STOP.test(m[i]))return true;}
                return false;
              }
              function worth(text){
                var t=(text||'').trim();
                if(t.length<2)return false;
                if(!/[A-Za-z\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF\u3040-\u30FF\u3400-\u9FFF\uAC00-\uD7AF\uF900-\uFAFF]/.test(t))return false;
                if(/^[\d\s.,!?%$#@&*()\/\-+='"<>\[\]{}|\\:;_~^`\u00A0]+$/.test(t))return false;
                if(cache[t]||done[t])return false;
                if(/^[\x00-\x7F]+$/.test(t)&&looksEnglish(t))return false;
                return true;
              }
              function shouldSkip(node){
                var p=node.parentElement;
                if(!p)return true;
                var tag=p.tagName;
                if(tag==='SCRIPT'||tag==='STYLE'||tag==='NOSCRIPT'||tag==='TEXTAREA'||tag==='INPUT'||tag==='SELECT'||tag==='OPTION'||tag==='CODE'||tag==='PRE'||tag==='IFRAME')return true;
                if(p.isContentEditable)return true;
                if(tag==='A'){var h=(p.getAttribute('href')||'').trim();if(h&&(node.nodeValue||'').trim()===h)return true;}
                if(applied.has(node))return true;
                return false;
              }
              function process(node){
                var v=node.nodeValue;
                if(!v||!v.trim())return;
                if(cache[v]){
                  if(node.nodeValue===v){node.nodeValue=cache[v];applied.add(node);}
                  return;
                }
                if(!worth(v))return;
                (texts[v]=texts[v]||[]).push(node);
              }
              function flush(){
                if(inFlight)return;
                var keys=Object.keys(texts);
                if(!keys.length)return;
                var batch=[],nodes=[];
                for(var i=0;i<keys.length&&batch.length<40;i++){
                  var k=keys[i];
                  var list=texts[k]||[];
                  var alive=false;
                  for(var j=0;j<list.length;j++){if(list[j]&&list[j].parentNode){alive=true;break;}}
                  if(!alive){delete texts[k];continue;}
                  batch.push(k);
                  nodes.push(list);
                  delete texts[k];
                }
                if(!batch.length)return;
                var id='t'+(reqCounter++);
                pending[id]={keys:batch,nodes:nodes};
                inFlight=true;
                try{window.HikariBridge.translate(id,JSON.stringify(batch));}
                catch(e){inFlight=false;delete pending[id];}
              }
              window.__hikariTransResult=function(id,results){
                var p=pending[id];
                delete pending[id];
                if(!p){inFlight=false;return;}
                for(var i=0;i<p.keys.length;i++){
                  var orig=p.keys[i];
                  var tr=(results&&results[i])||'';
                  if(!tr||!tr.trim()||tr===orig){done[orig]=true;continue;}
                  cache[orig]=tr;
                  var list=p.nodes[i]||[];
                  for(var j=0;j<list.length;j++){
                    var n=list[j];
                    if(n&&n.parentNode&&n.nodeValue===orig){n.nodeValue=tr;applied.add(n);}
                  }
                }
                inFlight=false;
                setTimeout(function(){scan();},50);
              };
              function scan(){
                try{
                  if(!document.body){setTimeout(scan,400);return;}
                  if(walker&&walker.currentNode&&!document.documentElement.contains(walker.currentNode))walker=null;
                  if(!walker)walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null);
                  var n,count=0,exhausted=true;
                  while((n=walker.nextNode())){
                    if(!n.nodeValue||!n.nodeValue.trim())continue;
                    if(shouldSkip(n))continue;
                    process(n);
                    if(++count>=1500){exhausted=false;break;}
                  }
                  if(exhausted)walker=null;
                  flush();
                }catch(e){walker=null;}
              }
              var timer=null;
              function schedule(){if(timer)return;timer=setTimeout(function(){timer=null;scan();},250);}
              try{new MutationObserver(schedule).observe(document.documentElement,{childList:true,subtree:true,characterData:true});}catch(e){}
              setInterval(scan,4000);
              setTimeout(scan,150);
            })();
        """.trimIndent()
    }
}
