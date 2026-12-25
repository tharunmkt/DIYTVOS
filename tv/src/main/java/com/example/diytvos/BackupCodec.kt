package com.example.diytvos

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-Kotlin, Android-independent backup codec, validator, sensitive-data filter,
 * SHA-256 integrity verifier, and journaled staged-restore transaction engine for DIYTVOS.
 *
 * Schema v2 format:
 * {
 *   "format": "diytvos-backup",
 *   "schemaVersion": 2,
 *   "checksumSha256": "<lowercase hex sha256 of canonical envelope JSON>",
 *   "manifest": {
 *     "id": "...",
 *     "timestamp": 0,
 *     "dateString": "...",
 *     "versionName": "...",
 *     "deviceModel": "...",
 *     "schemaVersion": 2,
 *     "categories": [ ... ]
 *   },
 *   "preferences": {
 *     "<prefFileName>": {
 *       "<key>": { "t": "bool|int|long|float|string|set", "v": <value> }
 *     }
 *   },
 *   "skippedEntries": [ { "pref": "...", "key": "...", "reason": "..." } ]
 * }
 *
 * Note: An embedded SHA-256 checksum detects accidental corruption or uncoordinated edits
 * only when trusted independently; it is NOT a digital signature or authenticity guarantee.
 *
 * Legacy schema v1 backups are accepted only when explicitly identified by schemaVersion == 1
 * and undergo the same allowlist, sensitive-data, and profile validation rules.
 */
object BackupCodec {

    const val FORMAT_ID = "diytvos-backup"
    const val SCHEMA_VERSION_V1 = 1
    const val SCHEMA_VERSION_V2 = 2
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024 // 2 MiB
    const val MAX_PROFILES = 3
    const val PREFS_PROFILES = "profiles"
    const val LEGACY_PREFS_PROFILES = "diytvos_profiles"

    /** Explicit allowlist of static user-configuration preference files. */
    val ALLOWED_STATIC_PREF_FILES: Set<String> = linkedSetOf(
        "diytvos_prefs",
        "home_dashboard_prefs",
        PREFS_PROFILES,
        "diytvos_smart_home",
        "diytvos_plugin_prefs",
        "diytvos_layout_prefs",
        "diytvos_voice_prefs",
        "diytvos_ai_prefs",
        "diytvos_ecosystem_prefs",
        "diytvos_iptv_prefs",
        "screensaver",
        "settings",
        "app_custom_names",
        "custom_media"
    )

    private val ALLOWED_STATIC_PREF_FILES_LOWER: Set<String> =
        ALLOWED_STATIC_PREF_FILES.map { it.lowercase(Locale.ROOT) }.toSet()

    /** Explicit denylist of sensitive, cache, or device-specific preference files. */
    val EXCLUDED_PREF_FILES: Set<String> = setOf(
        "present_pairing",
        "clean",
        "diytvos_cloud_prefs",
        "diytvos_community_prefs",
        "diytvos_update_prefs",
        "diytvos_history_prefs",
        "suggestions",
        "weather",
        "clicks",
        "boot",
        "local_adb",
        "presentation",
        "DIYTVOS_SETTINGS"
    )

    private val EXCLUDED_PREF_FILES_LOWER: Set<String> =
        EXCLUDED_PREF_FILES.map { it.lowercase(Locale.ROOT) }.toSet()

    /** Per-file sensitive or non-portable key exclusions (compared case-insensitively). */
    private val EXCLUDED_FILE_KEYS_LOWER: Map<String, Set<String>> = mapOf(
        "diytvos_ai_prefs" to setOf("ai_api_key"),
        "home_dashboard_prefs" to setOf("cal_ical_url", "cal_ical_cache_raw", "cal_ical_cache_ts"),
        "custom_media" to setOf("saf_wallpaper_uri", "saf_wallpaper_persistable")
    )

    /** Unambiguous substring tokens always excluded regardless of casing. */
    private val SENSITIVE_SUBSTRING_TOKENS: List<String> = listOf(
        "password",
        "passwd",
        "secret",
        "api_key",
        "apikey",
        "access_token",
        "refresh_token",
        "auth_token",
        "pairing",
        "private_key",
        "keystore",
        "credential",
        "pin_hash",
        "lockout_until",
        "oauth",
        "bearer",
        "cookie",
        "session_id",
        "sessionid",
        "passcode",
        "signing_key",
        "secret_key",
        "encryption_key",
        "master_key",
        "ssh_key",
        "rsa_key",
        "hmac_key"
    )

    /** Segment tokens matched on word boundaries (underscore/dash/dot/camelCase). */
    private val SENSITIVE_SEGMENT_TOKENS: Set<String> = setOf(
        "pass",
        "pwd",
        "token",
        "pin",
        "auth"
    )

    /** JSON blob fields inspected for embedded URL credentials / secret tokens. */
    private val STRUCTURED_URL_KEYS_LOWER: Map<String, Set<String>> = mapOf(
        "diytvos_smart_home" to setOf("devices_json"),
        "diytvos_iptv_prefs" to setOf("playlists_json", "channels_json")
    )

    /** URL query parameter names considered credential-bearing. */
    private val SENSITIVE_QUERY_PARAMS: Set<String> = setOf(
        "token",
        "access_token",
        "refresh_token",
        "auth",
        "auth_token",
        "api_key",
        "apikey",
        "key",
        "pass",
        "password",
        "pwd",
        "secret",
        "sig",
        "signature",
        "session",
        "session_id",
        "bearer",
        "cookie",
        "oauth_token",
        "jwt"
    )

    /** Valid profile IDs: p1, p2, ... (no p0, no leading zeroes, no traversal). */
    private val PROFILE_ID_REGEX = Regex("^p[1-9][0-9]*$")

    /** Dynamic profile home prefs: "home" (for p1) or "home_p2", "home_p3", ... (rejects "home_p0", "home_p1"). */
    private val PROFILE_PREF_REGEX = Regex("^home(_p(?:[2-9]|[1-9][0-9]+))?$")

    /** Strict 64-character lowercase hex SHA-256 regex. */
    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

    /** Userinfo inside URLs, e.g. http://user:pass@host or rtsp://admin:1234@192.168.1.2. */
    private val URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    val DEFAULT_CATEGORIES: List<String> = listOf(
        "layout",
        "dock",
        "themes",
        "widgets",
        "smart_home",
        "plugins",
        "profiles",
        "accessibility",
        "voice",
        "ai",
        "screensaver",
        "settings",
        "custom_names",
        "media_prefs"
    )

    sealed class PrefValue {
        data class BoolVal(val value: Boolean) : PrefValue()
        data class IntVal(val value: Int) : PrefValue()
        data class LongVal(val value: Long) : PrefValue()
        data class FloatVal(val value: Float) : PrefValue()
        data class StringVal(val value: String) : PrefValue()
        data class StringSetVal(val value: Set<String>) : PrefValue()
    }

    data class SkippedEntry(
        val pref: String,
        val key: String,
        val reason: String
    )

    data class Manifest(
        val id: String,
        val timestamp: Long,
        val dateString: String,
        val versionName: String,
        val deviceModel: String,
        val schemaVersion: Int = SCHEMA_VERSION_V2,
        val categories: List<String> = DEFAULT_CATEGORIES
    )

    enum class ValidationError {
        EMPTY_INPUT,
        SIZE_LIMIT_EXCEEDED,
        MALFORMED_JSON,
        DUPLICATE_JSON_KEY,
        INVALID_FORMAT,
        INVALID_SCHEMA_VERSION_TYPE,
        UNSUPPORTED_SCHEMA_VERSION,
        MISSING_MANIFEST,
        MISSING_PREFERENCES,
        CHECKSUM_MISSING,
        CHECKSUM_MISMATCH,
        SENSITIVE_DATA_FORBIDDEN,
        DUPLICATE_PROFILE_ID,
        INVALID_PROFILE_LIST,
        PROFILE_LIMIT_EXCEEDED,
        INVALID_PREF_ENTRY,
        NO_RESTORABLE_DATA
    }

    data class ValidatedBackup(
        val manifest: Manifest,
        val preferences: Map<String, Map<String, PrefValue>>,
        val skippedEntries: List<SkippedEntry>,
        val migratedFromLegacy: Boolean
    )

    sealed class ParseResult {
        data class Success(val backup: ValidatedBackup) : ParseResult()
        data class Failure(val error: ValidationError, val message: String) : ParseResult()
    }

