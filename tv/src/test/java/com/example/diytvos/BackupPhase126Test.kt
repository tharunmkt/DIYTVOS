package com.example.diytvos

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupPhase126Test {

    /** PrefStore distinguishing absent files, existing empty files, and non-empty files. */
    private class PresenceAwarePrefStore(
        existingEmpty: Set<String> = emptySet(),
        initialNonEmpty: Map<String, Map<String, BackupCodec.PrefValue>> = emptyMap(),
        private val failOnReplaceFile: String? = null
    ) : BackupCodec.PrefStore {

        private val files: LinkedHashMap<String, LinkedHashMap<String, BackupCodec.PrefValue>> = LinkedHashMap()

        init {
            for (name in existingEmpty) {
                files[name] = LinkedHashMap()
            }
            for ((name, entries) in initialNonEmpty) {
                files[name] = LinkedHashMap(entries)
            }
        }

        override fun exists(prefName: String): Boolean = files.containsKey(prefName)

        override fun snapshot(prefName: String): Map<String, BackupCodec.PrefValue> =
            files[prefName]?.let { LinkedHashMap(it) } ?: emptyMap()

        override fun replaceAll(prefName: String, entries: Map<String, BackupCodec.PrefValue>): Boolean {
            if (prefName == failOnReplaceFile) return false
            files[prefName] = LinkedHashMap(entries)
            return true
        }

        override fun delete(prefName: String): Boolean {
            files.remove(prefName)
            return true
        }
    }

    private class MemoryJournalStore : BackupCodec.JournalStore {
        var current: BackupCodec.RestoreJournal? = null
        val history: MutableList<BackupCodec.RestoreJournal> = mutableListOf()
        var clearCount: Int = 0

        override fun write(journal: BackupCodec.RestoreJournal): Boolean {
            current = journal
            history.add(journal)
            return true
        }

        override fun read(): BackupCodec.RestoreJournal? = current
        override fun clear(): Boolean {
            clearCount++
            current = null
            return true
        }
    }

    private fun manifest(id: String = "m1") = BackupCodec.Manifest(
        id = id,
        timestamp = 1_700_000_000_000L,
        dateString = "Test",
        versionName = "1.2.0",
        deviceModel = "TCL UnionTV"
    )

    // ---------------------------------------------------------------- F-01 Corrupt Journal Preservation

    @Test
    fun preserveCorruptJournalArtifactWritesExactBytesAndIsExcludedFromBackups() {
        val dir = Files.createTempDirectory("diytvos_f01_test").toFile()
        try {
            val journalFile = File(dir, BackupCodec.JOURNAL_FILENAME)
            val corruptBytes = "{corrupt-half-written-journal".toByteArray(Charsets.UTF_8)
            journalFile.writeBytes(corruptBytes)

            val diag = CloudEngine.preserveCorruptJournalArtifact(
                backupDir = dir,
                journalFile = journalFile,
                timestamp = 123456L
            )
            assertNotNull(diag)
            assertTrue(diag!!.exists())
            assertArrayEquals(corruptBytes, diag.readBytes())
            assertTrue("Original corrupt journal must stay intact", journalFile.exists())
            assertArrayEquals(corruptBytes, journalFile.readBytes())
            assertTrue(CloudEngine.isDiagnosticArtifactName(diag.name))
            assertFalse(
                "Diagnostic artifact must not pass recovery backup filename check",
                BackupCodec.isValidRecoveryFileName(diag.name)
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun preserveCorruptJournalArtifactFailsClosedWhenAtomicMoveFails() {
        val dir = Files.createTempDirectory("diytvos_f01_fail_test").toFile()
        try {
            val journalFile = File(dir, BackupCodec.JOURNAL_FILENAME)
            val corruptBytes = "{corrupt-data".toByteArray(Charsets.UTF_8)
            journalFile.writeBytes(corruptBytes)

            val diag = CloudEngine.preserveCorruptJournalArtifact(
                backupDir = dir,
                journalFile = journalFile,
                timestamp = 999L,
                renamer = { _, _, _ -> false }
            )
            assertNull(diag)
            assertTrue(journalFile.exists())
            assertArrayEquals(corruptBytes, journalFile.readBytes())
            assertFalse(File(dir, "corrupt_journal_999.diag.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- F-02 Absent / Empty / Pre-existing Files

    @Test
    fun journalV2ClassifiesPreExistingEmptyAndAbsentTargetsAndRecoversAllThree() {
        val store = PresenceAwarePrefStore(
            existingEmpty = setOf("screensaver"),
            initialNonEmpty = mapOf(
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            )
            // "home_p2" does not exist at all before restore!
        )
        val journalStore = MemoryJournalStore()

        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest("incoming"),
            preferences = mapOf(
                "home_p2" to mapOf("theme" to BackupCodec.PrefValue.StringVal("bright")),
                "screensaver" to mapOf("allow" to BackupCodec.PrefValue.BoolVal(false)),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        // Simulate interruption by failing write on nothing? First run full restore and verify recorded classification.
        val res = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "r_f02",
            timestamp = 1_700_000_000_001L,
            recoveryFileName = "backup_recovery.json",
            recoveryBackupReady = true
        )
        assertTrue(res.success)
        val initialJournal = journalStore.history.first()
        assertEquals(BackupCodec.RestoreJournal.JOURNAL_VERSION_V2, initialJournal.journalVersion)
        assertEquals(listOf("settings"), initialJournal.preExistingTargetFiles)
        assertEquals(listOf("screensaver"), initialJournal.emptyTargetFiles)
        assertEquals(listOf("home_p2"), initialJournal.absentTargetFiles)

        // Verify v2 journal JSON round-trips with exact classification.
        val parsedJournal = BackupCodec.parseRestoreJournalDetailed(initialJournal.toJson())
        assertTrue(parsedJournal is BackupCodec.JournalReadResult.Valid)
        assertEquals(initialJournal, (parsedJournal as BackupCodec.JournalReadResult.Valid).journal)

        // Now simulate recovery using a backup that contains ONLY pre-existing non-empty "settings".
        val recoveryBackup = BackupCodec.ValidatedBackup(
            manifest = manifest("recovery"),
            preferences = mapOf(
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )
        assertNull(BackupCodec.validateRecoveryBackupCoverage(initialJournal, recoveryBackup))
        val recRes = BackupCodec.recoverFromJournal(initialJournal, recoveryBackup, store)
        assertTrue(recRes.success)
        assertEquals(BackupCodec.PrefValue.StringVal("en"), store.snapshot("settings")["lang"])
        assertTrue(store.exists("screensaver"))
        assertTrue(store.snapshot("screensaver").isEmpty())
        assertFalse("Previously absent file must be removed on recovery", store.exists("home_p2"))
    }

    @Test
    fun rollbackDeletesPreviouslyAbsentFileCreatedDuringFailedRestore() {
        val store = PresenceAwarePrefStore(
            existingEmpty = emptySet(),
            initialNonEmpty = mapOf(
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            failOnReplaceFile = "settings" // Sorted order: home_p2 succeeds, then settings fails.
        )
        val journalStore = MemoryJournalStore()
        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest("incoming"),
            preferences = mapOf(
                "home_p2" to mapOf("theme" to BackupCodec.PrefValue.StringVal("bright")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        val res = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "r_rb_absent",
            timestamp = 1_700_000_000_002L,
            recoveryFileName = "backup_recovery.json",
            recoveryBackupReady = true
        )
        assertFalse(res.success)
        assertTrue(res.rolledBack)
        assertFalse("Previously absent home_p2 must be deleted on rollback", store.exists("home_p2"))
        assertEquals(BackupCodec.PrefValue.StringVal("en"), store.snapshot("settings")["lang"])
    }

    @Test
    fun recoveryRejectsBackupMissingExpectedPreExistingFile() {
        val journal = BackupCodec.RestoreJournal(
            restoreId = "r1",
            timestamp = 1L,
            recoveryFileName = "backup_1.json",
            status = BackupCodec.RestoreJournal.STATUS_IN_PROGRESS,
            targetFiles = listOf("home_p2", "settings"),
            writtenFiles = listOf("home_p2"),
            journalVersion = BackupCodec.RestoreJournal.JOURNAL_VERSION_V2,
            preExistingTargetFiles = listOf("settings"),
            emptyTargetFiles = emptyList(),
            absentTargetFiles = listOf("home_p2")
        )
        val incomplete = BackupCodec.ValidatedBackup(
            manifest = manifest("rec"),
            preferences = mapOf("home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("dark"))),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )
        val err = BackupCodec.validateRecoveryBackupCoverage(journal, incomplete)
        assertNotNull(err)
        assertTrue(err!!.contains("settings"))
    }

    @Test
    fun journalV2RejectsOverlappingDuplicateAndIncompleteClassification() {
        // Overlapping preExisting and absent.
        val overlap = """{"journalVersion":2,"restoreId":"r","timestamp":1,"recoveryFileName":"b.json","status":"IN_PROGRESS","targetFiles":["home","settings"],"writtenFiles":[],"preExistingTargetFiles":["home","settings"],"emptyTargetFiles":[],"absentTargetFiles":["home"]}"""
        assertTrue(BackupCodec.parseRestoreJournalDetailed(overlap) is BackupCodec.JournalReadResult.Corrupt)

        // Union doesn't cover targetFiles.
        val incomplete = """{"journalVersion":2,"restoreId":"r","timestamp":1,"recoveryFileName":"b.json","status":"IN_PROGRESS","targetFiles":["home","settings"],"writtenFiles":[],"preExistingTargetFiles":["home"],"emptyTargetFiles":[],"absentTargetFiles":[]}"""
        assertTrue(BackupCodec.parseRestoreJournalDetailed(incomplete) is BackupCodec.JournalReadResult.Corrupt)

        // Unsupported journalVersion.
        val badVer = """{"journalVersion":3,"restoreId":"r","timestamp":1,"recoveryFileName":"b.json","status":"IN_PROGRESS","targetFiles":["settings"],"writtenFiles":[],"preExistingTargetFiles":["settings"],"emptyTargetFiles":[],"absentTargetFiles":[]}"""
        assertTrue(BackupCodec.parseRestoreJournalDetailed(badVer) is BackupCodec.JournalReadResult.Corrupt)

        // Legacy v1 (6 keys) still parses safely and treats all targetFiles as pre-existing.
        val legacyV1 = """{"restoreId":"r","timestamp":1,"recoveryFileName":"b.json","status":"IN_PROGRESS","targetFiles":["home","settings"],"writtenFiles":["home"]}"""
        val v1Res = BackupCodec.parseRestoreJournalDetailed(legacyV1)
        assertTrue(v1Res is BackupCodec.JournalReadResult.Valid)
        val v1Journal = (v1Res as BackupCodec.JournalReadResult.Valid).journal
        assertEquals(BackupCodec.RestoreJournal.JOURNAL_VERSION_V1, v1Journal.journalVersion)
        assertEquals(listOf("home", "settings"), v1Journal.preExistingTargetFiles)
        assertTrue(v1Journal.absentTargetFiles.isEmpty())
    }

    // ---------------------------------------------------------------- F-03 Fail-Closed Atomic Replacement

    @Test
    fun safeAtomicReplaceFailsClosedWhenAtomicMoveUnsupported() {
        val dir = Files.createTempDirectory("diytvos_f03_test").toFile()
        try {
            val target = File(dir, "restore_journal.json")
            val prev = "PREVIOUS_VALID_JOURNAL".toByteArray(Charsets.UTF_8)
            target.writeBytes(prev)

            var receivedRequireAtomic: Boolean? = null
            val ok = CloudEngine.safeAtomicReplace(
                target = target,
                bytes = "NEW_JOURNAL".toByteArray(Charsets.UTF_8),
                requireAtomic = true,
                renamer = { _, _, requireAtomic ->
                    receivedRequireAtomic = requireAtomic
                    false
                }
            )
            assertFalse(ok)
            assertEquals(true, receivedRequireAtomic)
            assertArrayEquals(prev, target.readBytes())
            assertFalse(File(dir, "restore_journal.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
