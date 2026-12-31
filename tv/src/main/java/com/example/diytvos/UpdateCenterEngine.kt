package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

object UpdateCenterEngine {

    const val GITHUB_RELEASES_URL = "https://api.github.com/repos/tharunmkt/DIYTVOS/releases"
    const val PREFS_NAME = "diytvos_update_prefs"
    const val KEY_AUTO_CHECK = "auto_check_updates"
    const val KEY_LAST_CHECK = "last_check_time"
    const val KEY_CACHED_RELEASE = "cached_release_json"

    const val MAX_APK_SIZE_BYTES = 50 * 1024 * 1024L // 50 MB
    const val DISK_SPACE_OVERHEAD_BYTES = 8 * 1024 * 1024L // 8 MB safety overhead
    const val MAX_API_RESPONSE_BYTES = 5 * 1024 * 1024L // 5 MB
    const val PINNED_TRUSTED_CERT_SHA256 = "0a3a1dd6ff5cba2cfdf7d1a85b9c0c1c4b7a8e0a882c07c0a381a24968ea4d30"

    enum class DownloadFailure {
        INSUFFICIENT_STORAGE,
        NETWORK_ERROR,
        SERVER_ERROR,
        INVALID_DOWNLOAD,
        PACKAGE_VALIDATION_FAILED,
        CERTIFICATE_VERIFICATION_FAILED,
        FILE_OPERATION_FAILED,
        CANCELLED,
        UNEXPECTED_ERROR
    }

    fun userMessage(failure: DownloadFailure?): String = when (failure) {
        DownloadFailure.INSUFFICIENT_STORAGE -> "Not enough storage space to download the update."
        DownloadFailure.NETWORK_ERROR -> "Unable to connect. Please check your internet connection."
        DownloadFailure.SERVER_ERROR -> "The update server could not complete the request."
        DownloadFailure.INVALID_DOWNLOAD -> "The downloaded update is incomplete or invalid."
        DownloadFailure.PACKAGE_VALIDATION_FAILED -> "This update is not compatible with DIYTVOS."
        DownloadFailure.CERTIFICATE_VERIFICATION_FAILED -> "The update could not be verified and was rejected."
        DownloadFailure.FILE_OPERATION_FAILED -> "Unable to save the downloaded update."
        DownloadFailure.CANCELLED -> "Update download cancelled."
        DownloadFailure.UNEXPECTED_ERROR, null -> "The update could not be completed. Please try again."
    }

    @Volatile
    var lastDownloadFailure: DownloadFailure? = null
        private set

    @Volatile
    var lastDownloadFailureReason: String? = null
        private set

    private val downloadStateLock = Any()
    private val downloadInProgress = AtomicBoolean(false)
    private var cleanupInProgress = false

    internal fun tryAcquireDownloadGuard(): Boolean = synchronized(downloadStateLock) {
        if (cleanupInProgress || downloadInProgress.get()) {
            false
        } else {
            downloadInProgress.compareAndSet(false, true)
        }
    }

    internal fun isDownloadInProgress(): Boolean = synchronized(downloadStateLock) {
        downloadInProgress.get()
    }

    internal fun releaseDownloadGuard() {
        synchronized(downloadStateLock) {
            downloadInProgress.set(false)
        }
    }

