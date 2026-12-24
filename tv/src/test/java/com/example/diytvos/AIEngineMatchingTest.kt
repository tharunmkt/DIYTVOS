package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AIEngineMatchingTest {

    private val apps = listOf(
        AIEngine.AppCandidate("com.google.android.youtube.tv", "YouTube"),
        AIEngine.AppCandidate("com.netflix.ninja", "Netflix")
    )

    @Test
    fun emptyAndWhitespaceQueriesReturnEmptyTargetAndNoMatch() {
        assertEquals("", AIEngine.extractAppTarget(""))
        assertEquals("", AIEngine.extractAppTarget("   "))
        assertNull(AIEngine.matchAppCandidate("", apps))
        assertNull(AIEngine.matchAppCandidate("   ", apps))
    }

    @Test
    fun bareOpenAndLaunchCommandsReturnEmptyTargetAndNoMatch() {
        assertEquals("", AIEngine.extractAppTarget("open "))
        assertEquals("", AIEngine.extractAppTarget("launch "))
        assertEquals("", AIEngine.extractAppTarget("open     "))
        assertEquals("", AIEngine.extractAppTarget("launch      "))
        assertNull(AIEngine.matchAppCandidate("open ", apps))
        assertNull(AIEngine.matchAppCandidate("launch ", apps))
        assertNull(AIEngine.matchAppCandidate("open     ", apps))
        assertNull(AIEngine.matchAppCandidate("launch      ", apps))
    }

    @Test
    fun validOpenAndLaunchCommandsMatchExpectedApp() {
        assertEquals("netflix", AIEngine.extractAppTarget("open netflix"))
        assertEquals("netflix", AIEngine.extractAppTarget("open    netflix"))
        assertEquals("youtube", AIEngine.extractAppTarget("launch youtube"))
        assertEquals(apps[1], AIEngine.matchAppCandidate("open netflix", apps))
        assertEquals(apps[1], AIEngine.matchAppCandidate("open    netflix", apps))
        assertEquals(apps[0], AIEngine.matchAppCandidate("launch youtube", apps))
    }

    @Test
    fun directAppNameMatchesAndUnknownAppReturnsNull() {
        assertEquals(apps[0], AIEngine.matchAppCandidate("youtube", apps))
        assertNull(AIEngine.matchAppCandidate("open unknownapp", apps))
    }
}
