package io.github.derusto.gocasa.display.camerawake

import android.os.Handler
import android.os.Looper

enum class CameraWakeState {
    /** Camera wake is off: the camera is released. */
    OFF,

    /** The camera is opening; no frame yet. */
    STARTING,

    /** Frames are arriving. */
    RUNNING,

    /** No frames for 10 s: released, retrying. Display settings shows "Camera isn't sending frames". */
    NOT_SENDING_FRAMES,

    /** No front camera and not just one camera, or it couldn't be opened at all. */
    NO_CAMERA,
}

data class CameraWakeStatus(val state: CameraWakeState, val score: Double? = null)

/** The Camera wake service's status, for Display settings. Listeners are called on the main thread. */
object CameraWakeStatusBoard {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(CameraWakeStatus) -> Unit>()

    @Volatile
    var status = CameraWakeStatus(CameraWakeState.OFF)
        private set

    /** Call on the main thread. The listener hears the current status first. */
    fun addListener(listener: (CameraWakeStatus) -> Unit) {
        listeners += listener
        main.post { if (listener in listeners) listener(status) }
    }

    fun removeListener(listener: (CameraWakeStatus) -> Unit) {
        listeners -= listener
    }

    internal fun publish(newStatus: CameraWakeStatus) {
        status = newStatus
        main.post { listeners.toList().forEach { it(newStatus) } }
    }
}
