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
        val offsets = (0 until 12).map { SunRayShimmer.tipOffset(it, 5_000L) }
        assertTrue(offsets.toSet().size > 8)
        assertNotEquals(SunRayShimmer.tipOffset(0, 5_000L), SunRayShimmer.tipOffset(1, 5_000L))
    }

    @Test
    fun tipOffset_repeatsAfterOnePeriod() {
        val period = SunRayShimmer.periodMs(0)
        val a = SunRayShimmer.tipOffset(0, 10_000L)
        assertEquals(a, SunRayShimmer.tipOffset(0, 10_000L + period.toLong()), 0.002f)
    }

    @Test
    fun tipOffset_startsAtZeroAndEasesInToFullAmplitude() {
        for (ray in 0 until 12) assertEquals(0f, SunRayShimmer.tipOffset(ray, 0L), 0f)
        assertEquals(0f, SunRayShimmer.ramp(0L), 0f)
        assertTrue(SunRayShimmer.ramp(1_000L) in 0.4f..0.6f)
        assertEquals(1f, SunRayShimmer.ramp(60_000L), 0f)
    }
}
