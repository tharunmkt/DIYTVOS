package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

object UpdateCenterEngine {

    const val GITHUB_RELEASES_URL = "https://api.github.com/repos/tharunmkt/DIYTVOS/releases"
    const val PREFS_NAME = "diytvos_update_prefs"
    const val KEY_AUTO_CHECK = "auto_check_updates"
    const val KEY_LAST_CHECK = "last_check_time"
    const val KEY_CACHED_RELEASE = "cached_release_json"

    const val MAX_APK_SIZE_BYTES = 50 * 1024 * 1024L // 50 MB
    private val TRUSTED_HOST_SUFFIXES = listOf("github.com", "githubusercontent.com")

    data class ReleaseAsset(
        val name: String,
        val sizeBytes: Long,
        val downloadUrl: String
    )

    data class ReleaseInfo(
        val tagName: String,
        val title: String,
        val publishedAt: String,
        val body: String,
        val assets: List<ReleaseAsset>,
        val compatibleApkUrl: String?,
        val compatibleApkSize: Long
    )

    data class InstalledVersion(
        val versionName: String,
        val versionCode: Long
    )

    private fun isTrustedHost(host: String?): Boolean {
        if (host.isNullOrEmpty()) return false
        val lower = host.lowercase(Locale.ROOT)
        return TRUSTED_HOST_SUFFIXES.any { lower == it || lower.endsWith(".$it") }
    }

