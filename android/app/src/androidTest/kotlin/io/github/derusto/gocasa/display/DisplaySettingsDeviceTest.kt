package io.github.derusto.gocasa.display

import android.Manifest
import android.app.Activity
import android.content.Context
import android.webkit.WebView
import io.github.derusto.gocasa.display.camerawake.CameraWakeState
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatusBoard
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DisplaySettingsDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private lateinit var server: FakeGoCasa

    @Before
    fun setUp() {
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        device.holdHomeRole()
        server = FakeGoCasa(context, "GoCasa PIN", "v1.2.0")
        settings.setupFinished = true
        settings.savedServer = SavedServer("GoCasa PIN", "http://127.0.0.1:${server.port}/")
    }

    @After
    fun cleanUp() {
        device.finishAll()
        if (::server.isInitialized) server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun wrongBlockedAndUnavailableChecksLeaveSettingsLockedAndReentryNeedsAFreshCheck() {
        val screen = device.launch(DisplaySettingsActivity::class.java)
        assertLocked(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Sam") })
        assertFalse(device.waitFor(screen, 0) { device.shownText(it, "Mia") })
        device.screenshot("admin-pin-pad")

        device.enterAdminPin(screen, "0000")
        assertTrue(device.waitFor(screen) { device.shownText(it, "That PIN didn’t match. Try again.") })
        assertLocked(screen)
        device.screenshot("admin-pin-wrong")

        server.pinResult = "blocked"
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) {
            device.shownText(it, "This Admin’s PIN is blocked. Wait before trying again, or choose another Admin.")
        })
        assertLocked(screen)
        device.screenshot("admin-pin-blocked")

        server.down = true
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) {
            device.shownText(it, "Couldn’t check with GoCasa. Try again when it’s reachable.")
        })
        assertLocked(screen)

        server.down = false
        server.pinResult = "yes"
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Display mode") })
        assertEquals(3, server.pinChecks)
        device.instrumentation.runOnMainSync { screen.recreate() }
        assertTrue(device.waitUntil(5_000) { device.resumed()?.let { it is DisplaySettingsActivity && it !== screen } == true })
        assertLocked(device.resumed()!!)
        assertEquals(3, server.pinChecks)
    }

    @Test
    fun configuredWallSwitchesToMemberAndBackWithoutLosingItsSettings() {
        val camera = Manifest.permission.CAMERA
        device.instrumentation.uiAutomation.grantRuntimePermission(context.packageName, camera)
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: true});"""
        val configuredServer = settings.savedServer
        settings.realOff = false
        settings.wakeSensitivity = 31.0
        assertEquals(DisplayMode.WALL, settings.displayMode)
        val wall = device.launch(WallActivity::class.java)
        assertTrue(device.waitFor(wall) { device.find(it) { view -> view is WebView } != null })
        assertTrue(device.waitUntil(10_000) { CameraWakeStatusBoard.status.state != CameraWakeState.OFF })

        val wallSettings = openWithCornerHold()
        assertLocked(wallSettings)
        device.enterAdminPin(wallSettings)
        assertTrue(device.waitFor(wallSettings) { device.shownText(it, "Display mode") })
        device.screenshot("display-mode-wall")
        device.clickButton(wallSettings, "Member display")
        device.clickButton(wallSettings, "Apply mode")

        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallActivity && it !== wall } == true })
        val memberDisplay = device.resumed()!!
        assertTrue(device.waitFor(memberDisplay) { device.shownText(it, "Member display") })
        assertFalse(device.waitFor(memberDisplay, 0) { device.find(it) { view -> view is WebView } != null })
        assertTrue(device.waitUntil(10_000) { CameraWakeStatusBoard.status.state == CameraWakeState.OFF })
        assertEquals(DisplayMode.MEMBER, WallSettings(context).displayMode)
        device.screenshot("member-display-placeholder")

        device.finishAll()
        val relaunched = device.launch(WallActivity::class.java)
        assertTrue(device.waitFor(relaunched) { device.shownText(it, "Member display") })
        val memberSettings = openWithCornerHold()
        assertLocked(memberSettings)
        device.enterAdminPin(memberSettings)
        assertTrue(device.waitFor(memberSettings) { device.shownText(it, "Display mode") })
        device.screenshot("display-mode-member")
        device.clickButton(memberSettings, "Wall display")
        device.clickButton(memberSettings, "Apply mode")

        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallActivity && it !== relaunched } == true })
        assertTrue(device.waitFor(device.resumed()!!) { device.find(it) { view -> view is WebView } != null })
        assertEquals(DisplayMode.WALL, WallSettings(context).displayMode)
        assertEquals(configuredServer, settings.savedServer)
        assertEquals(31.0, settings.wakeSensitivity, 0.0)
        assertFalse(settings.realOff)
        assertEquals(2, server.pinChecks)
    }

    @Test
    fun memberDetectsAnOutageWhileOpenAndCanPickAServerWithoutAPin() {
        settings.displayMode = DisplayMode.MEMBER
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        val member = device.launch(WallActivity::class.java)
        assertTrue(device.waitUntil(5_000) { server.healthChecks == 1 })
        assertTrue(device.waitFor(member) { device.shownText(it, "Member display") })

        server.down = true
        assertTrue("recovery appears without leaving the Member display",
            device.waitFor(member) { device.shownText(it, "Pick again") })
        device.screenshot("member-server-recovery")
        device.clickButton(member, "Pick again")
        assertTrue(device.waitForResumed(ServerPickerActivity::class.java, 5_000) != null)
        assertEquals(0, server.pinChecks)
    }

    private fun openWithCornerHold(): Activity {
        device.shell("input swipe 8 8 8 8 5400")
        return device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)!!
    }

    private fun assertLocked(activity: Activity) {
        assertTrue(device.waitFor(activity) { device.shownText(it, "Enter an Admin PIN to open Display settings.") })
        assertFalse(device.waitFor(activity, 0) { device.shownText(it, "Display mode") })
    }
}
