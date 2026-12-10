package io.github.derusto.gocasa.display

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.SetupActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * First-run setup, reopening a lost step, Display settings and the Wall's camera prompt, on a device.
 * By name: the camera prompt test runs first, while a fresh install has no camera (revoking it would kill the test).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SetupDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private var server: FakeGoCasa? = null

    @Before
    fun freshInstall() {
        settings.displayMode = DisplayMode.WALL
        settings.savedServer = null
        settings.setupFinished = false
        settings.cameraPromptShown = false
        settings.wakeSensitivity = 12.0
        device.holdHomeRole()
    }

    @After
    fun cleanUp() {
        device.finishAll()
        server?.close()
        settings.savedServer = null
        device.holdHomeRole()
    }

    @Test
    fun firstLaunchWalksEveryStepInOrderAndEndsOnTheWall() {
        val goCasa = startGoCasa()
        device.launch(WallDisplayActivity::class.java)
        val setup = device.waitForResumed(SetupActivity::class.java)!!
        expectTitle(setup, "Welcome to GoCasa Display")
        assertNoStepCount(setup)
        device.screenshot("setup-1-welcome")
        click(setup, "Start")

        expectTitle(setup, "Connect to GoCasa")
        assertTrue(shown(setup, "Required: setup can't finish without a server."))
        assertTrue(shown(setup, "Step 1 of 5"))
        assertFalse("can't leave Server without one", button(setup, "Next").isEnabled)
        device.screenshot("setup-2-server")
        click(setup, "Pick a server")
        val picker = device.waitForResumed(ServerPickerActivity::class.java)!!
        click(picker, "Enter address")
        device.instrumentation.runOnMainSync {
            (device.find(picker.window.decorView) { it is EditText } as EditText).setText("127.0.0.1:${goCasa.port}")
        }
        click(picker, "Check and connect")

        // Connecting returns to setup, which moves on by itself.
        assertNotNull(device.waitForResumed(SetupActivity::class.java))
        expectTitle(setup, "Make it the Home app")
        assertTrue(shown(setup, "GoCasa Display is the Home app."))
        assertTrue(shown(setup, "Step 2 of 5"))
        device.screenshot("setup-3-home-app")
        click(setup, "Next")

        expectTitle(setup, "Turn the screen really off")
        assertTrue(shown(setup, "If you skip it: the black screen is drawn over the Wall display and the backlight stays on."))
        assertTrue(shown(setup, "Step 3 of 5"))
        device.screenshot("setup-4-device-admin")
        click(setup, "Skip")

        expectTitle(setup, "Camera wake")
        assertTrue(
            shown(
                setup,
                "With Camera wake on in GoCasa, the camera stays on and the Wall display wakes when it sees motion. " +
                    "Nothing is recorded, and no frames leave this device. " +
                    "In a dark room, switching on a light is what wakes it.",
            ),
        )
        assertTrue(shown(setup, "Step 4 of 5"))
        device.screenshot("setup-5-camera")
        val cameraGranted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        click(setup, if (cameraGranted) "Next" else "Skip")

        expectTitle(setup, "Screen lock")
        assertTrue(shown(setup, "Step 5 of 5"))
        device.screenshot("setup-6-lock-screen")
        click(setup, "Next")

        expectTitle(setup, "All set")
        assertNoStepCount(setup)
        device.screenshot("setup-7-done")
        assertFalse(settings.setupFinished)
        click(setup, "Open the Wall display")

        val wall = device.waitForResumed(WallDisplayActivity::class.java)!!
        assertTrue(settings.setupFinished)
        assertEquals("http://127.0.0.1:${goCasa.port}/", settings.savedServer?.url)
        assertTrue("the Wall loads GoCasa", device.waitFor(wall) { root -> root.findWebView()?.url?.contains(":${goCasa.port}") == true })
    }

    @Test
    fun aRequiredStepLostSinceSetupReopensOnLaunch() {
        val goCasa = startGoCasa()
        settings.setupFinished = true

        // Server lost.
        device.launch(WallDisplayActivity::class.java)
        var setup = device.waitForResumed(SetupActivity::class.java)!!
        expectTitle(setup, "Connect to GoCasa")
        assertNoStepCount(setup) // One step reopened on its own is not part of a sequence.
        assertFalse(button(setup, "Back to the Wall display").isEnabled)
        device.screenshot("reopen-server")
        device.finishAll()

        // Home app lost.
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${goCasa.port}/")
        assumeTrue("Losing Home needs another launcher to take it", device.giveHomeToAnotherLauncher())
        device.launch(WallDisplayActivity::class.java)
        setup = device.waitForResumed(SetupActivity::class.java)!!
        expectTitle(setup, "Make it the Home app")
        assertTrue(shown(setup, "Required: without it the Wall display doesn't open on start-up, and Camera wake can't wake the screen."))
        assertFalse(button(setup, "Back to the Wall display").isEnabled)
        device.screenshot("reopen-home-app")
        device.finishAll()

        // Both in place: the Wall stays, even without the optional device admin.
        device.holdHomeRole()
        device.launch(WallDisplayActivity::class.java)
        Thread.sleep(2_000)
        assertTrue(device.resumed() is WallDisplayActivity)
    }

    @Test
    fun aFiveSecondCornerHoldOpensDisplaySettingsAndAShortOneDoesNot() {
        // Camera wake on and allowed, for the live score.
        device.instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val goCasa = startGoCasa()
        goCasa.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: true});"""
        settings.setupFinished = true
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${goCasa.port}/")
        val wall = device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitFor(wall) { root -> root.findWebView()?.progress == 100 })
        val width = wall.window.decorView.width.toFloat()
        val height = wall.window.decorView.height.toFloat()

        hold(x = 5f, y = 5f, millis = 2_000)
        Thread.sleep(500)
        assertTrue("a 2 s hold leaves the Wall", device.resumed() is WallDisplayActivity)

        hold(x = width - 5f, y = height - 5f, millis = 5_500)
        val displaySettings = device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)!!
        device.enterAdminPin(displaySettings)
        assertTrue(device.waitFor(displaySettings) { device.shownText(it, "Display mode") })
        for (text in listOf("Server", "Home app", "Screen off", "Camera", "Screen lock", "Movement needed to wake",
            "Night mode black screen", "Version ${BuildConfig.VERSION_NAME}")) {
            assertTrue(text, shown(displaySettings, text))
        }
        assertTrue(button(displaySettings, "Change server").isShown)
        assertTrue("device admin is missing, so it has a Fix", button(displaySettings, "Fix").isShown)
        // Each step's status says its state, not a button word.
        for (status in listOf("Set", "Allowed", "Skipped")) assertTrue(status, shown(displaySettings, status))
        assertFalse(shown(displaySettings, "Done"))

        // The motion line follows the camera's live score.
        assertTrue("live score", device.waitFor(displaySettings, 20_000) { root ->
            device.find(root) { it is TextView && it.isShown && it.text.startsWith("Right now: ") } != null
        })
        device.screenshot("display-settings")

        val slider = device.find(displaySettings.window.decorView) { it is SeekBar } as SeekBar
        device.instrumentation.runOnMainSync {
            val args = android.os.Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 30f)
            }
            slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
        }
        assertEquals(30.0, settings.wakeSensitivity, 0.0)
        assertTrue(shown(displaySettings, "Wakes on clear movements"))

        click(displaySettings, "Black overlay (screen stays on, at lowest brightness)")
        assertFalse(settings.realOff)
        click(displaySettings, "Real off (screen turns off)")
        assertTrue(settings.realOff)
    }

    @Test
    fun aCameraWakeStateWithoutTheCameraAsksOnceOverTheWall() {
        val granted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        assumeFalse("run with the camera revoked: adb shell pm revoke ${context.packageName} android.permission.CAMERA", granted)
        val goCasa = startGoCasa()
        goCasa.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: true});"""
        settings.setupFinished = true
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${goCasa.port}/")
        val wall = device.launch(WallDisplayActivity::class.java)

        assertTrue("the system camera prompt opens", device.waitUntil(20_000) { permissionPromptOnTop() })
        assertTrue(settings.cameraPromptShown)
        device.screenshot("wall-camera-prompt")
        denyPermissionPrompt()
        assertTrue(device.waitUntil(10_000) { !permissionPromptOnTop() })

        // The next state, after a reload, asks no more.
        device.instrumentation.runOnMainSync { wall.window.decorView.findWebView()!!.reload() }
        Thread.sleep(5_000)
        assertFalse("asks only once", permissionPromptOnTop())
    }

    private fun startGoCasa() = FakeGoCasa(context, "GoCasa Setup", "v1.2.0").also { server = it }

    private fun permissionPromptOnTop() =
        device.shell("dumpsys activity activities").lines().any { "ResumedActivity" in it && "GrantPermissionsActivity" in it }

    /** Taps the system prompt's "Don't allow", in the permission controller's own window. */
    private fun denyPermissionPrompt() {
        val automation = device.instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        var deny: AccessibilityNodeInfo? = null
        device.waitUntil(15_000) {
            deny = automation.windows.mapNotNull { it.root }.firstNotNullOfOrNull { root ->
                root.findAccessibilityNodeInfosByViewId(DENY_BUTTON).firstOrNull()
            }
            deny != null
        }
        check(deny?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { "no Don't allow button in the prompt" }
    }

    private fun hold(x: Float, y: Float, millis: Long) {
        val down = SystemClock.uptimeMillis()
        device.instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        Thread.sleep(millis)
        val up = SystemClock.uptimeMillis()
        device.instrumentation.sendPointerSync(MotionEvent.obtain(down, up, MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun assertNoStepCount(activity: android.app.Activity) {
        var found = false
        device.instrumentation.runOnMainSync {
            found = device.find(activity.window.decorView) { it is TextView && it.isShown && it.text.startsWith("Step ") } != null
        }
        assertFalse("no step count", found)
    }

    private fun expectTitle(activity: android.app.Activity, title: String) =
        assertTrue("shows $title", device.waitFor(activity, 10_000) { device.shownText(it, title) })

    private fun shown(activity: android.app.Activity, text: String): Boolean {
        var result = false
        device.instrumentation.runOnMainSync { result = device.shownText(activity.window.decorView, text) }
        return result
    }

    private fun button(activity: android.app.Activity, label: String) =
        device.find(activity.window.decorView) { it is Button && it.isShown && it.text.toString() == label } as Button

    private fun click(activity: android.app.Activity, label: String) {
        assertTrue("$label is shown", device.waitFor(activity, 10_000) { root ->
            device.find(root) { it is Button && it.isShown && it.isEnabled && it.text.toString() == label } != null
        })
        device.instrumentation.runOnMainSync { button(activity, label).performClick() }
        device.instrumentation.waitForIdleSync()
    }

    private fun View.findWebView() = device.find(this) { it is WebView } as WebView?

    private companion object {
        const val DENY_BUTTON = "com.android.permissioncontroller:id/permission_deny_button"
    }
}
