package io.github.derusto.gocasa.display.camerawake

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraWakeSwitchTest {
    @Test
    fun startsOnlyWhileTheWallIsVisibleAndCameraWakeIsOn() {
        assertEquals(CameraWakeAction.START, cameraWakeAction(cameraWake = true, wallVisible = true, cameraPermitted = true))
        assertEquals(CameraWakeAction.NONE, cameraWakeAction(cameraWake = true, wallVisible = false, cameraPermitted = true))
    }

    @Test
    fun stopsWheneverCameraWakeIsOffVisibleOrNot() {
        for (visible in listOf(true, false)) {
            assertEquals(CameraWakeAction.STOP, cameraWakeAction(cameraWake = false, wallVisible = visible, cameraPermitted = true))
        }
    }

    @Test
    fun stopsWithoutTheCameraPermission() {
        assertEquals(CameraWakeAction.STOP, cameraWakeAction(cameraWake = true, wallVisible = true, cameraPermitted = false))
    }

    @Test
    fun leavesTheServiceAloneUntilThePageHasSaid() {
        for (visible in listOf(true, false)) {
            assertEquals(CameraWakeAction.NONE, cameraWakeAction(cameraWake = null, wallVisible = visible, cameraPermitted = true))
        }
    }
}
