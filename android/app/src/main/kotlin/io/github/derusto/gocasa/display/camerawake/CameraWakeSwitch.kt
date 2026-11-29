package io.github.derusto.gocasa.display.camerawake

enum class CameraWakeAction { START, STOP, NONE }

/**
 * What to do with the Camera wake service. [cameraWake] is the page's last `state`, null before
 * the page has sent one. The camera is released entirely while Camera wake is off, and Android
 * only lets the service start while the Wall Activity is visible; once started it runs on while
 * the Wall is hidden, through Night mode.
 */
fun cameraWakeAction(cameraWake: Boolean?, wallVisible: Boolean, cameraPermitted: Boolean): CameraWakeAction =
    when {
        cameraWake == null -> CameraWakeAction.NONE
        !cameraWake || !cameraPermitted -> CameraWakeAction.STOP
        wallVisible -> CameraWakeAction.START
        else -> CameraWakeAction.NONE
    }
