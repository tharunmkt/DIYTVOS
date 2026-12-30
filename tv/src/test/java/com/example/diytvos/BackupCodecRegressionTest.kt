package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Focused JVM regression tests covering BackupCodec v2 envelope invariants,
 * deterministic encoding, unsupported schema versions, and legacy v1 -> v2 upgrade round-trip.
 */
class BackupCodecRegressionTest {

    private fun manifest(schemaVersion: Int = BackupCodec.SCHEMA_VERSION_V2) =
        BackupCodec.Manifest(
            id = "reg_backup_01",
            timestamp = 1_700_000_000_000L,
            dateString = "2026-12-30",
            versionName = "1.3.0",
            deviceModel = "TCL UnionTV",
            schemaVersion = schemaVersion,
            categories = listOf("diytvos_prefs")
        )

    @Test
    fun encodeV2IsDeterministicAcrossRepeatedCalls() {
        val raw = mapOf(
            "diytvos_prefs" to mapOf<String, Any?>(
                "dark_mode" to true,
                "grid_cols" to 5,
                "theme" to "oled"
            )
        )
        val first = BackupCodec.encodeV2(manifest(), raw)
        val second = BackupCodec.encodeV2(manifest(), raw)
        assertEquals(first, second)

        val p1 = (BackupCodec.parseAndValidate(first) as BackupCodec.ParseResult.Success).backup
        val p2 = (BackupCodec.parseAndValidate(second) as BackupCodec.ParseResult.Success).backup
        assertEquals(p1, p2)
    }

    @Test
    fun truncatedV2PayloadFailsWithoutPartialSuccess() {
        val valid = BackupCodec.encodeV2(
            manifest(),
            mapOf("diytvos_prefs" to mapOf<String, Any?>("grid_cols" to 5))
        )
        val truncated = valid.substring(0, valid.length / 2)
        val result = BackupCodec.parseAndValidate(truncated)
        assertTrue("Expected Failure for truncated JSON, got $result", result is BackupCodec.ParseResult.Failure)
    }

    @Test
    fun missingOrMalformedChecksumSha256IsRejected() {
        val missingChecksum = """
            {
              "format": "diytvos-backup",
              "schemaVersion": 2,
              "manifest": {
                "id": "m1",
                "timestamp": 1700000000000,
                "dateString": "2026-12-30",
                "versionName": "1.3.0",
                "deviceModel": "TCL UnionTV",
                "schemaVersion": 2,
                "categories": []
              },
              "preferences": {
                "diytvos_prefs": { "k": { "t": "s", "v": "v" } }
              },
              "skippedEntries": []
            }
        """.trimIndent()
        val r1 = BackupCodec.parseAndValidate(missingChecksum) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.CHECKSUM_MISSING, r1.error)

