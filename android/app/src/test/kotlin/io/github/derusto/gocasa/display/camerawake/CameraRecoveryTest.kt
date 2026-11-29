package io.github.derusto.gocasa.display.camerawake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraRecoveryTest {
    @Test
    fun releasesTheCameraAfterTenSecondsWithoutFrames() {
        val recovery = CameraRecovery()
        recovery.onCameraOpened(atMillis = 0L)
        assertFalse(recovery.isStalled(atMillis = 9_999L))
        assertTrue(recovery.isStalled(atMillis = 10_000L))
    }

    @Test
    fun countsTheTenSecondsFromTheLastFrame() {
        val recovery = CameraRecovery()
        recovery.onCameraOpened(atMillis = 0L)
        recovery.onFrame(atMillis = 8_000L)
        assertFalse(recovery.isStalled(atMillis = 17_999L))
        assertTrue(recovery.isStalled(atMillis = 18_000L))
    }

    @Test
    fun isNeverStalledWhileTheCameraIsReleased() {
        val recovery = CameraRecovery()
        assertFalse(recovery.isStalled(atMillis = 60_000L))
    }

    @Test
    fun retriesAfterThirtySecondsThenAMinuteThenEveryFiveMinutes() {
        val recovery = CameraRecovery()
        val delays = (1..5).map { recovery.onCameraFailed() }
        assertEquals(listOf(30_000L, 60_000L, 300_000L, 300_000L, 300_000L), delays)
    }

    @Test
    fun startsTheRetriesOverOnceFramesArriveAgain() {
        val recovery = CameraRecovery()
        recovery.onCameraFailed()
        recovery.onCameraFailed()
        recovery.onCameraOpened(atMillis = 100_000L)
        recovery.onFrame(atMillis = 100_500L)
        assertEquals(30_000L, recovery.onCameraFailed())
    }

    @Test
    fun keepsBackingOffWhenTheCameraOpensButSendsNoFrames() {
        val recovery = CameraRecovery()
        recovery.onCameraFailed()
        recovery.onCameraOpened(atMillis = 30_000L)
        assertEquals(60_000L, recovery.onCameraFailed())
    }

    @Test
    fun reportsCameraWakeStatusForDisplaySettings() {
        val recovery = CameraRecovery()
        assertNull(recovery.lastFrameAtMillis)
        recovery.onCameraOpened(atMillis = 0L)
        recovery.onFrame(atMillis = 500L)
        assertEquals(500L, recovery.lastFrameAtMillis)
    }
}
