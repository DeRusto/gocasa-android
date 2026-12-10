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

    // Stand-in text widths: about half the size per character.
    private val message = { size: Float -> size * 0.55f * "Good morning!".length }
    private val cue = { size: Float -> size * 0.5f * "Tap anywhere to return to your page".length }

    private fun fits(text: MemberNightSizing.MorningText, width: Float, height: Float, reserved: Float): Boolean {
        val cueLines = kotlin.math.ceil(cue(text.cue) / (width * 0.9f))
        val used = text.message * MemberNightSizing.LINE_HEIGHT + text.cue * MemberNightSizing.LINE_HEIGHT * cueLines
        return message(text.message) <= width * 0.9f + 0.01f && used <= (height - reserved) * MemberNightSizing.MORNING_TEXT_SHARE + 0.01f
    }

    @Test
    fun morningTextIsUnchangedAtTheDefaultFontScale() {
        val text = MemberNightSizing.morningText(960f, 480f, 1f, 24f, message, cue)

        assertEquals(480f * 0.17f, text.message, 0.01f)
        assertEquals(480f * 0.06f, text.cue, 0.01f)
    }

    @Test
    fun morningTextGrowsWithALargerFontScale() {
        val normal = MemberNightSizing.morningText(960f, 480f, 1f, 24f, message, cue)
        val larger = MemberNightSizing.morningText(960f, 480f, 1.3f, 24f, message, cue)

        assertTrue(larger.message > normal.message)
        assertTrue(larger.cue > normal.cue)
        assertTrue(fits(larger, 960f, 480f, 24f))
    }

    @Test
    fun doubleFontScaleGrowsTheCueAndStillFits() {
        val normal = MemberNightSizing.morningText(960f, 480f, 1f, 24f, message, cue)
        val double = MemberNightSizing.morningText(960f, 480f, 2f, 24f, message, cue)

        assertTrue(double.cue > normal.cue)
        assertTrue(fits(double, 960f, 480f, 24f))
    }

    @Test
    fun doubleFontScaleFitsAShortScreen() {
        val double = MemberNightSizing.morningText(800f, 320f, 2f, 24f, message, cue)

        assertTrue(fits(double, 800f, 320f, 24f))
    }
}
