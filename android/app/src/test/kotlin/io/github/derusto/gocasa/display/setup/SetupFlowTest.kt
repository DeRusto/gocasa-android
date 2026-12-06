package io.github.derusto.gocasa.display.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFlowTest {
    private val allDone = SetupStatus(
        serverSaved = true,
        homeApp = true,
        deviceAdmin = true,
        camera = true,
        screenLockOff = true,
    )

    @Test
    fun firstRunScreensAreInTheSpecOrder() {
        assertEquals(
            listOf(
                SetupScreen.WELCOME,
                SetupScreen.SERVER,
                SetupScreen.HOME_APP,
                SetupScreen.DEVICE_ADMIN,
                SetupScreen.CAMERA,
                SetupScreen.LOCK_SCREEN,
                SetupScreen.DONE,
            ),
            SetupScreen.entries,
        )
    }

    @Test
    fun onlyServerAndHomeAppAreRequired() {
        assertEquals(listOf(SetupStep.SERVER, SetupStep.HOME_APP), SetupStep.entries.filter { it.required })
        assertEquals(
            listOf(SetupStep.SERVER, SetupStep.HOME_APP, SetupStep.DEVICE_ADMIN, SetupStep.CAMERA, SetupStep.LOCK_SCREEN),
            SetupStep.entries,
        )
    }

    @Test
    fun eachStepIsTheScreenOfTheSameName() {
        SetupStep.entries.forEach { assertEquals(it.name, it.screen.name) }
    }

    @Test
    fun nextScreenFollowsTheOrderAndEndsAtDone() {
        assertEquals(SetupScreen.SERVER, SetupScreen.WELCOME.next())
        assertEquals(SetupScreen.DONE, SetupScreen.LOCK_SCREEN.next())
        assertNull(SetupScreen.DONE.next())
    }

    @Test
    fun aRequiredStepCannotBeLeftUntilItIsDone() {
        val noServer = allDone.copy(serverSaved = false)
        assertFalse(noServer.canLeave(SetupScreen.SERVER))
        assertTrue(allDone.canLeave(SetupScreen.SERVER))
        assertFalse(allDone.copy(homeApp = false).canLeave(SetupScreen.HOME_APP))
    }

    @Test
    fun optionalStepsCanBeSkippedUndone() {
        val nothingOptional = allDone.copy(deviceAdmin = false, camera = false, screenLockOff = false)
        assertTrue(nothingOptional.canLeave(SetupScreen.DEVICE_ADMIN))
        assertTrue(nothingOptional.canLeave(SetupScreen.CAMERA))
        assertTrue(nothingOptional.canLeave(SetupScreen.LOCK_SCREEN))
        assertTrue(nothingOptional.canLeave(SetupScreen.WELCOME))
    }

    @Test
    fun statusTellsWhetherEachStepIsDone() {
        val status = allDone.copy(camera = false)
        assertFalse(status.isDone(SetupStep.CAMERA))
        SetupStep.entries.filter { it != SetupStep.CAMERA }.forEach { assertTrue(it.name, status.isDone(it)) }
    }

    @Test
    fun firstLaunchStartsSetupAtWelcome() {
        assertEquals(SetupScreen.WELCOME, screenOnLaunch(setupFinished = false, status = allDone))
    }

    @Test
    fun launchWithEverythingInPlaceOpensTheWall() {
        assertNull(screenOnLaunch(setupFinished = true, status = allDone))
    }

    @Test
    fun launchReopensALostRequiredStep() {
        assertEquals(SetupScreen.SERVER, screenOnLaunch(true, allDone.copy(serverSaved = false)))
        assertEquals(SetupScreen.HOME_APP, screenOnLaunch(true, allDone.copy(homeApp = false)))
        assertEquals(SetupScreen.SERVER, screenOnLaunch(true, allDone.copy(serverSaved = false, homeApp = false)))
    }

    @Test
    fun launchNeverReopensALostOptionalStep() {
        val optionalLost = allDone.copy(deviceAdmin = false, camera = false, screenLockOff = false)
        assertNull(screenOnLaunch(setupFinished = true, status = optionalLost))
    }

    @Test
    fun launchDoesNotReopenHomeWhenTheDisplayHomeSwitchIsOff() {
        assertNull(screenOnLaunch(true, allDone.copy(homeApp = false), homeStepRequired = false))
    }
}
