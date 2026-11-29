package io.github.derusto.gocasa.display.camerawake

private const val STALL_AFTER_MILLIS = 10_000L
private val RETRY_DELAYS_MILLIS = listOf(30_000L, 60_000L)
private const val LATER_RETRY_DELAY_MILLIS = 300_000L

/**
 * When to give up on a camera and when to try it again. A camera that sends no frames for 10 s
 * (or fails to open) is released and retried after 30 s, then 1 min, then every 5 min. The retries
 * start over once frames arrive again. Times are in milliseconds on one clock.
 */
class CameraRecovery {
    private var openedAtMillis: Long? = null
    private var failures = 0

    /** When the last frame arrived from the open camera, or null if none has since it opened. */
    var lastFrameAtMillis: Long? = null
        private set

    fun onCameraOpened(atMillis: Long) {
        openedAtMillis = atMillis
        lastFrameAtMillis = null
    }

    fun onFrame(atMillis: Long) {
        lastFrameAtMillis = atMillis
        failures = 0
    }

    /** Whether the open camera has sent no frame for 10 s. */
    fun isStalled(atMillis: Long): Boolean {
        val since = lastFrameAtMillis ?: openedAtMillis ?: return false
        return atMillis - since >= STALL_AFTER_MILLIS
    }

    /** Records a released camera and says how long to wait before opening it again. */
    fun onCameraFailed(): Long {
        openedAtMillis = null
        lastFrameAtMillis = null
        return RETRY_DELAYS_MILLIS.getOrElse(failures++) { LATER_RETRY_DELAY_MILLIS }
    }
}