    data class RestoreResult(
        val success: Boolean,
        val restoredFiles: List<String>,
        val skippedSensitiveCount: Int,
        val unsupportedEntries: List<SkippedEntry>,
        val rolledBack: Boolean,
        val recoveryRequired: Boolean = false,
        val errorMessage: String? = null
    )

    /** Persistent journal state written around multi-file preference restores. */
    data class RestoreJournal(
        val restoreId: String,
        val timestamp: Long,
        val recoveryFileName: String,
        val status: String, // IN_PROGRESS | ROLLBACK_INCOMPLETE
        val targetFiles: List<String>,
        val writtenFiles: List<String>,
        val journalVersion: Int = JOURNAL_VERSION_V2,
        val preExistingTargetFiles: List<String> = targetFiles,
        val emptyTargetFiles: List<String> = emptyList(),
        val absentTargetFiles: List<String> = emptyList()
    ) {
        companion object {
            const val STATUS_IN_PROGRESS = "IN_PROGRESS"
            const val STATUS_ROLLBACK_INCOMPLETE = "ROLLBACK_INCOMPLETE"
            const val JOURNAL_VERSION_V1 = 1
            const val JOURNAL_VERSION_V2 = 2
        }

        fun toJson(): String {
            val root = if (journalVersion == JOURNAL_VERSION_V1) {
                linkedMapOf<String, Any?>(
                    "restoreId" to restoreId,
                    "timestamp" to timestamp,
                    "recoveryFileName" to recoveryFileName,
                    "status" to status,
                    "targetFiles" to targetFiles,
                    "writtenFiles" to writtenFiles
                )
            } else {
                linkedMapOf<String, Any?>(
                    "journalVersion" to JOURNAL_VERSION_V2,
                    "restoreId" to restoreId,
                    "timestamp" to timestamp,
                    "recoveryFileName" to recoveryFileName,
                    "status" to status,
                    "targetFiles" to targetFiles,
                    "writtenFiles" to writtenFiles,
                    "preExistingTargetFiles" to preExistingTargetFiles,
                    "emptyTargetFiles" to emptyTargetFiles,
                    "absentTargetFiles" to absentTargetFiles
                )
            }
            return JsonWriter.write(root)
        }
    }

    /** Minimal abstraction over SharedPreferences so staged restore/rollback is JVM-testable. */
    interface PrefStore {
        fun exists(prefName: String): Boolean = snapshot(prefName).isNotEmpty()
        fun snapshot(prefName: String): Map<String, PrefValue>
        fun replaceAll(prefName: String, entries: Map<String, PrefValue>): Boolean
        fun delete(prefName: String): Boolean = replaceAll(prefName, emptyMap())
    }

