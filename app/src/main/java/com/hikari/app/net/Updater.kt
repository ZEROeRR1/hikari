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
import org.json.JSONArray
import java.io.File

object Updater {

    const val REPO = "ZEROeRR1/hikari"
    const val RELEASES_URL = "https://github.com/$REPO/releases/latest"
    const val UPDATE_URL = "https://github.com/$REPO/releases/latest/download/hikari.apk"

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

    /** The newest non-draft, non-prerelease `v*` release (excluding `continuous`)
     *  together with the direct APK download URL best suited to this device. */
    private class Latest(val tag: String, val apkUrl: String?)

    private fun latestRelease(): Latest? =
        try {
            val json = Http.getString(
                "https://api.github.com/repos/$REPO/releases?per_page=10",
                mapOf("Accept" to "application/vnd.github+json"),
            ) ?: return null
            val arr = JSONArray(json)
            val want = preferredAssetName()
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                if (rel.optBoolean("draft", false) || rel.optBoolean("prerelease", false)) continue
                val tag = rel.optString("tag_name").ifBlank { continue }
                if (tag == "continuous") continue

                val assets = rel.optJSONArray("assets")
                var abiUrl: String? = null
                var universalUrl: String? = null
                var anyApkUrl: String? = null

                if (assets != null) {
                    for (k in 0 until assets.length()) {
                        val a = assets.optJSONObject(k) ?: continue
                        val name = a.optString("name").ifBlank { continue }
                        val url = a.optString("browser_download_url").ifBlank { continue }
                        when {
                            name.equals(want, ignoreCase = true) -> abiUrl = url
                            name.equals("hikari.apk", ignoreCase = true) -> universalUrl = url
                            name.endsWith(".apk", ignoreCase = true) && anyApkUrl == null -> anyApkUrl = url
                        }
                    }
                }
                return Latest(tag, abiUrl ?: universalUrl ?: anyApkUrl)
            }
            null
        } catch (e: Exception) {
            null
        }

    /** Dotted version comparison ("1.1.4-fork" vs "1.1.3-fork") — is [a] newer than [b]? */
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

    /** Checks the latest manual GitHub release for a newer version. */
    suspend fun checkForUpdate(): UpdateStatus = withContext(Dispatchers.IO) {
        val current = currentVersion()
        val latest = latestRelease() ?: return@withContext UpdateStatus(
            available = false,
            currentVersion = current,
            latestVersion = current,
            releasesUrl = RELEASES_URL,
        )
        val cleanLatest = latest.tag.trim().trimStart('v', 'V')
        UpdateStatus(
            available = isNewer(cleanLatest, current),
            currentVersion = current,
            latestVersion = cleanLatest,
            apkUrl = latest.apkUrl ?: UPDATE_URL,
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