    fun getInstalledVersion(c: Context): InstalledVersion {
        return try {
            val pInfo = c.packageManager.getPackageInfo(c.packageName, 0)
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode.toLong()
            }
            InstalledVersion(pInfo.versionName ?: "1.0.0", vCode)
        } catch (_: Exception) {
            InstalledVersion("1.0.0", 1L)
        }
    }

    fun isAutoCheckEnabled(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_CHECK, true)
    }

    fun setAutoCheckEnabled(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun getLastCheckTime(c: Context): Long {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK, 0L)
    }

    suspend fun fetchLatestRelease(c: Context): ReleaseInfo? = withContext(Dispatchers.IO) {
        try {
            val url = URL(GITHUB_RELEASES_URL)
            if (!url.protocol.equals("https", ignoreCase = true) || !isTrustedHost(url.host)) {
                return@withContext null
            }

            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "DIYTVOS-Launcher")
            conn.setRequestProperty("Accept", "application/vnd.github.v3+json")
            conn.connectTimeout = 12000
            conn.readTimeout = 12000

            val code = conn.responseCode
            if (code in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .putString(KEY_CACHED_RELEASE, text)
                    .apply()

                val releasesArr = JSONArray(text)
                if (releasesArr.length() > 0) {
                    val latestJson = releasesArr.getJSONObject(0)
                    return@withContext parseReleaseInfo(latestJson)
                }
            } else {
                conn.disconnect()
            }
        } catch (_: Exception) {}

        // Fallback to cached release if offline
        val cached = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_CACHED_RELEASE, null)
        if (!cached.isNullOrEmpty()) {
            try {
                val arr = JSONArray(cached)
                if (arr.length() > 0) {
                    return@withContext parseReleaseInfo(arr.getJSONObject(0))
                }
            } catch (_: Exception) {}
        }

        null
    }

    private fun parseReleaseInfo(json: JSONObject): ReleaseInfo {
        val tag = json.optString("tag_name", "v1.0.0")
        val title = json.optString("name", tag)
        val published = json.optString("published_at", "")
        val body = json.optString("body", "No release notes available.")

        val assetsList = mutableListOf<ReleaseAsset>()
        var compUrl: String? = null
        var compSize: Long = 0L

        val assetsArr = json.optJSONArray("assets")
        if (assetsArr != null) {
            for (i in 0 until assetsArr.length()) {
                val a = assetsArr.getJSONObject(i)
                val name = a.optString("name", "")
                val size = a.optLong("size", 0L)
                val downloadUrl = a.optString("browser_download_url", "")
                if (name.isNotEmpty() && downloadUrl.isNotEmpty()) {
                    val asset = ReleaseAsset(name, size, downloadUrl)
                    assetsList.add(asset)

                    // Find compatible APK (prefer armeabi-v7a or .apk)
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        if (compUrl == null || name.contains("armeabi-v7a", ignoreCase = true) || name.contains("tv", ignoreCase = true)) {
                            compUrl = downloadUrl
                            compSize = size
                        }
                    }
                }
            }
        }

        return ReleaseInfo(
            tagName = tag,
            title = title,
            publishedAt = published,
            body = body,
            assets = assetsList,
            compatibleApkUrl = compUrl,
            compatibleApkSize = compSize
        )
    }

    fun hasNewerVersion(c: Context, release: ReleaseInfo): Boolean {
        val installed = getInstalledVersion(c)
        val releaseTag = release.tagName.removePrefix("v").removePrefix("V").trim()
        val installedTag = installed.versionName.removePrefix("v").removePrefix("V").trim()

        return try {
            val relParts = releaseTag.split('.').mapNotNull { it.toIntOrNull() }
            val instParts = installedTag.split('.').mapNotNull { it.toIntOrNull() }
            for (i in 0 until maxOf(relParts.size, instParts.size)) {
                val r = relParts.getOrElse(i) { 0 }
                val inst = instParts.getOrElse(i) { 0 }
                if (r > inst) return true
                if (r < inst) return false
            }
            false
        } catch (_: Exception) {
            releaseTag != installedTag
        }
    }

    suspend fun downloadApk(c: Context, apkUrl: String, onProgress: (Int) -> Unit): File? = withContext(Dispatchers.IO) {
        var currentUrl = apkUrl
        val dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(c.filesDir, "downloads")
        if (!dir.exists()) dir.mkdirs()

        val partFile = File(dir, "diytvos-update.apk.part")
        val finalFile = File(dir, "diytvos-update.apk")

        if (partFile.exists()) partFile.delete()
        if (finalFile.exists()) finalFile.delete()

        var redirects = 0
        val maxRedirects = 5

        try {
            while (redirects < maxRedirects) {
                val parsedUrl = URL(currentUrl)
                if (!parsedUrl.protocol.equals("https", ignoreCase = true) || !isTrustedHost(parsedUrl.host)) {
                    if (partFile.exists()) partFile.delete()
                    return@withContext null
                }

                val conn = parsedUrl.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "DIYTVOS-Launcher")
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.connect()

                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrEmpty()) {
                        if (partFile.exists()) partFile.delete()
                        return@withContext null
                    }
                    currentUrl = if (loc.startsWith("http://") || loc.startsWith("https://")) loc else URL(parsedUrl, loc).toString()
                    redirects++
                    continue
                }

                if (code !in 200..299) {
                    conn.disconnect()
                    if (partFile.exists()) partFile.delete()
                    return@withContext null
                }

                val totalBytes = conn.contentLengthLong
                if (totalBytes > MAX_APK_SIZE_BYTES) {
                    conn.disconnect()
                    if (partFile.exists()) partFile.delete()
                    return@withContext null
                }

                val inStream = conn.inputStream
                val outStream = FileOutputStream(partFile)

                val buffer = ByteArray(8192)
                var bytesRead: Int
                var totalRead = 0L

                try {
                    while (inStream.read(buffer).also { bytesRead = it } != -1) {
                        outStream.write(buffer, 0, bytesRead)
                        totalRead += bytesRead

                        if (totalRead > MAX_APK_SIZE_BYTES) {
                            throw IllegalStateException("Download size exceeded max limit")
                        }

                        if (totalBytes > 0) {
                            val pct = ((totalRead * 100L) / totalBytes).toInt()
                            onProgress(pct.coerceIn(0, 100))
                        }
                    }
                    outStream.flush()
                } finally {
                    outStream.close()
                    inStream.close()
                    conn.disconnect()
                }

                if (totalRead <= 0L || (totalBytes > 0 && totalRead != totalBytes)) {
                    if (partFile.exists()) partFile.delete()
                    return@withContext null
                }

                if (partFile.renameTo(finalFile)) {
                    return@withContext finalFile
                } else {
                    if (partFile.exists()) partFile.delete()
                    return@withContext null
                }
            }
        } catch (_: Exception) {
            if (partFile.exists()) partFile.delete()
            if (finalFile.exists()) finalFile.delete()
        }

        null
    }

    fun verifyApkSigningCertificate(c: Context, apkFile: File): Boolean {
        return try {
            val pm = c.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }

            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            val installedInfo = pm.getPackageInfo(c.packageName, flags) ?: return false

            val archiveCerts = getCertificateDigests(archiveInfo)
            val installedCerts = getCertificateDigests(installedInfo)

            archiveCerts.isNotEmpty() && installedCerts.isNotEmpty() && archiveCerts.first() == installedCerts.first()
        } catch (_: Exception) {
            false
        }
    }

    private fun getCertificateDigests(pInfo: PackageInfo): List<String> {
        val list = mutableListOf<String>()
        try {
            val md = MessageDigest.getInstance("SHA-256")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pInfo.signingInfo != null) {
                val sigs = if (pInfo.signingInfo.hasMultipleSigners()) {
                    pInfo.signingInfo.apkContentsSigners
                } else {
                    pInfo.signingInfo.signingCertificateHistory
                }
                for (sig in sigs) {
                    val digest = md.digest(sig.toByteArray())
                    list.add(digest.joinToString("") { "%02x".format(it) })
                }
            } else {
                @Suppress("DEPRECATION")
                val sigs = pInfo.signatures
                if (sigs != null) {
                    for (sig in sigs) {
                        val digest = md.digest(sig.toByteArray())
                        list.add(digest.joinToString("") { "%02x".format(it) })
                    }
                }
            }
        } catch (_: Exception) {}
        return list
    }

    fun installApk(c: Context, apkFile: File): String {
        if (!apkFile.exists() || apkFile.length() <= 0) return "Downloaded APK file is invalid"

        val pInfo = c.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        if (pInfo != null && pInfo.packageName != null && pInfo.packageName != c.packageName) {
            return "Package name mismatch (${pInfo.packageName} vs ${c.packageName})"
        }

        if (!verifyApkSigningCertificate(c, apkFile)) {
            return "APK signing certificate mismatch or invalid signatures"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!c.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(intent)
                return "Please grant Unknown Apps installation permission, then tap Install again."
            }
        }

        return try {
            val apkUri: Uri = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(installIntent)
            "Opening package installer..."
        } catch (e: Exception) {
            "Installation launch error: ${e.localizedMessage}"
        }
    }

    fun cleanupOldDownloads(c: Context) {
        try {
            val dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            if (dir != null && dir.exists()) {
                val files = dir.listFiles()
                if (files != null) {
                    for (f in files) {
                        if (f.name.endsWith(".apk", ignoreCase = true) || f.name.endsWith(".part", ignoreCase = true)) {
                            f.delete()
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }
}
