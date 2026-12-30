package com.example.diytvos

import com.example.diytvos.dialogs.DialogManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.roundToInt

class ControlCenterGeometryTest {

    // Mirrors TCL UnionTV: 1280x720 @ 213 dpi (density = 1.33125)
    private val density = 213f / 160f
    private fun dp(v: Float): Int = (v * density).toInt()
    private fun dockClearTop(screenH: Int, rows: Int, scale: Float, showTooltip: Boolean): Int {
        val tileSize = max(dp(26f), (dp(54f) * scale).roundToInt())
        val tileGap = max(dp(4f), (dp(10f) * scale).roundToInt())
        val padV = max(dp(6f), (dp(10f) * scale).roundToInt())
        val dockBoxH = 2 * padV + rows * tileSize + max(0, rows - 1) * tileGap
        val tooltipH = if (showTooltip) dp(26f) + dp(5f) + dp(5f) else 0
        return screenH - dp(14f) - dockBoxH - tooltipH
    }

    @Test
    fun oneRowNoTooltipClearsDock() {
        val screenH = 720
        val topMargin = dp(58f)
        val dockTop = dockClearTop(screenH, rows = 1, scale = 1.0f, showTooltip = false)
        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dp(12f), dockTop
        )
        assertTrue(topMargin + maxH <= dockTop - dp(12f))
    }

    @Test
    fun oneRowWithTooltipClearsDock() {
        val screenH = 720
        val topMargin = dp(58f)
        val dockTop = dockClearTop(screenH, rows = 1, scale = 1.0f, showTooltip = true)
        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dp(12f), dockTop
        )
        assertTrue(topMargin + maxH <= dockTop - dp(12f))
    }

    @Test
    fun twoRowDockClearsDock() {
        val screenH = 720
        val topMargin = dp(58f)
        val dockTop = dockClearTop(screenH, rows = 2, scale = 1.0f, showTooltip = true)
        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dp(12f), dockTop
        )
        assertTrue(topMargin + maxH <= dockTop - dp(12f))
    }

    @Test
    fun threeRowScaledDockWithTooltipNeverOverlapsDock() {
        val screenH = 720
        val topMargin = dp(58f)
        val dockTop = dockClearTop(screenH, rows = 3, scale = 1.4f, showTooltip = true)
        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dp(12f), dockTop
        )
        assertTrue("maxH must not be negative", maxH >= 0)
        assertTrue(
            "Panel bottom (${topMargin + maxH}) must stay above dockTop ($dockTop)",
            topMargin + maxH <= dockTop - dp(12f) || maxH == 0
        )
    }

    @Test
    fun nullDockFallsBackSafely() {
        val screenH = 720
        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, dp(58f), dp(100f), dp(250f), dp(12f), dockClearTop = null
        )
        assertEquals((screenH - dp(100f)).coerceAtLeast(dp(250f)), maxH)
    }

    @Test
    fun zeroOrNegativeAvailableSpaceClampsToZero() {
        val screenH = 720
        val topMargin = dp(58f)
        val dockGap = dp(12f)
        val exactBoundary = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dockGap, dockClearTop = topMargin + dockGap
        )
        assertEquals(0, exactBoundary)

        val negativeSpace = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, dp(100f), dp(250f), dockGap, dockClearTop = topMargin + dockGap - 40
        )
        assertEquals(0, negativeSpace)
    }

    @Test
    fun availableSpaceExceedingFallbackClampsToFallbackMaxH() {
        val screenH = 720
        val topMargin = dp(58f)
        val fallbackMaxMargin = dp(100f)
        val fallbackMinH = dp(250f)
        val dockGap = dp(12f)
        val expectedFallback = (screenH - fallbackMaxMargin).coerceAtLeast(fallbackMinH)
        val dockTop = screenH
        assertTrue(dockTop - topMargin - dockGap > expectedFallback)

        val maxH = DialogManager.computeControlCenterMaxHeight(
            screenH, topMargin, fallbackMaxMargin, fallbackMinH, dockGap, dockClearTop = dockTop
        )
        assertEquals(expectedFallback, maxH)
    }
}
