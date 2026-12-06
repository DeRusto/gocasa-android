package io.github.derusto.gocasa.display.setup

/** First-run setup's screens, in order. Done loads the Wall display. */
enum class SetupScreen {
    WELCOME, SERVER, HOME_APP, DEVICE_ADMIN, CAMERA, LOCK_SCREEN, DONE;

    fun next(): SetupScreen? = entries.getOrNull(ordinal + 1)

    val step: SetupStep? get() = SetupStep.entries.firstOrNull { it.name == name }
}

/** A setup screen that grants or checks something. Display settings lists each with its status. */
enum class SetupStep(val required: Boolean) {
    /** If skipped: setup can't finish. */
    SERVER(required = true),

    /** If refused: no start on boot, and Camera wake can't wake the screen. */
    HOME_APP(required = true),

    /** If refused: `night-black` uses the black overlay. */
    DEVICE_ADMIN(required = false),

    /** If refused: no Camera wake. */
    CAMERA(required = false),

    /** Warns if a screen lock is set: a wake shows the lock screen. */
    LOCK_SCREEN(required = false);

    val screen: SetupScreen get() = SetupScreen.valueOf(name)
}

/** What the device has now, read fresh each time. */
data class SetupStatus(
    val serverSaved: Boolean,
    val homeApp: Boolean,
    val deviceAdmin: Boolean,
    val camera: Boolean,
    val screenLockOff: Boolean,
) {
    fun isDone(step: SetupStep): Boolean = when (step) {
        SetupStep.SERVER -> serverSaved
        SetupStep.HOME_APP -> homeApp
        SetupStep.DEVICE_ADMIN -> deviceAdmin
        SetupStep.CAMERA -> camera
        SetupStep.LOCK_SCREEN -> screenLockOff
    }

    /** A required step holds setup until it is done; the others can be skipped. */
    fun canLeave(screen: SetupScreen): Boolean {
        val step = screen.step ?: return true
        return !step.required || isDone(step)
    }
}

/**
 * The screen to open on launch instead of the Wall, or null for the Wall: setup from the start
 * until it has been finished once, then only a required step that has been lost.
 */
fun screenOnLaunch(setupFinished: Boolean, status: SetupStatus, homeStepRequired: Boolean = true): SetupScreen? {
    if (!setupFinished) return SetupScreen.WELCOME
    return SetupStep.entries.firstOrNull { it.required && (it != SetupStep.HOME_APP || homeStepRequired) && !status.isDone(it) }?.screen
}

/** The one-time native prompt over the Wall when GoCasa turns Camera wake on without the camera. */
fun shouldPromptForCamera(cameraWake: Boolean, cameraPermitted: Boolean, promptedBefore: Boolean): Boolean =
    cameraWake && !cameraPermitted && !promptedBefore
