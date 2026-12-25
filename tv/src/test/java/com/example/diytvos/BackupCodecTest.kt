package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class BackupCodecTest {

    private fun testManifest(
        id: String = "backup_test_1",
        timestamp: Long = 1_700_000_000_000L,
        dateString: String = "Manual Backup (2026-12-25 18:00)",
        versionName: String = "1.2.0",
        deviceModel: String = "TCL UnionTV"
    ) = BackupCodec.Manifest(
        id = id,
        timestamp = timestamp,
        dateString = dateString,
        versionName = versionName,
        deviceModel = deviceModel
    )

    private class FakePrefStore(
        initial: Map<String, Map<String, BackupCodec.PrefValue>> = emptyMap(),
        private val failOnReplaceFile: String? = null,
        private val throwOnReplaceFile: String? = null,
        private val failOnSnapshotFile: String? = null,
        private val failOnRollbackFile: String? = null
    ) : BackupCodec.PrefStore {

        val data: LinkedHashMap<String, LinkedHashMap<String, BackupCodec.PrefValue>> = LinkedHashMap()
        val replaceCalls: MutableList<String> = mutableListOf()
        private var seenFailure = false

        init {
            for ((k, v) in initial) {
                data[k] = LinkedHashMap(v)
            }
        }

        override fun snapshot(prefName: String): Map<String, BackupCodec.PrefValue> {
            if (prefName == failOnSnapshotFile) {
                throw IllegalStateException("Simulated snapshot error for $prefName")
            }
            return data[prefName]?.let { LinkedHashMap(it) } ?: emptyMap()
        }

        override fun replaceAll(prefName: String, entries: Map<String, BackupCodec.PrefValue>): Boolean {
            replaceCalls.add(prefName)
            if (seenFailure && prefName == failOnRollbackFile) {
                return false
            }
            if (!seenFailure && prefName == throwOnReplaceFile) {
                seenFailure = true
                throw RuntimeException("Simulated write exception for $prefName")
            }
            if (!seenFailure && prefName == failOnReplaceFile) {
                seenFailure = true
                return false
            }
            data[prefName] = LinkedHashMap(entries)
            return true
        }
    }

    private class FakeJournalStore(
        private val failWriteAtCall: Int? = null,
        private val failClear: Boolean = false
    ) : BackupCodec.JournalStore {
        var current: BackupCodec.RestoreJournal? = null
        val writeHistory: MutableList<BackupCodec.RestoreJournal> = mutableListOf()
        var clearCalls: Int = 0
        private var writeAttempts = 0

        override fun write(journal: BackupCodec.RestoreJournal): Boolean {
            writeAttempts++
            if (failWriteAtCall != null && writeAttempts == failWriteAtCall) return false
            current = journal
            writeHistory.add(journal)
            return true
        }

        override fun read(): BackupCodec.RestoreJournal? = current

        override fun clear(): Boolean {
            clearCalls++
            if (failClear) throw IOException("Disk error clearing journal")
            current = null
            return true
        }
    }

    private fun jsonQuote(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun buildSignedV2(
        manifest: BackupCodec.Manifest,
        preferences: Map<String, Map<String, BackupCodec.PrefValue>>,
        skipped: List<BackupCodec.SkippedEntry> = emptyList()
    ): String {
        val canonical = BackupCodec.encodeCanonicalEnvelope(
            format = BackupCodec.FORMAT_ID,
            schemaVersion = BackupCodec.SCHEMA_VERSION_V2,
            manifest = manifest,
            preferences = preferences,
            skippedEntries = skipped
        )
        val checksum = BackupCodec.sha256Hex(canonical)
        val prefsParts = preferences.keys.sorted().joinToString(",") { pName ->
            val eParts = preferences[pName]!!.keys.sorted().joinToString(",") { k ->
                val v = preferences[pName]!![k]!!
                val wrapped = when (v) {
                    is BackupCodec.PrefValue.BoolVal -> """{"t":"bool","v":${v.value}}"""
                    is BackupCodec.PrefValue.IntVal -> """{"t":"int","v":${v.value}}"""
                    is BackupCodec.PrefValue.LongVal -> """{"t":"long","v":${v.value}}"""
                    is BackupCodec.PrefValue.FloatVal -> """{"t":"float","v":${v.value.toDouble()}}"""
                    is BackupCodec.PrefValue.StringVal -> """{"t":"string","v":${jsonQuote(v.value)}}"""
                    is BackupCodec.PrefValue.StringSetVal -> """{"t":"set","v":[${v.value.sorted().joinToString(",") { jsonQuote(it) }}]}"""
                }
                """${jsonQuote(k)}:$wrapped"""
            }
            """${jsonQuote(pName)}:{$eParts}"""
        }
        val cats = manifest.categories.joinToString(",") { jsonQuote(it) }
        val skippedJson = skipped.joinToString(",") { """{"pref":${jsonQuote(it.pref)},"key":${jsonQuote(it.key)},"reason":${jsonQuote(it.reason)}}""" }
        return """{"format":"diytvos-backup","schemaVersion":2,"checksumSha256":"$checksum","manifest":{"id":${jsonQuote(manifest.id)},"timestamp":${manifest.timestamp},"dateString":${jsonQuote(manifest.dateString)},"versionName":${jsonQuote(manifest.versionName)},"deviceModel":${jsonQuote(manifest.deviceModel)},"schemaVersion":2,"categories":[$cats]},"preferences":{$prefsParts},"skippedEntries":[$skippedJson]}"""
    }

    // ---------------------------------------------------------------- Round-trip & Types

    @Test
    fun roundTripAllSupportedPreferenceTypes() {
        val raw = mapOf(
            "diytvos_prefs" to mapOf<String, Any?>(
                "bool_true" to true,
                "bool_false" to false,
                "int_val" to 42,
                "int_neg" to -100,
                "int_max" to Int.MAX_VALUE,
                "long_val" to 9_000_000_000L,
                "long_min" to Long.MIN_VALUE,
                "float_val" to 0.1f,
                "float_zero" to 0.0f,
                "float_neg" to -12.75f,
                "string_val" to "Hello \"TV\" \\ line1\nline2\t日本語",
                "string_empty" to "",
                "set_val" to linkedSetOf("com.app.a", "com.app.b", "com.app.c")
            )
        )

        val json = BackupCodec.encodeV2(testManifest(), raw)
        val parsed = BackupCodec.parseAndValidate(json)
        assertTrue("Expected Success but got $parsed", parsed is BackupCodec.ParseResult.Success)
        val backup = (parsed as BackupCodec.ParseResult.Success).backup

        assertFalse(backup.migratedFromLegacy)
        assertEquals(BackupCodec.SCHEMA_VERSION_V2, backup.manifest.schemaVersion)
        val prefs = backup.preferences["diytvos_prefs"]!!
        assertEquals(BackupCodec.PrefValue.BoolVal(true), prefs["bool_true"])
        assertEquals(BackupCodec.PrefValue.BoolVal(false), prefs["bool_false"])
        assertEquals(BackupCodec.PrefValue.IntVal(42), prefs["int_val"])
        assertEquals(BackupCodec.PrefValue.IntVal(-100), prefs["int_neg"])
        assertEquals(BackupCodec.PrefValue.IntVal(Int.MAX_VALUE), prefs["int_max"])
        assertEquals(BackupCodec.PrefValue.LongVal(9_000_000_000L), prefs["long_val"])
        assertEquals(BackupCodec.PrefValue.LongVal(Long.MIN_VALUE), prefs["long_min"])
        assertEquals(BackupCodec.PrefValue.FloatVal(0.1f), prefs["float_val"])
        assertEquals(BackupCodec.PrefValue.FloatVal(0.0f), prefs["float_zero"])
        assertEquals(BackupCodec.PrefValue.FloatVal(-12.75f), prefs["float_neg"])
        assertEquals(BackupCodec.PrefValue.StringVal("Hello \"TV\" \\ line1\nline2\t日本語"), prefs["string_val"])
        assertEquals(BackupCodec.PrefValue.StringVal(""), prefs["string_empty"])
        assertEquals(
            BackupCodec.PrefValue.StringSetVal(linkedSetOf("com.app.a", "com.app.b", "com.app.c")),
            prefs["set_val"]
        )
    }

    @Test
    fun stringSetRoundTripEmptyAndUnicodeAndSpecialChars() {
        val raw = mapOf(
            "home" to mapOf<String, Any?>(
                "hidden_empty" to emptySet<String>(),
                "hidden_apps" to setOf(
                    "com.example.one",
                    "pkg/with\"quotes\\and\nnewlines",
                    "tv.हिंदी.app",
                    "emoji_📺"
                )
            )
        )
        val json = BackupCodec.encodeV2(testManifest(), raw)
        val result = BackupCodec.parseAndValidate(json) as BackupCodec.ParseResult.Success
        val home = result.backup.preferences["home"]!!

        assertEquals(BackupCodec.PrefValue.StringSetVal(emptySet()), home["hidden_empty"])
        assertEquals(
            BackupCodec.PrefValue.StringSetVal(
                setOf("com.example.one", "pkg/with\"quotes\\and\nnewlines", "tv.हिंदी.app", "emoji_📺")
            ),
            home["hidden_apps"]
        )
    }

    // ---------------------------------------------------------------- RB-2 Strict Schema & Parser

    @Test
    fun duplicateJsonKeysAreRejected() {
        val dupRoot = """{"format":"diytvos-backup","format":"diytvos-backup","schemaVersion":1,"preferences":{"settings":{"k":"v"}}}"""
        val res1 = BackupCodec.parseAndValidate(dupRoot) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.DUPLICATE_JSON_KEY, res1.error)

        val dupNested = """{"format":"diytvos-backup","schemaVersion":1,"preferences":{"settings":{"k":"a","k":"b"}}}"""
        val res2 = BackupCodec.parseAndValidate(dupNested) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.DUPLICATE_JSON_KEY, res2.error)
    }

    @Test
    fun nonStringFormatIsRejected() {
        for (badFormat in listOf("123", "true", "[]", "{}", "null")) {
            val json = """{"format":$badFormat,"schemaVersion":1,"preferences":{"settings":{"k":"v"}}}"""
            val res = BackupCodec.parseAndValidate(json)
            assertTrue("Expected failure for format=$badFormat", res is BackupCodec.ParseResult.Failure)
            assertEquals(
                BackupCodec.ValidationError.INVALID_FORMAT,
                (res as BackupCodec.ParseResult.Failure).error
            )
        }
    }

    @Test
    fun missingFloatStringAndMismatchedSchemaVersionsAreRejected() {
        val missingSchema = """{"format":"diytvos-backup","preferences":{"settings":{"k":"v"}}}"""
        assertEquals(
            BackupCodec.ValidationError.UNSUPPORTED_SCHEMA_VERSION,
            (BackupCodec.parseAndValidate(missingSchema) as BackupCodec.ParseResult.Failure).error
        )

        val floatSchema = """{"format":"diytvos-backup","schemaVersion":2.0,"preferences":{"settings":{"k":{"t":"string","v":"a"}}}}"""
        assertEquals(
            BackupCodec.ValidationError.INVALID_SCHEMA_VERSION_TYPE,
            (BackupCodec.parseAndValidate(floatSchema) as BackupCodec.ParseResult.Failure).error
        )

        val stringSchema = """{"format":"diytvos-backup","schemaVersion":"2","preferences":{"settings":{"k":{"t":"string","v":"a"}}}}"""
        assertEquals(
            BackupCodec.ValidationError.INVALID_SCHEMA_VERSION_TYPE,
            (BackupCodec.parseAndValidate(stringSchema) as BackupCodec.ParseResult.Failure).error
        )

        val conflictSchema = """{"format":"diytvos-backup","schemaVersion":2,"manifest":{"schemaVersion":1},"preferences":{"settings":{"k":"v"}}}"""
        assertEquals(
            BackupCodec.ValidationError.UNSUPPORTED_SCHEMA_VERSION,
            (BackupCodec.parseAndValidate(conflictSchema) as BackupCodec.ParseResult.Failure).error
        )

        for (ver in listOf(0, -1, 3, 99)) {
            val json = """{"format":"diytvos-backup","schemaVersion":$ver,"preferences":{"settings":{"k":"v"}}}"""
            assertEquals(
                BackupCodec.ValidationError.UNSUPPORTED_SCHEMA_VERSION,
                (BackupCodec.parseAndValidate(json) as BackupCodec.ParseResult.Failure).error
            )
        }
    }

    @Test
    fun unpairedSurrogatesAreRejected() {
        val highOnly = """{"format":"diytvos-backup","schemaVersion":1,"preferences":{"settings":{"k":"\uD800"}}}"""
        assertEquals(
            BackupCodec.ValidationError.MALFORMED_JSON,
            (BackupCodec.parseAndValidate(highOnly) as BackupCodec.ParseResult.Failure).error
        )

        val lowOnly = """{"format":"diytvos-backup","schemaVersion":1,"preferences":{"settings":{"k":"\uDC00"}}}"""
        assertEquals(
            BackupCodec.ValidationError.MALFORMED_JSON,
            (BackupCodec.parseAndValidate(lowOnly) as BackupCodec.ParseResult.Failure).error
        )
    }

    @Test
    fun extraTypedWrapperFieldsAreRejected() {
        val extraField = """{"format":"diytvos-backup","schemaVersion":2,"checksumSha256":"${"0".repeat(64)}","manifest":{"id":"m","timestamp":1,"dateString":"d","versionName":"1.2.0","deviceModel":"TV","schemaVersion":2,"categories":[]},"preferences":{"settings":{"k":{"t":"string","v":"ok","extra":"bad"}}},"skippedEntries":[]}"""
        val res = BackupCodec.parseAndValidate(extraField) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.INVALID_PREF_ENTRY, res.error)
    }

    @Test
    fun floatPrecisionLossFromLargeIntegerIsRejected() {
        // 16777217 cannot be represented exactly as IEEE-754 Float.
        val impreciseFloat = """{"format":"diytvos-backup","schemaVersion":2,"checksumSha256":"${"0".repeat(64)}","manifest":{"id":"m","timestamp":1,"dateString":"d","versionName":"1.2.0","deviceModel":"TV","schemaVersion":2,"categories":[]},"preferences":{"settings":{"k":{"t":"float","v":16777217}}},"skippedEntries":[]}"""
        val res = BackupCodec.parseAndValidate(impreciseFloat) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.INVALID_PREF_ENTRY, res.error)
    }

    // ---------------------------------------------------------------- HR-2 Full-Envelope Checksum

    @Test
    fun checksumRejectsTamperingInEveryEnvelopeSection() {
        val m = testManifest()
        val raw = mapOf(
            "settings" to mapOf<String, Any?>("theme" to "dark"),
            "diytvos_ai_prefs" to mapOf<String, Any?>("ai_api_key" to "secret-123", "ai_provider" to "local")
        )
        val json = BackupCodec.encodeV2(m, raw)
        assertTrue(BackupCodec.parseAndValidate(json) is BackupCodec.ParseResult.Success)

        // 1. Modify manifest data.
        val tamperedManifest = json.replace("TCL UnionTV", "Evil Device")
        assertNotEquals(json, tamperedManifest)
        assertEquals(
            BackupCodec.ValidationError.CHECKSUM_MISMATCH,
            (BackupCodec.parseAndValidate(tamperedManifest) as BackupCodec.ParseResult.Failure).error
        )

        // 2. Modify skippedEntries metadata.
        val tamperedSkipped = json.replace("EXCLUDED_SENSITIVE", "OTHER_REASON")
        assertNotEquals(json, tamperedSkipped)
        assertEquals(
            BackupCodec.ValidationError.CHECKSUM_MISMATCH,
            (BackupCodec.parseAndValidate(tamperedSkipped) as BackupCodec.ParseResult.Failure).error
        )

        // 3. Modify preference value.
        val tamperedPref = json.replace("\"dark\"", "\"light\"")
        assertNotEquals(json, tamperedPref)
        assertEquals(
            BackupCodec.ValidationError.CHECKSUM_MISMATCH,
            (BackupCodec.parseAndValidate(tamperedPref) as BackupCodec.ParseResult.Failure).error
        )

        // 4. Strip checksumSha256 completely.
        val noChecksum = json.replace(Regex("\"checksumSha256\":\"[a-f0-9]+\","), "")
        assertEquals(
            BackupCodec.ValidationError.CHECKSUM_MISSING,
            (BackupCodec.parseAndValidate(noChecksum) as BackupCodec.ParseResult.Failure).error
        )
    }

    @Test
    fun v2RejectsInjectedExcludedFileAndSensitiveKeyEvenWhenReSigned() {
        val m = testManifest()

        val injectedFile = buildSignedV2(
            manifest = m,
            preferences = mapOf(
                "settings" to mapOf("theme" to BackupCodec.PrefValue.StringVal("dark")),
                "present_pairing" to mapOf("paired_id" to BackupCodec.PrefValue.StringVal("abc"))
            )
        )
        assertEquals(
            BackupCodec.ValidationError.SENSITIVE_DATA_FORBIDDEN,
            (BackupCodec.parseAndValidate(injectedFile) as BackupCodec.ParseResult.Failure).error
        )

        val injectedSensitiveKey = buildSignedV2(
            manifest = m,
            preferences = mapOf(
                "diytvos_ai_prefs" to mapOf("AI_API_KEY" to BackupCodec.PrefValue.StringVal("sk-live"))
            )
        )
        assertEquals(
            BackupCodec.ValidationError.SENSITIVE_DATA_FORBIDDEN,
            (BackupCodec.parseAndValidate(injectedSensitiveKey) as BackupCodec.ParseResult.Failure).error
        )

        val injectedCredentialUrl = buildSignedV2(
            manifest = m,
            preferences = mapOf(
                "diytvos_smart_home" to mapOf(
                    "devices_json" to BackupCodec.PrefValue.StringVal(
                        """[{"id":"c1","streamUrl":"rtsp://admin:pass123@192.168.1.50/live"}]"""
                    )
                )
            )
        )
        assertEquals(
            BackupCodec.ValidationError.SENSITIVE_DATA_FORBIDDEN,
            (BackupCodec.parseAndValidate(injectedCredentialUrl) as BackupCodec.ParseResult.Failure).error
        )
    }

    // ---------------------------------------------------------------- HR-3 Sensitive Data Protection

    @Test
    fun sensitiveFilesKeysCaseVariantsAndEmbeddedCredentialsAreExcluded() {
        val raw = mapOf(
            "Present_Pairing" to mapOf<String, Any?>("pin_hash" to "abc", "lockout_until" to 999L),
            "clean" to mapOf<String, Any?>("cache" to "x"),
            "diytvos_cloud_prefs" to mapOf<String, Any?>("user_email" to "x@y.com"),
            "diytvos_ai_prefs" to mapOf<String, Any?>(
                "AI_API_KEY" to "super-secret-key",
                "ai_provider" to "local"
            ),
            "home_dashboard_prefs" to mapOf<String, Any?>(
                "Cal_Ical_Url" to "https://private.example/cal.ics",
                "CAL_ICAL_CACHE_RAW" to "BEGIN:VCALENDAR",
                "cal_ical_cache_ts" to 12345L,
                "show_clock" to true
            ),
            "custom_media" to mapOf<String, Any?>(
                "SAF_WALLPAPER_URI" to "content://com.android.providers/1",
                "saf_wallpaper_persistable" to true,
                "dim_level" to 30
            ),
            "diytvos_smart_home" to mapOf<String, Any?>(
                "devices_json" to """[{"id":"cam1","streamUrl":"rtsp://admin:hunter2@192.168.1.5/ch1"}]""",
                "groups_json" to """[{"id":"g1","name":"Living Room"}]"""
            ),
            "diytvos_iptv_prefs" to mapOf<String, Any?>(
                "playlists_json" to """[{"id":"pl1","urlOrPath":"https://tv.example/list.m3u?token=SECRET_TOK"}]""",
                "preferred_player_pkg" to "org.videolan.vlc"
            ),
            "settings" to mapOf<String, Any?>(
                "wifi_pass" to "p1",
                "user_pwd" to "p2",
                "oauth_state" to "o1",
                "bearerHeader" to "b1",
                "session_cookie" to "c1",
                "session_id" to "s1",
                "lock_pin" to "1234",
                "hotkey" to "KEY_HOME",
                "theme_name" to "slate"
            )
        )

        val json = BackupCodec.encodeV2(testManifest(), raw)
        assertFalse(json.contains("super-secret-key"))
        assertFalse(json.contains("private.example"))
        assertFalse(json.contains("hunter2"))
        assertFalse(json.contains("SECRET_TOK"))
        assertFalse(json.contains("content://com.android.providers/1"))

        val parsed = BackupCodec.parseAndValidate(json) as BackupCodec.ParseResult.Success
        val prefs = parsed.backup.preferences
        assertFalse(prefs.containsKey("Present_Pairing"))
        assertFalse(prefs.containsKey("clean"))
        assertFalse(prefs.containsKey("diytvos_cloud_prefs"))
        assertEquals(BackupCodec.PrefValue.StringVal("local"), prefs["diytvos_ai_prefs"]!!["ai_provider"])
        assertEquals(BackupCodec.PrefValue.BoolVal(true), prefs["home_dashboard_prefs"]!!["show_clock"])
        assertEquals(BackupCodec.PrefValue.IntVal(30), prefs["custom_media"]!!["dim_level"])
        assertEquals(BackupCodec.PrefValue.StringVal("KEY_HOME"), prefs["settings"]!!["hotkey"])
        assertEquals(BackupCodec.PrefValue.StringVal("slate"), prefs["settings"]!!["theme_name"])
        assertFalse(prefs["diytvos_smart_home"]!!.containsKey("devices_json"))
        assertTrue(prefs["diytvos_smart_home"]!!.containsKey("groups_json"))
        assertFalse(prefs["diytvos_iptv_prefs"]!!.containsKey("playlists_json"))
        assertEquals(
            BackupCodec.PrefValue.StringVal("org.videolan.vlc"),
            prefs["diytvos_iptv_prefs"]!!["preferred_player_pkg"]
        )
        assertTrue(parsed.backup.skippedEntries.any { it.reason == "EXCLUDED_SENSITIVE_URL_OR_JSON" })
    }

    // ---------------------------------------------------------------- Profiles & Dynamic Prefs

    @Test
    fun profilePreservationAndInvalidDynamicFilenames() {
        val profilesListJson = """[{"id":"p1","name":"Family"},{"id":"p2","name":"Kids"},{"id":"p3","name":"Guest"}]"""
        val raw = mapOf(
            "profiles" to mapOf<String, Any?>("list" to profilesListJson, "active" to "p2"),
            "home" to mapOf<String, Any?>("theme" to "obsidian"),
            "home_p2" to mapOf<String, Any?>("theme" to "bright", "dock_count" to 4),
            "home_p3" to mapOf<String, Any?>("theme" to "minimal"),
            "home_p0" to mapOf<String, Any?>("bad" to true),
            "home_p1" to mapOf<String, Any?>("bad_duplicate_p1" to true),
            "home_invalid" to mapOf<String, Any?>("bad" to true)
        )

        val json = BackupCodec.encodeV2(testManifest(), raw)
        val parsed = BackupCodec.parseAndValidate(json) as BackupCodec.ParseResult.Success
        val prefs = parsed.backup.preferences

        assertTrue(prefs.containsKey("profiles"))
        assertTrue(prefs.containsKey("home"))
        assertTrue(prefs.containsKey("home_p2"))
        assertTrue(prefs.containsKey("home_p3"))
        assertFalse(prefs.containsKey("home_p0"))
        assertFalse(prefs.containsKey("home_p1"))
        assertFalse(prefs.containsKey("home_invalid"))
    }

    @Test
    fun profileValidationRejectsDuplicatesInvalidIdsMissingNamesAndExcessCount() {
        val dup = BackupCodec.encodeV2(
            testManifest(),
            mapOf("profiles" to mapOf("list" to """[{"id":"p1","name":"A"},{"id":"p1","name":"B"}]"""))
        )
        assertEquals(
            BackupCodec.ValidationError.DUPLICATE_PROFILE_ID,
            (BackupCodec.parseAndValidate(dup) as BackupCodec.ParseResult.Failure).error
        )

        val badId = BackupCodec.encodeV2(
            testManifest(),
            mapOf("profiles" to mapOf("list" to """[{"id":"../evil","name":"A"}]"""))
        )
        assertEquals(
            BackupCodec.ValidationError.INVALID_PROFILE_LIST,
            (BackupCodec.parseAndValidate(badId) as BackupCodec.ParseResult.Failure).error
        )

        val missingName = BackupCodec.encodeV2(
            testManifest(),
            mapOf("profiles" to mapOf("list" to """[{"id":"p1","name":"   "}]"""))
        )
        assertEquals(
            BackupCodec.ValidationError.INVALID_PROFILE_LIST,
            (BackupCodec.parseAndValidate(missingName) as BackupCodec.ParseResult.Failure).error
        )

        val tooMany = BackupCodec.encodeV2(
            testManifest(),
            mapOf(
                "profiles" to mapOf(
                    "list" to """[{"id":"p1","name":"1"},{"id":"p2","name":"2"},{"id":"p3","name":"3"},{"id":"p4","name":"4"}]"""
                )
            )
        )
        assertEquals(
            BackupCodec.ValidationError.PROFILE_LIMIT_EXCEEDED,
            (BackupCodec.parseAndValidate(tooMany) as BackupCodec.ParseResult.Failure).error
        )
    }

    // ---------------------------------------------------------------- Legacy v1 & Size Limits

    @Test
    fun legacyV1BackupCompatibilityAndStrictFiltering() {
        val legacyJson = """
            {
              "manifest": {
                "id": "backup_old",
                "timestamp": 1600000000000,
                "dateString": "Old Backup",
                "versionName": "1.1.0",
                "deviceModel": "TCL UnionTV",
                "schemaVersion": 1
              },
              "preferences": {
                "diytvos_prefs": {
                  "dark_mode": true,
                  "grid_cols": 5,
                  "hidden": ["pkg.one", "pkg.two"]
                },
                "diytvos_profiles": {
                  "list": "[{\"id\":\"p1\",\"name\":\"Legacy\"}]",
                  "active": "p1"
                },
                "present_pairing": { "paired_token": "MUST_NOT_RESTORE" },
                "diytvos_ai_prefs": { "ai_api_key": "sk-secret", "ai_model": "gemini-local" }
              }
            }
        """.trimIndent()

        val backup = (BackupCodec.parseAndValidate(legacyJson) as BackupCodec.ParseResult.Success).backup
        assertTrue(backup.migratedFromLegacy)
        assertFalse(backup.preferences.containsKey("present_pairing"))
        assertTrue(backup.preferences.containsKey("profiles"))
        assertFalse(backup.preferences["diytvos_ai_prefs"]!!.containsKey("ai_api_key"))
        assertEquals(BackupCodec.PrefValue.StringVal("gemini-local"), backup.preferences["diytvos_ai_prefs"]!!["ai_model"])
    }

    @Test(expected = IOException::class)
    fun readBoundedUtf8RejectsOversizedStream() {
        val oversized = ByteArray(BackupCodec.MAX_BACKUP_BYTES + 1) { 'a'.code.toByte() }
        BackupCodec.readBoundedUtf8(ByteArrayInputStream(oversized), BackupCodec.MAX_BACKUP_BYTES)
    }

    @Test
    fun parseAndValidateRejectsOversizedString() {
        val big = "a".repeat(BackupCodec.MAX_BACKUP_BYTES + 1)
        val res = BackupCodec.parseAndValidate(big) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.SIZE_LIMIT_EXCEEDED, res.error)
    }

    @Test
    fun unsupportedRuntimeTypeIsSkippedAndRecorded() {
        val json = BackupCodec.encodeV2(
            testManifest(),
            mapOf("settings" to mapOf<String, Any?>("ok_value" to "ok", "bad_value" to Any()))
        )
        val parsed = BackupCodec.parseAndValidate(json) as BackupCodec.ParseResult.Success
        assertEquals(BackupCodec.PrefValue.StringVal("ok"), parsed.backup.preferences["settings"]!!["ok_value"])
        assertTrue(parsed.backup.skippedEntries.any { it.key == "bad_value" && it.reason.startsWith("UNSUPPORTED_TYPE:") })
    }

    // ---------------------------------------------------------------- HR-4 Recovery Backup & Journal

    @Test
    fun failedRecoveryBackupAbortsRestoreBeforeAnyWrite() {
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), mapOf("settings" to mapOf<String, Any?>("lang" to "fr")))
        ) as BackupCodec.ParseResult.Success).backup

        val initialState = mapOf("settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en")))
        val store = FakePrefStore(initial = initialState)
        val journal = FakeJournalStore()

        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = journal,
            restoreId = "r1",
            timestamp = 100L,
            recoveryFileName = "recovery_1.json",
            recoveryBackupReady = false
        )

        assertFalse(res.success)
        assertTrue(store.replaceCalls.isEmpty())
        assertNull(journal.current)
        assertEquals(initialState, store.data)
    }

    @Test
    fun journalWriteFailureAbortsBeforeFirstPreferenceWrite() {
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), mapOf("settings" to mapOf<String, Any?>("lang" to "fr")))
        ) as BackupCodec.ParseResult.Success).backup

        val store = FakePrefStore(initial = mapOf("settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))))
        val journal = FakeJournalStore(failWriteAtCall = 1)

        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = journal,
            restoreId = "r2",
            timestamp = 200L,
            recoveryFileName = "recovery_2.json",
            recoveryBackupReady = true
        )

        assertFalse(res.success)
        assertTrue(store.replaceCalls.isEmpty())
        assertNull(journal.current)
    }

    @Test
    fun successfulJournaledRestorePersistsAndClearsJournal() {
        val incoming = mapOf(
            "app_custom_names" to mapOf<String, Any?>("pkg.a" to "New A"),
            "settings" to mapOf<String, Any?>("lang" to "fr")
        )
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), incoming)
        ) as BackupCodec.ParseResult.Success).backup

        val store = FakePrefStore()
        val journal = FakeJournalStore()

        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = journal,
            restoreId = "r3",
            timestamp = 300L,
            recoveryFileName = "recovery_3.json",
            recoveryBackupReady = true
        )

        assertTrue(res.success)
        assertFalse(res.recoveryRequired)
        assertNull("Journal must be cleared after full success", journal.current)
        assertEquals(1, journal.clearCalls)
        assertTrue(journal.writeHistory.isNotEmpty())
        assertEquals(BackupCodec.RestoreJournal.STATUS_IN_PROGRESS, journal.writeHistory.first().status)
        assertTrue(journal.writeHistory.first().writtenFiles.isEmpty())
        assertEquals(listOf("app_custom_names", "settings"), journal.writeHistory.last().writtenFiles)
    }

    @Test
    fun incompleteRollbackKeepsRecoveryJournalOnDisk() {
        val incoming = mapOf(
            "app_custom_names" to mapOf<String, Any?>("pkg.a" to "New A"),
            "home" to mapOf<String, Any?>("theme" to "new_theme"),
            "settings" to mapOf<String, Any?>("lang" to "fr")
        )
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), incoming)
        ) as BackupCodec.ParseResult.Success).backup

        val initialState = mapOf(
            "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old A")),
            "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("old_theme")),
            "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
        )
        val store = FakePrefStore(
            initial = initialState,
            failOnReplaceFile = "settings",
            failOnRollbackFile = "home"
        )
        val journal = FakeJournalStore()

        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = journal,
            restoreId = "r4",
            timestamp = 400L,
            recoveryFileName = "recovery_4.json",
            recoveryBackupReady = true
        )

        assertFalse(res.success)
        assertFalse(res.rolledBack)
        assertTrue(res.recoveryRequired)
        assertNotNull("Journal must remain on disk when rollback is incomplete", journal.current)
        assertEquals(BackupCodec.RestoreJournal.STATUS_ROLLBACK_INCOMPLETE, journal.current!!.status)
        assertEquals(0, journal.clearCalls)

        // Verify journal serialization round-trips cleanly for next-launch recovery detection.
        val reparsed = BackupCodec.parseRestoreJournal(journal.current!!.toJson())
        assertEquals(journal.current, reparsed)
    }

    @Test
    fun partialRestoreFailureRollsBackAndClearsJournal() {
        val incoming = mapOf(
            "app_custom_names" to mapOf<String, Any?>("pkg.a" to "New A"),
            "home" to mapOf<String, Any?>("theme" to "new_theme"),
            "settings" to mapOf<String, Any?>("lang" to "fr")
        )
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), incoming)
        ) as BackupCodec.ParseResult.Success).backup

        val initialState = mapOf(
            "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old A")),
            "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("old_theme")),
            "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
        )
        val store = FakePrefStore(initial = initialState, failOnReplaceFile = "settings")
        val journal = FakeJournalStore()

        val res = BackupCodec.executeJournaledRestore(
            backup = backup,
            store = store,
            journalStore = journal,
            restoreId = "r5",
            timestamp = 500L,
            recoveryFileName = "recovery_5.json",
            recoveryBackupReady = true
        )

        assertFalse(res.success)
        assertTrue(res.rolledBack)
        assertFalse(res.recoveryRequired)
        assertNull(journal.current)
        assertEquals(initialState, store.data)
    }

    @Test
    fun exceptionDuringReplaceRollsBackPreviouslyWrittenFiles() {
        val incoming = mapOf(
            "app_custom_names" to mapOf<String, Any?>("pkg.a" to "New A"),
            "home" to mapOf<String, Any?>("theme" to "new_theme")
        )
        val backup = (BackupCodec.parseAndValidate(
            BackupCodec.encodeV2(testManifest(), incoming)
        ) as BackupCodec.ParseResult.Success).backup

        val initialState = mapOf(
            "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old A")),
            "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("old_theme"))
        )
        val store = FakePrefStore(initial = initialState, throwOnReplaceFile = "home")
        val res = BackupCodec.executeStagedRestore(backup, store)

        assertFalse(res.success)
        assertTrue(res.rolledBack)
        assertEquals(initialState, store.data)
    }

    // ---------------------------------------------------------------- Error Classification

    @Test
    fun classifyImportErrorSeparatesPermissionSizeIoAndMalformed() {
        val permErr = CloudEngine.classifyImportError(SecurityException("denied"))
        assertTrue(permErr.message.contains("Permission denied", ignoreCase = true))

        val sizeErr = CloudEngine.classifyImportError(IOException("Backup exceeds maximum allowed size of 2097152 bytes"))
        assertEquals(BackupCodec.ValidationError.SIZE_LIMIT_EXCEEDED, sizeErr.error)

        val ioErr = CloudEngine.classifyImportError(IOException("disk read error"))
        assertTrue(ioErr.message.contains("I/O error", ignoreCase = true))

        val otherErr = CloudEngine.classifyImportError(IllegalStateException("unexpected"))
        assertEquals(BackupCodec.ValidationError.MALFORMED_JSON, otherErr.error)
    }
}
