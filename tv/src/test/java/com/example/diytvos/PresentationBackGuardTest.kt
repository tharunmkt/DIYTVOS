package com.example.diytvos

import com.techgenius.tvoslauncher.present.PresentationActivity.DoublePressBackGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentationBackGuardTest {

    @Test
    fun windowConstantRemains2500Ms() {
        assertEquals(2500L, DoublePressBackGuard.WINDOW_MS)
    }

    @Test
    fun firstPressDoesNotFinishEvenRightAfterBoot() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(100L))
    }

    @Test
    fun secondPressWithinWindowFinishesAndResets() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(10_000L))
        assertTrue(guard.onBackPress(12_499L))
        // After finish/reset, next press starts a new window.
        assertFalse(guard.onBackPress(12_600L))
    }

    @Test
    fun secondPressAtExactBoundaryStartsNewWindow() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(10_000L))
        assertFalse(guard.onBackPress(12_500L))
        assertTrue(guard.onBackPress(14_999L))
    }

    @Test
    fun secondPressAfterWindowStartsNewWindow() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(5_000L))
        assertFalse(guard.onBackPress(9_000L))
        assertTrue(guard.onBackPress(10_500L))
    }

    @Test
    fun backwardClockJumpDoesNotTriggerExit() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(20_000L))
        assertFalse(guard.onBackPress(15_000L))
        assertTrue(guard.onBackPress(16_000L))
    }

    @Test
    fun resetClearsPendingArmedState() {
        val guard = DoublePressBackGuard()
        assertFalse(guard.onBackPress(10_000L))
        guard.reset()
        assertFalse(guard.onBackPress(10_500L))
        assertTrue(guard.onBackPress(11_000L))
    }
}
