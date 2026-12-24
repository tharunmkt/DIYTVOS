package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudEngineBackupKeyTest {

    @Test
    fun canonicalProfilesWinsWhenNonEmptyAndLegacyMissing() {
        val key = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = true,
            hasLegacy = false,
            legacyNonEmpty = false
        )
        assertEquals(CloudEngine.PREFS_PROFILES, key)
    }

    @Test
    fun canonicalProfilesWinsWhenBothNonEmpty() {
        val key = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = true,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        assertEquals(CloudEngine.PREFS_PROFILES, key)
    }

    @Test
    fun legacyProfilesRecoveredWhenCanonicalMissing() {
        val key = CloudEngine.selectProfileRestoreKey(
            hasCanonical = false,
            canonicalNonEmpty = false,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        assertEquals(CloudEngine.LEGACY_PREFS_PROFILES, key)
    }

    @Test
    fun legacyProfilesRecoveredWhenCanonicalEmpty() {
        val key = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = false,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        assertEquals(CloudEngine.LEGACY_PREFS_PROFILES, key)
    }

    @Test
    fun emptyLegacyNeverOverridesValidCanonical() {
        val key = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = true,
            hasLegacy = true,
            legacyNonEmpty = false
        )
        assertEquals(CloudEngine.PREFS_PROFILES, key)
    }

    @Test
    fun bothMissingOrEmptyReturnsNull() {
        assertNull(
            CloudEngine.selectProfileRestoreKey(
                hasCanonical = false,
                canonicalNonEmpty = false,
                hasLegacy = false,
                legacyNonEmpty = false
            )
        )
        assertNull(
            CloudEngine.selectProfileRestoreKey(
                hasCanonical = true,
                canonicalNonEmpty = false,
                hasLegacy = true,
                legacyNonEmpty = false
            )
        )
    }

    @Test
    fun selectionIsIdempotentAcrossRepeatedCalls() {
        val first = CloudEngine.selectProfileRestoreKey(
            hasCanonical = false,
            canonicalNonEmpty = false,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        val second = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = true,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        val third = CloudEngine.selectProfileRestoreKey(
            hasCanonical = true,
            canonicalNonEmpty = true,
            hasLegacy = true,
            legacyNonEmpty = true
        )
        assertEquals(CloudEngine.LEGACY_PREFS_PROFILES, first)
        assertEquals(CloudEngine.PREFS_PROFILES, second)
        assertEquals(second, third)
    }

    @Test
    fun keyConstantsMatchExpectedNames() {
        assertEquals("profiles", CloudEngine.PREFS_PROFILES)
        assertEquals("diytvos_profiles", CloudEngine.LEGACY_PREFS_PROFILES)
    }
}