    const val JOURNAL_FILENAME = "restore_journal.json"
    private const val MAX_JOURNAL_LIST_SIZE = 64
    private const val MAX_JOURNAL_STRING_LEN = 128
    private val RECOVERY_FILENAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]*\\.json$")

    /** Explicit result distinguishing missing, valid, and corrupt/invalid restore journals. */
    sealed class JournalReadResult {
        object Missing : JournalReadResult()
        data class Valid(val journal: RestoreJournal) : JournalReadResult()
        data class Corrupt(val reason: String) : JournalReadResult()
    }

    /** Minimal abstraction over durable restore journal storage. */
    interface JournalStore {
        fun write(journal: RestoreJournal): Boolean
        fun read(): RestoreJournal?
        fun readDetailed(): JournalReadResult = when (val j = read()) {
            null -> JournalReadResult.Missing
            else -> JournalReadResult.Valid(j)
        }
        fun clear(): Boolean
    }

    /**
     * Strict validation for journal recovery filenames:
     * simple basename only, .json extension, no slashes/backslashes/'..',
     * not the journal filename itself, and not a .tmp file.
     */
    fun isValidRecoveryFileName(name: String?): Boolean {
        if (name.isNullOrBlank() || name.length > MAX_JOURNAL_STRING_LEN) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        if (name.equals(JOURNAL_FILENAME, ignoreCase = true)) return false
        if (name.endsWith(".tmp", ignoreCase = true)) return false
        return RECOVERY_FILENAME_REGEX.matches(name)
    }

    /**
     * Ensures a validated pre-restore recovery backup covers every target file that
     * existed with non-empty preferences prior to the interrupted restore.
     * Originally empty or absent targets are tracked explicitly in journal v2 and
     * do not need to appear in the recovery backup's preferences map.
     * Legacy journal v1 conservatively treats all targetFiles as pre-existing.
     */
    fun validateRecoveryBackupCoverage(
        journal: RestoreJournal,
        recoveryBackup: ValidatedBackup
    ): String? {
        val required = if (journal.journalVersion == RestoreJournal.JOURNAL_VERSION_V1) {
            journal.targetFiles
        } else {
            journal.preExistingTargetFiles
        }
        val missing = required.filterNot { recoveryBackup.preferences.containsKey(it) }
        return if (missing.isEmpty()) {
            null
        } else {
            "Recovery backup is incomplete and missing target settings groups: ${missing.joinToString(", ")}"
        }
    }

    /**
     * Restores the system to its pre-restore state using [journal] metadata:
     * - [RestoreJournal.preExistingTargetFiles]: restored from [recoveryBackup]
     * - [RestoreJournal.emptyTargetFiles]: cleared to empty
     * - [RestoreJournal.absentTargetFiles]: deleted so they return to the absent state
     */
    fun recoverFromJournal(
        journal: RestoreJournal,
        recoveryBackup: ValidatedBackup,
        store: PrefStore
    ): RestoreResult {
        val coverageErr = validateRecoveryBackupCoverage(journal, recoveryBackup)
        if (coverageErr != null) {
            return RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = 0,
                unsupportedEntries = emptyList(),
                rolledBack = false,
                recoveryRequired = true,
                errorMessage = "$coverageErr. Journal preserved for retry."
            )
        }
        val preExisting = if (journal.journalVersion == RestoreJournal.JOURNAL_VERSION_V1) {
            journal.targetFiles
        } else {
            journal.preExistingTargetFiles
        }
        val emptyFiles = if (journal.journalVersion == RestoreJournal.JOURNAL_VERSION_V1) {
            emptyList()
        } else {
            journal.emptyTargetFiles
        }
        val absentFiles = if (journal.journalVersion == RestoreJournal.JOURNAL_VERSION_V1) {
            emptyList()
        } else {
            journal.absentTargetFiles
        }

        val recovered = ArrayList<String>()
        for (prefName in preExisting) {
            val entries = recoveryBackup.preferences[prefName] ?: return RestoreResult(
                success = false,
                restoredFiles = recovered,
                skippedSensitiveCount = 0,
                unsupportedEntries = emptyList(),
                rolledBack = false,
                recoveryRequired = true,
                errorMessage = "Missing pre-existing recovery data for '$prefName'."
            )
            val ok = try { store.replaceAll(prefName, entries) } catch (_: Exception) { false }
            if (!ok) {
                return RestoreResult(
                    success = false,
                    restoredFiles = recovered,
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = true,
                    errorMessage = "Failed recovering pre-existing '$prefName'. Journal preserved for retry."
                )
            }
            recovered.add(prefName)
        }
        for (prefName in emptyFiles) {
            val ok = try { store.replaceAll(prefName, emptyMap()) } catch (_: Exception) { false }
            if (!ok) {
                return RestoreResult(
                    success = false,
                    restoredFiles = recovered,
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = true,
                    errorMessage = "Failed clearing previously-empty '$prefName'. Journal preserved for retry."
                )
            }
            recovered.add(prefName)
        }
        for (prefName in absentFiles) {
            val ok = try { store.delete(prefName) } catch (_: Exception) { false }
            if (!ok) {
                return RestoreResult(
                    success = false,
                    restoredFiles = recovered,
                    skippedSensitiveCount = 0,
                    unsupportedEntries = emptyList(),
                    rolledBack = false,
                    recoveryRequired = true,
                    errorMessage = "Failed removing previously-absent '$prefName'. Journal preserved for retry."
                )
            }
            recovered.add(prefName)
        }
        return RestoreResult(
            success = true,
            restoredFiles = recovered,
            skippedSensitiveCount = recoveryBackup.skippedEntries.count { it.reason.startsWith("EXCLUDED_SENSITIVE") },
            unsupportedEntries = recoveryBackup.skippedEntries.filter { it.reason.startsWith("UNSUPPORTED_TYPE") },
            rolledBack = false,
            recoveryRequired = false
        )
    }

    fun parseRestoreJournalDetailed(jsonText: String?): JournalReadResult {
        if (jsonText.isNullOrBlank()) {
            return JournalReadResult.Corrupt("Restore journal file is empty or truncated.")
        }
        if (jsonText.length > MAX_BACKUP_BYTES || jsonText.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return JournalReadResult.Corrupt("Restore journal exceeds maximum allowed size.")
        }
        val parsed = try {
            JsonParser(jsonText).parse()
        } catch (e: Exception) {
            return JournalReadResult.Corrupt("Restore journal JSON is invalid: ${e.message}")
        }
        val obj = parsed as? Map<*, *>
            ?: return JournalReadResult.Corrupt("Restore journal root must be a JSON object.")

        val v1Keys = setOf("restoreId", "timestamp", "recoveryFileName", "status", "targetFiles", "writtenFiles")
        val v2Keys = v1Keys + setOf("journalVersion", "preExistingTargetFiles", "emptyTargetFiles", "absentTargetFiles")
        val isV1 = obj.keys == v1Keys
        val isV2 = obj.keys == v2Keys
        if (!isV1 && !isV2) {
            return JournalReadResult.Corrupt("Restore journal contains missing or unexpected fields.")
        }
        val journalVersion = if (isV1) {
            RestoreJournal.JOURNAL_VERSION_V1
        } else {
            val v = toExactInt(obj["journalVersion"])
            if (v != RestoreJournal.JOURNAL_VERSION_V2) {
                return JournalReadResult.Corrupt("Restore journal has unsupported journalVersion.")
            }
            v
        }

        val restoreId = (obj["restoreId"] as? String)
            ?.takeIf { it.isNotBlank() && it.length <= MAX_JOURNAL_STRING_LEN }
            ?: return JournalReadResult.Corrupt("Restore journal has invalid restoreId.")
        val timestamp = toLongStrict(obj["timestamp"])
            ?.takeIf { it >= 0L }
            ?: return JournalReadResult.Corrupt("Restore journal has invalid timestamp.")
        val recoveryFileName = (obj["recoveryFileName"] as? String)
            ?.takeIf { isValidRecoveryFileName(it) }
            ?: return JournalReadResult.Corrupt("Restore journal has invalid recoveryFileName.")
        val status = (obj["status"] as? String)?.takeIf {
            it == RestoreJournal.STATUS_IN_PROGRESS || it == RestoreJournal.STATUS_ROLLBACK_INCOMPLETE
        } ?: return JournalReadResult.Corrupt("Restore journal has invalid status.")

        val targetRaw = obj["targetFiles"] as? List<*>
            ?: return JournalReadResult.Corrupt("Restore journal targetFiles must be an array.")
        if (targetRaw.isEmpty() || targetRaw.size > MAX_JOURNAL_LIST_SIZE) {
            return JournalReadResult.Corrupt("Restore journal targetFiles size is out of bounds.")
        }
        val targets = ArrayList<String>(targetRaw.size)
        val targetSet = LinkedHashSet<String>()
        for (item in targetRaw) {
            val s = item as? String
                ?: return JournalReadResult.Corrupt("Restore journal targetFiles contains non-string entry.")
            if (s.isBlank() || s.length > MAX_JOURNAL_STRING_LEN || !isAllowedPrefFile(s)) {
                return JournalReadResult.Corrupt("Restore journal contains disallowed target file '$s'.")
            }
            if (!targetSet.add(s)) {
                return JournalReadResult.Corrupt("Restore journal contains duplicate target file '$s'.")
            }
            targets.add(s)
        }

        val written = parseJournalSubsetList(obj["writtenFiles"], targetSet, "writtenFiles")
            ?: return JournalReadResult.Corrupt("Restore journal has invalid writtenFiles.")

        val preExisting: List<String>
        val emptyFiles: List<String>
        val absentFiles: List<String>
        if (isV1) {
            // Legacy v1 journals conservatively treat all targetFiles as pre-existing.
            preExisting = targets
            emptyFiles = emptyList()
            absentFiles = emptyList()
        } else {
            preExisting = parseJournalSubsetList(obj["preExistingTargetFiles"], targetSet, "preExistingTargetFiles")
                ?: return JournalReadResult.Corrupt("Restore journal has invalid preExistingTargetFiles.")
            emptyFiles = parseJournalSubsetList(obj["emptyTargetFiles"], targetSet, "emptyTargetFiles")
                ?: return JournalReadResult.Corrupt("Restore journal has invalid emptyTargetFiles.")
            absentFiles = parseJournalSubsetList(obj["absentTargetFiles"], targetSet, "absentTargetFiles")
                ?: return JournalReadResult.Corrupt("Restore journal has invalid absentTargetFiles.")

            // Verify pairwise disjointness and exact union == targetFiles.
            val union = LinkedHashSet<String>()
            for (s in preExisting) {
                if (!union.add(s)) return JournalReadResult.Corrupt("Overlapping journal target classification for '$s'.")
            }
            for (s in emptyFiles) {
                if (!union.add(s)) return JournalReadResult.Corrupt("Overlapping journal target classification for '$s'.")
            }
            for (s in absentFiles) {
                if (!union.add(s)) return JournalReadResult.Corrupt("Overlapping journal target classification for '$s'.")
            }
            if (union != targetSet) {
                return JournalReadResult.Corrupt("Journal target classification sets do not cover all targetFiles.")
            }
        }

        return JournalReadResult.Valid(
            RestoreJournal(
                restoreId = restoreId,
                timestamp = timestamp,
                recoveryFileName = recoveryFileName,
                status = status,
                targetFiles = targets,
                writtenFiles = written,
                journalVersion = journalVersion,
                preExistingTargetFiles = preExisting,
                emptyTargetFiles = emptyFiles,
                absentTargetFiles = absentFiles
            )
        )
    }

    private fun parseJournalSubsetList(
        raw: Any?,
        allowed: Set<String>,
        @Suppress("UNUSED_PARAMETER") fieldName: String
    ): List<String>? {
        val list = raw as? List<*> ?: return null
        if (list.size > allowed.size) return null
        val out = ArrayList<String>(list.size)
        val seen = LinkedHashSet<String>()
        for (item in list) {
            val s = item as? String ?: return null
            if (!allowed.contains(s) || !seen.add(s)) return null
            out.add(s)
        }
        return out
    }

    fun parseRestoreJournal(jsonText: String?): RestoreJournal? =
        (parseRestoreJournalDetailed(jsonText) as? JournalReadResult.Valid)?.journal

    fun isAllowedPrefFile(prefName: String): Boolean {
        if (prefName.isBlank()) return false
        val lower = prefName.lowercase(Locale.ROOT)
        if (EXCLUDED_PREF_FILES_LOWER.contains(lower)) return false
        return ALLOWED_STATIC_PREF_FILES_LOWER.contains(lower) || PROFILE_PREF_REGEX.matches(prefName)
    }

    fun isProfileHomePrefFile(prefName: String): Boolean = PROFILE_PREF_REGEX.matches(prefName)

    fun isSensitiveKey(prefName: String, key: String): Boolean {
        val prefLower = prefName.lowercase(Locale.ROOT)
        val keyLower = key.lowercase(Locale.ROOT)
        if (EXCLUDED_FILE_KEYS_LOWER[prefLower]?.contains(keyLower) == true) return true
        if (SENSITIVE_SUBSTRING_TOKENS.any { keyLower.contains(it) }) return true
        val segments = splitKeySegments(key)
        if (segments.any { SENSITIVE_SEGMENT_TOKENS.contains(it) }) {
            return true
        }
        return false
    }

    private fun splitKeySegments(key: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (i in key.indices) {
            val ch = key[i]
            if (ch == '_' || ch == '-' || ch == '.' || ch == ' ') {
                if (sb.isNotEmpty()) {
                    out.add(sb.toString().lowercase(Locale.ROOT))
                    sb.setLength(0)
                }
            } else if (i > 0 && ch.isUpperCase() && key[i - 1].isLowerCase()) {
                if (sb.isNotEmpty()) {
                    out.add(sb.toString().lowercase(Locale.ROOT))
                    sb.setLength(0)
                }
                sb.append(ch)
            } else {
                sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString().lowercase(Locale.ROOT))
        return out
    }

    /** Returns true if [url] contains embedded userinfo (user:pass@) or sensitive query parameters. */
    fun urlContainsEmbeddedCredentials(url: String): Boolean {
        val trimmed = url.trim()
        if (!URL_SCHEME_REGEX.containsMatchIn(trimmed)) return false
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return false
        val afterScheme = trimmed.substring(schemeEnd + 3)
        val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) afterScheme.length else it }
        val authority = afterScheme.substring(0, authorityEnd)
        if (authority.contains('@')) return true

        val qIdx = afterScheme.indexOf('?')
        if (qIdx >= 0) {
            val hashIdx = afterScheme.indexOf('#', qIdx)
            val query = if (hashIdx >= 0) afterScheme.substring(qIdx + 1, hashIdx) else afterScheme.substring(qIdx + 1)
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val param = pair.substring(0, eq).trim().lowercase(Locale.ROOT)
                    if (SENSITIVE_QUERY_PARAMS.contains(param)) return true
                }
            }
        }
        return false
    }

    /**
     * Inspects structured JSON preference values (such as devices_json or playlists_json)
     * for sensitive keys or embedded URL credentials/tokens.
     * Fails closed (returns true) if a known structured key contains unparseable content
     * that still matches credential URL syntax.
     */
    fun structuredValueContainsSensitiveData(prefName: String, key: String, value: String): Boolean {
        val prefLower = prefName.lowercase(Locale.ROOT)
        val keyLower = key.lowercase(Locale.ROOT)
        val isKnownStructured = STRUCTURED_URL_KEYS_LOWER[prefLower]?.contains(keyLower) == true
        val trimmed = value.trim()
        if (!isKnownStructured && !URL_SCHEME_REGEX.containsMatchIn(trimmed)) return false

        if (URL_SCHEME_REGEX.containsMatchIn(trimmed) && urlContainsEmbeddedCredentials(trimmed)) {
            return true
        }
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            return false
        }
        val parsed = try {
            JsonParser(trimmed).parse()
        } catch (_: Exception) {
            // Fall back to conservative check if a structured blob is malformed JSON.
            return trimmed.contains("@") && trimmed.contains("://")
        }
        return jsonNodeContainsSensitiveData(prefName, parsed)
    }

    private fun jsonNodeContainsSensitiveData(prefName: String, node: Any?): Boolean {
        return when (node) {
            is String -> urlContainsEmbeddedCredentials(node)
            is List<*> -> node.any { jsonNodeContainsSensitiveData(prefName, it) }
            is Map<*, *> -> node.entries.any { (k, v) ->
                val ks = k as? String
                if (ks != null && isSensitiveKey(prefName, ks)) true
                else jsonNodeContainsSensitiveData(prefName, v)
            }
            else -> false
        }
    }

    /**
     * Reads UTF-8 bytes from [input] enforcing [maxBytes] without relying on Content-Length.
     * Throws [IOException] immediately if the input exceeds [maxBytes].
     */
    @Throws(IOException::class)
    fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_BACKUP_BYTES): String {
        require(maxBytes >= 0) { "maxBytes must be non-negative" }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        val limit = maxBytes.toLong()
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            if (read == 0) continue
            if (read.toLong() > limit - total) {
                throw IOException("Backup exceeds maximum allowed size of $maxBytes bytes")
            }
            total += read.toLong()
            out.write(buf, 0, read)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Converts raw SharedPreferences values into a filtered, sorted, typed backup map
     * plus a list of any skipped sensitive or unsupported entries (never containing secret values).
     */
    fun filterPreferences(
        rawFiles: Map<String, Map<String, Any?>>
    ): Pair<Map<String, Map<String, PrefValue>>, List<SkippedEntry>> {
        val cleanFiles = linkedMapOf<String, Map<String, PrefValue>>()
        val skipped = ArrayList<SkippedEntry>()

        for (prefName in rawFiles.keys.sorted()) {
            if (!isAllowedPrefFile(prefName)) {
                skipped.add(SkippedEntry(prefName, "*", "EXCLUDED_PREF_FILE"))
                continue
            }
            val rawEntries = rawFiles[prefName] ?: continue
            val cleanEntries = linkedMapOf<String, PrefValue>()
            for (key in rawEntries.keys.sorted()) {
                val value = rawEntries[key] ?: continue
                if (isSensitiveKey(prefName, key)) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE"))
                    continue
                }
                val typed = toPrefValue(value)
                if (typed == null) {
                    skipped.add(SkippedEntry(prefName, key, "UNSUPPORTED_TYPE:${value::class.java.simpleName}"))
                    continue
                }
                if (typed is PrefValue.StringVal && structuredValueContainsSensitiveData(prefName, key, typed.value)) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE_URL_OR_JSON"))
                    continue
                }
                if (typed is PrefValue.StringSetVal && typed.value.any { urlContainsEmbeddedCredentials(it) }) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE_URL_OR_JSON"))
                    continue
                }
                cleanEntries[key] = typed
            }
            if (cleanEntries.isNotEmpty()) {
                cleanFiles[prefName] = cleanEntries
            }
        }
        return cleanFiles to skipped
    }

    private fun toPrefValue(value: Any): PrefValue? = when (value) {
        is PrefValue -> value
        is Boolean -> PrefValue.BoolVal(value)
        is Int -> PrefValue.IntVal(value)
        is Long -> PrefValue.LongVal(value)
        is Float -> if (value.isFinite()) PrefValue.FloatVal(value) else null
        is Double -> {
            val f = value.toFloat()
            if (value.isFinite() && f.isFinite()) PrefValue.FloatVal(f) else null
        }
        is String -> PrefValue.StringVal(value)
        is Set<*> -> {
            val strings = linkedSetOf<String>()
            for (item in value) {
                if (item != null) strings.add(item.toString())
            }
            PrefValue.StringSetVal(strings)
        }
        else -> null
    }

    /** Encodes a validated v2 backup JSON string with full-envelope SHA-256 checksum. */
    fun encodeV2(
        manifest: Manifest,
        rawPreferences: Map<String, Map<String, Any?>>
    ): String {
        val (cleanPrefs, skipped) = filterPreferences(rawPreferences)
        val normalizedManifest = Manifest(
            id = manifest.id,
            timestamp = manifest.timestamp,
            dateString = manifest.dateString,
            versionName = manifest.versionName,
            deviceModel = manifest.deviceModel,
            schemaVersion = SCHEMA_VERSION_V2,
            categories = manifest.categories
        )
        val canonicalEnvelope = encodeCanonicalEnvelope(
            format = FORMAT_ID,
            schemaVersion = SCHEMA_VERSION_V2,
            manifest = normalizedManifest,
            preferences = cleanPrefs,
            skippedEntries = skipped
        )
        val checksum = sha256Hex(canonicalEnvelope)

        val root = linkedMapOf<String, Any?>(
            "format" to FORMAT_ID,
            "schemaVersion" to SCHEMA_VERSION_V2,
            "checksumSha256" to checksum,
            "manifest" to manifestToJsonModel(normalizedManifest),
            "preferences" to preferencesToJsonModel(cleanPrefs),
            "skippedEntries" to skippedToJsonModel(skipped)
        )
        return JsonWriter.write(root)
    }

    /**
     * Parses, verifies full-envelope SHA-256 checksum (v2), enforces strict schema/JSON rules,
     * validates profile invariants, and blocks sensitive data before any restore occurs.
     */
    fun parseAndValidate(jsonText: String?): ParseResult {
        if (jsonText.isNullOrBlank()) {
            return ParseResult.Failure(ValidationError.EMPTY_INPUT, "Backup file is empty.")
        }
        // Reject obviously oversized strings before allocating a UTF-8 byte array copy.
        if (jsonText.length > MAX_BACKUP_BYTES) {
            return ParseResult.Failure(
                ValidationError.SIZE_LIMIT_EXCEEDED,
                "Backup file exceeds maximum allowed size of ${MAX_BACKUP_BYTES / (1024 * 1024)} MB."
            )
        }
        val byteLen = jsonText.toByteArray(Charsets.UTF_8).size
        if (byteLen > MAX_BACKUP_BYTES) {
            return ParseResult.Failure(
                ValidationError.SIZE_LIMIT_EXCEEDED,
                "Backup file exceeds maximum allowed size of ${MAX_BACKUP_BYTES / (1024 * 1024)} MB."
            )
        }

        val parsedRoot = try {
            JsonParser(jsonText).parse()
        } catch (e: DuplicateKeyException) {
            return ParseResult.Failure(ValidationError.DUPLICATE_JSON_KEY, "Backup JSON contains duplicate key: ${e.message}")
        } catch (e: Exception) {
            return ParseResult.Failure(ValidationError.MALFORMED_JSON, "Backup JSON is invalid: ${e.message}")
        }
        val root = parsedRoot as? Map<*, *>
            ?: return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup root must be a JSON object.")

        // Validate format strictly: non-string values are always rejected.
        val hasFormat = root.containsKey("format")
        val formatRaw = root["format"]
        if (hasFormat && formatRaw !is String) {
            return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup 'format' must be a string.")
        }
        val format = formatRaw as? String
        if (format != null && format != FORMAT_ID) {
            return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Unsupported backup format: $format")
        }

        val manifestRaw = root["manifest"]
        if (manifestRaw != null && manifestRaw !is Map<*, *>) {
            return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup 'manifest' must be a JSON object.")
        }
        val manifestObj = manifestRaw as Map<*, *>?

        // Validate schemaVersion strictly: reject missing, floating-point, string, or mismatched versions.
        val rootHasSchema = root.containsKey("schemaVersion")
        val manifestHasSchema = manifestObj?.containsKey("schemaVersion") == true

        val rootSchema: Int? = if (rootHasSchema) {
            toExactInt(root["schemaVersion"]) ?: return ParseResult.Failure(
                ValidationError.INVALID_SCHEMA_VERSION_TYPE,
                "Backup 'schemaVersion' must be an exact integer."
            )
        } else null

        val manifestSchema: Int? = if (manifestHasSchema) {
            toExactInt(manifestObj["schemaVersion"]) ?: return ParseResult.Failure(
                ValidationError.INVALID_SCHEMA_VERSION_TYPE,
                "Manifest 'schemaVersion' must be an exact integer."
            )
        } else null

        if (rootSchema != null && manifestSchema != null && rootSchema != manifestSchema) {
            return ParseResult.Failure(
                ValidationError.UNSUPPORTED_SCHEMA_VERSION,
                "Conflicting schemaVersion values between root ($rootSchema) and manifest ($manifestSchema)."
            )
        }

        val schemaVersion = rootSchema ?: manifestSchema
            ?: return ParseResult.Failure(
                ValidationError.UNSUPPORTED_SCHEMA_VERSION,
                "Backup is missing required integer 'schemaVersion'."
            )

        if (schemaVersion != SCHEMA_VERSION_V1 && schemaVersion != SCHEMA_VERSION_V2) {
            return ParseResult.Failure(
                ValidationError.UNSUPPORTED_SCHEMA_VERSION,
                "Unsupported backup schema version: $schemaVersion"
            )
        }

        // v2 strictly requires format == FORMAT_ID and a manifest object.
        if (schemaVersion == SCHEMA_VERSION_V2) {
            if (format != FORMAT_ID) {
                return ParseResult.Failure(
                    ValidationError.INVALID_FORMAT,
                    "Backup v2 requires format '$FORMAT_ID'."
                )
            }
            if (manifestObj == null) {
                return ParseResult.Failure(
                    ValidationError.MISSING_MANIFEST,
                    "Backup v2 is missing 'manifest'."
                )
            }
        }

        val prefsRaw = root["preferences"]
            ?: return ParseResult.Failure(ValidationError.MISSING_PREFERENCES, "Backup is missing 'preferences'.")
        val prefsObj = prefsRaw as? Map<*, *>
            ?: return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup 'preferences' must be a JSON object.")

        return if (schemaVersion == SCHEMA_VERSION_V2) {
            parseV2(root, manifestObj!!, prefsObj)
        } else {
            parseLegacyV1(manifestObj, prefsObj, root["skippedEntries"])
        }
    }

    private fun parseV2(
        root: Map<*, *>,
        manifestObj: Map<*, *>,
        prefsObj: Map<*, *>
    ): ParseResult {
        // 1. Validate checksum field format.
        val recordedChecksum = root["checksumSha256"] as? String
        if (recordedChecksum.isNullOrEmpty() || !SHA256_HEX_REGEX.matches(recordedChecksum)) {
            return ParseResult.Failure(
                ValidationError.CHECKSUM_MISSING,
                "Backup v2 is missing a valid SHA-256 integrity checksum."
            )
        }

        // 2. Parse manifest strictly.
        val manifest = parseManifestStrict(manifestObj)
            ?: return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup v2 manifest is invalid.")

        // 3. Parse skippedEntries strictly.
        val skipped = parseSkippedStrict(root["skippedEntries"])
            ?: return ParseResult.Failure(ValidationError.INVALID_FORMAT, "Backup v2 skippedEntries is invalid.")

        // 4. Parse ALL preference entries strictly WITHOUT stripping excluded files/keys first.
        val rawParsedPrefs = linkedMapOf<String, Map<String, PrefValue>>()
        for ((prefKeyAny, prefValAny) in prefsObj) {
            val prefName = prefKeyAny as? String
                ?: return ParseResult.Failure(ValidationError.INVALID_PREF_ENTRY, "Preference section name must be a string.")
            val entriesObj = prefValAny as? Map<*, *>
                ?: return ParseResult.Failure(
                    ValidationError.INVALID_PREF_ENTRY,
                    "Preference section '$prefName' must be a JSON object."
                )
            if (entriesObj.isEmpty()) {
                return ParseResult.Failure(
                    ValidationError.INVALID_PREF_ENTRY,
                    "Preference section '$prefName' must not be empty."
                )
            }
            val parsedEntries = linkedMapOf<String, PrefValue>()
            for ((entryKeyAny, entryValAny) in entriesObj) {
                val key = entryKeyAny as? String
                    ?: return ParseResult.Failure(ValidationError.INVALID_PREF_ENTRY, "Preference key in '$prefName' must be a string.")
                if (entryValAny == null) {
                    return ParseResult.Failure(ValidationError.INVALID_PREF_ENTRY, "Null value not allowed for '$prefName.$key'.")
                }
                val typed = decodeV2Entry(entryValAny)
                    ?: return ParseResult.Failure(
                        ValidationError.INVALID_PREF_ENTRY,
                        "Invalid typed entry for '$prefName.$key'."
                    )
                parsedEntries[key] = typed
            }
            rawParsedPrefs[prefName] = parsedEntries
        }

        // 5. Verify full-envelope SHA-256 checksum BEFORE accepting any preference data.
        val canonicalEnvelope = encodeCanonicalEnvelope(
            format = FORMAT_ID,
            schemaVersion = SCHEMA_VERSION_V2,
            manifest = manifest,
            preferences = rawParsedPrefs,
            skippedEntries = skipped
        )
        val actualChecksum = sha256Hex(canonicalEnvelope)
        if (actualChecksum != recordedChecksum) {
            return ParseResult.Failure(
                ValidationError.CHECKSUM_MISMATCH,
                "Backup integrity check failed (file may be corrupted or modified)."
            )
        }

        // 6. Reject any disallowed preference file or sensitive entry present in a v2 backup.
        for ((prefName, entries) in rawParsedPrefs) {
            if (!isAllowedPrefFile(prefName)) {
                return ParseResult.Failure(
                    ValidationError.SENSITIVE_DATA_FORBIDDEN,
                    "Backup v2 contains disallowed preference file '$prefName'."
                )
            }
            for ((key, typed) in entries) {
                if (isSensitiveKey(prefName, key)) {
                    return ParseResult.Failure(
                        ValidationError.SENSITIVE_DATA_FORBIDDEN,
                        "Backup v2 contains forbidden sensitive key '$prefName.$key'."
                    )
                }
                if (typed is PrefValue.StringVal && structuredValueContainsSensitiveData(prefName, key, typed.value)) {
                    return ParseResult.Failure(
                        ValidationError.SENSITIVE_DATA_FORBIDDEN,
                        "Backup v2 contains forbidden embedded credentials in '$prefName.$key'."
                    )
                }
                if (typed is PrefValue.StringSetVal && typed.value.any { urlContainsEmbeddedCredentials(it) }) {
                    return ParseResult.Failure(
                        ValidationError.SENSITIVE_DATA_FORBIDDEN,
                        "Backup v2 contains forbidden embedded credentials in '$prefName.$key'."
                    )
                }
            }
        }

        return reconcileAndValidateProfiles(
            parsedRawPrefs = rawParsedPrefs,
            skipped = skipped,
            manifest = manifest,
            migratedFromLegacy = false
        )
    }

    private fun parseLegacyV1(
        manifestObj: Map<*, *>?,
        prefsObj: Map<*, *>,
        skippedRaw: Any?
    ): ParseResult {
        val skipped = ArrayList<SkippedEntry>()
        val existingSkipped = skippedRaw as? List<*>
        if (existingSkipped != null) {
            for (item in existingSkipped) {
                val m = item as? Map<*, *> ?: continue
                val p = m["pref"] as? String ?: continue
                val k = m["key"] as? String ?: continue
                val r = m["reason"] as? String ?: continue
                skipped.add(SkippedEntry(p, k, r))
            }
        }

        val parsedRawPrefs = linkedMapOf<String, Map<String, PrefValue>>()
        for ((prefKeyAny, prefValAny) in prefsObj) {
            val prefName = prefKeyAny as? String ?: continue
            val entriesObj = prefValAny as? Map<*, *>
                ?: return ParseResult.Failure(
                    ValidationError.INVALID_PREF_ENTRY,
                    "Preference section '$prefName' must be an object."
                )

            val isLegacyProfiles = prefName.equals(LEGACY_PREFS_PROFILES, ignoreCase = true)
            if (!isLegacyProfiles && !isAllowedPrefFile(prefName)) {
                skipped.add(SkippedEntry(prefName, "*", "EXCLUDED_PREF_FILE"))
                continue
            }

            val parsedEntries = linkedMapOf<String, PrefValue>()
            for ((entryKeyAny, entryValAny) in entriesObj) {
                val key = entryKeyAny as? String ?: continue
                if (entryValAny == null) continue
                if (isSensitiveKey(prefName, key)) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE"))
                    continue
                }
                val typed = decodeV1OrV2Entry(entryValAny)
                    ?: run {
                        skipped.add(SkippedEntry(prefName, key, "UNSUPPORTED_TYPE"))
                        continue
                    }
                if (typed is PrefValue.StringVal && structuredValueContainsSensitiveData(prefName, key, typed.value)) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE_URL_OR_JSON"))
                    continue
                }
                if (typed is PrefValue.StringSetVal && typed.value.any { urlContainsEmbeddedCredentials(it) }) {
                    skipped.add(SkippedEntry(prefName, key, "EXCLUDED_SENSITIVE_URL_OR_JSON"))
                    continue
                }
                parsedEntries[key] = typed
            }
            // Omit empty maps consistently with filterPreferences().
            if (parsedEntries.isNotEmpty()) {
                parsedRawPrefs[prefName] = parsedEntries
            }
        }

        val manifest = if (manifestObj != null) {
            val catsRaw = manifestObj["categories"] as? List<*>
            val cats = catsRaw?.mapNotNull { it as? String } ?: DEFAULT_CATEGORIES
            Manifest(
                id = (manifestObj["id"] as? String).takeIf { !it.isNullOrBlank() } ?: "imported_backup",
                timestamp = toLongStrict(manifestObj["timestamp"]) ?: 0L,
                dateString = (manifestObj["dateString"] as? String).takeIf { !it.isNullOrBlank() } ?: "Legacy Backup (v1)",
                versionName = (manifestObj["versionName"] as? String).takeIf { !it.isNullOrBlank() } ?: "unknown",
                deviceModel = (manifestObj["deviceModel"] as? String).takeIf { !it.isNullOrBlank() } ?: "Android TV",
                schemaVersion = SCHEMA_VERSION_V1,
                categories = cats
            )
        } else {
            Manifest(
                id = "legacy_backup",
                timestamp = 0L,
                dateString = "Legacy Backup (v1)",
                versionName = "unknown",
                deviceModel = "Android TV",
                schemaVersion = SCHEMA_VERSION_V1,
                categories = DEFAULT_CATEGORIES
            )
        }

        return reconcileAndValidateProfiles(
            parsedRawPrefs = parsedRawPrefs,
            skipped = skipped,
            manifest = manifest,
            migratedFromLegacy = true
        )
    }

    private fun reconcileAndValidateProfiles(
        parsedRawPrefs: Map<String, Map<String, PrefValue>>,
        skipped: List<SkippedEntry>,
        manifest: Manifest,
        migratedFromLegacy: Boolean
    ): ParseResult {
        val finalPrefs = linkedMapOf<String, Map<String, PrefValue>>()
        for ((pName, entries) in parsedRawPrefs) {
            if (pName == PREFS_PROFILES || pName == LEGACY_PREFS_PROFILES) continue
            if (entries.isNotEmpty()) finalPrefs[pName] = entries
        }
        val canonicalProfiles = parsedRawPrefs[PREFS_PROFILES]
        val legacyProfiles = parsedRawPrefs[LEGACY_PREFS_PROFILES]
        val chosenProfileKey = CloudEngine.selectProfileRestoreKey(
            hasCanonical = canonicalProfiles != null,
            canonicalNonEmpty = !canonicalProfiles.isNullOrEmpty(),
            hasLegacy = legacyProfiles != null,
            legacyNonEmpty = !legacyProfiles.isNullOrEmpty()
        )
        val chosenProfiles = when (chosenProfileKey) {
            PREFS_PROFILES -> canonicalProfiles
            LEGACY_PREFS_PROFILES -> legacyProfiles
            else -> null
        }
        if (!chosenProfiles.isNullOrEmpty()) {
            val profileValidationError = validateProfilesSection(chosenProfiles)
            if (profileValidationError != null) {
                return profileValidationError
            }
            finalPrefs[PREFS_PROFILES] = chosenProfiles
        }

        if (finalPrefs.isEmpty()) {
            return ParseResult.Failure(
                ValidationError.NO_RESTORABLE_DATA,
                "Backup contains no restorable configuration entries."
            )
        }

        return ParseResult.Success(
            ValidatedBackup(
                manifest = manifest,
                preferences = finalPrefs,
                skippedEntries = skipped,
                migratedFromLegacy = migratedFromLegacy
            )
        )
    }

    private fun parseManifestStrict(obj: Map<*, *>): Manifest? {
        val id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val timestamp = toLongStrict(obj["timestamp"]) ?: return null
        val dateString = (obj["dateString"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val versionName = (obj["versionName"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val deviceModel = (obj["deviceModel"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val schema = toExactInt(obj["schemaVersion"]) ?: return null
        if (schema != SCHEMA_VERSION_V2) return null
        val catsRaw = obj["categories"] as? List<*> ?: return null
        val cats = ArrayList<String>(catsRaw.size)
        for (c in catsRaw) {
            if (c !is String) return null
            cats.add(c)
        }
        return Manifest(
            id = id,
            timestamp = timestamp,
            dateString = dateString,
            versionName = versionName,
            deviceModel = deviceModel,
            schemaVersion = schema,
            categories = cats
        )
    }

    private fun parseSkippedStrict(raw: Any?): List<SkippedEntry>? {
        val list = raw as? List<*> ?: return null
        val out = ArrayList<SkippedEntry>(list.size)
        for (item in list) {
            val m = item as? Map<*, *> ?: return null
            if (m.size != 3) return null
            val p = m["pref"] as? String ?: return null
            val k = m["key"] as? String ?: return null
            val r = m["reason"] as? String ?: return null
            out.add(SkippedEntry(p, k, r))
        }
        return out
    }

    /** Validates profiles.list JSON, ID format, uniqueness, required names, and Profiles.MAX. */
    private fun validateProfilesSection(profilesEntries: Map<String, PrefValue>): ParseResult.Failure? {
        val listVal = profilesEntries["list"] as? PrefValue.StringVal ?: return null
        val parsedList = try {
            JsonParser(listVal.value).parse()
        } catch (e: Exception) {
            return ParseResult.Failure(
                ValidationError.INVALID_PROFILE_LIST,
                "Backup profile list JSON is invalid: ${e.message}"
            )
        }
        val arr = parsedList as? List<*>
            ?: return ParseResult.Failure(
                ValidationError.INVALID_PROFILE_LIST,
                "Backup profile list must be a JSON array."
            )
        if (arr.size > MAX_PROFILES) {
            return ParseResult.Failure(
                ValidationError.PROFILE_LIMIT_EXCEEDED,
                "Backup contains ${arr.size} profiles, exceeding the maximum of $MAX_PROFILES."
            )
        }
        val seenIds = HashSet<String>()
        for (item in arr) {
            val obj = item as? Map<*, *>
                ?: return ParseResult.Failure(
                    ValidationError.INVALID_PROFILE_LIST,
                    "Backup profile entry must be a JSON object."
                )
            val id = (obj["id"] as? String)?.trim().orEmpty()
            if (id.isEmpty() || !PROFILE_ID_REGEX.matches(id)) {
                return ParseResult.Failure(
                    ValidationError.INVALID_PROFILE_LIST,
                    "Backup profile entry has invalid id '$id'."
                )
            }
            if (!seenIds.add(id)) {
                return ParseResult.Failure(
                    ValidationError.DUPLICATE_PROFILE_ID,
                    "Backup contains duplicate profile id '$id'."
                )
            }
            val name = (obj["name"] as? String)?.trim().orEmpty()
            if (name.isEmpty()) {
                return ParseResult.Failure(
                    ValidationError.INVALID_PROFILE_LIST,
                    "Backup profile '$id' is missing a valid name."
                )
            }
        }
        return null
    }

    /**
     * Performs a staged, journaled restore:
     * 1. Requires [recoveryBackupReady] and [recoveryFileName] before touching any preferences.
     * 2. Snapshots every target file before any write.
     * 3. Persists an IN_PROGRESS [RestoreJournal] BEFORE the first preference replacement.
     * 4. Writes each file in sorted order and updates journal writtenFiles.
     * 5. On failure, rolls back written files in reverse order; clears journal only when
     *    fully succeeded or completely rolled back.
     */
    fun executeJournaledRestore(
        backup: ValidatedBackup,
        store: PrefStore,
        journalStore: JournalStore,
        restoreId: String,
        timestamp: Long,
        recoveryFileName: String,
        recoveryBackupReady: Boolean,
        onCleanRollback: (() -> Boolean)? = null
    ): RestoreResult {
        val skippedSensitive = backup.skippedEntries.count { it.reason.startsWith("EXCLUDED_SENSITIVE") }
        val unsupported = backup.skippedEntries.filter { it.reason.startsWith("UNSUPPORTED_TYPE") }

        if (!recoveryBackupReady || recoveryFileName.isBlank()) {
            return RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = skippedSensitive,
                unsupportedEntries = unsupported,
                rolledBack = false,
                recoveryRequired = false,
                errorMessage = "Pre-restore recovery backup could not be verified; restore aborted without modifying settings."
            )
        }

        val targets = backup.preferences.keys.sorted()
        val snapshots = linkedMapOf<String, Map<String, PrefValue>>()
        val preExisting = ArrayList<String>()
        val emptyFiles = ArrayList<String>()
        val absentFiles = ArrayList<String>()
        val absentSet = HashSet<String>()
        for (prefName in targets) {
            try {
                val existed = store.exists(prefName)
                if (!existed) {
                    absentFiles.add(prefName)
                    absentSet.add(prefName)
                    snapshots[prefName] = emptyMap()
                } else {
                    val snap = store.snapshot(prefName)
                    snapshots[prefName] = snap
                    if (snap.isEmpty()) {
                        emptyFiles.add(prefName)
                    } else {
                        preExisting.add(prefName)
                    }
                }
            } catch (e: Exception) {
                return RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = skippedSensitive,
                    unsupportedEntries = unsupported,
                    rolledBack = false,
                    recoveryRequired = false,
                    errorMessage = "Failed to snapshot current '$prefName': ${e.message}"
                )
            }
        }

        var journal = RestoreJournal(
            restoreId = restoreId,
            timestamp = timestamp,
            recoveryFileName = recoveryFileName,
            status = RestoreJournal.STATUS_IN_PROGRESS,
            targetFiles = targets,
            writtenFiles = emptyList(),
            journalVersion = RestoreJournal.JOURNAL_VERSION_V2,
            preExistingTargetFiles = preExisting,
            emptyTargetFiles = emptyFiles,
            absentTargetFiles = absentFiles
        )
        val journalStarted = try {
            journalStore.write(journal)
        } catch (_: Exception) {
            false
        }
        if (!journalStarted) {
            return RestoreResult(
                success = false,
                restoredFiles = emptyList(),
                skippedSensitiveCount = skippedSensitive,
                unsupportedEntries = unsupported,
                rolledBack = false,
                recoveryRequired = false,
                errorMessage = "Could not persist restore journal; restore aborted without modifying settings."
            )
        }

        val written = ArrayList<String>(targets.size)
        for (prefName in targets) {
            val entries = backup.preferences[prefName] ?: continue
            val ok = try {
                store.replaceAll(prefName, entries)
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                var allRolledBack = true
                for (prev in written.asReversed()) {
                    val rbOk = try {
                        if (absentSet.contains(prev)) {
                            store.delete(prev)
                        } else {
                            store.replaceAll(prev, snapshots[prev] ?: emptyMap())
                        }
                    } catch (_: Exception) {
                        false
                    }
                    if (!rbOk) allRolledBack = false
                }
                var reinstated = true
                if (allRolledBack) {
                    if (onCleanRollback != null) {
                        // Replace transaction journal directly without clearing it first (no missing-journal crash window).
                        reinstated = try { onCleanRollback() } catch (_: Exception) { false }
                        if (!reinstated) {
                            // Fail closed: keep an active ROLLBACK_INCOMPLETE/pending journal discoverable.
                            try {
                                journalStore.write(
                                    journal.copy(
                                        status = RestoreJournal.STATUS_IN_PROGRESS,
                                        writtenFiles = ArrayList(written)
                                    )
                                )
                            } catch (_: Exception) {
                            }
                        }
                    } else {
                        try {
                            journalStore.clear()
                        } catch (_: Exception) {
                        }
                    }
                } else {
                    try {
                        journalStore.write(
                            journal.copy(
                                status = RestoreJournal.STATUS_ROLLBACK_INCOMPLETE,
                                writtenFiles = ArrayList(written)
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
                val needsRecovery = !allRolledBack || (onCleanRollback != null && !reinstated)
                return RestoreResult(
                    success = false,
                    restoredFiles = emptyList(),
                    skippedSensitiveCount = skippedSensitive,
                    unsupportedEntries = unsupported,
                    rolledBack = allRolledBack,
                    recoveryRequired = needsRecovery,
                    errorMessage = "Failed while restoring '$prefName'. " +
                        when {
                            !allRolledBack -> "Rollback was incomplete; recover using '$recoveryFileName'."
                            onCleanRollback != null && !reinstated ->
                                "Previous configuration was rolled back, but original journal could not be reinstated; recovery state remains active."
                            else -> "Previous configuration was rolled back."
                        }
                )
            }
            written.add(prefName)
            journal = journal.copy(writtenFiles = ArrayList(written))
            try {
                journalStore.write(journal)
            } catch (_: Exception) {
                // Keep proceeding only while in-process snapshots are still valid; rollback still protects failure.
            }
        }

        try {
            journalStore.clear()
        } catch (_: Exception) {
            // Leave journal warning visible rather than silently claiming cleanup succeeded.
            return RestoreResult(
                success = true,
                restoredFiles = written,
                skippedSensitiveCount = skippedSensitive,
                unsupportedEntries = unsupported,
                rolledBack = false,
                recoveryRequired = true,
                errorMessage = "Settings restored, but restore journal could not be cleared."
            )
        }

        return RestoreResult(
            success = true,
            restoredFiles = written,
            skippedSensitiveCount = skippedSensitive,
            unsupportedEntries = unsupported,
            rolledBack = false,
            recoveryRequired = false
        )
    }

    /** Convenience wrapper for tests/callers without a durable journal store. */
    fun executeStagedRestore(backup: ValidatedBackup, store: PrefStore): RestoreResult {
        val memoryJournal = object : JournalStore {
            private var current: RestoreJournal? = null
            override fun write(journal: RestoreJournal): Boolean {
                current = journal
                return true
            }
            override fun read(): RestoreJournal? = current
            override fun clear(): Boolean {
                current = null
                return true
            }
        }
        return executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = memoryJournal,
            restoreId = "in_memory_${backup.manifest.id}",
            timestamp = backup.manifest.timestamp,
            recoveryFileName = "in_memory_recovery.json",
            recoveryBackupReady = true
        )
    }

    private fun decodeV2Entry(raw: Any): PrefValue? {
        val m = raw as? Map<*, *> ?: return null
        // Strictly reject unexpected fields beyond "t" and "v".
        if (m.size != 2 || !m.containsKey("t") || !m.containsKey("v")) return null
        val t = m["t"] as? String ?: return null
        val v = m["v"] ?: return null
        return when (t) {
            "bool" -> if (v is Boolean) PrefValue.BoolVal(v) else null
            "int" -> toExactInt(v)?.let { PrefValue.IntVal(it) }
            "long" -> toLongStrict(v)?.let { PrefValue.LongVal(it) }
            "float" -> toFloatStrict(v)?.let { PrefValue.FloatVal(it) }
            "string" -> if (v is String) PrefValue.StringVal(v) else null
            "set" -> {
                val arr = v as? List<*> ?: return null
                val set = linkedSetOf<String>()
                for (elem in arr) {
                    if (elem !is String) return null
                    set.add(elem)
                }
                PrefValue.StringSetVal(set)
            }
            else -> null
        }
    }

    private fun decodeV1OrV2Entry(raw: Any): PrefValue? {
        if (raw is Map<*, *>) {
            return decodeV2Entry(raw)
        }
        return when (raw) {
            is Boolean -> PrefValue.BoolVal(raw)
            is Int -> PrefValue.IntVal(raw)
            is Long -> PrefValue.LongVal(raw)
            is Double -> {
                val f = raw.toFloat()
                if (raw.isFinite() && f.isFinite()) PrefValue.FloatVal(f) else null
            }
            is Float -> if (raw.isFinite()) PrefValue.FloatVal(raw) else null
            is String -> PrefValue.StringVal(raw)
            is List<*> -> {
                val set = linkedSetOf<String>()
                for (elem in raw) {
                    if (elem !is String) return null
                    set.add(elem)
                }
                PrefValue.StringSetVal(set)
            }
            else -> null
        }
    }

    private fun toExactInt(v: Any?): Int? = when (v) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) v.toInt() else null
        else -> null
    }

    private fun toLongStrict(v: Any?): Long? = when (v) {
        is Long -> v
        is Int -> v.toLong()
        else -> null
    }

    private fun toFloatStrict(v: Any?): Float? = when (v) {
        is Float -> if (v.isFinite()) v else null
        is Double -> {
            val f = v.toFloat()
            if (v.isFinite() && f.isFinite()) f else null
        }
        is Int -> {
            val f = v.toFloat()
            if (f.isFinite() && f.toInt() == v) f else null
        }
        is Long -> {
            val f = v.toFloat()
            if (f.isFinite() && f.toLong() == v) f else null
        }
        else -> null
    }

    private fun manifestToJsonModel(m: Manifest): Map<String, Any?> = linkedMapOf(
        "categories" to m.categories,
        "dateString" to m.dateString,
        "deviceModel" to m.deviceModel,
        "id" to m.id,
        "schemaVersion" to m.schemaVersion,
        "timestamp" to m.timestamp,
        "versionName" to m.versionName
    )

    private fun skippedToJsonModel(skipped: List<SkippedEntry>): List<Map<String, Any?>> =
        skipped.map {
            linkedMapOf<String, Any?>(
                "key" to it.key,
                "pref" to it.pref,
                "reason" to it.reason
            )
        }

    private fun preferencesToJsonModel(
        prefs: Map<String, Map<String, PrefValue>>
    ): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        for (pName in prefs.keys.sorted()) {
            val entries = prefs[pName] ?: continue
            val eOut = linkedMapOf<String, Any?>()
            for (k in entries.keys.sorted()) {
                val v = entries[k] ?: continue
                eOut[k] = when (v) {
                    is PrefValue.BoolVal -> linkedMapOf("t" to "bool", "v" to v.value)
                    is PrefValue.IntVal -> linkedMapOf("t" to "int", "v" to v.value)
                    is PrefValue.LongVal -> linkedMapOf("t" to "long", "v" to v.value)
                    is PrefValue.FloatVal -> linkedMapOf("t" to "float", "v" to v.value.toDouble())
                    is PrefValue.StringVal -> linkedMapOf("t" to "string", "v" to v.value)
                    is PrefValue.StringSetVal -> linkedMapOf("t" to "set", "v" to v.value.sorted())
                }
            }
            out[pName] = eOut
        }
        return out
    }

    /** Canonical full-envelope JSON covered by SHA-256 (excludes only checksumSha256). */
    internal fun encodeCanonicalEnvelope(
        format: String,
        schemaVersion: Int,
        manifest: Manifest,
        preferences: Map<String, Map<String, PrefValue>>,
        skippedEntries: List<SkippedEntry>
    ): String {
        val envelope = linkedMapOf<String, Any?>(
            "format" to format,
            "manifest" to manifestToJsonModel(manifest),
            "preferences" to preferencesToJsonModel(preferences),
            "schemaVersion" to schemaVersion,
            "skippedEntries" to skippedToJsonModel(skippedEntries)
        )
        return JsonWriter.write(envelope)
    }

    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private class DuplicateKeyException(message: String) : IllegalArgumentException(message)

    // ---------------------------------------------------------------- Minimal strict JSON writer

    private object JsonWriter {
        fun write(value: Any?): String {
            val sb = StringBuilder()
            writeValue(sb, value)
            return sb.toString()
        }

        private fun writeValue(sb: StringBuilder, value: Any?) {
            when (value) {
                null -> sb.append("null")
                is Boolean -> sb.append(if (value) "true" else "false")
                is Int, is Long -> sb.append(value.toString())
                is Float -> {
                    if (!value.isFinite()) throw IllegalArgumentException("Non-finite float")
                    sb.append(value.toDouble().toString())
                }
                is Double -> {
                    if (!value.isFinite()) throw IllegalArgumentException("Non-finite double")
                    sb.append(value.toString())
                }
                is String -> writeString(sb, value)
                is Map<*, *> -> {
                    sb.append('{')
                    var first = true
                    for ((k, v) in value) {
                        if (!first) sb.append(',')
                        first = false
                        writeString(sb, k.toString())
                        sb.append(':')
                        writeValue(sb, v)
                    }
                    sb.append('}')
                }
                is Collection<*> -> {
                    sb.append('[')
                    var first = true
                    for (item in value) {
                        if (!first) sb.append(',')
                        first = false
                        writeValue(sb, item)
                    }
                    sb.append(']')
                }
                else -> throw IllegalArgumentException("Unsupported JSON value type: ${value::class.java}")
            }
        }

        private fun writeString(sb: StringBuilder, s: String) {
            sb.append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            sb.append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            sb.append('"')
        }
    }

    // ---------------------------------------------------------------- Minimal strict JSON parser

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWs()
            val v = parseValue(0)
            skipWs()
            if (pos != src.length) {
                throw IllegalArgumentException("Unexpected trailing character at index $pos")
            }
            return v
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > 32) throw IllegalArgumentException("JSON nesting exceeds maximum depth")
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${src[pos]}' at index $pos")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at index $pos")
                }
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at index $pos")
                }
                pos++
                val value = parseValue(depth)
                if (map.containsKey(key)) {
                    throw DuplicateKeyException("'$key'")
                }
                map[key] = value
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated JSON object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated JSON array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Short \\u escape")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid \\u escape: $hex")
                                val decoded = code.toChar()
                                pos += 4
                                if (Character.isHighSurrogate(decoded)) {
                                    if (pos + 6 > src.length || src[pos] != '\\' || src[pos + 1] != 'u') {
                                        throw IllegalArgumentException("Unpaired high surrogate \\u$hex")
                                    }
                                    val lowHex = src.substring(pos + 2, pos + 6)
                                    val lowCode = lowHex.toIntOrNull(16)
                                        ?: throw IllegalArgumentException("Invalid \\u escape: $lowHex")
                                    val lowChar = lowCode.toChar()
                                    if (!Character.isLowSurrogate(lowChar)) {
                                        throw IllegalArgumentException("Unpaired high surrogate \\u$hex")
                                    }
                                    pos += 6
                                    sb.append(decoded)
                                    sb.append(lowChar)
                                } else if (Character.isLowSurrogate(decoded)) {
                                    throw IllegalArgumentException("Unpaired low surrogate \\u$hex")
                                } else {
                                    sb.append(decoded)
                                }
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control char in string")
                        if (Character.isHighSurrogate(ch)) {
                            if (pos >= src.length || !Character.isLowSurrogate(src[pos])) {
                                throw IllegalArgumentException("Unpaired high surrogate in string")
                            }
                            sb.append(ch)
                            sb.append(src[pos++])
                        } else if (Character.isLowSurrogate(ch)) {
                            throw IllegalArgumentException("Unpaired low surrogate in string")
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(lit: String, value: Any?): Any? {
            if (!src.startsWith(lit, pos)) {
                throw IllegalArgumentException("Invalid literal at index $pos")
            }
            pos += lit.length
            return value
        }

        private fun parseNumber(): Any {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) throw IllegalArgumentException("Incomplete number")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw IllegalArgumentException("Invalid number at index $start")
            }
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Incomplete fractional number at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Incomplete exponent at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                val d = token.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid floating-point number '$token'")
                if (!d.isFinite()) throw IllegalArgumentException("Non-finite number '$token'")
                d
            } else {
                val l = token.toLongOrNull()
                    ?: throw IllegalArgumentException("Integer overflow '$token'")
                if (l in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) l.toInt() else l
            }
        }

        private fun skipWs() {
            while (pos < src.length) {
                val ch = src[pos]
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') pos++ else break
            }
        }
    }
}
