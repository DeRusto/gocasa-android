package io.github.derusto.gocasa.display

import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DeviceSetup
import io.github.derusto.gocasa.display.setup.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.ArrayDeque
import java.util.TimeZone
import java.util.concurrent.Executor

class MemberNightDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private lateinit var server: FakeGoCasa
    private var animatorScale: String? = null
    private var leaveWakeForProcessRestartCheck = false

    @Before
    fun setUp() {
        animatorScale = device.shell("settings get global animator_duration_scale").trim().takeIf { it.isNotEmpty() && it != "null" }
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "Member display fixture")
        server.pageScript = """
            document.body.style.cssText = "background: #fff; color: #222; font: 24px sans-serif";
            const bedtime = document.createElement("button");
            bedtime.textContent = "Bedtime";
            bedtime.onclick = () => window.gocasaDisplay.send({type: "startBedtime"});
            document.body.append(bedtime);
        """.trimIndent()
        settings.setupFinished = true
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        settings.memberSettings = daytimeSchedule()
        settings.showMember(3)
        device.holdHomeRole()
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.shell("wm dismiss-keyguard")
    }

    @After
    fun cleanUp() {
        SunriseMarkerWrites.restoreDefault()
        if (animatorScale == null) {
            device.shell("settings delete global animator_duration_scale")
        } else {
            device.shell("settings put global animator_duration_scale $animatorScale")
        }
        device.shell("input keyevent KEYCODE_WAKEUP")
        if (leaveWakeForProcessRestartCheck) {
            server.close()
            return
        }
        settings.displayMode = DisplayMode.WALL
        device.finishAll()
        server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun bridgeBedtimeUsesLowestBrightnessAndNeedsCurrentAdminPinToEnd() {
        val display = launchWithMemberPage()
        bedtimeFromPage(display)
        assertTrue(device.shownText(display.window.decorView, context.getString(R.string.member_night_brighten)))
        assertEquals(0f, brightness(display), 0f)
        val dim = clockColor(display)
        device.screenshot("ga27-night-dim")
        val nightClock = device.find(display.window.decorView) {
            it is TextView && it.text.toString().contains(":")
        } as TextView
        assertFullyVisible(display, nightClock.text.toString())
        assertTrue("Night clock text was unexpectedly short: ${nightClock.text}", nightClock.text.toString().length >= 5)
        if (device.canCheckLandscapePinPadFit()) {
            val minClockSizeDp = if (display.resources.configuration.screenHeightDp >= 360) 100f else 72f
            assertTrue(
                "Night clock should fill the available landscape height (${display.resources.configuration.screenHeightDp}dp)",
                nightClock.textSize / display.resources.displayMetrics.density >= minClockSizeDp,
            )
        }
        assertTrue(
            "Clock '${nightClock.text}' measures ${nightClock.paint.measureText(nightClock.text.toString())}px " +
                "at ${nightClock.textSize}px in ${nightClock.width}px",
            nightClock.paint.measureText(nightClock.text.toString()) <= nightClock.width,
        )
        assertTrue(
            "Night clock view is ${nightClock.width}x${nightClock.height} at ${nightClock.textSize}px; " +
                "layout=${nightClock.layoutParams.height}, parent=${(nightClock.parent as View).width}x${(nightClock.parent as View).height}",
            nightClock.height >= nightClock.textSize,
        )
        val endButton = device.find(display.window.decorView) {
            it is Button && it.text.toString() == context.getString(R.string.member_end_night)
        } as Button
        val buttonPosition = IntArray(2).also(endButton::getLocationOnScreen)
        assertTrue("End Night should be inset from the bottom edge", display.window.decorView.height - buttonPosition[1] - endButton.height >= context.dp(20))

        tapCenter(display)
        assertTrue(device.waitUntil(3_000) { clockColor(display) != dim })
        assertEquals(0f, brightness(display), 0f)
        device.screenshot("ga27-night-bright")
        assertTrue(device.waitUntil(12_000) { clockColor(display) == dim })

        openEndNight(display)
        submitPin("0000")
        assertTrue(waitForNode("That PIN didn’t match. Try again."))
        assertEquals(1, server.pinChecks)
        server.down = true
        submitPin("0042")
        assertTrue(waitForNode("Couldn’t check with GoCasa. Try again when it’s reachable."))
        assertEquals(MemberScreen.NIGHT, settings.resolveMemberNight(Instant.now()).screen)
        server.down = false
        submitPin("0042")
        assertTrue(device.waitFor(display) { !device.shownText(it, "End Night screen") })
        assertEquals(2, server.pinChecks)
        assertEquals(1f, brightness(display), 0f)
        assertMemberPage(display)

        device.finishAll()
        val reopened = device.launch(WallActivity::class.java)
        assertMemberPage(reopened)
        assertEquals(MemberScreen.DAY, settings.resolveMemberNight(Instant.now()).screen)
    }

    @Test
    fun landscapeEndNightPinPadKeepsAllControlsVisibleWhenAnAdminIsBlocked() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && device.canCheckLandscapePinPadFit())
        val display = launchWithMemberPage()
        bedtimeFromPage(display)
        openEndNight(display)
        server.pinResult = "blocked"
        submitPin("0042")
        val blocked = context.getString(R.string.admin_pin_blocked)
        assertTrue(waitForNode(blocked))
        assertTrue(device.waitUntil(5_000) {
            node("1", button = true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        })

        val prompt = context.getString(R.string.member_end_night_pin)
        device.assertPinPadFits("End Night screen", blocked) {
            WindowInspector.getGlobalWindowViews().firstOrNull { device.shownText(it, prompt) }
        }
    }

    @Test
    fun savedBedtimeStartsNightAndEditedSilentWakeWorksOffline() {
        val display = launchWithMemberPage()
        val bedtime = nextMinuteSoon()
        val daytime = settings.memberSettings.weekday
        scheduleBoth(daytime.copy(bedtime = bedtime))
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "End Night screen") })
        assertEquals(0f, brightness(display), 0f)

        val originalWake = alarms.nextAlarmClock.triggerTime
        val wake = nextMinuteSoon()
        scheduleBoth(MemberSchedule(bedtime = bedtime, wakeTime = wake, alarm = false))
        val expected = MemberNightSchedule(settings.memberSettings, ZoneId.systemDefault())
            .next(Instant.now(), MemberScreen.WAKE).toEpochMilli()
        assertNotEquals(originalWake, expected)
        assertEquals(expected, alarms.nextAlarmClock.triggerTime)
        server.down = true
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        assertTrue(device.shownText(display.window.decorView, "Tap anywhere to return to your page"))
        assertEquals(1f, brightness(display), 0f)
        val greeting = checkNotNull(device.find(display.window.decorView) {
            it is TextView && it.text.toString() == "Good morning!"
        }) as TextView
        val greetingBounds = Rect()
        var greetingVisible = false
        device.instrumentation.runOnMainSync {
            greetingVisible = greeting.getGlobalVisibleRect(greetingBounds) && greeting.height > 0
            Log.i("GA27WakeLayout", "Good morning bounds=$greetingBounds view=${greeting.width}x${greeting.height} textSize=${greeting.textSize}")
        }
        assertTrue("Good morning message should be fully on screen", greetingVisible)
        assertFullyVisible(display, "Good morning!")
        assertFullyVisible(display, "Tap anywhere to return to your page")
        val sunrise = checkNotNull(device.find(display.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        assertTrue(device.waitUntil(5_000) {
            var settled = false
            device.instrumentation.runOnMainSync { settled = !sunrise.isRising && sunrise.riseProgress == 1f }
            settled
        })
        device.screenshot("ga27-wake", expectedBackground = 0xFF226345.toInt())
        tapCenter(display)
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
        assertTrue(device.waitFor(display) { device.shownText(it, "GoCasa disconnected · retrying") })
        device.screenshot("ga17-member-offline")
        assertEquals(MemberScreen.DAY, settings.resolveMemberNight(Instant.now()).screen)
    }

    @Test
    fun sunrisePlaysOnceWithAlarmAndTapAnywhereStillDismissesIt() {
        device.shell("settings put global animator_duration_scale 1")
        val wake = nextMinuteSoon()
        val night = MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake, alarm = true)
        scheduleBoth(night)
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        val recording = Thread { device.shell("screenrecord --time-limit 90 /sdcard/ga27-sunrise.mp4") }
        val recordingStarted = SystemClock.elapsedRealtime()
        recording.start()
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        val wakeAtSecond = (SystemClock.elapsedRealtime() - recordingStarted) / 1_000f
        Log.i("GA27Sunrise", "Wake appeared at ${wakeAtSecond}s in the device recording")
        val awake = checkNotNull(device.waitForResumed(WallActivity::class.java))
        assertTrue(device.waitFor(awake) { device.shownText(it, "Tap anywhere to stop alarm") })
        assertFullyVisible(awake, "Good morning!")
        assertFullyVisible(awake, "Tap anywhere to stop alarm")
        val wakeAt = settings.resolveMemberNight(Instant.now()).startedAt
        assertTrue("The one-shot marker should be durable before sunrise motion starts", device.waitUntil(5_000) {
            WallSettings(context).sunriseShownAt == wakeAt
        })

        val sun = checkNotNull(device.find(awake.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        fun progressOnMain(): Pair<Boolean, Float> {
            var result = false to 0f
            device.instrumentation.runOnMainSync { result = sun.isRising to sun.riseProgress }
            return result
        }
        assertTrue("Sunrise should start moving on Wake", device.waitUntil(3_000) { progressOnMain().first })
        val wallPreferences = device.shell("run-as ${context.packageName} cat shared_prefs/wall.xml")
        assertTrue(
            "The sunrise marker should be written to disk before the animation begins",
            wallPreferences.contains("<long name=\"sunriseShownAt\" value=\"${wakeAt.toEpochMilli()}\""),
        )
        val startingProgress = progressOnMain().second
        Thread.sleep(500)
        assertTrue("Sun should rise smoothly instead of appearing at its final position", progressOnMain().second > startingProgress)

        Thread.sleep(3_500)
        assertEquals("Sun should rest in its risen position", 1f, progressOnMain().second, 0.001f)
        assertFalse("Sunrise should play once", progressOnMain().first)
        device.screenshot("ga27-alarm", expectedBackground = 0xFF226345.toInt())

        device.instrumentation.runOnMainSync { awake.recreate() }
        assertTrue("Activity recreation should produce a new instance", device.waitUntil(10_000) {
            device.resumed()?.let { it is WallActivity && it !== awake } == true
        })
        val recreated = checkNotNull(device.waitForResumed(WallActivity::class.java))
        assertTrue(device.waitFor(recreated) { device.shownText(it, "Tap anywhere to stop alarm") })
        val restoredSun = checkNotNull(device.find(recreated.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        var restoredState = false to 0f
        device.instrumentation.runOnMainSync { restoredState = restoredSun.isRising to restoredSun.riseProgress }
        assertFalse("Recreating the activity must not replay the same Wake", restoredState.first)
        assertEquals(1f, restoredState.second, 0.001f)
        device.finishAll()
        val relaunched = launchWithMemberPage()
        assertTrue(device.waitFor(relaunched) { device.shownText(it, "Tap anywhere to stop alarm") })
        val persistedSun = checkNotNull(device.find(relaunched.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        var persistedState = false to 0f
        device.instrumentation.runOnMainSync { persistedState = persistedSun.isRising to persistedSun.riseProgress }
        assertFalse("A fresh Activity must not replay an already shown Wake", persistedState.first)
        assertEquals(1f, persistedState.second, 0.001f)
        tapCenter(relaunched)
        assertTrue(device.waitFor(relaunched) { !device.shownText(it, "Good morning!") })
        recording.join(95_000)
        assertTrue("Sunrise screen recording should finish", !recording.isAlive)
    }

    @Test
    fun prepareWakeForProcessRestartCheck() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("prepareWakeRestartProof") == "true")
        device.shell("settings put global animator_duration_scale 1")
        val wake = nextMinuteSoon()
        scheduleBoth(MemberSchedule(wakeTime = wake, alarm = false))
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        val awake = checkNotNull(device.waitForResumed(WallActivity::class.java))
        val sun = checkNotNull(device.find(awake.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        assertTrue("The sunrise should be moving before the process restart check", device.waitUntil(5_000) {
            var moving = false
            device.instrumentation.runOnMainSync { moving = sun.isRising && sun.riseProgress > 0f }
            moving
        })
        val wakeAt = settings.resolveMemberNight(Instant.now()).startedAt
        assertEquals(wakeAt, settings.sunriseShownAt)
        val wallPreferences = device.shell("run-as ${context.packageName} cat shared_prefs/wall.xml")
        assertTrue(
            "The exact Wake marker should be durable at the first moving frame",
            wallPreferences.contains("<long name=\"sunriseShownAt\" value=\"${wakeAt.toEpochMilli()}\""),
        )
        leaveWakeForProcessRestartCheck = true
    }

    @Test
    fun sunriseWaitsForDurableWriteBeforeAnimating() {
        val queuedWriter = QueuedExecutor()
        SunriseMarkerWrites.executor = queuedWriter
        val wake = nextMinuteSoon()
        scheduleBoth(MemberSchedule(wakeTime = wake, alarm = false))
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        val awake = checkNotNull(device.waitForResumed(WallActivity::class.java))
        val sun = checkNotNull(device.find(awake.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        assertTrue("The Wake screen should hold the sun below the horizon while storage is blocked", device.waitUntil(5_000) {
            var waiting = false
            device.instrumentation.runOnMainSync { waiting = !sun.isRising && sun.riseProgress == 0f }
            waiting
        })
        val wakeAt = settings.resolveMemberNight(Instant.now()).startedAt
        val beforeWrite = device.shell("run-as ${context.packageName} cat shared_prefs/wall.xml")
        assertFalse("The blocked write must not already be on disk", beforeWrite.contains("${wakeAt.toEpochMilli()}"))
        assertEquals(1, queuedWriter.size)

        queuedWriter.runAll()
        assertTrue("Motion should begin after the marker write succeeds", device.waitUntil(3_000) {
            var moving = false
            device.instrumentation.runOnMainSync { moving = sun.isRising && sun.riseProgress > 0f }
            moving
        })
        val afterWrite = device.shell("run-as ${context.packageName} cat shared_prefs/wall.xml")
        assertTrue(afterWrite.contains("<long name=\"sunriseShownAt\" value=\"${wakeAt.toEpochMilli()}\""))
    }

    @Test
    fun dismissingWakeDuringSunriseStopsAnimation() {
        device.shell("settings put global animator_duration_scale 1")
        val wake = nextMinuteSoon()
        scheduleBoth(MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake, alarm = false))
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        val sun = checkNotNull(device.find(display.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        assertTrue(device.waitFor(display, 3_000) { sun.isRising })
        tapCenter(display)
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
        var risingAfterDismissal = true
        var progressAfterDismissal = 0f
        device.instrumentation.runOnMainSync {
            risingAfterDismissal = sun.isRising
            progressAfterDismissal = sun.riseProgress
        }
        assertFalse("Dismissing Wake must stop the sunrise animator", risingAfterDismissal)
        assertEquals("Dismissal should release the animation in its resting state", 1f, progressAfterDismissal, 0.001f)
    }

    @Test
    fun disabledSystemAnimationsShowTheRisenSunImmediately() {
        device.shell("settings put global animator_duration_scale 0")
        val wake = nextMinuteSoon()
        scheduleBoth(MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake, alarm = false))
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
        val sun = checkNotNull(device.find(display.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        var state = true to 0f
        device.instrumentation.runOnMainSync { state = sun.isRising to sun.riseProgress }
        assertFalse("Disabled system animations should not start a ValueAnimator", state.first)
        assertEquals("Reduced motion should show the resting sun", 1f, state.second, 0.001f)
        assertTrue(device.shownText(display.window.decorView, "Tap anywhere to return to your page"))
        tapCenter(display)
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
    }

    @Test
    fun bedtimeWakesADisplayPutToSleepByThePowerKey() {
        // The Echo Show's mic-mute button sends KEY_POWER, the same key as this.
        val display = launchWithMemberPage()
        scheduleBoth(settings.memberSettings.weekday.copy(bedtime = nextMinuteSoon()))
        device.shell("input keyevent KEYCODE_POWER")
        assertTrue(device.waitUntil(5_000) { !power.isInteractive })

        assertTrue("Bedtime must turn the screen back on", device.waitUntil(80_000) { power.isInteractive })
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        assertEquals(0f, brightness(display), 0f)
        Log.i(HARDWARE_CHECK, "Bedtime turned the screen back on after the power key, at the lowest brightness")
    }

    @Test
    fun noNightLightUsesDeviceAdminAndSilentAlarmWakesAnOffDisplay() {
        assumeTrue("Grant the debug app device admin to verify actual lockNow()", DeviceSetup.isDeviceAdmin(context))
        val display = launchWithMemberPage()
        device.instrumentation.runOnMainSync {
            settings.memberSettings = settings.memberSettings.copy(nightLight = false)
        }
        bedtimeFromPage(display, withNightLight = false)
        assertTrue("Device should become noninteractive after lockNow()", device.waitUntil(10_000) { !power.isInteractive })
        Log.i(HARDWARE_CHECK, "Bedtime: power.isInteractive=false after device-admin lock")
        val wake = nextMinuteSoon()
        device.instrumentation.runOnMainSync {
            val day = settings.memberSettings.weekday.copy(wakeTime = wake)
            settings.memberSettings = MemberSettings(weekday = day, weekend = day, nightLight = false)
        }
        server.down = true
        assertTrue("Silent Wake time should light the screen", device.waitUntil(80_000) { power.isInteractive })
        val awake = checkNotNull(device.waitForResumed(WallActivity::class.java))
        assertTrue(device.waitFor(awake) { device.shownText(it, "Good morning!") })
        assertEquals(1f, brightness(awake), 0f)
        device.screenshot("ga17-wake-after-lock", expectedBackground = 0xFF226345.toInt())
        Log.i(HARDWARE_CHECK, "Silent Wake time: power.isInteractive=true and Good morning reached the display")
        tapCenter(awake)
        assertTrue(device.waitFor(awake) { !device.shownText(it, "Good morning!") })
    }

    @Test
    fun bootAndTimezoneEventsReplaceAlarmAndWallModeCancelsIt() {
        device.instrumentation.runOnMainSync {
            val originalZone = TimeZone.getDefault()
            try {
                TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
                val receiver = MemberAlarmReceiver()
                receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
                val utcWake = alarms.nextAlarmClock.triggerTime

                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"))
                receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
                val expected = MemberNightSchedule(settings.memberSettings, ZoneId.systemDefault())
                    .next(Instant.now(), MemberScreen.WAKE).toEpochMilli()
                assertNotEquals(utcWake, expected)
                assertEquals(expected, alarms.nextAlarmClock.triggerTime)

                settings.displayMode = DisplayMode.WALL
                assertNotEquals(expected, alarms.nextAlarmClock?.triggerTime)
            } finally {
                TimeZone.setDefault(originalZone)
            }
        }
    }

    @Test
    fun timezoneChangeIntoWakeWindowWakesADisplayPutToSleepByThePowerKey() {
        val originalZone = TimeZone.getDefault()
        val receiver = MemberAlarmReceiver()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val wake = LocalTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(55)
            scheduleBoth(MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake))
            val display = device.launch(WallActivity::class.java)
            assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
            device.shell("input keyevent KEYCODE_SLEEP")
            assertTrue(device.waitUntil(5_000) { !power.isInteractive })
            assertEquals(null, settings.lockedNightAt)

            device.instrumentation.runOnMainSync {
                TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-1"))
                receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
            }
            assertTrue(device.waitUntil(5_000) { power.isInteractive })
            assertTrue(device.waitFor(display) { device.shownText(it, "Good morning!") })
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    private fun launchWithMemberPage(): WallActivity = device.launch(WallActivity::class.java).also(::assertMemberPage)

    private fun assertMemberPage(activity: Activity) {
        assertTrue(device.waitFor(activity) { webView(it)?.isShown == true && webView(it)?.url?.endsWith("/members/3") == true })
    }

    private fun assertFullyVisible(activity: Activity, text: String) {
        var visible = false
        device.instrumentation.runOnMainSync {
            val view = device.find(activity.window.decorView) { it is TextView && it.text.toString() == text }
            val bounds = android.graphics.Rect()
            visible = view != null && view.getGlobalVisibleRect(bounds) && bounds.width() == view.width && bounds.height() == view.height
        }
        assertTrue("$text should be entirely visible on screen", visible)
    }

    private fun bedtimeFromPage(activity: Activity, withNightLight: Boolean = true) {
        device.instrumentation.runOnMainSync {
            webView(activity.window.decorView)!!.evaluateJavascript(
                """document.querySelector("button").click()""", null,
            )
        }
        if (withNightLight) assertTrue(device.waitFor(activity) { device.shownText(it, "End Night screen") })
    }

    private fun webView(root: View) = device.find(root) { it is WebView } as WebView?

    private fun nextMinuteSoon(): LocalTime {
        return LocalTime.now().plusSeconds(15).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
    }

    private fun scheduleBoth(schedule: MemberSchedule) {
        device.instrumentation.runOnMainSync {
            settings.memberSettings = MemberSettings(weekday = schedule, weekend = schedule)
        }
    }

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        val size: Int get() = synchronized(tasks) { tasks.size }

        override fun execute(command: Runnable) {
            synchronized(tasks) { tasks.addLast(command) }
        }

        fun runAll() {
            while (true) {
                val next = synchronized(tasks) { tasks.pollFirst() } ?: return
                next.run()
            }
        }
    }

    private fun openEndNight(activity: Activity) {
        device.clickButton(activity, "End Night screen")
        assertTrue(waitForNode("Enter an Admin PIN to end the Night screen early."))
    }

    private fun submitPin(pin: String) {
        (pin.map(Char::toString) + "End Night screen").forEach { label ->
            assertTrue(device.waitUntil(5_000) {
                node(label, button = true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            })
        }
    }

    private fun waitForNode(label: String) = device.waitUntil(5_000) { node(label) != null }

    private fun node(label: String, button: Boolean = false): AccessibilityNodeInfo? =
        device.instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)?.firstOrNull {
            it.text?.toString()?.equals(label, ignoreCase = true) == true &&
                (!button || it.className == "android.widget.Button" && it.isEnabled)
        }

    private fun brightness(activity: Activity): Float {
        var result = -1f
        device.instrumentation.runOnMainSync { result = activity.window.attributes.screenBrightness }
        return result
    }

    private fun clockColor(activity: Activity): Int {
        var result = CLOCK_COLOR_MISSING
        device.instrumentation.runOnMainSync {
            val clock = device.find(activity.window.decorView) { it is TextView && it.text.toString().contains(":") } as TextView?
            if (clock != null) result = clock.currentTextColor
        }
        assertNotEquals(CLOCK_COLOR_MISSING, result)
        return result
    }

    private fun tapCenter(activity: Activity) {
        val root = activity.window.decorView
        device.shell("input tap ${root.width / 2} ${root.height / 2}")
    }

    private companion object {
        const val CLOCK_COLOR_MISSING = 0
        const val HARDWARE_CHECK = "GA17HardwareTest"
    }
}
