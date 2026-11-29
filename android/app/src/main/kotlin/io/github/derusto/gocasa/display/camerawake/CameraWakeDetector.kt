package io.github.derusto.gocasa.display.camerawake

import kotlin.math.abs

// Camera wake's frame-difference detector. Pure: no camera code. The caller shrinks each camera
// frame to FRAME_WIDTH x FRAME_HEIGHT brightness values (0-255, one unsigned byte each) and hands
// it over with the time it arrived. The Extension build's camera-wake.js is the same algorithm;
// both run test-vectors/camera-wake.json, so a score means the same thing in both builds.

const val FRAME_WIDTH = 64
const val FRAME_HEIGHT = 48
const val DEFAULT_WAKE_SENSITIVITY = 12.0

private const val FRAME_PIXELS = FRAME_WIDTH * FRAME_HEIGHT
private const val IGNORE_AFTER_CAMERA_START_MILLIS = 3_000L
private const val MIN_MILLIS_BETWEEN_WAKES = 5_000L

private fun requireFrameSize(frame: ByteArray) {
    require(frame.size == FRAME_PIXELS) {
        "a frame must hold $FRAME_PIXELS brightness values (${FRAME_WIDTH}x$FRAME_HEIGHT), got ${frame.size}"
    }
}

/** The average per-pixel brightness change between two frames, 0-255. */
fun frameScore(previous: ByteArray, current: ByteArray): Double {
    requireFrameSize(previous)
    requireFrameSize(current)
    var total = 0L
    for (i in 0 until FRAME_PIXELS) {
        total += abs((current[i].toInt() and 0xFF) - (previous[i].toInt() and 0xFF))
    }
    return total.toDouble() / FRAME_PIXELS
}

/** One frame's [score] (null for the first frame, which has nothing to compare with) and whether to [wake]. */
data class FrameResult(val score: Double?, val wake: Boolean)

/**
 * Scores each frame against the one before and says when to Camera wake: a score at or above the
 * [wakeSensitivity], at most once every 5 s, never in the first 3 s after the camera starts.
 * Times are in milliseconds on one clock.
 */
class CameraWakeDetector(
    private val cameraStartedAtMillis: Long,
    var wakeSensitivity: Double = DEFAULT_WAKE_SENSITIVITY,
) {
    private var previousFrame: ByteArray? = null
    private var lastWakeAtMillis: Long? = null

    fun onFrame(frame: ByteArray, atMillis: Long): FrameResult {
        requireFrameSize(frame)
        val previous = previousFrame
        previousFrame = frame.copyOf()
        if (previous == null) return FrameResult(score = null, wake = false)

        val score = frameScore(previous, frame)
        val lastWake = lastWakeAtMillis
        val wake = score >= wakeSensitivity &&
            atMillis - cameraStartedAtMillis >= IGNORE_AFTER_CAMERA_START_MILLIS &&
            (lastWake == null || atMillis - lastWake >= MIN_MILLIS_BETWEEN_WAKES)
        if (wake) lastWakeAtMillis = atMillis
        return FrameResult(score, wake)
    }
}
