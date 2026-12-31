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
}
