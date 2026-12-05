package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberNightSizingTest {
    @Test
    fun clockGrowsWithAvailableScreenSize() {
        val echoShow5 = MemberNightSizing.clockTextSize(960f, 480f, 112f) { it * 2.8f }
        val tablet = MemberNightSizing.clockTextSize(1600f, 900f, 112f) { it * 2.8f }

        assertTrue(tablet > echoShow5)
        assertEquals(minOf((480f - 112f) * 0.82f, 960f * 0.86f / 2.8f), echoShow5, 0.01f)
    }

    @Test
    fun clockShrinksToFitA_wideTimeFormat() {
        val size = MemberNightSizing.clockTextSize(960f, 480f, 112f) { it * 7f }

        assertTrue(size < (480f - 112f) * 0.82f)
        assertEquals(960f * 0.86f / 7f, size, 0.01f)
    }

    @Test
    fun shortLandscapeNightPanelFitsClockWakeCueAndEndAction() {
        val screenHeight = 320
        val topMargin = 16
        val actionAndInsets = 92
        val panelHeight = MemberNightSizing.availableNightHeight(screenHeight, topMargin, actionAndInsets)
        val wakeHeight = 28
        val cueHeight = 20
        val spacing = 12
        val clockHeight = MemberNightSizing.availableClockHeight(panelHeight, wakeHeight, cueHeight, spacing)
        val clockSize = MemberNightSizing.clockTextSize(800f, clockHeight.toFloat(), 0f) { it * 0.4f }

        assertEquals(212, panelHeight)
        assertTrue(clockSize * 1.18f + wakeHeight + cueHeight + spacing <= panelHeight)
        assertTrue(topMargin + panelHeight + actionAndInsets <= screenHeight)
    }
}