    /**
     * Operation-scoped cancellation holder for a single download's active HttpURLConnection.
     * Prevents cross-operation interference and dispatches disconnect() off the caller/main thread.
     */
    internal class CancellableDisconnectHandle(
        private val dispatchDisconnect: (() -> Unit) -> Unit = { action ->
            Thread {
                try { action() } catch (_: Exception) {}
            }.apply {
                isDaemon = true
                name = "diytvos-update-disconnect"
                start()
            }
        }
    ) {
        private val lock = Any()
        private var cancelled = false
        private var closed = false
        private var activeDisconnect: (() -> Unit)? = null

        fun register(disconnect: () -> Unit) {
            val shouldDisconnectNow: Boolean
            synchronized(lock) {
                if (closed) return
                if (cancelled) {
                    shouldDisconnectNow = true
                } else {
                    activeDisconnect = disconnect
                    shouldDisconnectNow = false
                }
            }
            if (shouldDisconnectNow) {
                dispatchDisconnect(disconnect)
            }
        }

        fun clear(disconnect: (() -> Unit)? = null) {
            synchronized(lock) {
                if (disconnect == null || activeDisconnect === disconnect) {
                    activeDisconnect = null
                }
            }
        }

        fun cancel() {
            val target: (() -> Unit)?
            synchronized(lock) {
                if (closed || cancelled) return
                cancelled = true
                target = activeDisconnect
                activeDisconnect = null
            }
            if (target != null) {
                dispatchDisconnect(target)
            }
        }

        fun close() {
            synchronized(lock) {
                closed = true
                activeDisconnect = null
            }
        }
    }

    internal fun runIfNoActiveDownload(block: () -> Unit): Boolean {
        val acquired = synchronized(downloadStateLock) {
            if (downloadInProgress.get() || cleanupInProgress) {
                false
            } else {
                cleanupInProgress = true
                true
            }
        }
        if (!acquired) return false
        return try {
            block()
            true
        } finally {
            synchronized(downloadStateLock) {
                cleanupInProgress = false
            }
        }
    }

    private fun recordFailure(failure: DownloadFailure) {
        lastDownloadFailure = failure
        lastDownloadFailureReason = userMessage(failure)
    }

