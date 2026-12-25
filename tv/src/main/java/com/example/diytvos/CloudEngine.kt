package com.example.diytvos

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object CloudEngine {

    private const val TAG = "DIYTVOS_CloudEngine"
    private const val PREFS_NAME = "diytvos_cloud_prefs"
    private const val KEY_SIGNED_IN = "signed_in"
    private const val KEY_USER_NAME = "user_name"
    private const val KEY_USER_EMAIL = "user_email"
    private const val KEY_AUTO_SYNC = "auto_sync_enabled"
    private const val KEY_LAST_BACKUP = "last_backup_time"
    private const val JOURNAL_FILENAME = BackupCodec.JOURNAL_FILENAME
    internal const val DIAGNOSTIC_JOURNAL_PREFIX = "corrupt_journal_"
    internal const val DIAGNOSTIC_JOURNAL_EXT = ".diag"
    internal const val PREFS_PROFILES = "profiles"
    internal const val LEGACY_PREFS_PROFILES = "diytvos_profiles"

    const val REQ_SAF_BACKUP_EXPORT = 9405
    const val REQ_SAF_BACKUP_IMPORT = 9406

    const val SCHEMA_VERSION = BackupCodec.SCHEMA_VERSION_V2
    const val DEFAULT_EXPORT_FILENAME = "DIYTVOS-backup-v1.2.0.json"

    internal enum class SafPickerKind { EXPORT, IMPORT }

    internal data class PendingSafOp(
        val kind: SafPickerKind,
        val token: Long,
        val onComplete: Runnable?,
        val recoveryMode: Boolean = false
    )

    internal sealed class SafConsumeResult {
        data class Matched(val op: PendingSafOp) : SafConsumeResult()
        object Missing : SafConsumeResult()
        object WrongKind : SafConsumeResult()
    }

    /**
     * Single-flight SAF picker state machine (permits at most one outstanding export or import picker).
     * Rejected launches do not overwrite the existing operation or advance the token.
     */
    internal class SafPickerState {
        private val lock = Any()
        private val nextToken = AtomicLong(1L)
        private var active: PendingSafOp? = null

        fun tryAcquire(kind: SafPickerKind, onComplete: Runnable?, recoveryMode: Boolean = false): PendingSafOp? =
            synchronized(lock) {
                if (active != null) return null
                val op = PendingSafOp(kind, nextToken.getAndIncrement(), onComplete, recoveryMode)
                active = op
                op
            }

        fun hasActive(): Boolean = synchronized(lock) { active != null }

        fun releaseIfMatch(kind: SafPickerKind, token: Long): Boolean = synchronized(lock) {
            val cur = active ?: return false
            if (cur.kind == kind && cur.token == token) {
                active = null
                true
            } else {
                false
            }
        }

        fun consumeResult(kind: SafPickerKind): SafConsumeResult = synchronized(lock) {
            val cur = active ?: return SafConsumeResult.Missing
            if (cur.kind != kind) return SafConsumeResult.WrongKind
            active = null
            SafConsumeResult.Matched(cur)
        }
    }

    internal data class ExportWriteResult(
        val success: Boolean,
        val errorMessage: String? = null
    )

    private val operationInProgress = AtomicBoolean(false)
    private val safPickerState = SafPickerState()

    private val dialogLock = Any()
    private var activeDialogRef: WeakReference<AlertDialog>? = null
    private var activeDialogActivityRef: WeakReference<Activity>? = null

    /**
     * Selects the backup JSON key to restore profiles from.
     * Prefers canonical [PREFS_PROFILES] when non-empty; falls back to legacy
     * [LEGACY_PREFS_PROFILES] only when canonical is absent/empty and legacy is non-empty.
     */
    internal fun selectProfileRestoreKey(
        hasCanonical: Boolean,
        canonicalNonEmpty: Boolean,
        hasLegacy: Boolean,
        legacyNonEmpty: Boolean
    ): String? = when {
        hasCanonical && canonicalNonEmpty -> PREFS_PROFILES
        hasLegacy && legacyNonEmpty -> LEGACY_PREFS_PROFILES
        else -> null
    }

    /** Classifies SAF import exceptions into accurate user-facing error categories. */
    internal fun classifyImportError(e: Exception): BackupCodec.ParseResult.Failure {
        val msg = e.message.orEmpty()
        return when {
            e is SecurityException -> BackupCodec.ParseResult.Failure(
                BackupCodec.ValidationError.INVALID_FORMAT,
                "Permission denied while reading the selected backup file."
            )
            e is IOException && msg.contains("maximum allowed size", ignoreCase = true) -> BackupCodec.ParseResult.Failure(
                BackupCodec.ValidationError.SIZE_LIMIT_EXCEEDED,
                "Backup file exceeds the 2 MB maximum allowed size."
            )
            e is IOException -> BackupCodec.ParseResult.Failure(
                BackupCodec.ValidationError.INVALID_FORMAT,
                "I/O error while reading backup file: ${msg.ifBlank { "read failed" }}"
            )
            else -> BackupCodec.ParseResult.Failure(
                BackupCodec.ValidationError.MALFORMED_JSON,
                msg.ifBlank { "Could not read backup file." }
            )
        }
    }

    data class BackupManifest(
        val id: String,
        val timestamp: Long,
        val dateString: String,
        val versionName: String,
        val deviceModel: String,
        val schemaVersion: Int = SCHEMA_VERSION,
        val categories: List<String> = BackupCodec.DEFAULT_CATEGORIES
    ) {
        fun toJson(): JSONObject {
            val capsArr = JSONArray()
            categories.forEach { capsArr.put(it) }
            return JSONObject().apply {
                put("id", id)
                put("timestamp", timestamp)
                put("dateString", dateString)
                put("versionName", versionName)
                put("deviceModel", deviceModel)
                put("schemaVersion", schemaVersion)
                put("categories", capsArr)
            }
        }

        companion object {
            fun fromJson(j: JSONObject): BackupManifest {
                val capsList = mutableListOf<String>()
                val arr = j.optJSONArray("categories")
                if (arr != null) {
                    for (i in 0 until arr.length()) capsList.add(arr.getString(i))
                }
                return BackupManifest(
                    id = j.optString("id", "backup_${System.currentTimeMillis()}"),
                    timestamp = j.optLong("timestamp", System.currentTimeMillis()),
                    dateString = j.optString("dateString", "Unknown Date"),
                    versionName = j.optString("versionName", "1.0.0"),
                    deviceModel = j.optString("deviceModel", "Android TV"),
                    schemaVersion = j.optInt("schemaVersion", BackupCodec.SCHEMA_VERSION_V1),
                    categories = capsList
                )
            }

            fun fromCodec(m: BackupCodec.Manifest): BackupManifest = BackupManifest(
                id = m.id,
                timestamp = m.timestamp,
                dateString = m.dateString,
                versionName = m.versionName,
                deviceModel = m.deviceModel,
                schemaVersion = m.schemaVersion,
                categories = m.categories
            )
        }
    }

    data class UserAccount(
        val signedIn: Boolean,
        val name: String,
        val email: String,
        val autoSync: Boolean
    )

    data class DeviceInfo(
        val deviceId: String,
        val model: String,
        val lastSync: String
    )

    fun getUserAccount(c: Context): UserAccount {
        val sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UserAccount(
            signedIn = sp.getBoolean(KEY_SIGNED_IN, false),
            name = sp.getString(KEY_USER_NAME, "DIYTVOS User") ?: "DIYTVOS User",
            email = sp.getString(KEY_USER_EMAIL, "user@diytvos.local") ?: "user@diytvos.local",
            autoSync = sp.getBoolean(KEY_AUTO_SYNC, true)
        )
    }

    fun setUserAccount(c: Context, signedIn: Boolean, name: String, email: String) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SIGNED_IN, signedIn)
            .putString(KEY_USER_NAME, name)
            .putString(KEY_USER_EMAIL, email)
            .apply()
    }

    fun setAutoSync(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_SYNC, enabled)
            .apply()
    }

    private fun getBackupDir(c: Context): File {
        val dir = File(c.filesDir, "backups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Non-destructive atomic file replacement:
     * 1. Writes and fsyncs a sibling temporary file (`<target>.tmp`).
     * 2. Never deletes [target] prior to replacement.
     * 3. Uses [renamer] (defaults to NIO ATOMIC_MOVE + REPLACE_EXISTING on API 26+) to replace [target].
     * 4. When [requireAtomic] is true (default for journals, diagnostic artifacts, and backups),
     *    fails closed on [AtomicMoveNotSupportedException] rather than falling back to non-atomic move.
     * 5. On failure, cleans up the temporary file and preserves the previous [target].
     */
    internal fun safeAtomicReplace(
        target: File,
        bytes: ByteArray,
        requireAtomic: Boolean = true,
        renamer: (File, File, Boolean) -> Boolean = ::defaultAtomicMove
    ): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val tmp = File(parent, "${target.name}.tmp")
        return try {
            FileOutputStream(tmp, false).use { fos ->
                fos.write(bytes)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Exception) {
                }
            }
            val replaced = try {
                renamer(tmp, target, requireAtomic)
            } catch (e: Exception) {
                Log.w(TAG, "Atomic move threw for ${target.name}: $e")
                false
            }
            if (!replaced) {
                try { tmp.delete() } catch (_: Exception) {}
                return false
            }
            syncDirectoryBestEffort(parent)
            target.exists() && target.length() == bytes.size.toLong()
        } catch (e: Exception) {
            Log.w(TAG, "safeAtomicReplace failed for ${target.name}: $e")
            try { tmp.delete() } catch (_: Exception) {}
            false
        }
    }

    internal fun defaultAtomicMove(tmp: File, target: File, requireAtomic: Boolean = true): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
                true
            } catch (_: AtomicMoveNotSupportedException) {
                if (requireAtomic) {
                    // Fail closed for journal/recovery-critical writes when atomic move is unsupported.
                    false
                } else {
                    try {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            } catch (_: Exception) {
                false
            }
        } else {
            // POSIX rename(2) on same filesystem overwrites target atomically without deleting target first.
            tmp.renameTo(target)
        }
    }

    private fun syncDirectoryBestEffort(dir: File) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { ch ->
                    ch.force(true)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun atomicWriteBytes(target: File, bytes: ByteArray): Boolean =
        safeAtomicReplace(target, bytes, requireAtomic = true)

    /**
     * Preserves the raw bytes of a corrupt restore journal into a unique, non-JSON diagnostic
     * artifact (`corrupt_journal_<ts>.diag` or `corrupt_journal_<ts>_<n>.diag`).
     * Reserves the filename exclusively so an existing diagnostic artifact is never overwritten.
     * Never modifies or deletes [journalFile].
     */
    internal fun preserveCorruptJournalArtifact(
        backupDir: File,
        journalFile: File,
        timestamp: Long = System.currentTimeMillis(),
        renamer: (File, File, Boolean) -> Boolean = ::defaultAtomicMove
    ): File? {
        if (!journalFile.exists() || !journalFile.isFile) return null
        if (journalFile.length() > BackupCodec.MAX_BACKUP_BYTES.toLong()) return null
        return try {
            val rawBytes = FileInputStream(journalFile).use { it.readBytes() }
            val diagFile = reserveUniqueDiagnosticFile(backupDir, timestamp) ?: return null
            if (!safeAtomicReplace(diagFile, rawBytes, requireAtomic = true, renamer = renamer)) {
                try { diagFile.delete() } catch (_: Exception) {}
                return null
            }
            if (diagFile.exists() && diagFile.length() == rawBytes.size.toLong()) diagFile else null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to preserve corrupt journal artifact: $e")
            null
        }
    }

    private fun reserveUniqueDiagnosticFile(backupDir: File, timestamp: Long): File? {
        for (attempt in 0..999) {
            val name = if (attempt == 0) {
                "$DIAGNOSTIC_JOURNAL_PREFIX$timestamp$DIAGNOSTIC_JOURNAL_EXT"
            } else {
                "$DIAGNOSTIC_JOURNAL_PREFIX${timestamp}_${attempt}$DIAGNOSTIC_JOURNAL_EXT"
            }
            val candidate = File(backupDir, name)
            try {
                if (candidate.createNewFile()) {
                    return candidate
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** Returns true if [fileName] is a diagnostic artifact that must never be treated as a user backup. */
    internal fun isDiagnosticArtifactName(fileName: String): Boolean =
        fileName.startsWith(DIAGNOSTIC_JOURNAL_PREFIX, ignoreCase = true) ||
            fileName.endsWith(DIAGNOSTIC_JOURNAL_EXT, ignoreCase = true)

    /** Resolves a recovery filename strictly within [backupDir], rejecting traversal or symlinks escaping it. */
    internal fun resolveValidatedRecoveryFile(backupDir: File, recoveryFileName: String): File? {
        if (!BackupCodec.isValidRecoveryFileName(recoveryFileName)) return null
        return try {
            val canonicalDir = backupDir.canonicalFile
            val candidate = File(canonicalDir, recoveryFileName).canonicalFile
            if (candidate.parentFile != canonicalDir) null else candidate
        } catch (_: Exception) {
            null
        }
    }

    private fun fileJournalStore(c: Context): BackupCodec.JournalStore = object : BackupCodec.JournalStore {
        private val file = File(getBackupDir(c), JOURNAL_FILENAME)

        override fun write(journal: BackupCodec.RestoreJournal): Boolean {
            return atomicWriteBytes(file, journal.toJson().toByteArray(Charsets.UTF_8))
        }

        override fun read(): BackupCodec.RestoreJournal? =
            (readDetailed() as? BackupCodec.JournalReadResult.Valid)?.journal

        override fun readDetailed(): BackupCodec.JournalReadResult {
            if (!file.exists()) return BackupCodec.JournalReadResult.Missing
            if (!file.isFile) return BackupCodec.JournalReadResult.Corrupt("Restore journal path is not a regular file.")
            if (file.length() <= 0L) return BackupCodec.JournalReadResult.Corrupt("Restore journal file is empty or truncated.")
            if (file.length() > BackupCodec.MAX_BACKUP_BYTES.toLong()) {
                return BackupCodec.JournalReadResult.Corrupt("Restore journal exceeds maximum allowed size.")
            }
            return try {
                val txt = FileInputStream(file).use { BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES) }
                BackupCodec.parseRestoreJournalDetailed(txt)
            } catch (e: IOException) {
                BackupCodec.JournalReadResult.Corrupt("Could not read restore journal: ${e.message}")
            } catch (e: Exception) {
                BackupCodec.JournalReadResult.Corrupt("Restore journal is invalid: ${e.message}")
            }
        }

        override fun clear(): Boolean {
            if (!file.exists()) return true
            return file.delete()
        }
    }

    private fun collectBackupablePreferences(c: Context): Map<String, Map<String, Any?>> {
        val prefNames = linkedSetOf<String>()
        prefNames.addAll(BackupCodec.ALLOWED_STATIC_PREF_FILES)
        prefNames.add(Profiles.prefsName("p1"))
        try {
            for (p in Profiles.list(c)) {
                val pPref = Profiles.prefsName(p.id)
                if (BackupCodec.isProfileHomePrefFile(pPref)) {
                    prefNames.add(pPref)
                }
            }
        } catch (_: Exception) {
        }
        val raw = linkedMapOf<String, Map<String, Any?>>()
        for (prefName in prefNames) {
            val sp = c.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val all = sp.all
            if (!all.isNullOrEmpty()) {
                raw[prefName] = LinkedHashMap(all)
            }
        }
        return raw
    }

    private fun buildBackupJson(c: Context, backupLabel: String): Pair<BackupCodec.Manifest, String> {
        val ts = System.currentTimeMillis()
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))
        val instVer = UpdateCenterEngine.getInstalledVersion(c)
        val manifest = BackupCodec.Manifest(
            id = "backup_${ts}",
            timestamp = ts,
            dateString = "$backupLabel ($dateStr)",
            versionName = instVer.versionName,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            schemaVersion = BackupCodec.SCHEMA_VERSION_V2,
            categories = BackupCodec.DEFAULT_CATEGORIES
        )
        val json = BackupCodec.encodeV2(manifest, collectBackupablePreferences(c))
        return manifest to json
    }

    private fun androidPrefStore(c: Context): BackupCodec.PrefStore = object : BackupCodec.PrefStore {
        private val prefsDir = File(c.applicationInfo.dataDir, "shared_prefs")

        override fun exists(prefName: String): Boolean {
            return File(prefsDir, "$prefName.xml").exists()
        }

        override fun snapshot(prefName: String): Map<String, BackupCodec.PrefValue> {
            val sp = c.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val out = linkedMapOf<String, BackupCodec.PrefValue>()
            for ((k, v) in sp.all) {
                when (v) {
                    is Boolean -> out[k] = BackupCodec.PrefValue.BoolVal(v)
                    is Int -> out[k] = BackupCodec.PrefValue.IntVal(v)
                    is Long -> out[k] = BackupCodec.PrefValue.LongVal(v)
                    is Float -> if (v.isFinite()) out[k] = BackupCodec.PrefValue.FloatVal(v)
                    is String -> out[k] = BackupCodec.PrefValue.StringVal(v)
                    is Set<*> -> {
                        val set = linkedSetOf<String>()
                        for (elem in v) if (elem != null) set.add(elem.toString())
                        out[k] = BackupCodec.PrefValue.StringSetVal(set)
                    }
                }
            }
            return out
        }

        override fun replaceAll(prefName: String, entries: Map<String, BackupCodec.PrefValue>): Boolean {
            val sp = c.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val ed = sp.edit()
            ed.clear()
            for ((k, v) in entries) {
                when (v) {
                    is BackupCodec.PrefValue.BoolVal -> ed.putBoolean(k, v.value)
                    is BackupCodec.PrefValue.IntVal -> ed.putInt(k, v.value)
                    is BackupCodec.PrefValue.LongVal -> ed.putLong(k, v.value)
                    is BackupCodec.PrefValue.FloatVal -> ed.putFloat(k, v.value)
                    is BackupCodec.PrefValue.StringVal -> ed.putString(k, v.value)
                    is BackupCodec.PrefValue.StringSetVal -> ed.putStringSet(k, LinkedHashSet(v.value))
                }
            }
            return ed.commit()
        }

        override fun delete(prefName: String): Boolean {
            val prefFile = File(prefsDir, "$prefName.xml")
            return deletePrefWithPostcondition(
                clearAndCommit = {
                    try {
                        c.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit().clear().commit()
                    } catch (_: Exception) {
                        false
                    }
                },
                platformDelete = {
                    if (Build.VERSION.SDK_INT >= 24) {
                        try { c.deleteSharedPreferences(prefName) } catch (_: Exception) { false }
                    } else {
                        try { !prefFile.exists() || prefFile.delete() } catch (_: Exception) { false }
                    }
                },
                fileExists = { prefFile.exists() }
            )
        }
    }

    /**
     * Deletes a preference file and returns true ONLY when the file is actually absent afterward.
     * Prevents reporting success when clear().commit() succeeded but file deletion failed.
     */
    internal fun deletePrefWithPostcondition(
        clearAndCommit: () -> Boolean,
        platformDelete: () -> Boolean,
        fileExists: () -> Boolean
    ): Boolean {
        clearAndCommit()
        platformDelete()
        return !fileExists()
    }

    /** Creates an atomic, size-bounded, post-write-verified schema v2 backup file. */
    fun createBackup(c: Context, backupLabel: String = "Manual Backup"): File? {
        return try {
            val (manifest, json) = buildBackupJson(c, backupLabel)
            if (json.length > BackupCodec.MAX_BACKUP_BYTES) {
                Log.w(TAG, "Backup exceeds maximum size limit (chars): ${json.length}")
                return null
            }
            val bytes = json.toByteArray(Charsets.UTF_8)
            if (bytes.size > BackupCodec.MAX_BACKUP_BYTES) {
                Log.w(TAG, "Backup exceeds maximum size limit (bytes): ${bytes.size}")
                return null
            }
            val backupDir = getBackupDir(c)
            val file = File(backupDir, "${manifest.id}.json")
            if (!atomicWriteBytes(file, bytes)) {
                return null
            }
            // Re-read and verify the written file before returning it as a valid backup.
            val verifyText = FileInputStream(file).use { BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES) }
            val verifyRes = BackupCodec.parseAndValidate(verifyText)
            if (verifyRes !is BackupCodec.ParseResult.Success) {
                Log.w(TAG, "Backup self-verification failed: $verifyRes")
                try { file.delete() } catch (_: Exception) {}
                return null
            }

            c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_BACKUP, manifest.timestamp)
                .apply()

            file
        } catch (e: Exception) {
            Log.w(TAG, "Create backup error: $e")
            null
        }
    }

    fun createBackupAsync(activity: Activity, backupLabel: String = "Manual Backup", callback: (File?) -> Unit) {
        if (!operationInProgress.compareAndSet(false, true)) {
            Toast.makeText(activity, "Another backup operation is already in progress.", Toast.LENGTH_SHORT).show()
            callback(null)
            return
        }
        val appCtx = activity.applicationContext
        Thread({
            val result = try {
                createBackup(appCtx, backupLabel)
            } finally {
                operationInProgress.set(false)
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                callback(result)
            }
        }, "backup-create").start()
    }

    fun listBackups(c: Context): List<Pair<BackupManifest, File>> {
        val list = mutableListOf<Pair<BackupManifest, File>>()
        val dir = getBackupDir(c)
        val files = dir.listFiles() ?: return emptyList()

        for (f in files) {
            if (f.name == JOURNAL_FILENAME || isDiagnosticArtifactName(f.name)) continue
            if (f.name.endsWith(".json") && f.length() in 1L..BackupCodec.MAX_BACKUP_BYTES.toLong()) {
                try {
                    val txt = FileInputStream(f).use { BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES) }
                    val parsed = BackupCodec.parseAndValidate(txt)
                    if (parsed is BackupCodec.ParseResult.Success) {
                        list.add(Pair(BackupManifest.fromCodec(parsed.backup.manifest), f))
                    }
                } catch (_: Exception) {
                }
            }
        }
        list.sortByDescending { it.first.timestamp }
        return list
    }

    fun listBackupsAsync(activity: Activity, callback: (List<Pair<BackupManifest, File>>) -> Unit) {
        val appCtx = activity.applicationContext
        Thread({
            val items = listBackups(appCtx)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                callback(items)
            }
        }, "backup-list").start()
    }

    private fun performVerifiedRestore(
        c: Context,
        backup: BackupCodec.ValidatedBackup,
        allowOverCorruptJournal: Boolean = false
    ): BackupCodec.RestoreResult {
        val backupDir = getBackupDir(c)
        val journalFile = File(backupDir, JOURNAL_FILENAME)
        val journalStore = fileJournalStore(c)
        val existingJournal = journalStore.readDetailed()
        var preservedDiagFile: File? = null

        if (existingJournal is BackupCodec.JournalReadResult.Corrupt) {
            if (!allowOverCorruptJournal) {
                return BackupCodec.RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = true,
                    errorMessage = "An unresolved corrupt restore journal exists (${existingJournal.reason}). Restore aborted to preserve diagnostic state; use external SAF backup recovery."
                )
            }
            // Durably preserve the raw corrupt journal bytes in a non-JSON .diag artifact before replacing it.
            preservedDiagFile = preserveCorruptJournalArtifact(backupDir, journalFile)
                ?: return BackupCodec.RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = true,
                    errorMessage = "Could not preserve diagnostic copy of corrupt restore journal. Recovery aborted without modifying settings or the original journal."
                )
        }
        if (existingJournal is BackupCodec.JournalReadResult.Valid) {
            return BackupCodec.RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = 0,
                unsupportedEntries = emptyList(),
                rolledBack = false,
                recoveryRequired = true,
                errorMessage = "An interrupted restore (${existingJournal.journal.status}) is still pending recovery. Recover it before starting another restore."
            )
        }
        val recoveryFile = createBackup(c, "Pre-Restore Recovery")
            ?: return BackupCodec.RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = backup.skippedEntries.count { it.reason.startsWith("EXCLUDED_SENSITIVE") },
                unsupportedEntries = backup.skippedEntries.filter { it.reason.startsWith("UNSUPPORTED_TYPE") },
                rolledBack = false,
                recoveryRequired = preservedDiagFile != null,
                errorMessage = "Could not create and verify pre-restore recovery backup. Restore aborted without modifying settings."
            )
        val isExternalRecovery = preservedDiagFile != null
        val restoreId = if (isExternalRecovery) {
            "external_recovery_${System.currentTimeMillis()}"
        } else {
            "restore_${System.currentTimeMillis()}"
        }
        val onCleanRollback: (() -> Boolean)? = if (preservedDiagFile != null) {
            val diag = preservedDiagFile
            {
                try {
                    val origBytes = FileInputStream(diag).use { it.readBytes() }
                    safeAtomicReplace(journalFile, origBytes, requireAtomic = true)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not reinstate corrupt journal directly on rollback: $e")
                    false
                }
            }
        } else {
            null
        }
        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = androidPrefStore(c),
            journalStore = journalStore,
            restoreId = restoreId,
            timestamp = System.currentTimeMillis(),
            recoveryFileName = recoveryFile.name,
            recoveryBackupReady = true,
            onCleanRollback = onCleanRollback
        )
        if (!res.success && preservedDiagFile != null) {
            return res.copy(
                recoveryRequired = true,
                errorMessage = "${res.errorMessage} Original corrupt journal preserved in diagnostic file '${preservedDiagFile.name}'."
            )
        }
        return res
    }

    fun restoreBackup(c: Context, backupFile: File): BackupCodec.RestoreResult {
        if (!operationInProgress.compareAndSet(false, true)) {
            return BackupCodec.RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = 0,
                unsupportedEntries = emptyList(),
                rolledBack = false,
                recoveryRequired = false,
                errorMessage = "Another backup operation is already in progress."
            )
        }
        return try {
            if (!backupFile.exists() || backupFile.length() > BackupCodec.MAX_BACKUP_BYTES.toLong()) {
                return BackupCodec.RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = false,
                    errorMessage = "Backup file is missing or exceeds the 2 MB size limit."
                )
            }
            val txt = FileInputStream(backupFile).use { BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES) }
            val parsed = BackupCodec.parseAndValidate(txt)
            if (parsed !is BackupCodec.ParseResult.Success) {
                Log.w(TAG, "Restore rejected: $parsed")
                val msg = (parsed as BackupCodec.ParseResult.Failure).message
                return BackupCodec.RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = false,
                    errorMessage = msg
                )
            }
            val result = performVerifiedRestore(c, parsed.backup)
            if (result.success) {
                I18n.resetCache()
                PinnedAppsManager.invalidateCache()
            } else {
                Log.w(TAG, "Staged restore failed: ${result.errorMessage}")
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Restore backup error: $e")
            BackupCodec.RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = 0,
                unsupportedEntries = emptyList(),
                rolledBack = false,
                recoveryRequired = false,
                errorMessage = e.message ?: "Restore failed unexpectedly."
            )
        } finally {
            operationInProgress.set(false)
        }
    }

    fun restoreBackupAsync(activity: Activity, backupFile: File, callback: (BackupCodec.RestoreResult) -> Unit) {
        val appCtx = activity.applicationContext
        Thread({
            val result = restoreBackup(appCtx, backupFile)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                callback(result)
            }
        }, "backup-restore-local").start()
    }

    // ---------------------------------------------------------------- Dialog Lifecycle

    internal fun showTrackedDialog(activity: Activity, dialog: AlertDialog) {
        synchronized(dialogLock) {
            try { activeDialogRef?.get()?.dismiss() } catch (_: Exception) {}
            activeDialogRef = WeakReference(dialog)
            activeDialogActivityRef = WeakReference(activity)
        }
        dialog.setOnDismissListener {
            synchronized(dialogLock) {
                if (activeDialogRef?.get() === dialog) {
                    activeDialogRef = null
                    activeDialogActivityRef = null
                }
            }
        }
        dialog.show()
    }

    @JvmStatic
    fun onActivityDestroy(activity: Activity) {
        synchronized(dialogLock) {
            if (activeDialogActivityRef?.get() === activity) {
                try { activeDialogRef?.get()?.dismiss() } catch (_: Exception) {}
                activeDialogRef = null
                activeDialogActivityRef = null
            }
        }
    }

    // ---------------------------------------------------------------- Interrupted-Restore Recovery

    @JvmStatic
    fun checkPendingRestoreJournal(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (operationInProgress.get()) return
        val appCtx = activity.applicationContext
        Thread({
            val journalResult = fileJournalStore(appCtx).readDetailed()
            if (journalResult is BackupCodec.JournalReadResult.Missing) return@Thread
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (operationInProgress.get()) return@runOnUiThread
                synchronized(dialogLock) {
                    if (activeDialogRef?.get()?.isShowing == true) return@runOnUiThread
                }
                when (journalResult) {
                    is BackupCodec.JournalReadResult.Missing -> Unit
                    is BackupCodec.JournalReadResult.Corrupt -> {
                        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Recovery Required (Corrupt Journal)")
                            .setMessage(
                                "An interrupted restore journal was found but cannot be safely read.\n\n" +
                                    "Reason: ${journalResult.reason}\n\n" +
                                    "The journal file has been preserved for diagnostics and will NOT be deleted automatically. " +
                                    "Use an external SAF backup to recover your configuration, or postpone for now."
                            )
                            .setCancelable(false)
                            .setPositiveButton("Import External SAF Backup") { _, _ ->
                                launchBackupImport(activity, {
                                    PinnedAppsManager.invalidateCache()
                                    (activity as? MainActivity)?.reload(null)
                                }, recoveryMode = true)
                            }
                            .setNegativeButton("Remind Me Later", null)
                            .create()
                        showTrackedDialog(activity, dlg)
                    }
                    is BackupCodec.JournalReadResult.Valid -> {
                        val journal = journalResult.journal
                        val recoveryFile = resolveValidatedRecoveryFile(getBackupDir(appCtx), journal.recoveryFileName)
                        val hasRecovery = recoveryFile != null && recoveryFile.exists() && recoveryFile.isFile
                        val isExternalRecovery = journal.restoreId.startsWith("external_recovery_")
                        val dlgTitle = if (isExternalRecovery) {
                            "Interrupted External Recovery"
                        } else {
                            "Interrupted Restore Detected"
                        }
                        val intro = if (isExternalRecovery) {
                            "An external SAF recovery (replacing a previous corrupt journal) did not finish cleanly (${journal.status}).\n" +
                                "Any preserved diagnostic .diag file is NOT an ordinary backup.\n\n"
                        } else {
                            "A previous settings restore did not finish cleanly (${journal.status}).\n\n"
                        }
                        val msg = if (hasRecovery) {
                            intro +
                                "Recovery backup: ${journal.recoveryFileName}\n" +
                                "Files written before interruption: ${journal.writtenFiles.size}/${journal.targetFiles.size}\n\n" +
                                "Recover your previous settings now? Choosing 'Remind Me Later' preserves this warning and recovery backup."
                        } else {
                            intro +
                                "Recovery backup '${journal.recoveryFileName}' is missing or invalid.\n\n" +
                                "This warning and journal remain preserved until recovery succeeds. " +
                                "Import your external SAF backup to recover, or postpone for now."
                        }
                        val builder = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle(dlgTitle)
                            .setMessage(msg)
                            .setCancelable(false)
                        if (hasRecovery) {
                            val validRecoveryFile = recoveryFile
                            builder.setPositiveButton("Recover Previous Config") { _, _ ->
                                if (!operationInProgress.compareAndSet(false, true)) {
                                    Toast.makeText(activity, "Another backup operation is already in progress.", Toast.LENGTH_SHORT).show()
                                    return@setPositiveButton
                                }
                                Thread({
                                    val recRes = try {
                                        val txt = FileInputStream(validRecoveryFile).use {
                                            BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES)
                                        }
                                        val parsed = BackupCodec.parseAndValidate(txt)
                                        if (parsed !is BackupCodec.ParseResult.Success) {
                                            BackupCodec.RestoreResult(
                                                success = false,
                                                restoredFiles = emptyList(),
                                                skippedSensitiveCount = 0,
                                                unsupportedEntries = emptyList(),
                                                rolledBack = false,
                                                recoveryRequired = true,
                                                errorMessage = "Recovery backup failed validation. Journal preserved for retry."
                                            )
                                        } else {
                                            val r = BackupCodec.recoverFromJournal(journal, parsed.backup, androidPrefStore(appCtx))
                                            if (r.success) {
                                                fileJournalStore(appCtx).clear()
                                                I18n.resetCache()
                                                PinnedAppsManager.invalidateCache()
                                            }
                                            r
                                        }
                                    } catch (e: Exception) {
                                        BackupCodec.RestoreResult(
                                            success = false,
                                            restoredFiles = emptyList(),
                                            skippedSensitiveCount = 0,
                                            unsupportedEntries = emptyList(),
                                            rolledBack = false,
                                            recoveryRequired = true,
                                            errorMessage = e.message ?: "Recovery failed. Journal preserved."
                                        )
                                    } finally {
                                        operationInProgress.set(false)
                                    }
                                    activity.runOnUiThread {
                                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                        if (recRes.success) {
                                            Toast.makeText(activity, "Previous configuration recovered.", Toast.LENGTH_LONG).show()
                                            (activity as? MainActivity)?.reload(null)
                                        } else {
                                            val errDlg = AlertDialog.Builder(
                                                activity,
                                                android.R.style.Theme_DeviceDefault_Dialog_Alert
                                            )
                                                .setTitle("Recovery Pending")
                                                .setMessage(
                                                    "${recRes.errorMessage ?: "Recovery failed."}\n\n" +
                                                        "Recovery journal remains preserved so you can retry or import an external SAF backup."
                                                )
                                                .setPositiveButton("OK", null)
                                                .create()
                                            showTrackedDialog(activity, errDlg)
                                        }
                                    }
                                }, "backup-journal-recover").start()
                            }
                        } else {
                            builder.setPositiveButton("Import External SAF Backup") { _, _ ->
                                launchBackupImport(activity, Runnable {
                                    PinnedAppsManager.invalidateCache()
                                    (activity as? MainActivity)?.reload(null)
                                })
                            }
                        }
                        // Postpone only: never clear the journal without verified recovery or rollback.
                        builder.setNegativeButton("Remind Me Later", null)
                        showTrackedDialog(activity, builder.create())
                    }
                }
            }
        }, "backup-journal-check").start()
    }

    // ---------------------------------------------------------------- SAF Export & Import

    /** Writes backup bytes only through a truncating output stream to avoid leaving trailing bytes. */
    internal fun writeExportSafely(
        bytes: ByteArray,
        openTruncatingStream: () -> OutputStream?
    ): ExportWriteResult {
        if (bytes.size > BackupCodec.MAX_BACKUP_BYTES) {
            return ExportWriteResult(false, "Backup exceeds 2 MB limit.")
        }
        return try {
            val outStream = openTruncatingStream()
                ?: return ExportWriteResult(
                    false,
                    "Storage provider does not support safe file truncation ('wt'); existing file was not modified."
                )
            outStream.use { os ->
                os.write(bytes)
                os.flush()
            }
            ExportWriteResult(true)
        } catch (_: SecurityException) {
            ExportWriteResult(false, "Permission denied for selected destination.")
        } catch (_: IllegalArgumentException) {
            ExportWriteResult(
                false,
                "Storage provider does not support safe file truncation ('wt'); existing file was not modified."
            )
        } catch (_: UnsupportedOperationException) {
            ExportWriteResult(
                false,
                "Storage provider does not support safe file truncation ('wt'); existing file was not modified."
            )
        } catch (e: IOException) {
            ExportWriteResult(false, e.message ?: "I/O error while writing backup.")
        } catch (e: Exception) {
            ExportWriteResult(false, e.message ?: "Export failed.")
        }
    }

    @JvmStatic
    fun launchBackupExport(activity: Activity?, onDone: Runnable?) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        if (operationInProgress.get()) {
            Toast.makeText(activity, "Another backup operation is already in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        val op = safPickerState.tryAcquire(SafPickerKind.EXPORT, onDone)
        if (op == null) {
            Toast.makeText(activity, "A file picker operation is already active. Finish or cancel it first.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, DEFAULT_EXPORT_FILENAME)
            }
            activity.startActivityForResult(intent, REQ_SAF_BACKUP_EXPORT)
        } catch (_: ActivityNotFoundException) {
            safPickerState.releaseIfMatch(SafPickerKind.EXPORT, op.token)
            Toast.makeText(activity, "File picker unavailable on this device", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            safPickerState.releaseIfMatch(SafPickerKind.EXPORT, op.token)
            Toast.makeText(activity, "Storage access denied by this device", Toast.LENGTH_LONG).show()
        }
    }

    @JvmStatic
    @JvmOverloads
    fun launchBackupImport(activity: Activity?, onRestored: Runnable?, recoveryMode: Boolean = false) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        if (operationInProgress.get()) {
            Toast.makeText(activity, "Another backup operation is already in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        val op = safPickerState.tryAcquire(SafPickerKind.IMPORT, onRestored, recoveryMode)
        if (op == null) {
            Toast.makeText(activity, "A file picker operation is already active. Finish or cancel it first.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
            }
            activity.startActivityForResult(intent, REQ_SAF_BACKUP_IMPORT)
        } catch (_: ActivityNotFoundException) {
            safPickerState.releaseIfMatch(SafPickerKind.IMPORT, op.token)
            Toast.makeText(activity, "File picker unavailable on this device", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            safPickerState.releaseIfMatch(SafPickerKind.IMPORT, op.token)
            Toast.makeText(activity, "Storage access denied by this device", Toast.LENGTH_LONG).show()
        }
    }

    @JvmStatic
    fun onActivityResult(activity: Activity, reqCode: Int, resCode: Int, data: Intent?): Boolean {
        if (reqCode == REQ_SAF_BACKUP_EXPORT) {
            val consumed = safPickerState.consumeResult(SafPickerKind.EXPORT)
            if (activity.isFinishing || activity.isDestroyed || resCode != Activity.RESULT_OK) {
                return true
            }
            val uri = data?.data ?: return true
            val op = when (consumed) {
                is SafConsumeResult.Matched -> consumed.op
                else -> {
                    Toast.makeText(
                        activity,
                        "Export session was interrupted or replaced. Please select Export Backup again.",
                        Toast.LENGTH_LONG
                    ).show()
                    return true
                }
            }
            if (!operationInProgress.compareAndSet(false, true)) {
                Toast.makeText(activity, "Another backup operation is already in progress.", Toast.LENGTH_SHORT).show()
                return true
            }
            val appCtx = activity.applicationContext
            Thread({
                val writeRes = try {
                    val (_, json) = buildBackupJson(appCtx, "SAF Export")
                    if (json.length > BackupCodec.MAX_BACKUP_BYTES) {
                        ExportWriteResult(false, "Backup exceeds 2 MB limit.")
                    } else {
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        writeExportSafely(bytes) {
                            // Mode "wt" is required so overwriting an existing longer file cannot leave trailing bytes.
                            appCtx.contentResolver.openOutputStream(uri, "wt")
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "SAF export failed: $e")
                    ExportWriteResult(false, e.message ?: "Export failed.")
                } finally {
                    operationInProgress.set(false)
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (writeRes.success) {
                        Toast.makeText(activity, "Backup exported safely to selected location", Toast.LENGTH_LONG).show()
                        op.onComplete?.run()
                    } else {
                        Toast.makeText(activity, "Backup export failed: ${writeRes.errorMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }, "backup-export").start()
            return true
        }

        if (reqCode == REQ_SAF_BACKUP_IMPORT) {
            val consumed = safPickerState.consumeResult(SafPickerKind.IMPORT)
            if (activity.isFinishing || activity.isDestroyed || resCode != Activity.RESULT_OK) {
                return true
            }
            val uri = data?.data ?: return true
            val op = when (consumed) {
                is SafConsumeResult.Matched -> consumed.op
                else -> {
                    Toast.makeText(
                        activity,
                        "Import session was interrupted or replaced. Please select Import Backup again.",
                        Toast.LENGTH_LONG
                    ).show()
                    return true
                }
            }
            val appCtx = activity.applicationContext
            Thread({
                val parseResult = try {
                    val inStream = appCtx.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open selected backup file.")
                    val text = inStream.use { BackupCodec.readBoundedUtf8(it, BackupCodec.MAX_BACKUP_BYTES) }
                    BackupCodec.parseAndValidate(text)
                } catch (e: Exception) {
                    classifyImportError(e)
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    when (parseResult) {
                        is BackupCodec.ParseResult.Failure -> {
                            val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Invalid Backup (${parseResult.error.name})")
                                .setMessage("${parseResult.message}\n\nYour current configuration was not changed.")
                                .setPositiveButton("OK", null)
                                .create()
                            showTrackedDialog(activity, dlg)
                        }
                        is BackupCodec.ParseResult.Success -> {
                            val b = parseResult.backup
                            val m = b.manifest
                            val legacyNote = if (b.migratedFromLegacy) {
                                "\nFormat: Legacy v1 (filtered safely)"
                            } else {
                                "\nFormat: Schema v${m.schemaVersion} (SHA-256 checksum matches)"
                            }
                            val skippedNote = if (b.skippedEntries.isNotEmpty()) {
                                "\nExcluded/skipped entries: ${b.skippedEntries.size}"
                            } else ""
                            val msg = "${m.dateString}\n" +
                                "App: v${m.versionName} | Device: ${m.deviceModel}" +
                                legacyNote +
                                "\nSettings groups to replace: ${b.preferences.size}" +
                                skippedNote +
                                "\n\nA verified recovery backup will be saved first. Replace current configuration?"
                            val restoreStarted = AtomicBoolean(false)
                            val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Confirm Backup Restore")
                                .setMessage(msg)
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Restore Backup") { _, _ ->
                                    if (!restoreStarted.compareAndSet(false, true)) return@setPositiveButton
                                    if (!operationInProgress.compareAndSet(false, true)) {
                                        Toast.makeText(
                                            activity,
                                            "Another backup operation is already in progress.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@setPositiveButton
                                    }
                                    Thread({
                                        val res = try {
                                            val r = performVerifiedRestore(
                                                appCtx,
                                                b,
                                                allowOverCorruptJournal = op.recoveryMode
                                            )
                                            if (r.success) {
                                                I18n.resetCache()
                                                PinnedAppsManager.invalidateCache()
                                            }
                                            r
                                        } finally {
                                            operationInProgress.set(false)
                                        }
                                        activity.runOnUiThread {
                                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                            if (res.success) {
                                                Toast.makeText(
                                                    activity,
                                                    "Restored ${res.restoredFiles.size} settings groups",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                                op.onComplete?.run()
                                            } else {
                                                val errDlg = AlertDialog.Builder(
                                                    activity,
                                                    android.R.style.Theme_DeviceDefault_Dialog_Alert
                                                )
                                                    .setTitle(
                                                        if (res.recoveryRequired) "Recovery Required" else "Restore Failed"
                                                    )
                                                    .setMessage(res.errorMessage ?: "Restore failed.")
                                                    .setPositiveButton("OK", null)
                                                    .create()
                                                showTrackedDialog(activity, errDlg)
                                            }
                                        }
                                    }, "backup-restore").start()
                                }
                                .create()
                            showTrackedDialog(activity, dlg)
                        }
                    }
                }
            }, "backup-import-validate").start()
            return true
        }
        return false
    }

    fun getSampleRegisteredDevices(): List<DeviceInfo> {
        return listOf(
            DeviceInfo("dev_tcl_living", "TCL Android TV (UnionTV)", "Today, 10:15 AM"),
            DeviceInfo("dev_mibox_bed", "Xiaomi Mi Box S", "Yesterday, 8:40 PM")
        )
    }
}
