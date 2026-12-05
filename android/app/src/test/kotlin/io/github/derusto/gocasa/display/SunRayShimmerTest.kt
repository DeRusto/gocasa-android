package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SunRayShimmerTest {
    @Test
    fun periods_areSlowAndDifferAcrossRays() {
        val periods = (0 until 12).map { SunRayShimmer.periodMs(it) }
        assertTrue(periods.all { it in 3_000f..6_500f })
        assertTrue(periods.toSet().size > 6)
    }

    @Test
    fun tipOffset_staysWithinAmplitude() {
        for (ray in 0 until 12) for (t in 0L..30_000L step 137L) {
            assertTrue(kotlin.math.abs(SunRayShimmer.tipOffset(ray, t)) <= SunRayShimmer.AMPLITUDE + 1e-6f)
        }
    }

    @Test
    fun tipOffset_raysAreOutOfStep() {
        val offsets = (0 until 12).map { SunRayShimmer.tipOffset(it, 1_000L) }
        assertTrue(offsets.toSet().size > 8)
        assertNotEquals(SunRayShimmer.tipOffset(0, 0), SunRayShimmer.tipOffset(1, 0))
    }

    @Test
    fun tipOffset_repeatsAfterOnePeriod() {
        val period = SunRayShimmer.periodMs(0)
        val a = SunRayShimmer.tipOffset(0, 0)
        assertEquals(a, SunRayShimmer.tipOffset(0, period.toLong()), 0.002f)
    }
}
