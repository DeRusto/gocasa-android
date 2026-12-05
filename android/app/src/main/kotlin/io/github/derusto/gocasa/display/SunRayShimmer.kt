package io.github.derusto.gocasa.display

import kotlin.math.PI
import kotlin.math.sin

/** Slow, gentle length wobble for each sun ray; every ray has its own period and phase. */
internal object SunRayShimmer {
    const val AMPLITUDE = 0.09f
    private const val BASE_PERIOD_MS = 3_600f
    private const val PERIOD_SPREAD_MS = 2_400f
    private const val GOLDEN_ANGLE = 2.3999632f

    fun periodMs(ray: Int): Float = BASE_PERIOD_MS + PERIOD_SPREAD_MS * ((ray * 7) % 12) / 11f

    fun phase(ray: Int): Float = ray * GOLDEN_ANGLE

    /** Change to a ray's tip distance (in sun radii) at [elapsedMs]; within ±[AMPLITUDE]. */
    fun tipOffset(ray: Int, elapsedMs: Long): Float =
        AMPLITUDE * sin(2f * PI.toFloat() * elapsedMs / periodMs(ray) + phase(ray))
}
