package com.example.diytvos

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupPhase128Test {

    private fun manifest(id: String = "m128") = BackupCodec.Manifest(
        id = id,
        timestamp = 1_700_000_000_000L,
        dateString = "Phase 12.8 Test",
        versionName = "1.2.0",
        deviceModel = "TCL UnionTV"
    )

    private class RecordingPrefStore(
        existingEmpty: Set<String> = emptySet(),
        initialNonEmpty: Map<String, Map<String, BackupCodec.PrefValue>> = emptyMap(),
        private val failOnReplaceFile: String? = null,
        private val failOnRollbackFile: String? = null,
        private val failDeleteFile: String? = null
    ) : BackupCodec.PrefStore {
        private val files = LinkedHashMap<String, LinkedHashMap<String, BackupCodec.PrefValue>>()
        private var failedOnce = false

        init {
            for (n in existingEmpty) files[n] = LinkedHashMap()
            for ((n, e) in initialNonEmpty) files[n] = LinkedHashMap(e)
        }

        override fun exists(prefName: String): Boolean = files.containsKey(prefName)
        override fun snapshot(prefName: String): Map<String, BackupCodec.PrefValue> =
            files[prefName]?.let { LinkedHashMap(it) } ?: emptyMap()

        override fun replaceAll(prefName: String, entries: Map<String, BackupCodec.PrefValue>): Boolean {
            if (failedOnce && prefName == failOnRollbackFile) return false
            if (!failedOnce && prefName == failOnReplaceFile) {
                failedOnce = true
                return false
            }
            files[prefName] = LinkedHashMap(entries)
            return true
        }

        override fun delete(prefName: String): Boolean {
            if (prefName == failDeleteFile) return false
            files.remove(prefName)
            return true
        }
    }

    private class RecordingJournalStore(initialRaw: ByteArray? = null) : BackupCodec.JournalStore {
        var rawBytes: ByteArray? = initialRaw
        var clearCalls = 0
        var writeCalls = 0
        var sawNullStateBetweenWriteAndReinstate = false

        override fun write(journal: BackupCodec.RestoreJournal): Boolean {
            writeCalls++
            rawBytes = journal.toJson().toByteArray(Charsets.UTF_8)
            return true
        }

        override fun read(): BackupCodec.RestoreJournal? =
            rawBytes?.let { BackupCodec.parseRestoreJournal(String(it, Charsets.UTF_8)) }

        override fun clear(): Boolean {
            clearCalls++
            rawBytes = null
            sawNullStateBetweenWriteAndReinstate = true
            return true
        }
    }

    // ---------------------------------------------------------------- F-01 Rollback Crash Window

    @Test
    fun externalRecoveryCleanRollbackReinstatesCorruptJournalWithoutClearingFirst() {
        val originalCorrupt = "{corrupt-original-journal".toByteArray(Charsets.UTF_8)
        val journalStore = RecordingJournalStore(originalCorrupt)
        val store = RecordingPrefStore(
            initialNonEmpty = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            failOnReplaceFile = "settings" // Sorted: app_custom_names succeeds, then settings fails.
        )
        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest(),
            preferences = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("New")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        var reinstatedCalled = false
        val res = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "external_recovery_1",
            timestamp = 100L,
            recoveryFileName = "backup_rec.json",
            recoveryBackupReady = true,
            onCleanRollback = {
                reinstatedCalled = true
                // Direct replacement without calling clear() first.
                journalStore.rawBytes = originalCorrupt
                true
            }
        )

        assertFalse(res.success)
        assertTrue(res.rolledBack)
        assertFalse(res.recoveryRequired)
        assertTrue(reinstatedCalled)
        assertEquals("clear() must never be called before reinstatement", 0, journalStore.clearCalls)
        assertFalse(journalStore.sawNullStateBetweenWriteAndReinstate)
        assertArrayEquals(originalCorrupt, journalStore.rawBytes)
        assertEquals(BackupCodec.PrefValue.StringVal("Old"), store.snapshot("app_custom_names")["pkg.a"])
        assertEquals(BackupCodec.PrefValue.StringVal("en"), store.snapshot("settings")["lang"])
    }

    @Test
    fun externalRecoveryKeepsDiscoverableJournalWhenReinstatementFails() {
        val journalStore = RecordingJournalStore("{corrupt".toByteArray(Charsets.UTF_8))
        val store = RecordingPrefStore(
            initialNonEmpty = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            failOnReplaceFile = "settings"
        )
        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest(),
            preferences = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("New")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        val res = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "external_recovery_2",
            timestamp = 200L,
            recoveryFileName = "backup_rec.json",
            recoveryBackupReady = true,
            onCleanRollback = { false }
        )

        assertFalse(res.success)
        assertTrue(res.rolledBack)
        assertTrue("Must remain recoveryRequired when reinstatement fails", res.recoveryRequired)
        assertEquals(0, journalStore.clearCalls)
        assertNotNull("Journal must remain discoverable", journalStore.read())
        assertEquals("external_recovery_2", journalStore.read()!!.restoreId)
    }

    @Test
    fun externalRecoveryIncompleteRollbackRetainsTransactionJournalWithoutReinstating() {
        val journalStore = RecordingJournalStore("{corrupt".toByteArray(Charsets.UTF_8))
        val store = RecordingPrefStore(
            initialNonEmpty = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old")),
                "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("old")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            failOnReplaceFile = "settings",
            failOnRollbackFile = "home"
        )
        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest(),
            preferences = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("New")),
                "home" to mapOf("theme" to BackupCodec.PrefValue.StringVal("new")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        var onCleanCalled = false
        val res = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "external_recovery_3",
            timestamp = 300L,
            recoveryFileName = "backup_rec.json",
            recoveryBackupReady = true,
            onCleanRollback = {
                onCleanCalled = true
                true
            }
        )

        assertFalse(res.success)
        assertFalse(res.rolledBack)
        assertTrue(res.recoveryRequired)
        assertFalse(onCleanCalled)
        assertEquals(0, journalStore.clearCalls)
        assertEquals(BackupCodec.RestoreJournal.STATUS_ROLLBACK_INCOMPLETE, journalStore.read()!!.status)
    }

    @Test
    fun ordinaryRestoreCleanRollbackStillClearsJournalAndSuccessClearsJournal() {
        val journalStore = RecordingJournalStore()
        val store = RecordingPrefStore(
            initialNonEmpty = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("Old")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))
            ),
            failOnReplaceFile = "settings"
        )
        val incoming = BackupCodec.ValidatedBackup(
            manifest = manifest(),
            preferences = mapOf(
                "app_custom_names" to mapOf("pkg.a" to BackupCodec.PrefValue.StringVal("New")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )
        val rbRes = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = store,
            journalStore = journalStore,
            restoreId = "restore_ordinary",
            timestamp = 400L,
            recoveryFileName = "backup_rec.json",
            recoveryBackupReady = true
        )
        assertFalse(rbRes.success)
        assertTrue(rbRes.rolledBack)
        assertEquals(1, journalStore.clearCalls)
        assertNull(journalStore.rawBytes)

        val okStore = RecordingPrefStore()
        val okRes = BackupCodec.executeJournaledRestore(
            backup = incoming,
            store = okStore,
            journalStore = journalStore,
            restoreId = "external_recovery_ok",
            timestamp = 500L,
            recoveryFileName = "backup_rec.json",
            recoveryBackupReady = true,
            onCleanRollback = { error("Should not be called on success") }
        )
        assertTrue(okRes.success)
        assertNull(journalStore.rawBytes)
    }

    // ---------------------------------------------------------------- F-01 Diagnostic Collision Prevention

    @Test
    fun diagnosticArtifactsNeverCollideOrOverwriteWithSameTimestamp() {
        val dir = Files.createTempDirectory("diytvos_f01_collision").toFile()
        try {
            val journalFile = File(dir, BackupCodec.JOURNAL_FILENAME)
            val firstBytes = "{corrupt-first".toByteArray(Charsets.UTF_8)
            journalFile.writeBytes(firstBytes)

            val firstDiag = CloudEngine.preserveCorruptJournalArtifact(dir, journalFile, timestamp = 7777L)
            assertNotNull(firstDiag)
            assertArrayEquals(firstBytes, firstDiag!!.readBytes())

            // Second attempt with the exact same timestamp must create a distinct file.
            val secondBytes = "{corrupt-second-different".toByteArray(Charsets.UTF_8)
            journalFile.writeBytes(secondBytes)
            val secondDiag = CloudEngine.preserveCorruptJournalArtifact(dir, journalFile, timestamp = 7777L)
            assertNotNull(secondDiag)
            assertNotEquals(firstDiag.name, secondDiag!!.name)
            assertArrayEquals("First artifact must remain unchanged", firstBytes, firstDiag.readBytes())
            assertArrayEquals(secondBytes, secondDiag.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedDiagnosticCreationLeavesPrimaryCorruptJournalUntouched() {
        val dir = Files.createTempDirectory("diytvos_f01_fail_diag").toFile()
        try {
            val journalFile = File(dir, BackupCodec.JOURNAL_FILENAME)
            val bytes = "{corrupt-primary".toByteArray(Charsets.UTF_8)
            journalFile.writeBytes(bytes)

            val diag = CloudEngine.preserveCorruptJournalArtifact(
                backupDir = dir,
                journalFile = journalFile,
                timestamp = 8888L,
                renamer = { _, _, _ -> false }
            )
            assertNull(diag)
            assertArrayEquals(bytes, journalFile.readBytes())
            assertFalse(File(dir, "corrupt_journal_8888.diag").exists())
            assertFalse(File(dir, "corrupt_journal_8888.diag.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- F-02 Deletion Postcondition

    @Test
    fun deletePrefWithPostconditionChecksActualFileAbsence() {
        // clear().commit() succeeded, delete returned false, file still exists -> MUST return false.
        assertFalse(
            CloudEngine.deletePrefWithPostcondition(
                clearAndCommit = { true },
                platformDelete = { false },
                fileExists = { true }
            )
        )
        // clear().commit() succeeded, delete returned true, file still exists -> MUST return false.
        assertFalse(
            CloudEngine.deletePrefWithPostcondition(
                clearAndCommit = { true },
                platformDelete = { true },
                fileExists = { true }
            )
        )
        // File actually absent afterward -> returns true.
        assertTrue(
            CloudEngine.deletePrefWithPostcondition(
                clearAndCommit = { true },
                platformDelete = { true },
                fileExists = { false }
            )
        )
    }

    @Test
    fun recoverFromJournalFailsSafelyWhenAbsentTargetCannotBeDeleted() {
        val store = RecordingPrefStore(
            existingEmpty = setOf("screensaver"),
            initialNonEmpty = mapOf(
                "home_p2" to mapOf("theme" to BackupCodec.PrefValue.StringVal("new")),
                "settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("fr"))
            ),
            failDeleteFile = "home_p2"
        )
        val journal = BackupCodec.RestoreJournal(
            restoreId = "r_del_fail",
            timestamp = 1L,
            recoveryFileName = "backup_rec.json",
            status = BackupCodec.RestoreJournal.STATUS_IN_PROGRESS,
            targetFiles = listOf("home_p2", "screensaver", "settings"),
            writtenFiles = listOf("home_p2", "screensaver", "settings"),
            journalVersion = BackupCodec.RestoreJournal.JOURNAL_VERSION_V2,
            preExistingTargetFiles = listOf("settings"),
            emptyTargetFiles = listOf("screensaver"),
            absentTargetFiles = listOf("home_p2")
        )
        val recoveryBackup = BackupCodec.ValidatedBackup(
            manifest = manifest("rec"),
            preferences = mapOf("settings" to mapOf("lang" to BackupCodec.PrefValue.StringVal("en"))),
            skippedEntries = emptyList(),
            migratedFromLegacy = false
        )

        val res = BackupCodec.recoverFromJournal(journal, recoveryBackup, store)
        assertFalse(res.success)
        assertTrue(res.recoveryRequired)
        assertEquals(BackupCodec.PrefValue.StringVal("en"), store.snapshot("settings")["lang"])
        assertTrue(store.exists("screensaver"))
        assertTrue(store.snapshot("screensaver").isEmpty())
    }
}
