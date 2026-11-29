package com.hikari.app.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.hikari.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.hikari.app.HikariApp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.io.File

object Updater {

    const val REPO = "ZEROeRR1/hikari"
    const val RELEASES_URL = "https://github.com/$REPO/releases/tag/continuous"
    const val UPDATE_URL = "https://github.com/$REPO/releases/download/continuous/hikari-signed.apk"

    data class UpdateStatus(
        val available: Boolean,
        val currentVersion: String,
        val latestVersion: String,
        val apkUrl: String = UPDATE_URL,
        val releasesUrl: String = RELEASES_URL,
    )

    /** The app version the running APK was built with. */
    fun currentVersion(): String =
        try {
            BuildConfig.VERSION_NAME.ifBlank { "unknown" }
        } catch (e: Throwable) {
            "unknown"
        }

    private fun preferredAssetName(): String =
        if (Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) "hikari-arm64-v8a.apk"
        else "hikari-armeabi-v7a.apk"

    /** The newest non-draft, non-prerelease `v*` release (the `continuous` test
     *  channel is excluded) together with the asset name best suited to this
     *  device, or null when there is nothing to compare against. */
    private class Latest(val tag: String, val asset: String?)

    private fun latestRelease(): Latest? =
        try {
            val json = Http.getString(
                "https://api.github.com/repos/$REPO/releases?per_page=10",
                mapOf("Accept" to "application/vnd.github+json"),
            ) ?: return null
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                if (rel.optBoolean("draft", false) || rel.optBoolean("prerelease", false)) continue
                val tag = rel.optString("tag_name").ifBlank { continue }
                if (tag == "continuous") continue
                val names = rel.optJSONArray("assets")?.let { a ->
                    (0 until a.length()).mapNotNull { k ->
                        a.optJSONObject(k)?.optString("name")?.ifBlank { null }
                    }
                }.orEmpty()
                val want = preferredAssetName()
                // A release published before the split, or one whose per-ABI
                // asset failed to upload, still updates — with the universal APK.
                val asset = when {
                    want in names -> want
                    "hikari.apk" in names -> "hikari.apk"
                    else -> null
                }
                return Latest(tag, asset)
            }
            null
        } catch (e: Exception) {
            null
        }

    /** Dotted version comparison ("1.0.0-fork.2" vs "1.0.0-fork.1") — is [a] newer than [b]? */
    private fun isNewer(a: String, b: String): Boolean {
        fun parts(v: String): List<Long> =
            Regex("\\d+").findAll(v.trim().trimStart('v', 'V'))
                .mapNotNull { it.value.toLongOrNull() }
                .toList()
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0L }
            val y = pb.getOrElse(i) { 0L }
            if (x != y) return x > y
        }
        return false
    }

    private fun parseIsoUtcMs(iso: String): Long? {
        val clean = iso.trim()
        if (clean.isEmpty()) return null
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            fmt.parse(clean)?.time
        }.getOrNull()
    }

    private fun installedLastUpdateMs(): Long = runCatching {
        val app = HikariApp.instance
        app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    /** Checks the GitHub continuous release for a newer build. */
    suspend fun checkForUpdate(): UpdateStatus = withContext(Dispatchers.IO) {
        val current = currentVersion()
        val json = runCatching {
            Http.getString(
                "https://api.github.com/repos/$REPO/releases/tags/continuous",
                mapOf("Accept" to "application/vnd.github+json"),
            )
        }.getOrNull() ?: return@withContext UpdateStatus(
            available = false,
            currentVersion = current,
            latestVersion = current,
            releasesUrl = RELEASES_URL,
        )

        val rel = runCatching { JSONObject(json) }.getOrNull()
            ?: return@withContext UpdateStatus(
                available = false,
                currentVersion = current,
                latestVersion = current,
                releasesUrl = RELEASES_URL,
            )

        // 1. If the continuous release title or notes contain a version (e.g. 1.0.0-fork.2), compare it.
        val verRegex = Regex("\\bv?(\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?)\\b")
        val remoteVer = verRegex.find(rel.optString("name"))?.groupValues?.getOrNull(1)
            ?: verRegex.find(rel.optString("body"))?.groupValues?.getOrNull(1)
        if (!remoteVer.isNullOrBlank()) {
            return@withContext UpdateStatus(
                available = isNewer(remoteVer, current),
                currentVersion = current,
                latestVersion = remoteVer,
                releasesUrl = RELEASES_URL,
            )
        }

        // 2. Fallback: compare the continuous release's latest asset/publish timestamp against install time.
        var remoteMs = parseIsoUtcMs(rel.optString("published_at")) ?: 0L
        val assets = rel.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val aMs = parseIsoUtcMs(assets.optJSONObject(i)?.optString("updated_at").orEmpty()) ?: 0L
                if (aMs > remoteMs) remoteMs = aMs
            }
        }
        val installedMs = installedLastUpdateMs()
        val isNewerBuild = remoteMs > 0L && installedMs > 0L && remoteMs > installedMs + 5L * 60L * 1000L
        UpdateStatus(
            available = isNewerBuild,
            currentVersion = current,
            latestVersion = if (isNewerBuild) "continuous" else current,
            releasesUrl = RELEASES_URL,
        )
    }
        

    suspend fun download(
        context: Context,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        url: String = UPDATE_URL,
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates")
        val apk = File(dir, "hikari-update.apk")
        val ok = Http.downloadTo(url, apk) { d, t -> onProgress(d, t) }
        if (ok && apk.length() > 1_000_000) {
            Result.success(apk)
        } else {
            apk.delete()
            Result.failure(Exception("Download failed or file was empty"))
        }
    }

    fun canInstall(context: Context): Boolean =
        try {
            context.packageManager.canRequestPackageInstalls()
        } catch (e: Throwable) {
            true // very old API / unusual environment — try the install anyway
        }

    fun openInstallSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Hands the APK to the system package installer via a FileProvider URI. */
    fun install(context: Context, apk: File): Boolean {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
