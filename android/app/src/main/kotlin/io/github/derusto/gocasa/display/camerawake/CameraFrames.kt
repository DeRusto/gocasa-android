package io.github.derusto.gocasa.display.camerawake

// The pure steps between Camera2 and the detector: which camera, which capture size, how a
// camera frame becomes 64x48 brightness values, and the 2 fps rate. No Android code, so the
// unit tests run them directly.

enum class CameraFacing { FRONT, BACK, EXTERNAL }

data class CameraInfo(val id: String, val facing: CameraFacing)

/** The front camera, or the only camera. No picker, so anything else means no Camera wake. */
fun chooseCamera(cameras: List<CameraInfo>): String? =
    cameras.firstOrNull { it.facing == CameraFacing.FRONT }?.id
        ?: cameras.singleOrNull()?.id

data class CaptureSize(val width: Int, val height: Int)

/** The smallest size at least 64x48, so the camera does little work; else the largest there is. */
fun chooseCaptureSize(sizes: List<CaptureSize>): CaptureSize? {
    val area = { size: CaptureSize -> size.width.toLong() * size.height }
    return sizes.filter { it.width >= FRAME_WIDTH && it.height >= FRAME_HEIGHT }.minByOrNull(area)
        ?: sizes.maxByOrNull(area)
}

/**
 * Shrinks a camera frame's brightness (Y) plane to FRAME_WIDTH x FRAME_HEIGHT by averaging each
 * output pixel's block of source pixels. [rowStride] and [pixelStride] are the plane's, in bytes.
 */
fun downscaleLuma(plane: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int): ByteArray {
    require(width > 0 && height > 0) { "a frame must have a size, got ${width}x$height" }
    val frame = ByteArray(FRAME_WIDTH * FRAME_HEIGHT)
    for (outY in 0 until FRAME_HEIGHT) {
        val top = outY * height / FRAME_HEIGHT
        val bottom = maxOf(top + 1, (outY + 1) * height / FRAME_HEIGHT)
        for (outX in 0 until FRAME_WIDTH) {
            val left = outX * width / FRAME_WIDTH
            val right = maxOf(left + 1, (outX + 1) * width / FRAME_WIDTH)
            var total = 0
            for (y in top until bottom) {
                val row = y * rowStride
                for (x in left until right) total += plane[row + x * pixelStride].toInt() and 0xFF
            }
            val count = (bottom - top) * (right - left)
            frame[outY * FRAME_WIDTH + outX] = ((total + count / 2) / count).toByte()
        }
    }
    return frame
}

private const val MILLIS_BETWEEN_FRAMES = 500L // 2 fps

/**
 * Lets through two frames a second of whatever the camera delivers. Frames are due every half
 * second on a fixed schedule, so a camera whose rate doesn't divide evenly still gives 2 fps; after
 * a gap the schedule starts again from the next frame.
 */
class FrameRateGate {
    private var nextDueAtMillis: Long? = null

    fun accept(atMillis: Long): Boolean {
        val due = nextDueAtMillis
        if (due != null && atMillis < due) return false
        val onSchedule = due != null && atMillis - due < MILLIS_BETWEEN_FRAMES
        nextDueAtMillis = (if (onSchedule) due else atMillis) + MILLIS_BETWEEN_FRAMES
        return true
    }
}
