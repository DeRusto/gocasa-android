package io.github.derusto.gocasa.display.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPromptTest {
    @Test
    fun promptsWhenCameraWakeIsOnWithoutThePermission() {
        assertTrue(shouldPromptForCamera(cameraWake = true, cameraPermitted = false, promptedBefore = false))
    }

    @Test
    fun promptsOnlyOnce() {
        assertFalse(shouldPromptForCamera(cameraWake = true, cameraPermitted = false, promptedBefore = true))
    }

    @Test
    fun noPromptWhenCameraWakeIsOffOrThePermissionIsThere() {
        assertFalse(shouldPromptForCamera(cameraWake = false, cameraPermitted = false, promptedBefore = false))
        assertFalse(shouldPromptForCamera(cameraWake = true, cameraPermitted = true, promptedBefore = false))
    }
}
