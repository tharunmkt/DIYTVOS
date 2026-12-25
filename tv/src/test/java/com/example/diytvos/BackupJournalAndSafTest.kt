package com.example.diytvos

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class BackupJournalAndSafTest {

    private fun validJournalJson(
        restoreId: String = "restore_100",
        timestamp: Long = 1_700_000_000_000L,
        recoveryFileName: String = "backup_1700000000000.json",
        status: String = BackupCodec.RestoreJournal.STATUS_IN_PROGRESS,
        targetFiles: List<String> = listOf("home", "settings"),
        writtenFiles: List<String> = listOf("home")
    ): String {
        val t = targetFiles.joinToString(",") { "\"$it\"" }
        val w = writtenFiles.joinToString(",") { "\"$it\"" }
        return """{"restoreId":"$restoreId","timestamp":$timestamp,"recoveryFileName":"$recoveryFileName","status":"$status","targetFiles":[$t],"writtenFiles":[$w]}"""
    }

    // ---------------------------------------------------------------- A-02 Journal Validation

    @Test
    fun parseRestoreJournalDetailedDistinguishesValidAndCorrupt() {
        val valid = BackupCodec.parseRestoreJournalDetailed(validJournalJson())
        assertTrue(valid is BackupCodec.JournalReadResult.Valid)
        val j = (valid as BackupCodec.JournalReadResult.Valid).journal
        assertEquals("restore_100", j.restoreId)
        assertEquals(listOf("home", "settings"), j.targetFiles)
        assertEquals(listOf("home"), j.writtenFiles)

        assertTrue(BackupCodec.parseRestoreJournalDetailed(null) is BackupCodec.JournalReadResult.Corrupt)
        assertTrue(BackupCodec.parseRestoreJournalDetailed("") is BackupCodec.JournalReadResult.Corrupt)
        assertTrue(BackupCodec.parseRestoreJournalDetailed("   ") is BackupCodec.JournalReadResult.Corrupt)
        assertTrue(BackupCodec.parseRestoreJournalDetailed("{truncated") is BackupCodec.JournalReadResult.Corrupt)
        assertTrue(BackupCodec.parseRestoreJournalDetailed("[]") is BackupCodec.JournalReadResult.Corrupt)
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed("x".repeat(BackupCodec.MAX_BACKUP_BYTES + 1))
                is BackupCodec.JournalReadResult.Corrupt
        )
        // Extra unexpected field.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(
                """{"restoreId":"r","timestamp":1,"recoveryFileName":"b.json","status":"IN_PROGRESS","targetFiles":["settings"],"writtenFiles":[],"extra":1}"""
            ) is BackupCodec.JournalReadResult.Corrupt
        )
        // Invalid status.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(status = "DONE"))
                is BackupCodec.JournalReadResult.Corrupt
        )
    }

    // ---------------------------------------------------------------- A-04 Path & Field Validation

    @Test
    fun recoveryFilenameRejectsTraversalPathsAndSpecialNames() {
        assertTrue(BackupCodec.isValidRecoveryFileName("backup_1700000000000.json"))
        assertTrue(BackupCodec.isValidRecoveryFileName("recovery-v1.2.json"))

        val invalidNames = listOf(
            "",
            "   ",
            "../backup.json",
            "..\\backup.json",
            "/data/data/pkg/files/backup.json",
            "C:\\temp\\backup.json",
            "sub/backup.json",
            "backup.json.tmp",
            "restore_journal.json",
            "RESTORE_JOURNAL.JSON",
            "backup.txt",
            "backup",
            "a".repeat(130) + ".json"
        )
        for (name in invalidNames) {
            assertFalse("Expected '$name' to be rejected", BackupCodec.isValidRecoveryFileName(name))
        }
    }

    @Test
    fun resolveValidatedRecoveryFileConstrainsToBackupDir() {
        val dir = Files.createTempDirectory("diytvos_backup_test").toFile()
        try {
            val ok = CloudEngine.resolveValidatedRecoveryFile(dir, "backup_123.json")
            assertNotNull(ok)
            assertEquals(dir.canonicalFile, ok!!.parentFile)

            assertNull(CloudEngine.resolveValidatedRecoveryFile(dir, "../escape.json"))
            assertNull(CloudEngine.resolveValidatedRecoveryFile(dir, "sub/backup.json"))
            assertNull(CloudEngine.resolveValidatedRecoveryFile(dir, "restore_journal.json"))
            assertNull(CloudEngine.resolveValidatedRecoveryFile(dir, "backup_123.json.tmp"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun journalRejectsDuplicateDisallowedAndOutOfSetFiles() {
        // Duplicate target file.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(targetFiles = listOf("settings", "settings"), writtenFiles = emptyList()))
                is BackupCodec.JournalReadResult.Corrupt
        )
        // Disallowed/sensitive target file.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(targetFiles = listOf("present_pairing"), writtenFiles = emptyList()))
                is BackupCodec.JournalReadResult.Corrupt
        )
        // Written file not in targetFiles.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(targetFiles = listOf("settings"), writtenFiles = listOf("home")))
                is BackupCodec.JournalReadResult.Corrupt
        )
        // Duplicate written file.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(targetFiles = listOf("home", "settings"), writtenFiles = listOf("home", "home")))
                is BackupCodec.JournalReadResult.Corrupt
        )
        // Empty targetFiles.
        assertTrue(
            BackupCodec.parseRestoreJournalDetailed(validJournalJson(targetFiles = emptyList(), writtenFiles = emptyList()))
                is BackupCodec.JournalReadResult.Corrupt
        )
    }

    // ---------------------------------------------------------------- A-09 Recovery Coverage

    @Test
    fun validateRecoveryBackupCoverageRequiresAllTargetFiles() {
        val journal = BackupCodec.RestoreJournal(
            restoreId = "r1",
            timestamp = 1L,
            recoveryFileName = "backup_1.json",
            status = BackupCodec.RestoreJournal.STATUS_IN_PROGRESS,
            targetFiles = listOf("home", "settings"),
            writtenFiles = listOf("home")
        )
        val manifest = BackupCodec.Manifest(
            id = "m1",
            timestamp = 1L,
            dateString = "d",
            versionName = "1.2.0",
            deviceModel = "TV"
        )
        val complete = BackupCodec.ValidatedBackup(
            manifest = manifest,
            preferences = mapOf(
                "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("dark")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )
        assertNull(BackupCodec.validateRecoveryBackupCoverage(journal, complete))

        val incomplete = complete.copy(
            preferences = mapOf("home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("dark")))
        )
        val err = BackupCodec.validateRecoveryBackupCoverage(journal, incomplete)
        assertNotNull(err)
        assertTrue(err!!.contains("settings"))
    }

    // ---------------------------------------------------------------- A-03 Non-Destructive Atomic Replace

    @Test
    fun safeAtomicReplacePreservesPreviousTargetWhenRenameFails() {
        val dir = Files.createTempDirectory("diytvos_atomic_test").toFile()
        try {
            val target = File(dir, "restore_journal.json")
            val original = "ORIGINAL_VALID_JOURNAL".toByteArray(Charsets.UTF_8)
            target.writeBytes(original)

            val ok = CloudEngine.safeAtomicReplace(
                target = target,
                bytes = "NEW_DATA".toByteArray(Charsets.UTF_8),
                renamer = { _, _, _ -> false }
            )
            assertFalse(ok)
            assertTrue("Original target must remain present", target.exists())
            assertArrayEquals(original, target.readBytes())
            assertFalse("Temp file must be cleaned up", File(dir, "restore_journal.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun safeAtomicReplaceReplacesTargetOnSuccess() {
        val dir = Files.createTempDirectory("diytvos_atomic_ok_test").toFile()
        try {
            val target = File(dir, "restore_journal.json")
            target.writeBytes("OLD".toByteArray(Charsets.UTF_8))
            val next = "NEW_VALID_JOURNAL_CONTENT".toByteArray(Charsets.UTF_8)

            val ok = CloudEngine.safeAtomicReplace(target = target, bytes = next)
            assertTrue(ok)
            assertArrayEquals(next, target.readBytes())
            assertFalse(File(dir, "restore_journal.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- A-05 Safe Export Stream

    @Test
    fun writeExportSafelyRejectsUnsupportedTruncationAndClosesStream() {
        var closed = false
        val out = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
                super.close()
            }
        }
        val payload = """{"ok":true}""".toByteArray(Charsets.UTF_8)
        val okRes = CloudEngine.writeExportSafely(payload) { out }
        assertTrue(okRes.success)
        assertTrue(closed)
        assertArrayEquals(payload, out.toByteArray())

        // Null stream (provider doesn't support "wt").
        val nullRes = CloudEngine.writeExportSafely(payload) { null }
        assertFalse(nullRes.success)
        assertTrue(nullRes.errorMessage!!.contains("wt"))

        // UnsupportedOperationException from provider.
        val unsupRes = CloudEngine.writeExportSafely(payload) { throw UnsupportedOperationException("no wt") }
        assertFalse(unsupRes.success)
        assertTrue(unsupRes.errorMessage!!.contains("wt"))

        // Oversized payload rejected before opening stream.
        var opened = false
        val oversized = ByteArray(BackupCodec.MAX_BACKUP_BYTES + 1)
        val sizeRes = CloudEngine.writeExportSafely(oversized) {
            opened = true
            ByteArrayOutputStream()
        }
        assertFalse(sizeRes.success)
        assertFalse(opened)
    }

    // ---------------------------------------------------------------- A-06 Single-Flight SAF Picker

    @Test
    fun safPickerStateEnforcesSingleFlightAcrossExportAndImport() {
        val state = CloudEngine.SafPickerState()

        val firstExport = state.tryAcquire(CloudEngine.SafPickerKind.EXPORT, null)
        assertNotNull(firstExport)
        assertTrue(state.hasActive())

        // Second export while export pending is rejected.
        assertNull(state.tryAcquire(CloudEngine.SafPickerKind.EXPORT, null))
        // Import while export pending is rejected.
        assertNull(state.tryAcquire(CloudEngine.SafPickerKind.IMPORT, null))

        // Wrong-kind result does not clear the active export picker.
        assertTrue(state.consumeResult(CloudEngine.SafPickerKind.IMPORT) is CloudEngine.SafConsumeResult.WrongKind)
        assertTrue(state.hasActive())

        // Matching export result consumes and clears state.
        val matched = state.consumeResult(CloudEngine.SafPickerKind.EXPORT)
        assertTrue(matched is CloudEngine.SafConsumeResult.Matched)
        assertEquals(firstExport!!.token, (matched as CloudEngine.SafConsumeResult.Matched).op.token)
        assertFalse(state.hasActive())

        // Late result after state cleared returns Missing.
        assertTrue(state.consumeResult(CloudEngine.SafPickerKind.EXPORT) is CloudEngine.SafConsumeResult.Missing)

        // Token increments by only 1 (rejected launches did not advance token).
        val firstImport = state.tryAcquire(CloudEngine.SafPickerKind.IMPORT, null)
        assertNotNull(firstImport)
        assertEquals(firstExport.token + 1L, firstImport!!.token)

        // Second import while import pending is rejected.
        assertNull(state.tryAcquire(CloudEngine.SafPickerKind.IMPORT, null))
        // Export while import pending is rejected.
        assertNull(state.tryAcquire(CloudEngine.SafPickerKind.EXPORT, null))

        // releaseIfMatch only clears matching kind + token.
        assertFalse(state.releaseIfMatch(CloudEngine.SafPickerKind.EXPORT, firstImport.token))
        assertFalse(state.releaseIfMatch(CloudEngine.SafPickerKind.IMPORT, firstExport.token))
        assertTrue(state.releaseIfMatch(CloudEngine.SafPickerKind.IMPORT, firstImport.token))
        assertFalse(state.hasActive())
    }
}
