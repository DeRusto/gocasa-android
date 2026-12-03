package io.github.derusto.gocasa.display

import android.Manifest
import android.app.Activity
import android.content.Context
import android.webkit.WebView
import io.github.derusto.gocasa.display.camerawake.CameraWakeState
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatusBoard
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.dp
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
        server = FakeGoCasa(context, "GoCasa PIN")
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
        assertTrue(device.waitUntil(10_000) { CameraWakeStatusBoard.status.state == CameraWakeState.RUNNING })

        val wallSettings = openWithCornerHold()
        assertLocked(wallSettings)
        device.enterAdminPin(wallSettings)
        assertTrue(device.waitFor(wallSettings) { device.shownText(it, "Display mode") })
        device.screenshot("display-mode-wall")
        device.clickButton(wallSettings, "Member display")
        device.clickButton(wallSettings, "Apply mode")
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "night-black", cameraWake: true});"""
        chooseMember(wallSettings, "Mia")

        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallActivity && it !== wall } == true })
        val memberDisplay = device.resumed()!!
        assertMemberPage(memberDisplay, 3)
        assertTrue(bridgeIsPresent(memberDisplay))
        assertEquals(1f, memberDisplay.window.attributes.screenBrightness, 0f)
        assertTrue(device.waitUntil(10_000) { CameraWakeStatusBoard.status.state == CameraWakeState.OFF })
        val activeClients = device.shell("dumpsys media.camera")
            .substringAfter("Active Camera Clients:", "").substringBefore("Allowed user IDs:")
        assertTrue(activeClients.isNotBlank() && !activeClients.contains(context.packageName))
        assertEquals(DisplayMode.MEMBER, WallSettings(context).displayMode)
        device.screenshot("member-display")

        device.finishAll()
        val relaunched = device.launch(WallActivity::class.java)
        assertMemberPage(relaunched, 3)
        val memberSettings = openWithCornerHold()
        assertLocked(memberSettings)
        device.enterAdminPin(memberSettings)
        assertTrue(device.waitFor(memberSettings) { device.shownText(it, "Display mode") })
        device.screenshot("display-mode-member")
        device.clickButton(memberSettings, "Wall display")
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: true});"""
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
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        settings.showMember(3)
        val member = device.launch(WallActivity::class.java)
        assertMemberPage(member, 3)

        server.down = true
        assertTrue("recovery appears without leaving the Member display",
            device.waitFor(member) { device.shownText(it, "Pick again") })
        assertTrue(device.waitFor(member) { device.shownText(it, "Can't reach GoCasa, retrying") })
        assertMemberPage(member, 3)
        device.screenshot("member-server-recovery")
        server.down = false
        assertTrue(device.waitFor(member) { !device.shownText(it, "Pick again") })
        assertMemberPage(member, 3)

        server.down = true
        assertTrue(device.waitFor(member) { device.shownText(it, "Pick again") })
        device.clickButton(member, "Pick again")
        assertTrue(device.waitForResumed(ServerPickerActivity::class.java, 5_000) != null)
        assertEquals(0, server.pinChecks)
    }

    @Test
    fun recoveryStaysAvailableWhenThePageFailsButHealthStillAnswers() {
        settings.showMember(3)
        val member = device.launch(WallActivity::class.java)
        assertMemberPage(member, 3)
        server.memberPageDown = true
        device.instrumentation.runOnMainSync {
            val web = device.find(member.window.decorView) { it is WebView && it.isShown } as WebView
            web.reload()
        }
        assertTrue(device.waitFor(member) { device.shownText(it, "Can't reach GoCasa, retrying") })
        assertTrue(device.waitUntil(15_000) { server.memberPageFailures >= 2 })
        assertTrue(device.waitFor(member) { device.shownText(it, "Can't reach GoCasa, retrying") })
        assertTrue(device.waitFor(member) { device.shownText(it, "Pick again") })

        server.memberPageDown = false
        assertMemberPage(member, 3)
        assertFalse(device.waitFor(member, 0) { device.shownText(it, "Pick again") })
    }

    @Test
    fun inactiveMemberCanBeReplacedOnlyAfterAnAdminPin() {
        settings.showMember(3)
        val member = device.launch(WallActivity::class.java)
        assertMemberPage(member, 3)
        server.miaAvailable = false
        assertTrue(device.waitFor(member) {
            device.shownText(it, "This Member page isn't available. Ask an Admin to choose another Member.")
        })
        device.screenshot("member-unavailable")
        device.clickButton(member, "Choose another Member")
        val screen = device.waitForResumed(DisplaySettingsActivity::class.java)!!
        assertLocked(screen)
        device.enterAdminPin(screen)
        device.clickButton(screen, "Choose Member")
        chooseMember(screen, "Sam", missing = "Mia")
        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallActivity && it !== member } == true })
        assertMemberPage(device.resumed()!!, 1)
        assertEquals(1, server.pinChecks)
    }

    private fun chooseMember(activity: Activity, name: String, missing: String? = null) {
        val automation = device.instrumentation.uiAutomation
        assertTrue(device.waitUntil(10_000) {
            automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(name)?.any { it.text?.toString() == name } == true
        })
        if (missing != null) {
            assertTrue(automation.rootInActiveWindow.findAccessibilityNodeInfosByText(missing).isEmpty())
        }
        automation.rootInActiveWindow.findAccessibilityNodeInfosByText(name)
            .first { it.text?.toString() == name }.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        assertTrue(device.waitUntil(5_000) { activity.isFinishing })
    }

    private fun assertMemberPage(activity: Activity, id: Int) {
        assertTrue(device.waitFor(activity) { root ->
            (device.find(root) { it is WebView && it.isShown } as? WebView)?.url
                ?.endsWith("/members/$id") == true
        })
    }

    private fun bridgeIsPresent(activity: Activity): Boolean {
        val result = java.util.concurrent.LinkedBlockingQueue<String>()
        device.instrumentation.runOnMainSync {
            val web = device.find(activity.window.decorView) { it is WebView && it.isShown } as WebView
            web.evaluateJavascript("typeof window.gocasaDisplay", result::add)
        }
        return result.poll(5, java.util.concurrent.TimeUnit.SECONDS) == "\"object\""
    }

    private fun openWithCornerHold(): Activity {
        val display = checkNotNull(device.resumed())
        var x = 0
        var y = 0
        device.instrumentation.runOnMainSync {
            val root = display.window.decorView
            // Stay inside the app's corner while avoiding Android's edge gestures.
            val inset = display.dp(40)
            x = root.width - inset
            y = root.height - inset
        }
        device.shell("input swipe $x $y $x $y 5600")
        return checkNotNull(device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)) {
            "Display settings did not open after the corner hold"
        }
    }

    private fun assertLocked(activity: Activity) {
        assertTrue(device.waitFor(activity) { device.shownText(it, "Enter an Admin PIN to open Display settings.") })
        assertFalse(device.waitFor(activity, 0) { device.shownText(it, "Display mode") })
    }
}
