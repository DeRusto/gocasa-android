package io.github.derusto.gocasa.display

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import android.widget.CompoundButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import io.github.derusto.gocasa.display.camerawake.CameraWakeState
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatusBoard
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.dp
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
        server = FakeGoCasa(context, "GoCasa PIN")
        settings.setupFinished = true
        settings.memberSettings = daytimeSchedule()
        settings.savedServer = SavedServer("GoCasa PIN", "http://127.0.0.1:${server.port}/")
    }

    @After
    fun cleanUp() {
        settings.displayMode = DisplayMode.WALL
        device.finishAll()
        if (::server.isInitialized) server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun wrongBlockedAndUnavailableChecksLeaveSettingsLockedAndReentryNeedsAFreshCheck() {
        settings.showMember(3)
        val screen = device.launch(DisplaySettingsActivity::class.java)
        assertLocked(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "PIN for Sam") })
        assertFalse(device.waitFor(screen, 0) { device.shownText(it, "Mia") || device.shownText(it, "PIN for Mia") })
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
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })
        assertEquals(3, server.pinChecks)
        device.instrumentation.runOnMainSync { screen.recreate() }
        assertTrue(device.waitUntil(5_000) { device.resumed()?.let { it is DisplaySettingsActivity && it !== screen } == true })
        assertLocked(device.resumed()!!)
        assertEquals(3, server.pinChecks)
    }

    @Test
    fun landscapePinPadKeepsAllControlsVisibleWhenAnAdminIsBlocked() {
        assumeTrue(device.canCheckLandscapePinPadFit())
        settings.showMember(3)
        server.secondAdmin = true
        val screen = device.launch(DisplaySettingsActivity::class.java)
        server.pinResult = "blocked"
        device.enterAdminPin(screen)
        val blocked = context.getString(R.string.admin_pin_blocked)
        assertTrue(device.waitFor(screen) { device.shownText(it, blocked) })
        device.clickButton(screen, "1")

        device.assertPinPadFits("Unlock settings", blocked) { screen.window.decorView }
    }

    @Test
    fun oneAdminNeedsNoAdminChooser() {
        val screen = device.launch(DisplaySettingsActivity::class.java)
        assertTrue(device.waitFor(screen) { device.shownText(it, "PIN for Sam") })
        assertFalse(device.waitFor(screen, 0) { device.find(it) { view -> view is Spinner && view.isShown } != null })
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Display mode") })
    }

    @Test
    fun twoAdminsChooseWhosePinWithTheAdminChooser() {
        server.secondAdmin = true
        val screen = device.launch(DisplaySettingsActivity::class.java)
        assertTrue(device.waitFor(screen) { device.find(it) { view -> view is Spinner && view.isShown } != null })
        assertTrue(device.shownText(screen.window.decorView, "Admin"))
    }

    @Test
    fun memberCornerHoldRequiresTheTopLeftAndAValidPinOnEachEntry() {
        settings.showMember(3)
        val display = launchDisplay()
        assertMemberPage(display, 3)

        holdCorner(display, topLeft = true, millis = 2100)
        assertTrue(device.resumed() === display)
        holdCorner(display, topLeft = false, millis = 5400)
        assertTrue(device.resumed() === display)
        val screen = openWithCornerHold(member = true)
        assertLocked(screen)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })
        assertFalse(device.waitFor(screen, 0) { device.shownText(it, "Movement needed to wake") })
        device.clickButton(screen, "Back to display")
        // Android can cancel input during the outgoing settings window's transition.
        assertTrue(device.waitUntil(5_000) { screen.isDestroyed && device.resumed() === display })
        device.instrumentation.uiAutomation.waitForIdle(1_000, 5_000)

        assertLocked(openWithCornerHold(member = true))
        assertEquals(1, server.pinChecks)
    }

    @Test
    fun memberCornerHoldAllowsTouchToleranceAtTheTopLeftBoundary() {
        settings.showMember(3)
        val display = launchDisplay()
        assertMemberPage(display, 3)
        val touchSlop = ViewConfiguration.get(display).scaledTouchSlop
        val cornerEdge = display.dp(64)

        // Test the eligible hold first, before a WebView long press can open text selection.
        holdCorner(display, topLeft = true, millis = 3600, verticalInset = cornerEdge + touchSlop / 2)
        val pin = checkNotNull(device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)) {
            "Member settings did not open for a hold within touch tolerance of the top-left corner"
        }
        assertLocked(pin)
        device.clickButton(pin, "Back to display")
        assertTrue(device.waitUntil(5_000) { pin.isDestroyed && device.resumed() === display })
        device.instrumentation.uiAutomation.waitForIdle(1_000, 5_000)

        holdCorner(display, topLeft = true, millis = 3600, verticalInset = cornerEdge + touchSlop + 2)
        assertTrue(
            "A hold beyond the corner and its touch tolerance leaves the Member page open",
            device.resumed() === display,
        )
    }

    @Test
    fun nativeMemberControlsSaveAndRestoreTheirValues() {
        val automation = device.instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        settings.showMember(3)
        val screen = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })

        changeTime(screen, "Weekdays, Bedtime", 20, 15)
        changeTime(screen, "Weekdays, Wake time", 6, 45)
        changeTime(screen, "Weekends, Bedtime", 21, 30)
        changeTime(screen, "Weekends, Wake time", 8, 10)
        toggle(screen, "Weekends, Alarm")
        assertTrue(settings.memberSettings.weekend.alarm)
        assertFalse(settings.memberSettings.weekday.alarm)
        toggle(screen, "Weekends, Alarm")
        toggle(screen, "Weekdays, Alarm")
        toggle(screen, "Night light")
        device.instrumentation.runOnMainSync {
            val spinner = device.find(screen.window.decorView) { it is Spinner } as Spinner
            spinner.setSelection(SleepSound.RAIN.ordinal)
            val label = device.find(screen.window.decorView) {
                it is TextView && it.text.toString().startsWith("Sleep sound volume")
            } as TextView
            val volume = screen.findViewById<SeekBar>(label.labelFor)
            val arguments = Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 73f)
            }
            assertTrue(volume.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, arguments))
        }
        val expected = MemberSettings(
            weekday = MemberSchedule(LocalTime.of(20, 15), LocalTime.of(6, 45), alarm = true),
            weekend = MemberSchedule(LocalTime.of(21, 30), LocalTime.of(8, 10), alarm = false),
            nightLight = false,
            sleepSound = SleepSound.RAIN,
            sleepVolume = 73,
        )
        device.waitUntil(5_000) { WallSettings(context).memberSettings == expected }
        assertEquals(expected, WallSettings(context).memberSettings)
        device.clickButton(screen, "Back to display")
        assertTrue(device.waitUntil(5_000) { screen.isDestroyed })

        val reopened = device.launch(DisplaySettingsActivity::class.java)
        assertLocked(reopened)
        device.enterAdminPin(reopened)
        assertTrue(device.waitFor(reopened) { device.shownText(it, "Sleep sound volume · 73%") })
        device.screenshot("member-settings-entry")
        scrollTo(reopened, "Bedtime and Wake time")
        device.screenshot("member-schedule")
        scrollTo(reopened, "Night light")
        device.screenshot("member-sleep-options")
        assertEquals(expected, WallSettings(context).memberSettings)
        assertEquals(2, server.pinChecks)
    }

    @Test
    fun wallCornerHoldSurvivesACameraWakeDuringTheHold() {
        val wall = launchDisplay()
        assertTrue(device.waitFor(wall) { device.find(it) { view -> view is WebView } != null })
        // Camera wake launches the Wall even when it is already in front; someone holding a corner is moving.
        val wake = Thread {
            Thread.sleep(2_000)
            context.startActivity(
                Intent(context, WallDisplayActivity::class.java)
                    .setAction(WallDisplayActivity.ACTION_CAMERA_WAKE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.apply { start() }
        assertLocked(openWithCornerHold())
        wake.join()
    }

    @Test
    fun cornerHoldShowsItsProgressAndLiftingHidesIt() {
        val wall = launchDisplay()
        assertTrue(device.waitFor(wall) { device.find(it) { view -> view is WebView } != null })
        // Shorter than the 5 s hold: the cue shows partway, then goes when the finger lifts.
        val hold = Thread { holdCorner(wall, topLeft = false, millis = 3_000) }.apply { start() }
        assertTrue("the cue shows during the hold", device.waitUntil(3_000) { holdCueShown(wall) })
        device.screenshot("corner-hold-cue")
        hold.join()
        assertTrue("lifting hides the cue", device.waitUntil(2_000) { !holdCueShown(wall) })
        assertTrue("a short hold stays on the Wall", device.resumed() === wall)
    }

    private fun holdCueShown(activity: Activity): Boolean {
        var shown = false
        device.instrumentation.runOnMainSync {
            shown = device.shownText(activity.window.decorView, "Keep holding to open Display settings")
        }
        return shown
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
        val wall = launchDisplay()
        assertTrue(device.waitFor(wall) { device.find(it) { view -> view is WebView } != null })
        assertTrue(device.waitUntil(10_000) { CameraWakeStatusBoard.status.state == CameraWakeState.RUNNING })

        val wallSettings = openWithCornerHold()
        assertLocked(wallSettings)
        device.enterAdminPin(wallSettings)
        assertTrue(device.waitFor(wallSettings) { device.shownText(it, "Display mode") })
        assertFalse(device.waitFor(wallSettings, 0) { device.shownText(it, "Bedtime and Wake time") })
        device.screenshot("display-mode-wall")
        val wallHint = "After you switch, hold any corner for 5 seconds to open Display settings."
        val memberHint = "After you switch, hold the top-left corner for 3 seconds to open Display settings."
        assertTrue(device.waitFor(wallSettings, 0) { device.shownText(it, "This device is a Wall display.") })
        assertTrue(
            "Before switching, Member mode explains how to get back into Display settings",
            device.waitFor(wallSettings, 0) { device.shownText(it, memberHint) },
        )
        assertFalse(device.waitFor(wallSettings, 0) { device.shownText(it, wallHint) })
        assertFalse("one direct action, no separate Apply", device.waitFor(wallSettings, 0) { device.shownText(it, "Apply mode") })
        device.screenshot("ga21-member-hold-hint")
        device.clickButton(wallSettings, "Switch to Member display")
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "night-black", cameraWake: true});"""
        chooseMember(wallSettings, "Mia")

        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallDisplayActivity && it !== wall } == true })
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

        assertLocked(openWithCornerHold(member = true))
        device.screenshot("ga21-member-hold-pin")

        device.finishAll()
        val relaunched = device.launch(WallDisplayActivity::class.java)
        assertMemberPage(relaunched, 3)
        val memberSettings = openWithCornerHold(member = true)
        assertLocked(memberSettings)
        device.enterAdminPin(memberSettings)
        assertTrue(device.waitFor(memberSettings) { device.shownText(it, "Display mode") })
        device.screenshot("display-mode-member")
        assertTrue(device.waitFor(memberSettings, 0) { device.shownText(it, "This device is a Member display.") })
        assertTrue(
            "Before switching back, Wall mode explains its own hold",
            device.waitFor(memberSettings, 0) { device.shownText(it, wallHint) },
        )
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: true});"""
        device.clickButton(memberSettings, "Switch to Wall display")

        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallDisplayActivity && it !== relaunched } == true })
        assertTrue(device.waitFor(device.resumed()!!) { device.find(it) { view -> view is WebView } != null })
        assertEquals(DisplayMode.WALL, WallSettings(context).displayMode)
        assertEquals(configuredServer, settings.savedServer)
        assertEquals(31.0, settings.wakeSensitivity, 0.0)
        assertFalse(settings.realOff)
        assertEquals(2, server.pinChecks)
    }

    @Test
    fun instantChangesConfirmTheyWereSaved() {
        val wallSettings = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(wallSettings)
        assertTrue(device.waitFor(wallSettings) { device.shownText(it, "Display mode") })
        assertFalse(device.waitFor(wallSettings, 0) { device.shownText(it, "Saved") })
        scrollTo(wallSettings, "Night mode black screen")
        device.clickButton(wallSettings, if (settings.realOff) "Black overlay (screen stays on, at lowest brightness)" else "Real off (screen turns off)")
        assertTrue("an instant change says it was saved", device.waitFor(wallSettings, 2_000) { device.shownText(it, "Saved") })
        device.screenshot("settings-saved")
        assertTrue("the confirmation goes away by itself", device.waitFor(wallSettings, 5_000) { !device.shownText(it, "Saved") })
        device.finishAll()

        settings.showMember(3)
        val memberSettings = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(memberSettings)
        assertTrue(device.waitFor(memberSettings) { device.shownText(it, "Bedtime and Wake time") })
        toggle(memberSettings, "Night light")
        assertTrue(device.waitFor(memberSettings, 2_000) { device.shownText(it, "Saved") })
    }

    @Test
    fun eachScheduleGroupChoosesItsDays() {
        settings.showMember(3)
        val screen = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })
        assertTrue(dayOn(screen, "Weekdays, Friday"))
        assertFalse(dayOn(screen, "Weekends, Friday"))

        // A day belongs to one group: choosing it for one takes it from the other.
        tapDay(screen, "Weekends, Friday")
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), WallSettings(context).memberSettings.weekendDays)
        assertTrue(dayOn(screen, "Weekends, Friday"))
        assertFalse(dayOn(screen, "Weekdays, Friday"))
        tapDay(screen, "Weekdays, Sunday")
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), WallSettings(context).memberSettings.weekendDays)
        assertFalse(dayOn(screen, "Weekends, Sunday"))
        device.screenshot("schedule-days")
    }

    private fun dayToggle(screen: Activity, description: String) =
        checkNotNull(device.find(screen.window.decorView) { it is CompoundButton && it.contentDescription == description }) {
            description
        } as CompoundButton

    private fun dayOn(screen: Activity, description: String): Boolean {
        var on = false
        device.instrumentation.runOnMainSync { on = dayToggle(screen, description).isChecked }
        return on
    }

    private fun tapDay(screen: Activity, description: String) =
        device.instrumentation.runOnMainSync { dayToggle(screen, description).performClick() }

    @Test
    fun memberCornerHoldOpensSettingsWhileThePageIsLoading() {
        settings.showMember(3)
        val pending = CountDownLatch(1)
        server.memberPageResponseGate = pending
        try {
            val member = launchDisplay()
            assertTrue(
                "GoCasa has a pending Member page request",
                server.memberPageRequested.await(10, TimeUnit.SECONDS),
            )
            assertTrue(device.waitFor(member) { device.shownText(it, "Loading Member page…") })
            assertLocked(openWithCornerHold(member = true))
        } finally {
            pending.countDown()
        }
    }

    @Test
    fun memberOutageOffersChangeServerOnlyBehindTheCornerHold() {
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        settings.showMember(3)
        val member = launchDisplay()
        assertMemberPage(member, 3)

        // While GoCasa answers, the PIN decides and there is no way around it.
        val reachable = openWithCornerHold(member = true)
        assertLocked(reachable)
        assertTrue(device.waitFor(reachable) { device.shownText(it, "PIN for Sam") })
        assertFalse(device.waitFor(reachable, 0) { device.shownText(it, "Change server") })
        device.clickButton(reachable, "Back to display")
        assertTrue(device.waitUntil(5_000) { reachable.isDestroyed && device.resumed() === member })

        server.down = true
        assertTrue("recovery appears without leaving the Member display",
            device.waitFor(member) { device.shownText(it, "GoCasa disconnected · retrying") })
        assertMemberPage(member, 3)
        assertFalse("anyone at the display can't change the server",
            device.waitFor(member, 0) { device.shownText(it, "Change server") })
        device.screenshot("member-server-recovery")

        // A PIN can't be checked during the outage, so the corner hold is the gate.
        val pin = openWithCornerHold(member = true)
        assertLocked(pin)
        assertTrue(device.waitFor(pin) { device.shownText(it, "Couldn’t check with GoCasa. Try again when it’s reachable.") })
        device.screenshot("member-settings-unreachable")
        device.clickButton(pin, "Change server")
        assertTrue(device.waitForResumed(ServerPickerActivity::class.java, 5_000) != null)
        assertEquals(0, server.pinChecks)
    }

    @Test
    fun settingsOpenedWithoutTheCornerHoldNeverOfferChangeServer() {
        server.down = true
        // The Wall's update badge opens Display settings this way, with no corner hold.
        val settingsScreen = device.launch(DisplaySettingsActivity::class.java)
        assertLocked(settingsScreen)
        assertTrue(device.waitFor(settingsScreen) {
            device.shownText(it, "Couldn’t check with GoCasa. Try again when it’s reachable.")
        })
        assertFalse(device.waitFor(settingsScreen, 0) { device.shownText(it, "Change server") })
    }

    @Test
    fun recoveryStaysAvailableWhenThePageFailsButHealthStillAnswers() {
        settings.showMember(3)
        val member = launchDisplay()
        assertMemberPage(member, 3)
        server.memberPageDown = true
        device.instrumentation.runOnMainSync {
            val web = device.find(member.window.decorView) { it is WebView && it.isShown } as WebView
            web.reload()
        }
        assertTrue(device.waitFor(member) { device.shownText(it, "GoCasa disconnected · retrying") })
        assertTrue(device.waitUntil(15_000) { server.memberPageFailures >= 2 })
        assertTrue(device.waitFor(member) { device.shownText(it, "GoCasa disconnected · retrying") })
        assertFalse(device.waitFor(member, 0) { device.shownText(it, "Change server") })

        server.memberPageDown = false
        assertMemberPage(member, 3)
        assertFalse(device.waitFor(member, 0) { device.shownText(it, "GoCasa disconnected · retrying") })
    }

    @Test
    fun inactiveMemberCanBeReplacedOnlyAfterAnAdminPin() {
        settings.showMember(3)
        val member = launchDisplay()
        assertMemberPage(member, 3)
        server.miaAvailable = false
        assertTrue(device.waitFor(member) {
            device.shownText(it, "This Member page isn't available. Ask an Admin to choose another Member. An Admin PIN is required.")
        })
        device.screenshot("member-unavailable")
        val pin = openWithCornerHold(member = true)
        assertLocked(pin)
        device.clickButton(pin, "Back to display")
        assertTrue(device.waitUntil(5_000) { pin.isDestroyed && device.resumed() === member })
        device.clickButton(member, "Choose another Member")
        val screen = device.waitForResumed(DisplaySettingsActivity::class.java)!!
        assertLocked(screen)
        device.enterAdminPin(screen)
        device.clickButton(screen, "Choose Member")
        chooseMember(screen, "Sam", missing = "Mia")
        assertTrue(device.waitUntil(10_000) { device.resumed()?.let { it is WallDisplayActivity && it !== member } == true })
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

    private fun launchDisplay(): WallDisplayActivity {
        device.holdHomeRole()
        return device.launch(WallDisplayActivity::class.java)
    }

    private fun openWithCornerHold(member: Boolean = false): Activity {
        val display = checkNotNull(device.resumed())
        holdCorner(display, topLeft = member, millis = if (member) 3600 else 5600)
        return checkNotNull(device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)) {
            "Display settings did not open after the corner hold"
        }
    }

    private fun holdCorner(display: Activity, topLeft: Boolean, millis: Int, verticalInset: Int = display.dp(40)) {
        assertTrue(device.waitFor(display) { it.hasWindowFocus() })
        device.instrumentation.waitForIdleSync()
        var x = 0
        var y = 0
        device.instrumentation.runOnMainSync {
            val root = display.window.decorView
            // Stay inside the app's corner while avoiding Android's edge gestures.
            val inset = display.dp(40)
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            x = location[0] + if (topLeft) inset else root.width - inset
            y = location[1] + if (topLeft) verticalInset else root.height - verticalInset
        }
        device.shell("input swipe $x $y $x $y $millis")
    }

    private fun toggle(screen: Activity, label: String) {
        device.instrumentation.runOnMainSync {
            val control = device.find(screen.window.decorView) {
                it is Switch && (it.text.toString() == label || it.contentDescription?.toString() == label)
            } as Switch
            control.performClick()
        }
    }

    private fun changeTime(screen: Activity, label: String, hour: Int, minute: Int) {
        device.instrumentation.runOnMainSync {
            val control = checkNotNull(device.find(screen.window.decorView) {
                it.contentDescription?.toString()?.startsWith("$label · ") == true
            })
            control.performClick()
        }
        assertTrue(pickerNode("android:id/toggle_mode").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        // These edits stay in the same AM/PM period as the initial settings.
        val inputHour = if (DateFormat.is24HourFormat(screen)) hour else ((hour + 11) % 12) + 1
        setPickerText("android:id/input_hour", inputHour.toString())
        setPickerText("android:id/input_minute", minute.toString().padStart(2, '0'))
        assertTrue(pickerNode("android:id/button1").performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun setPickerText(id: String, value: String) {
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        assertTrue(pickerNode(id).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments))
    }

    private fun pickerNode(id: String): AccessibilityNodeInfo {
        val automation = device.instrumentation.uiAutomation
        var node: AccessibilityNodeInfo? = null
        assertTrue("Picker control $id is available", device.waitUntil(5_000) {
            node = automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
            node != null
        })
        return checkNotNull(node)
    }

    private fun scrollTo(screen: Activity, label: String) {
        device.instrumentation.runOnMainSync {
            val scroll = device.find(screen.window.decorView) { it is ScrollView } as ScrollView
            val labelView = checkNotNull(device.find(scroll) { it is TextView && it.text.toString() == label })
            scroll.scrollTo(0, (labelView.top - screen.dp(12)).coerceAtLeast(0))
        }
    }

    private fun assertLocked(activity: Activity) {
        assertTrue(device.waitFor(activity) { device.shownText(it, "Enter an Admin PIN to open Display settings.") })
        assertFalse(device.waitFor(activity, 0) { device.shownText(it, "Display mode") })
        assertFalse(device.waitFor(activity, 0) { device.shownText(it, "Bedtime and Wake time") })
    }
}
