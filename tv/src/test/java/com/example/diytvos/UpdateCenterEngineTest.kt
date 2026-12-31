package com.example.diytvos

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure JVM regression tests for the Phase 127 UpdateCenterEngine hardening fixes:
 * - UC-01: deterministic APK asset selection priority (selectCompatibleApkAsset)
 * - UC-02: download concurrency guard (tryAcquireDownloadGuard / releaseDownloadGuard)
 * - UC-03: semantic prerelease version comparison (compareVersions)
 * - UC-06: case-insensitive redirect Location scheme handling (resolveRedirectUrl / isSafeUrl)
 * - UC-09: download directory cleanup fallback logic (cleanupDownloadDirectory)
 */
class UpdateCenterEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        UpdateCenterEngine.releaseDownloadGuard()
    }

    // ------------------------------------------------------------------
    // UC-01: selectCompatibleApkAsset()
    // ------------------------------------------------------------------

    private fun asset(
        name: String,
        sizeBytes: Long = 10_000_000L,
        url: String = "https://github.com/tharunmkt/DIYTVOS/releases/download/v1.4.0/$name"
    ) = UpdateCenterEngine.ReleaseAsset(name = name, sizeBytes = sizeBytes, downloadUrl = url)

    @Test
    fun selectCompatibleApkAsset_prefersArmV7ReleaseBeforeGenericTv() {
        val armV7 = asset("DIYTVOS-tv-armeabi-v7a-release.apk")
        val genericTv = asset("DIYTVOS-tv-release.apk")

        val chosen = UpdateCenterEngine.selectCompatibleApkAsset(listOf(armV7, genericTv))
        assertEquals(armV7, chosen)
    }

    @Test
    fun selectCompatibleApkAsset_prefersArmV7ReleaseRegardlessOfInputOrder() {
        val genericTv = asset("DIYTVOS-tv-release.apk")
        val armV7 = asset("DIYTVOS-tv-armeabi-v7a-release.apk")

        val chosen = UpdateCenterEngine.selectCompatibleApkAsset(listOf(genericTv, armV7))
        assertEquals(armV7, chosen)
    }

    @Test
    fun selectCompatibleApkAsset_excludesIncompatibleAbiAssets() {
        val x86Tv = asset("DIYTVOS-tv-x86-release.apk")
        val x86_64Tv = asset("DIYTVOS-tv-x86_64-release.apk")
        val arm64Tv = asset("DIYTVOS-tv-arm64-v8a-release.apk")
        val armV7 = asset("DIYTVOS-tv-armeabi-v7a-release.apk")

        assertEquals(
            armV7,
            UpdateCenterEngine.selectCompatibleApkAsset(listOf(x86Tv, x86_64Tv, arm64Tv, armV7))
        )
        assertNull(
            UpdateCenterEngine.selectCompatibleApkAsset(listOf(x86Tv, x86_64Tv, arm64Tv))
        )
    }

    @Test
    fun selectCompatibleApkAsset_prefersReleaseOverDebug() {
        val debugTv = asset("DIYTVOS-tv-debug.apk")
        val debugArmV7 = asset("DIYTVOS-tv-armeabi-v7a-debug.apk")
        val releaseGeneric = asset("DIYTVOS-app-release.apk")

        assertEquals(
            releaseGeneric,
            UpdateCenterEngine.selectCompatibleApkAsset(listOf(debugTv, debugArmV7, releaseGeneric))
        )
    }

    @Test
    fun selectCompatibleApkAsset_returnsNullForNonApkAndEmptyList() {
        val checksums = asset("SHA256SUMS.txt", sizeBytes = 128L)
        val zip = asset("source.zip", sizeBytes = 500_000L)

        assertNull(UpdateCenterEngine.selectCompatibleApkAsset(emptyList()))
        assertNull(UpdateCenterEngine.selectCompatibleApkAsset(listOf(checksums, zip)))
    }

    @Test
    fun selectCompatibleApkAsset_excludesUnsafeUrlsAndInvalidSizes() {
        val emptyUrl = asset("a-tv-release.apk", url = "")
        val malformedUrl = asset("b-tv-release.apk", url = "not a url")
        val httpUrl = asset("c-tv-release.apk", url = "http://github.com/tharunmkt/DIYTVOS/releases/download/v1.4.0/c.apk")
        val evilHost = asset("d-tv-release.apk", url = "https://evilgithub.com/tharunmkt/DIYTVOS/d.apk")
        val zeroSize = asset("e-tv-release.apk", sizeBytes = 0L)
        val oversized = asset("f-tv-release.apk", sizeBytes = UpdateCenterEngine.MAX_APK_SIZE_BYTES + 1L)
        val valid = asset("z-tv-release.apk", sizeBytes = 12_000_000L)

        val chosen = UpdateCenterEngine.selectCompatibleApkAsset(
            listOf(emptyUrl, malformedUrl, httpUrl, evilHost, zeroSize, oversized, valid)
        )
        assertEquals(valid, chosen)
    }

    @Test
    fun selectCompatibleApkAsset_usesDeterministicTieBreakerForEqualPriority() {
        val first = asset("DIYTVOS-v1.4.0-tv-release-alpha.apk")
        val second = asset("DIYTVOS-v1.4.0-tv-release-beta.apk")

        assertEquals(first, UpdateCenterEngine.selectCompatibleApkAsset(listOf(second, first)))
        assertEquals(first, UpdateCenterEngine.selectCompatibleApkAsset(listOf(first, second)))
    }

    @Test
    fun selectCompatibleApkAsset_prefersTvTokenOverDiytvosMobileRegardlessOfOrder() {
        val mobile = asset("DIYTVOS-mobile-release.apk")
        val tv = asset("DIYTVOS-tv-release.apk")

        assertEquals(tv, UpdateCenterEngine.selectCompatibleApkAsset(listOf(mobile, tv)))
        assertEquals(tv, UpdateCenterEngine.selectCompatibleApkAsset(listOf(tv, mobile)))
    }

    @Test
    fun selectCompatibleApkAsset_doesNotGrantTvPriorityFromDiytvosPrefix() {
        val diytvosMobile = asset("DIYTVOS-mobile-release.apk")
        val genericRelease = asset("app-release.apk")

        // Both are non-ARMv7, non-TV-token releases (priority 2); alphabetical tie-breaker selects app-release.apk.
        assertEquals(genericRelease, UpdateCenterEngine.selectCompatibleApkAsset(listOf(diytvosMobile, genericRelease)))
        assertEquals(genericRelease, UpdateCenterEngine.selectCompatibleApkAsset(listOf(genericRelease, diytvosMobile)))
    }

    @Test
    fun selectCompatibleApkAsset_selectsUniversalOnlyReleaseAndPrefersArmV7OverUniversal() {
        val universal = asset("DIYTVOS-tv-universal-release.apk")
        val armV7 = asset("DIYTVOS-tv-armeabi-v7a-release.apk")

        assertEquals(universal, UpdateCenterEngine.selectCompatibleApkAsset(listOf(universal)))
        assertEquals(armV7, UpdateCenterEngine.selectCompatibleApkAsset(listOf(universal, armV7)))
        assertEquals(armV7, UpdateCenterEngine.selectCompatibleApkAsset(listOf(armV7, universal)))
    }

    // ------------------------------------------------------------------
    // UC-02: download concurrency guard
    // ------------------------------------------------------------------

    @Test
    fun downloadGuard_rejectsConcurrentAcquireAndAllowsReacquireAfterRelease() {
        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        assertFalse(UpdateCenterEngine.tryAcquireDownloadGuard())

        UpdateCenterEngine.releaseDownloadGuard()

        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
    }

    @Test
    fun downloadGuard_releasesCleanlyAfterExceptionInFinally() {
        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        try {
            throw RuntimeException("simulated failure")
        } catch (_: RuntimeException) {
            // expected
        } finally {
            UpdateCenterEngine.releaseDownloadGuard()
        }
        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
    }

    // ------------------------------------------------------------------
    // UC-03: compareVersions()
    // ------------------------------------------------------------------

    @Test
    fun compareVersions_handlesCoreVersionsAndNormalization() {
        assertTrue(UpdateCenterEngine.compareVersions("1.4.0", "1.3.0")!! > 0)
        assertTrue(UpdateCenterEngine.compareVersions("v1.4.0", "1.3.0")!! > 0)
        assertEquals(0, UpdateCenterEngine.compareVersions("1.3.0", "1.3"))
        assertEquals(0, UpdateCenterEngine.compareVersions("v1.4.0", "1.4.0"))
        assertEquals(0, UpdateCenterEngine.compareVersions("1.4.0+build.12", "1.4.0"))
        assertTrue(UpdateCenterEngine.compareVersions("1.2.9", "1.3.0")!! < 0)
    }

    @Test
    fun compareVersions_handlesSemVerPrereleaseOrdering() {
        assertTrue(UpdateCenterEngine.compareVersions("1.3.0-rc1", "1.3.0")!! < 0)
        assertTrue(UpdateCenterEngine.compareVersions("1.3.0", "1.3.0-rc1")!! > 0)
        assertTrue(UpdateCenterEngine.compareVersions("1.3.0-rc1", "1.3.0-rc2")!! < 0)
        assertTrue(UpdateCenterEngine.compareVersions("1.3.0-beta.2", "1.3.0-beta.10")!! < 0)
        assertTrue(UpdateCenterEngine.compareVersions("1.3.0-alpha", "1.3.0-beta")!! < 0)
        assertEquals(0, UpdateCenterEngine.compareVersions("1.3.0-rc.1", "1.3.0-rc.1"))
    }

    @Test
    fun compareVersions_returnsNullForMalformedInputs() {
        assertNull(UpdateCenterEngine.compareVersions("", "1.3.0"))
        assertNull(UpdateCenterEngine.compareVersions("abc", "1.3.0"))
        assertNull(UpdateCenterEngine.compareVersions("1..2", "1.3.0"))
        assertNull(UpdateCenterEngine.compareVersions("1.a.3", "1.3.0"))
        assertNull(UpdateCenterEngine.compareVersions("1.3.0-", "1.3.0"))
        assertNull(UpdateCenterEngine.compareVersions("1.4.0", "invalid"))
    }

    // ------------------------------------------------------------------
    // UC-06: resolveRedirectUrl() & isSafeUrl()
    // ------------------------------------------------------------------

    @Test
    fun resolveRedirectUrl_handlesUppercaseAbsoluteSchemesAndRelativePaths() {
        val base = URL("https://github.com/tharunmkt/DIYTVOS/releases/download/v1.4.0/app.apk")

        val upperHttps = UpdateCenterEngine.resolveRedirectUrl(
            base,
            "HTTPS://objects.githubusercontent.com/github-production-release-asset/123/app.apk"
        )
        assertTrue(upperHttps.startsWith("HTTPS://objects.githubusercontent.com/"))
        assertTrue(UpdateCenterEngine.isSafeUrl(URL(upperHttps)))

        val upperHttp = UpdateCenterEngine.resolveRedirectUrl(
            base,
            "HTTP://github.com/tharunmkt/DIYTVOS/app.apk"
        )
        assertTrue(upperHttp.startsWith("HTTP://github.com/"))
        assertFalse(UpdateCenterEngine.isSafeUrl(URL(upperHttp)))

        val relative = UpdateCenterEngine.resolveRedirectUrl(base, "/tharunmkt/DIYTVOS/releases/latest")
        assertEquals("https://github.com/tharunmkt/DIYTVOS/releases/latest", relative)
        assertTrue(UpdateCenterEngine.isSafeUrl(URL(relative)))
    }

    @Test
    fun isSafeUrl_rejectsSpoofedHostsUserInfoAndNonStandardPorts() {
        assertFalse(UpdateCenterEngine.isSafeUrl(URL("https://evilgithub.com/a.apk")))
        assertFalse(UpdateCenterEngine.isSafeUrl(URL("https://user:pass@github.com/a.apk")))
        assertFalse(UpdateCenterEngine.isSafeUrl(URL("https://github.com:8443/a.apk")))
        assertTrue(UpdateCenterEngine.isSafeUrl(URL("https://github.com:443/a.apk")))
        assertNotNull(UpdateCenterEngine.isSafeUrl(URL("https://release-assets.githubusercontent.com/a.apk")))
        assertTrue(UpdateCenterEngine.isSafeUrl(URL("https://release-assets.githubusercontent.com/a.apk")))
    }

    // ------------------------------------------------------------------
    // UC-09: cleanupDownloadDirectory()
    // ------------------------------------------------------------------

    @Test
    fun cleanupDownloadDirectory_deletesPartFilesAndPreservesUnrelatedFiles() {
        val dir = tempFolder.newFolder("downloads")
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("partial") }
        val otherFile = File(dir, "keep-me.txt").apply { writeText("unrelated") }

        UpdateCenterEngine.cleanupDownloadDirectory(dir) { false }

        assertFalse(partFile.exists())
        assertTrue(otherFile.exists())
    }

    @Test
    fun cleanupDownloadDirectory_keepsOldBackupWhenFinalApkMissingEmptyOrInvalid() {
        val dirMissing = tempFolder.newFolder("dl-missing")
        val oldMissing = File(dirMissing, "diytvos-update.apk.old").apply { writeText("backup") }
        UpdateCenterEngine.cleanupDownloadDirectory(dirMissing) { true }
        assertTrue(oldMissing.exists())

        val dirEmpty = tempFolder.newFolder("dl-empty")
        File(dirEmpty, "diytvos-update.apk").createNewFile()
        val oldEmpty = File(dirEmpty, "diytvos-update.apk.old").apply { writeText("backup") }
        UpdateCenterEngine.cleanupDownloadDirectory(dirEmpty) { true }
        assertTrue(oldEmpty.exists())

        val dirInvalid = tempFolder.newFolder("dl-invalid")
        File(dirInvalid, "diytvos-update.apk").apply { writeText("bad-cert") }
        val oldInvalid = File(dirInvalid, "diytvos-update.apk.old").apply { writeText("backup") }
        UpdateCenterEngine.cleanupDownloadDirectory(dirInvalid) { false }
        assertTrue(oldInvalid.exists())
    }

    @Test
    fun cleanupDownloadDirectory_deletesOldBackupOnlyWhenFinalApkValid() {
        val dir = tempFolder.newFolder("dl-valid")
        val finalFile = File(dir, "diytvos-update.apk").apply { writeText("valid-apk") }
        val oldFile = File(dir, "diytvos-update.apk.old").apply { writeText("backup") }

        UpdateCenterEngine.cleanupDownloadDirectory(dir) { it == finalFile }

        assertTrue(finalFile.exists())
        assertFalse(oldFile.exists())
    }

    @Test
    fun cleanupDownloadDirectory_handlesNonExistentDirectorySafely() {
        val missing = File(tempFolder.root, "does-not-exist")
        UpdateCenterEngine.cleanupDownloadDirectory(missing) { true }
        assertFalse(missing.exists())
    }

    @Test
    fun runIfNoActiveDownload_skipsCleanupWhileDownloadOwnsGuard() {
        val dir = tempFolder.newFolder("dl-active")
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("in-flight") }
        val executed = AtomicBoolean(false)

        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        try {
            val ran = UpdateCenterEngine.runIfNoActiveDownload {
                executed.set(true)
                UpdateCenterEngine.cleanupDownloadDirectory(dir) { true }
            }
            assertFalse(ran)
            assertFalse(executed.get())
            assertTrue(partFile.exists())
        } finally {
            UpdateCenterEngine.releaseDownloadGuard()
        }
    }

    @Test
    fun runIfNoActiveDownload_executesCleanupWhenNoDownloadActive() {
        val dir = tempFolder.newFolder("dl-idle")
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("stale") }

        val ran = UpdateCenterEngine.runIfNoActiveDownload {
            UpdateCenterEngine.cleanupDownloadDirectory(dir) { true }
        }

        assertTrue(ran)
        assertFalse(partFile.exists())
    }

    @Test
    fun tryAcquireDownloadGuard_isRejectedDuringActiveCleanupAndAllowedAfterwards() {
        val cleanupEntered = CountDownLatch(1)
        val allowCleanupExit = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        var acquiredAfterCleanup = false
        try {
            val cleanupFuture = executor.submit<Boolean> {
                UpdateCenterEngine.runIfNoActiveDownload {
                    cleanupEntered.countDown()
                    assertTrue(allowCleanupExit.await(5, TimeUnit.SECONDS))
                }
            }

            assertTrue(cleanupEntered.await(5, TimeUnit.SECONDS))
            assertFalse(UpdateCenterEngine.tryAcquireDownloadGuard())

            allowCleanupExit.countDown()
            assertTrue(cleanupFuture.get(5, TimeUnit.SECONDS))
            acquiredAfterCleanup = UpdateCenterEngine.tryAcquireDownloadGuard()
            assertTrue(acquiredAfterCleanup)
        } finally {
            if (acquiredAfterCleanup) {
                UpdateCenterEngine.releaseDownloadGuard()
            }
            allowCleanupExit.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun isDownloadInProgress_reflectsGuardLifecycle() {
        assertFalse(UpdateCenterEngine.isDownloadInProgress())
        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        assertTrue(UpdateCenterEngine.isDownloadInProgress())

        UpdateCenterEngine.releaseDownloadGuard()
        assertFalse(UpdateCenterEngine.isDownloadInProgress())

        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        try {
            throw RuntimeException("simulated failure")
        } catch (_: RuntimeException) {
            // expected
        } finally {
            UpdateCenterEngine.releaseDownloadGuard()
        }
        assertFalse(UpdateCenterEngine.isDownloadInProgress())
    }

    @Test
    fun runIfNoActiveDownload_clearsCleanupStateAfterException() {
        var threw = false
        try {
            UpdateCenterEngine.runIfNoActiveDownload {
                throw IllegalStateException("cleanup boom")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
        UpdateCenterEngine.releaseDownloadGuard()
        assertFalse(UpdateCenterEngine.isDownloadInProgress())
    }

    @Test
    fun downloadCancellation_disconnectsActiveConnectionHook() {
        val disconnected = mutableListOf<String>()
        val handle1 = UpdateCenterEngine.CancellableDisconnectHandle { it() }
        val conn1: () -> Unit = { disconnected.add("conn1") }

        // Cancellation triggers disconnect for active connection
        handle1.register(conn1)
        handle1.cancel()
        assertEquals(listOf("conn1"), disconnected)

        // Cancellation before registration still disconnects newly registered connection
        val handle2 = UpdateCenterEngine.CancellableDisconnectHandle { it() }
        val conn2: () -> Unit = { disconnected.add("conn2") }
        handle2.cancel()
        handle2.register(conn2)
        assertEquals(listOf("conn1", "conn2"), disconnected)

        // Normal completion disposes the handle so later cancel is a no-op
        val handle3 = UpdateCenterEngine.CancellableDisconnectHandle { it() }
        val conn3: () -> Unit = { disconnected.add("conn3") }
        handle3.register(conn3)
        handle3.close()
        handle3.cancel()
        assertEquals(listOf("conn1", "conn2"), disconnected)

        // Older handle cancel cannot affect a newer operation's handle
        val newerHandle = UpdateCenterEngine.CancellableDisconnectHandle { it() }
        val newerConn: () -> Unit = { disconnected.add("newer") }
        newerHandle.register(newerConn)
        handle1.cancel()
        assertEquals(listOf("conn1", "conn2"), disconnected)
        newerHandle.close()
    }

    // ------------------------------------------------------------------
    // UC-CERT-API28: signer extraction & pinning verification
    // ------------------------------------------------------------------

    @Test
    fun verifySignerDigests_acceptsOnlyExactSinglePinnedMatch() {
        val pinned = UpdateCenterEngine.PINNED_TRUSTED_CERT_SHA256
        val upperPinned = pinned.uppercase()
        val wrong = "0000000000000000000000000000000000000000000000000000000000000000"

        // UC-CERT-01 / UC-CERT-08: exact pinned signer accepted (case-insensitive hex)
        assertTrue(UpdateCenterEngine.verifySignerDigests(listOf(pinned), listOf(pinned)))
        assertTrue(UpdateCenterEngine.verifySignerDigests(listOf(upperPinned), listOf(pinned)))

        // UC-CERT-02: unexpected signer rejected
        assertFalse(UpdateCenterEngine.verifySignerDigests(listOf(wrong), listOf(pinned)))
        assertFalse(UpdateCenterEngine.verifySignerDigests(listOf(wrong), listOf(wrong)))

        // UC-CERT-03 / UC-CERT-04 / UC-CERT-05: missing, empty, or multi-signer rejected
        assertFalse(UpdateCenterEngine.verifySignerDigests(emptyList(), listOf(pinned)))
        assertFalse(UpdateCenterEngine.verifySignerDigests(listOf(pinned), emptyList()))
        assertFalse(UpdateCenterEngine.verifySignerDigests(listOf(""), listOf(pinned)))
        assertFalse(UpdateCenterEngine.verifySignerDigests(listOf(pinned, wrong), listOf(pinned)))
    }

    @Test
    fun selectSignerDigests_handlesApi28LegacyFallbackAndModernStrictness() {
        val pinned = UpdateCenterEngine.PINNED_TRUSTED_CERT_SHA256
        val other = "1111111111111111111111111111111111111111111111111111111111111111"

        // UC-CERT-06: API 28 falls back to legacy GET_SIGNATURES when signingInfo is null or empty
        assertEquals(
            listOf(pinned),
            UpdateCenterEngine.selectSignerDigests(28, false, false, emptyList(), emptyList(), listOf(pinned))
        )
        assertEquals(
            listOf(pinned),
            UpdateCenterEngine.selectSignerDigests(28, true, false, emptyList(), emptyList(), listOf(pinned))
        )
        // API 28 prefers signingInfo history when present
        assertEquals(
            listOf(pinned),
            UpdateCenterEngine.selectSignerDigests(28, true, false, emptyList(), listOf(pinned), listOf(other))
        )

        // UC-CERT-07: API 29+ uses modern signingInfo strictly and does NOT fall back when missing
        assertEquals(
            emptyList<String>(),
            UpdateCenterEngine.selectSignerDigests(29, false, false, emptyList(), emptyList(), listOf(pinned))
        )
        assertEquals(
            listOf(pinned),
            UpdateCenterEngine.selectSignerDigests(29, true, false, emptyList(), listOf(pinned), listOf(other))
        )
        assertEquals(
            listOf(pinned, other),
            UpdateCenterEngine.selectSignerDigests(29, true, true, listOf(pinned, other), emptyList(), emptyList())
        )
    }

    // ------------------------------------------------------------------
    // Phase 11: deterministic cancellation & promotion-guard tests
    // ------------------------------------------------------------------

    @Test
    fun isJobCancelled_distinguishesActiveCompletedAndCancelledJobs() {
        val activeJob = kotlinx.coroutines.Job()
        assertFalse(UpdateCenterEngine.isJobCancelled(null))
        assertFalse(UpdateCenterEngine.isJobCancelled(activeJob))

        // UC-CANCEL-TEST-01: cancelled before connection establishment
        activeJob.cancel()
        assertTrue(UpdateCenterEngine.isJobCancelled(activeJob))
    }

    @Test
    fun promoteDownloadedPartFile_cancelledBeforePromotionPreservesPreviousFinalApk() {
        val dir = tempFolder.newFolder("promote-cancelled")
        val finalFile = File(dir, "diytvos-update.apk").apply { writeText("previous-valid-apk") }
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("new-partial-apk") }
        val oldFile = File(dir, "diytvos-update.apk.old")

        // UC-CANCEL-TEST-02 / 03 / 04: cancellation before promotion throws without touching finalFile
        var threwCancellation = false
        try {
            UpdateCenterEngine.promoteDownloadedPartFile(partFile, finalFile, oldFile) { true }
        } catch (_: kotlinx.coroutines.CancellationException) {
            threwCancellation = true
        }
        assertTrue(threwCancellation)
        assertTrue(finalFile.exists())
        assertEquals("previous-valid-apk", finalFile.readText())
        assertFalse(oldFile.exists())
    }

    @Test
    fun promoteDownloadedPartFile_successPromotesAtomicallyAndRemovesOldBackup() {
        val dir = tempFolder.newFolder("promote-success")
        val finalFile = File(dir, "diytvos-update.apk").apply { writeText("previous-valid-apk") }
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("new-verified-apk") }
        val oldFile = File(dir, "diytvos-update.apk.old").apply { writeText("stale-old") }

        // UC-CANCEL-TEST-09 / 10: non-cancelled promotion succeeds cleanly and leaves no .part/.old
        val promoted = UpdateCenterEngine.promoteDownloadedPartFile(partFile, finalFile, oldFile) { false }
        assertTrue(promoted)
        assertTrue(finalFile.exists())
        assertEquals("new-verified-apk", finalFile.readText())
        assertFalse(partFile.exists())
        assertFalse(oldFile.exists())
    }

    @Test
    fun cancellationCleanup_completesBeforeGuardReleasedAndAllowsRetry() {
        val dir = tempFolder.newFolder("cancel-retry-cycle")
        val partFile = File(dir, "diytvos-update.apk.part").apply { writeText("cancelled-part") }
        val cleanupFinished = CountDownLatch(1)
        val allowGuardRelease = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            // UC-CANCEL-TEST-05 / 08: guard remains held until cleanup finishes
            assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
            val task = executor.submit {
                try {
                    if (partFile.exists()) partFile.delete()
                    cleanupFinished.countDown()
                    assertTrue(allowGuardRelease.await(5, TimeUnit.SECONDS))
                } finally {
                    UpdateCenterEngine.releaseDownloadGuard()
                }
            }

            assertTrue(cleanupFinished.await(5, TimeUnit.SECONDS))
            assertFalse(partFile.exists())
            assertTrue(UpdateCenterEngine.isDownloadInProgress())
            assertFalse(UpdateCenterEngine.tryAcquireDownloadGuard())

            allowGuardRelease.countDown()
            task.get(5, TimeUnit.SECONDS)

            // UC-CANCEL-TEST-06: retry acquires guard cleanly after cancellation cleanup
            assertFalse(UpdateCenterEngine.isDownloadInProgress())
            assertTrue(UpdateCenterEngine.tryAcquireDownloadGuard())
            UpdateCenterEngine.releaseDownloadGuard()
        } finally {
            allowGuardRelease.countDown()
            if (UpdateCenterEngine.isDownloadInProgress()) {
                UpdateCenterEngine.releaseDownloadGuard()
            }
            executor.shutdownNow()
        }
    }
}
