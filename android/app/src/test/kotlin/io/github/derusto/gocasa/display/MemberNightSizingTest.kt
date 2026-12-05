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
        assertEquals((480f - 112f) * 0.52f, echoShow5, 0.01f)
    }

    @Test
    fun clockShrinksToFitA_wideTimeFormat() {
        val size = MemberNightSizing.clockTextSize(960f, 480f, 112f) { it * 7f }

        assertTrue(size < (480f - 112f) * 0.52f)
        assertEquals(960f * 0.86f / 7f, size, 0.01f)
    }
}