        val badHex = missingChecksum.replace(
            """"schemaVersion": 2,""",
            """"schemaVersion": 2, "checksumSha256": "not-a-valid-sha256","""
        )
        val r2 = BackupCodec.parseAndValidate(badHex) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.CHECKSUM_MISSING, r2.error)
    }

    @Test
    fun emptyPreferenceSectionInV2IsRejected() {
        val rawJson = """
            {
              "format": "diytvos-backup",
              "schemaVersion": 2,
              "checksumSha256": "${"0".repeat(64)}",
              "manifest": {
                "id": "m1",
                "timestamp": 1700000000000,
                "dateString": "2026-12-30",
                "versionName": "1.3.0",
                "deviceModel": "TCL UnionTV",
                "schemaVersion": 2,
                "categories": []
              },
              "preferences": {
                "diytvos_prefs": {}
              },
              "skippedEntries": []
            }
        """.trimIndent()
        val result = BackupCodec.parseAndValidate(rawJson) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.INVALID_PREF_ENTRY, result.error)
    }

    @Test
    fun v2MissingManifestIsRejected() {
        val rawJson = """
            {
              "format": "diytvos-backup",
              "schemaVersion": 2,
              "preferences": {
                "diytvos_prefs": { "k": { "t": "s", "v": "v" } }
              }
            }
        """.trimIndent()
        val result = BackupCodec.parseAndValidate(rawJson) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.MISSING_MANIFEST, result.error)
    }

    @Test
    fun v2MissingPreferencesIsRejected() {
        val rawJson = """
            {
              "format": "diytvos-backup",
              "schemaVersion": 2,
              "manifest": {
                "id": "m1",
                "timestamp": 1700000000000,
                "dateString": "2026-12-30",
                "versionName": "1.3.0",
                "deviceModel": "TCL UnionTV",
                "schemaVersion": 2,
                "categories": []
              }
            }
        """.trimIndent()
        val result = BackupCodec.parseAndValidate(rawJson) as BackupCodec.ParseResult.Failure
        assertEquals(BackupCodec.ValidationError.MISSING_PREFERENCES, result.error)
    }

    @Test
    fun unsupportedSchemaVersionsZeroAndThreeAreRejected() {
        for (version in listOf(0, 3, -1)) {
            val rawJson = """
                {
                  "format": "diytvos-backup",
                  "schemaVersion": $version,
                  "preferences": {
                    "diytvos_prefs": { "k": { "t": "s", "v": "v" } }
                  }
                }
            """.trimIndent()
            val result = BackupCodec.parseAndValidate(rawJson) as BackupCodec.ParseResult.Failure
            assertEquals(
                "Expected UNSUPPORTED_SCHEMA_VERSION for schemaVersion=$version",
                BackupCodec.ValidationError.UNSUPPORTED_SCHEMA_VERSION,
                result.error
            )
        }
    }

    @Test
    fun legacyV1MigratesCleanlyAndReEncodesToValidV2() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "preferences": {
                "diytvos_prefs": {
                  "dark_mode": true,
                  "grid_cols": 4
                }
              }
            }
        """.trimIndent()

        val parsedV1 = BackupCodec.parseAndValidate(legacyJson)
        assertTrue("Expected Success for legacy v1, got $parsedV1", parsedV1 is BackupCodec.ParseResult.Success)
        val v1Backup = (parsedV1 as BackupCodec.ParseResult.Success).backup
        assertTrue(v1Backup.migratedFromLegacy)
        assertEquals(BackupCodec.SCHEMA_VERSION_V1, v1Backup.manifest.schemaVersion)

        val rawMap = v1Backup.preferences.mapValues { (_, entries) ->
            entries.mapValues { (_, pv) ->
                when (pv) {
                    is BackupCodec.PrefValue.BoolVal -> pv.value
                    is BackupCodec.PrefValue.IntVal -> pv.value
                    is BackupCodec.PrefValue.LongVal -> pv.value
                    is BackupCodec.PrefValue.FloatVal -> pv.value
                    is BackupCodec.PrefValue.StringVal -> pv.value
                    is BackupCodec.PrefValue.StringSetVal -> pv.value
                }
            }
        }
        val reencodedV2 = BackupCodec.encodeV2(manifest(BackupCodec.SCHEMA_VERSION_V2), rawMap)
        val parsedV2 = BackupCodec.parseAndValidate(reencodedV2)
        assertTrue("Expected Success for re-encoded v2, got $parsedV2", parsedV2 is BackupCodec.ParseResult.Success)
        val v2Backup = (parsedV2 as BackupCodec.ParseResult.Success).backup
        assertFalse(v2Backup.migratedFromLegacy)
        assertEquals(BackupCodec.SCHEMA_VERSION_V2, v2Backup.manifest.schemaVersion)
        assertEquals(BackupCodec.PrefValue.BoolVal(true), v2Backup.preferences["diytvos_prefs"]!!["dark_mode"])
        assertEquals(BackupCodec.PrefValue.IntVal(4), v2Backup.preferences["diytvos_prefs"]!!["grid_cols"])
    }
}