    private val EXACT_APPROVED_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "codeload.github.com"
    )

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
        return EXACT_APPROVED_HOSTS.contains(lower)
    }

    internal fun isSafeUrl(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        if (!url.userInfo.isNullOrEmpty()) return false // Reject embedded credentials in URL
        if (url.port != -1 && url.port != 443) return false // Reject non-standard ports
        return isTrustedHost(url.host)
    }

    internal fun resolveRedirectUrl(baseUrl: URL, location: String): String {
        val trimmed = location.trim()
        val isAbsoluteHttp = trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        return if (isAbsoluteHttp) trimmed else URL(baseUrl, trimmed).toString()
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
        var currentUrl = GITHUB_RELEASES_URL
        var redirects = 0
        val maxRedirects = 5

        try {
            while (redirects < maxRedirects) {
                val url = URL(currentUrl)
                if (!isSafeUrl(url)) {
                    return@withContext null
                }

                var conn: HttpURLConnection? = null
                try {
                    conn = url.openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "GET"
                    conn.setRequestProperty("User-Agent", "DIYTVOS-Launcher")
                    conn.setRequestProperty("Accept", "application/vnd.github.v3+json")
                    conn.connectTimeout = 12000
                    conn.readTimeout = 12000
                    conn.connect()

                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        if (loc.isNullOrEmpty()) return@withContext null
                        currentUrl = resolveRedirectUrl(url, loc)
                        redirects++
                        continue
                    }

                    if (code in 200..299) {
                        val totalBytes = conn.contentLengthLong
                        if (totalBytes > MAX_API_RESPONSE_BYTES) {
                            return@withContext null
                        }

                        val inStream = conn.inputStream
                        val baos = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var totalRead = 0L

                        try {
                            while (inStream.read(buffer).also { bytesRead = it } != -1) {
                                totalRead += bytesRead
                                if (totalRead > MAX_API_RESPONSE_BYTES) {
                                    throw IllegalStateException("API response exceeded max limit")
                                }
                                baos.write(buffer, 0, bytesRead)
                            }
                        } finally {
                            try { inStream.close() } catch (_: Exception) {}
                        }

                        val text = baos.toString("UTF-8").trim()
                        if (text.isEmpty()) return@withContext null

                        // Validate JSON before saving to preferences/cache
                        val releasesArr = JSONArray(text)
                        if (releasesArr.length() > 0) {
                            val latestJson = releasesArr.getJSONObject(0)
                            val info = parseReleaseInfo(latestJson)
                            if (info != null) {
                                // Parsing succeeded: store timestamp and cached JSON
                                c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                                    .putString(KEY_CACHED_RELEASE, text)
                                    .apply()

                                return@withContext info
                            }
                        }
                    } else {
                        try { conn.errorStream?.close() } catch (_: Exception) {}
                    }
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
                break
            }
        } catch (_: Exception) {}

        // Fallback to cached release if offline or parsing error occurred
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

    private fun parseReleaseInfo(json: JSONObject): ReleaseInfo? {
        val tag = json.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null

        val title = json.optString("name", tag).ifEmpty { tag }
        val published = json.optString("published_at", "").trim()
        val body = json.optString("body", "No release notes available.")

        val assetsList = mutableListOf<ReleaseAsset>()
        val assetsArr = json.optJSONArray("assets") ?: return null
        for (i in 0 until assetsArr.length()) {
            val a = assetsArr.getJSONObject(i)
            val name = a.optString("name", "").trim()
            val size = a.optLong("size", 0L)
            val downloadUrl = a.optString("browser_download_url", "").trim()

            if (name.isNotEmpty() && downloadUrl.isNotEmpty() && size > 0L && size <= MAX_APK_SIZE_BYTES) {
                try {
                    val assetUrl = URL(downloadUrl)
                    if (isSafeUrl(assetUrl)) {
                        assetsList.add(ReleaseAsset(name, size, downloadUrl))
                    }
                } catch (_: Exception) {}
            }
        }

        val compatible = selectCompatibleApkAsset(assetsList) ?: return null

        return ReleaseInfo(
            tagName = tag,
            title = title,
            publishedAt = published,
            body = body,
            assets = assetsList,
            compatibleApkUrl = compatible.downloadUrl,
            compatibleApkSize = compatible.sizeBytes
        )
    }

    internal fun selectCompatibleApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? {
        fun isIncompatibleAbi(lowerName: String): Boolean {
            if (lowerName.contains("universal") || lowerName.contains("armeabi-v7a") || lowerName.contains("armeabi")) {
                return false
            }
            return lowerName.contains("x86_64") ||
                lowerName.contains("x86") ||
                lowerName.contains("amd64") ||
                lowerName.contains("arm64-v8a") ||
                lowerName.contains("arm64")
        }

        val tvTokenRegex = Regex("(^|[-_.])tv([-_.]|$)")

        fun priorityOf(lowerName: String): Int {
            val isDebug = lowerName.contains("debug")
            val isArmV7 = lowerName.contains("armeabi-v7a") || lowerName.contains("armeabi")
            val isTv = tvTokenRegex.containsMatchIn(lowerName)
            return when {
                !isDebug && isArmV7 -> 0
                !isDebug && isTv -> 1
                !isDebug -> 2
                isArmV7 -> 3
                isTv -> 4
                else -> 5
            }
        }

        return assets
            .asSequence()
            .filter { it.name.endsWith(".apk", ignoreCase = true) }
            .filter { it.sizeBytes in 1L..MAX_APK_SIZE_BYTES }
            .filter { !isIncompatibleAbi(it.name.lowercase(Locale.ROOT)) }
            .filter {
                try {
                    isSafeUrl(URL(it.downloadUrl))
                } catch (_: Exception) {
                    false
                }
            }
            .minWithOrNull(
                compareBy<ReleaseAsset>(
                    { priorityOf(it.name.lowercase(Locale.ROOT)) },
                    { it.name.lowercase(Locale.ROOT) },
                    { it.downloadUrl }
                )
            )
    }

    internal fun compareVersions(candidateTag: String, installedVersion: String): Int? {
        fun parse(raw: String): Pair<List<Int>, String?>? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+').trim()
            if (cleaned.isEmpty()) return null
            val corePart = cleaned.substringBefore('-')
            val prePart = if (cleaned.contains('-')) cleaned.substringAfter('-') else null
            if (corePart.isEmpty()) return null
            val coreSegments = corePart.split('.')
            val coreNums = ArrayList<Int>(coreSegments.size)
            for (seg in coreSegments) {
                if (seg.isEmpty() || !seg.all { it.isDigit() }) return null
                coreNums.add(seg.toIntOrNull() ?: return null)
            }
            if (prePart != null && prePart.isEmpty()) return null
            return coreNums to prePart
        }

        fun comparePreIdentifier(a: String, b: String): Int {
            val aNum = a.toIntOrNull()
            val bNum = b.toIntOrNull()
            if (aNum != null && bNum != null) return aNum.compareTo(bNum)
            if (aNum != null) return -1
            if (bNum != null) return 1

            val tokenRegex = Regex("[A-Za-z]+|[0-9]+")
            val aTokens = tokenRegex.findAll(a).map { it.value }.toList()
            val bTokens = tokenRegex.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(aTokens.size, bTokens.size)) {
                val at = aTokens[i]
                val bt = bTokens[i]
                val ai = at.toIntOrNull()
                val bi = bt.toIntOrNull()
                val cmp = if (ai != null && bi != null) {
                    ai.compareTo(bi)
                } else {
                    at.lowercase(Locale.ROOT).compareTo(bt.lowercase(Locale.ROOT))
                }
                if (cmp != 0) return cmp
            }
            return aTokens.size.compareTo(bTokens.size)
        }

        val cand = parse(candidateTag) ?: return null
        val inst = parse(installedVersion) ?: return null

        val maxCore = maxOf(cand.first.size, inst.first.size)
        for (i in 0 until maxCore) {
            val cVal = cand.first.getOrElse(i) { 0 }
            val iVal = inst.first.getOrElse(i) { 0 }
            if (cVal != iVal) return cVal.compareTo(iVal)
        }

        val cPre = cand.second
        val iPre = inst.second
        if (cPre == null && iPre == null) return 0
        if (cPre == null) return 1 // Release > prerelease
        if (iPre == null) return -1 // Prerelease < release

        val cIds = cPre.split('.')
        val iIds = iPre.split('.')
        for (i in 0 until minOf(cIds.size, iIds.size)) {
            val cmp = comparePreIdentifier(cIds[i], iIds[i])
            if (cmp != 0) return cmp
        }
        return cIds.size.compareTo(iIds.size)
    }

    fun hasNewerVersion(c: Context, release: ReleaseInfo): Boolean {
        val installed = getInstalledVersion(c)
        return (compareVersions(release.tagName, installed.versionName) ?: 0) > 0
    }

    internal fun isJobCancelled(job: kotlinx.coroutines.Job?): Boolean = job != null && !job.isActive

    /**
     * Atomically promotes a verified [partFile] to [finalFile] using [oldBackupFile] for safe rollback.
     * Throws [kotlinx.coroutines.CancellationException] without modifying [finalFile] if [isCancelled] is true.
     */
    internal fun promoteDownloadedPartFile(
        partFile: File,
        finalFile: File,
        oldBackupFile: File,
        isCancelled: () -> Boolean
    ): Boolean {
        if (isCancelled()) {
            throw kotlinx.coroutines.CancellationException("Update download cancelled")
        }

        // Safe non-destructive backup strategy:
        if (finalFile.exists()) {
            if (oldBackupFile.exists()) {
                val deletedOld = try { oldBackupFile.delete() } catch (_: Exception) { false }
                if (!deletedOld && oldBackupFile.exists()) {
                    if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                    recordFailure(DownloadFailure.FILE_OPERATION_FAILED)
                    return false
                }
            }
            val backupMoved = try { finalFile.renameTo(oldBackupFile) } catch (_: Exception) { false }
            if (!backupMoved) {
                // Moving finalFile to backup failed; keep finalFile intact and cancel replace
                if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                recordFailure(DownloadFailure.FILE_OPERATION_FAILED)
                return false
            }
        }

        val promoted = try { partFile.renameTo(finalFile) } catch (_: Exception) { false }
        if (promoted) {
            if (oldBackupFile.exists()) try { oldBackupFile.delete() } catch (_: Exception) {}
            return true
        }
        // Restoration path: preserve previous valid APK if rename failed
        if (oldBackupFile.exists()) {
            try { oldBackupFile.renameTo(finalFile) } catch (_: Exception) {}
        }
        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
        recordFailure(DownloadFailure.FILE_OPERATION_FAILED)
        return false
    }

    suspend fun downloadApk(c: Context, apkUrl: String, onProgress: (Int) -> Unit): File? = withContext(Dispatchers.IO) {
        if (!tryAcquireDownloadGuard()) {
            return@withContext null
        }
        val disconnectHandle = CancellableDisconnectHandle()
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        val completionRegistration = job?.invokeOnCompletion { cause ->
            if (cause is kotlinx.coroutines.CancellationException) {
                disconnectHandle.cancel()
            }
        }
        try {
            lastDownloadFailure = null
            lastDownloadFailureReason = null
            var currentUrl = apkUrl
            val dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(c.filesDir, "downloads")
            if (!dir.exists()) dir.mkdirs()

            val partFile = File(dir, "diytvos-update.apk.part")
            val finalFile = File(dir, "diytvos-update.apk")
            val oldBackupFile = File(dir, "diytvos-update.apk.old")

            if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}

            // Pre-download Recovery: if finalFile is missing but oldBackupFile exists, recover it first
            if (!finalFile.exists() && oldBackupFile.exists()) {
                val recovered = try { oldBackupFile.renameTo(finalFile) } catch (_: Exception) { false }
                if (!recovered && !finalFile.exists()) {
                    // Pre-download recovery failed and finalFile is missing; abort download to preserve oldBackupFile
                    recordFailure(DownloadFailure.FILE_OPERATION_FAILED)
                    return@withContext null
                }
            }

            var redirects = 0
            val maxRedirects = 5

            try {
                while (redirects < maxRedirects) {
                    val parsedUrl = URL(currentUrl)
                    if (!isSafeUrl(parsedUrl)) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.SERVER_ERROR)
                        return@withContext null
                    }

                    var conn: HttpURLConnection? = null
                    var connDisconnect: (() -> Unit)? = null
                    try {
                        conn = parsedUrl.openConnection() as HttpURLConnection
                        conn.instanceFollowRedirects = false
                        conn.requestMethod = "GET"
                        conn.setRequestProperty("User-Agent", "DIYTVOS-Launcher")
                        conn.connectTimeout = 15000
                        conn.readTimeout = 15000
                        val activeConn = conn
                        connDisconnect = {
                            try { activeConn.disconnect() } catch (_: Exception) {}
                        }
                        disconnectHandle.register(connDisconnect)
                        if (job != null && !job.isActive) {
                            throw kotlinx.coroutines.CancellationException("Update download cancelled")
                        }
                        conn.connect()

                        val code = conn.responseCode
                        if (code in 300..399) {
                            val loc = conn.getHeaderField("Location")
                            if (loc.isNullOrEmpty()) {
                                if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                                recordFailure(DownloadFailure.SERVER_ERROR)
                                return@withContext null
                            }
                            currentUrl = resolveRedirectUrl(parsedUrl, loc)
                            redirects++
                            continue
                        }

                    if (code !in 200..299) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.SERVER_ERROR)
                        return@withContext null
                    }

                    val totalBytes = conn.contentLengthLong
                    if (totalBytes > MAX_APK_SIZE_BYTES) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.INVALID_DOWNLOAD)
                        return@withContext null
                    }

                    // Disk-space preflight check before writing the downloaded APK
                    val requiredBytes = (if (totalBytes > 0L) totalBytes else MAX_APK_SIZE_BYTES) + DISK_SPACE_OVERHEAD_BYTES
                    if (!hasEnoughDiskSpace(dir, requiredBytes)) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.INSUFFICIENT_STORAGE)
                        return@withContext null
                    }

                    val inStream = conn.inputStream
                    val outStream = FileOutputStream(partFile)

                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    var totalRead = 0L
                    var lastPct = -1

                    try {
                        while (inStream.read(buffer).also { bytesRead = it } != -1) {
                            kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                                if (!ctx[kotlinx.coroutines.Job]!!.isActive) {
                                    throw kotlinx.coroutines.CancellationException("Update download cancelled")
                                }
                            }
                            outStream.write(buffer, 0, bytesRead)
                            totalRead += bytesRead

                            if (totalRead > MAX_APK_SIZE_BYTES) {
                                recordFailure(DownloadFailure.INVALID_DOWNLOAD)
                                throw IllegalStateException("Download size exceeded max limit")
                            }

                            if (totalBytes > 0) {
                                val pct = ((totalRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    withContext(Dispatchers.Main) {
                                        onProgress(pct)
                                    }
                                }
                            }
                        }
                        outStream.flush()
                    } finally {
                        try { outStream.close() } catch (_: Exception) {}
                        try { inStream.close() } catch (_: Exception) {}
                    }

                    if (totalRead <= 0L || (totalBytes > 0 && totalRead != totalBytes)) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.INVALID_DOWNLOAD)
                        return@withContext null
                    }

                    // Cancellation guard after EOF and before archive parsing / certificate verification
                    if (isJobCancelled(job)) {
                        throw kotlinx.coroutines.CancellationException("Update download cancelled")
                    }

                    // Validate package identity & signing cert on downloaded .part file BEFORE moving finalFile to backup
                    val pInfo = c.packageManager.getPackageArchiveInfo(partFile.absolutePath, 0)
                    if (pInfo == null || pInfo.packageName != c.packageName) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.PACKAGE_VALIDATION_FAILED)
                        return@withContext null
                    }

                    if (!verifyApkSigningCertificate(c, partFile)) {
                        if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
                        recordFailure(DownloadFailure.CERTIFICATE_VERIFICATION_FAILED)
                        return@withContext null
                    }

                    // Cancellation guard immediately before atomic .part-to-finalFile promotion
                    val promoted = promoteDownloadedPartFile(partFile, finalFile, oldBackupFile) { isJobCancelled(job) }
                    if (promoted) {
                        lastDownloadFailure = null
                        lastDownloadFailureReason = null
                        return@withContext finalFile
                    }
                    return@withContext null
                } finally {
                    disconnectHandle.clear(connDisconnect)
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }
            if (lastDownloadFailure == null) {
                recordFailure(DownloadFailure.SERVER_ERROR)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
            recordFailure(DownloadFailure.CANCELLED)
            throw ce
        } catch (_: java.io.IOException) {
            if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
            recordFailure(DownloadFailure.NETWORK_ERROR)
        } catch (_: Exception) {
            if (partFile.exists()) try { partFile.delete() } catch (_: Exception) {}
            if (lastDownloadFailure == null) {
                recordFailure(DownloadFailure.UNEXPECTED_ERROR)
            }
        }

        null
        } finally {
            disconnectHandle.close()
            completionRegistration?.dispose()
            releaseDownloadGuard()
        }
    }

    /**
     * Compares the downloaded APK's signing certificate with the running application AND pinned release certificate.
     * Note: Multi-signer or certificate rotation history cases are intentionally rejected
     * to enforce single-signer identity match for DIYTVOS releases.
     */
    internal fun verifySignerDigests(
        archiveCerts: List<String>,
        installedCerts: List<String>,
        pinnedDigest: String = PINNED_TRUSTED_CERT_SHA256
    ): Boolean {
        if (archiveCerts.size != 1 || installedCerts.size != 1) return false
        val archiveDigest = archiveCerts.first().lowercase(Locale.ROOT)
        val installedDigest = installedCerts.first().lowercase(Locale.ROOT)
        val expectedDigest = pinnedDigest.lowercase(Locale.ROOT)
        if (archiveDigest.isEmpty() || installedDigest.isEmpty() || expectedDigest.isEmpty()) return false
        return archiveDigest == installedDigest && archiveDigest == expectedDigest
    }

    internal fun selectSignerDigests(
        sdkInt: Int,
        hasSigningInfo: Boolean,
        hasMultipleSigners: Boolean,
        apkContentsSigners: List<String>,
        signingCertificateHistory: List<String>,
        legacySignatures: List<String>
    ): List<String> {
        if (sdkInt >= Build.VERSION_CODES.P) {
            if (hasSigningInfo) {
                val modern = if (hasMultipleSigners) apkContentsSigners else signingCertificateHistory
                if (modern.isNotEmpty()) return modern
            }
            // Android 9 (API 28) PackageManager.getPackageArchiveInfo() can return null/empty signingInfo
            // for archive APKs; fall back to legacy GET_SIGNATURES strictly on API 28.
            return if (sdkInt == Build.VERSION_CODES.P) legacySignatures else emptyList()
        }
        return legacySignatures
    }

    fun verifyApkSigningCertificate(c: Context, apkFile: File): Boolean {
        return try {
            val pm = c.packageManager
            val flags = when {
                Build.VERSION.SDK_INT > Build.VERSION_CODES.P -> PackageManager.GET_SIGNING_CERTIFICATES
                Build.VERSION.SDK_INT == Build.VERSION_CODES.P -> {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
                }
                else -> {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_SIGNATURES
                }
            }

            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            val installedInfo = pm.getPackageInfo(c.packageName, flags) ?: return false

            val archiveCerts = getCertificateDigests(archiveInfo)
            val installedCerts = getCertificateDigests(installedInfo)

            verifySignerDigests(archiveCerts, installedCerts, PINNED_TRUSTED_CERT_SHA256)
        } catch (_: Exception) {
            false
        }
    }

    private fun digestSignatures(sigs: Array<android.content.pm.Signature>?): List<String> {
        if (sigs == null) return emptyList()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private fun getCertificateDigests(pInfo: PackageInfo): List<String> {
        return try {
            @Suppress("DEPRECATION")
            val legacy = digestSignatures(pInfo.signatures)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val sInfo = pInfo.signingInfo
                val hasInfo = sInfo != null
                val multi = sInfo?.hasMultipleSigners() == true
                val contents = if (sInfo != null) digestSignatures(sInfo.apkContentsSigners) else emptyList()
                val history = if (sInfo != null) digestSignatures(sInfo.signingCertificateHistory) else emptyList()
                selectSignerDigests(Build.VERSION.SDK_INT, hasInfo, multi, contents, history, legacy)
            } else {
                legacy
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun installApk(c: Context, apkFile: File): String {
        if (!apkFile.exists() || apkFile.length() <= 0) return "Downloaded APK file is invalid"

        val pInfo = c.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        if (pInfo != null && pInfo.packageName != c.packageName) {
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

    private fun hasEnoughDiskSpace(dir: File, requiredBytes: Long): Boolean {
        return try {
            val stat = StatFs(dir.path)
            stat.availableBytes >= requiredBytes
        } catch (_: Exception) {
            // If StatFs fails unexpectedly, do not silently block legitimate updates
            true
        }
    }

    internal fun cleanupDownloadDirectory(dir: File, isFinalApkValid: (File) -> Boolean) {
        if (!dir.exists() || !dir.isDirectory) return
        val finalFile = File(dir, "diytvos-update.apk")
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (f.name.endsWith(".part", ignoreCase = true)) {
                try { f.delete() } catch (_: Exception) {}
            } else if (f.name.endsWith(".old", ignoreCase = true)) {
                // Only clean up .old backup if finalFile exists, has size > 0 AND passes certificate verification
                if (finalFile.exists() && finalFile.length() > 0 && isFinalApkValid(finalFile)) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        }
    }

    fun cleanupOldDownloads(c: Context) {
        try {
            runIfNoActiveDownload {
                val dirs = linkedSetOf<File>()
                c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }
                dirs.add(File(c.filesDir, "downloads"))
                val visited = mutableSetOf<String>()
                for (dir in dirs) {
                    val key = try { dir.canonicalPath } catch (_: Exception) { dir.absolutePath }
                    if (visited.add(key)) {
                        cleanupDownloadDirectory(dir) { finalFile ->
                            verifyApkSigningCertificate(c, finalFile)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }
}
