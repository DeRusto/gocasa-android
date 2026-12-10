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
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DeviceSetup
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.TimeZone

class MemberNightDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private lateinit var server: FakeGoCasa
    private var animatorScale: String? = null
    private var fontScale: String? = null

    @Before
    fun setUp() {
        animatorScale = device.shell("settings get global animator_duration_scale").trim().takeIf { it.isNotEmpty() && it != "null" }
        fontScale = device.shell("settings get system font_scale").trim().takeIf { it.isNotEmpty() && it != "null" }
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
        if (animatorScale == null) {
            device.shell("settings delete global animator_duration_scale")
        } else {
            device.shell("settings put global animator_duration_scale $animatorScale")
        }
        if (fontScale == null) {
            device.shell("settings delete system font_scale")
        } else {
            device.shell("settings put system font_scale $fontScale")
        }
        device.shell("input keyevent KEYCODE_WAKEUP")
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
        assertEquals(0xFFBD824A.toInt(), dim)
        device.screenshot("ga27-night-dim")
        val nightClock = device.find(display.window.decorView) { it.id == R.id.member_night_clock } as TextView
        assertViewFullyVisible(nightClock, "Night clock")
        val clockWidthFraction = nightClock.paint.measureText(nightClock.text.toString()) / nightClock.width
        assertTrue("The formatted Night clock should fill most of its width", clockWidthFraction >= 0.38f)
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
        assertEquals(0xFFFFCF89.toInt(), clockColor(display))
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
        assertNull("End Night never offers Change server", node("Change server", button = true))
        assertEquals(MemberScreen.NIGHT, settings.resolveMemberNight(Instant.now()).screen)
        server.down = false
        submitPin("0042")
        assertTrue(device.waitFor(display) { !device.shownText(it, "End Night screen") })
        assertEquals(2, server.pinChecks)
        assertEquals(1f, brightness(display), 0f)
        assertMemberPage(display)

        device.finishAll()
        val reopened = device.launch(WallDisplayActivity::class.java)
        assertMemberPage(reopened)
        assertEquals(MemberScreen.DAY, settings.resolveMemberNight(Instant.now()).screen)
    }

    @Test
    fun landscapeEndNightPinPadKeepsAllControlsVisibleWhenAnAdminIsBlocked() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && device.canCheckLandscapePinPadFit())
        server.secondAdmin = true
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
        device.shell("settings put global animator_duration_scale 1")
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
        assertTrue("Rays should shimmer once the sun has risen", device.waitUntil(2_000) {
            var shimmering = false
            device.instrumentation.runOnMainSync { shimmering = sunrise.isShimmering }
            shimmering
        })
        device.screenshot("ga27-wake", expectedBackground = 0xFF226345.toInt())
        tapCenter(display)
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
        assertTrue(device.waitFor(display) { device.shownText(it, "GoCasa disconnected · retrying") })
        device.screenshot("ga17-member-offline")
        assertEquals(MemberScreen.DAY, settings.resolveMemberNight(Instant.now()).screen)
    }

    @Test
    fun goodMorningTextGrowsWithTheFontScaleAndStaysOnScreen() {
        // Wake time a minute ago: the display opens on Good morning.
        val now = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        scheduleBoth(MemberSchedule(bedtime = now.minusHours(2), wakeTime = now.minusMinutes(1)))
        val cue = "Tap anywhere to return to your page"
        val cueSizes = listOf("1.0", "1.3", "2.0").map { scale ->
            device.shell("settings put system font_scale $scale")
            device.finishAll()
            val display = device.launch(WallDisplayActivity::class.java)
            assertTrue(device.waitFor(display) { device.shownText(it, "Good morning!") && device.shownText(it, cue) })
            device.instrumentation.waitForIdleSync()
            Thread.sleep(500)
            assertFullyVisible(display, "Good morning!")
            assertFullyVisible(display, cue)
            device.screenshot("good-morning-font-$scale", expectedBackground = 0xFF226345.toInt())
            var size = 0f
            device.instrumentation.runOnMainSync {
                size = (device.find(display.window.decorView) { it is TextView && it.text.toString() == cue } as TextView).textSize
            }
            size
        }
        assertTrue("the cue grows from 1x to 1.3x: $cueSizes", cueSizes[1] > cueSizes[0])
        assertTrue("and again to 2x: $cueSizes", cueSizes[2] > cueSizes[1])
    }

    @Test
    fun sunrisePlaysOnWakeWithAlarmAndTapAnywhereStillDismissesIt() {
        device.shell("settings put global animator_duration_scale 1")
        device.shell("settings put system font_scale 2")
        val wake = nextMinuteSoon()
        val night = MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake, alarm = true)
        scheduleBoth(night)
        val display = launchWithMemberPage()
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        val recordingFile = "/sdcard/ga27-sunrise-${SystemClock.elapsedRealtime()}.mp4"
        val recording = Thread { device.shell("screenrecord --time-limit 90 $recordingFile") }
        var recordingPid: Int? = null
        fun findRecordingPid() = device.shell("ps -A -o PID,ARGS")
            .lineSequence().firstOrNull { recordingFile in it }
            ?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
        try {
            recording.start()
            Log.i("GA27Sunrise", "Recording sunrise to $recordingFile")
            assertTrue("The sunrise screen recording should start", device.waitUntil(5_000) {
                recordingPid = findRecordingPid()
                recordingPid != null
            })
            val recordingStarted = SystemClock.elapsedRealtime()
            assertTrue(device.waitFor(display, 80_000) { device.shownText(it, "Good morning!") })
            val wakeAtSecond = (SystemClock.elapsedRealtime() - recordingStarted) / 1_000f
            Log.i("GA27Sunrise", "Wake appeared at ${wakeAtSecond}s in the device recording")
            val awake = checkNotNull(device.waitForResumed(WallDisplayActivity::class.java))
            assertTrue(device.waitFor(awake) { device.shownText(it, "Tap anywhere to stop alarm") })
            assertFullyVisible(awake, "Good morning!")
            assertFullyVisible(awake, "Tap anywhere to stop alarm")
            assertEquals(1, (device.find(awake.window.decorView) { it is TextView && it.text.toString() == "Good morning!" } as TextView).lineCount)
            assertEquals(1, (device.find(awake.window.decorView) { it is TextView && it.text.toString() == "Tap anywhere to stop alarm" } as TextView).lineCount)
            val sun = checkNotNull(device.find(awake.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
            assertTrue("The sun should retain space at 2x system font scale", sun.height > 0)
            device.screenshot("ga27-wake-large-system-font", expectedBackground = 0xFF226345.toInt())
            fun progressOnMain(): Pair<Boolean, Float> {
                var result = false to 0f
                device.instrumentation.runOnMainSync { result = sun.isRising to sun.riseProgress }
                return result
            }
            assertTrue("Sunrise should start moving on Wake", device.waitUntil(3_000) { progressOnMain().first })
            val startingProgress = progressOnMain().second
            Thread.sleep(500)
            assertTrue("Sun should rise smoothly instead of appearing at its final position", progressOnMain().second > startingProgress)
            assertTrue(device.waitUntil(5_000) { progressOnMain().second == 1f && !progressOnMain().first })
            device.screenshot("ga27-alarm", expectedBackground = 0xFF226345.toInt())
            device.instrumentation.runOnMainSync { awake.recreate() }
            assertTrue("Activity recreation should produce a new instance", device.waitUntil(10_000) {
                device.resumed()?.let { it is WallDisplayActivity && it !== awake } == true
            })
            val recreated = checkNotNull(device.waitForResumed(WallDisplayActivity::class.java))
            assertTrue(device.waitFor(recreated) { device.shownText(it, "Tap anywhere to stop alarm") })
            val recreatedSun = checkNotNull(device.find(recreated.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
            assertTrue("Good morning should play the sunrise again after Activity recreation", device.waitUntil(3_000) { recreatedSun.isRising })
            assertTrue(device.waitUntil(5_000) { !recreatedSun.isRising && recreatedSun.riseProgress == 1f })
            val settingsActivity = device.launch(DisplaySettingsActivity::class.java)
            assertTrue(device.waitForResumed(DisplaySettingsActivity::class.java) === settingsActivity)
            device.instrumentation.runOnMainSync { settingsActivity.finish() }
            assertTrue("Returning to the same Activity should replay the Good morning sunrise", device.waitUntil(10_000) {
                device.resumed() === recreated && recreatedSun.isRising
            })
            assertTrue(device.waitUntil(5_000) { !recreatedSun.isRising && recreatedSun.riseProgress == 1f })
            tapCenter(recreated)
            assertTrue(device.waitFor(recreated) { !device.shownText(it, "Good morning!") })
            recording.join(95_000)
            assertFalse("The sunrise screen recording should finish", recording.isAlive)
        } finally {
            val pid = recordingPid ?: findRecordingPid()
            pid?.let { targetPid ->
                fun isRecordingRunning() = device.shell("ps -A -o PID,ARGS")
                    .lineSequence().any { row -> row.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() == targetPid }
                if (isRecordingRunning()) device.shell("kill -INT $targetPid")
                assertTrue("The sunrise recording should stop during cleanup", device.waitUntil(5_000) {
                    !isRecordingRunning()
                })
            }
            recording.join(5_000)
            assertFalse("The screen recording command should finish during cleanup", recording.isAlive)
        }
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
        var shimmeringAfterDismissal = true
        device.instrumentation.runOnMainSync { shimmeringAfterDismissal = sun.isShimmering }
        assertFalse("Dismissing Wake must stop the ray shimmer", shimmeringAfterDismissal)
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
        var shimmering = true
        device.instrumentation.runOnMainSync { shimmering = sun.isShimmering }
        assertFalse("Reduced motion should keep the rays still", shimmering)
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
        val awake = checkNotNull(device.waitForResumed(WallDisplayActivity::class.java))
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
            val display = device.launch(WallDisplayActivity::class.java)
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

    private fun launchWithMemberPage(): WallDisplayActivity = device.launch(WallDisplayActivity::class.java).also(::assertMemberPage)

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

    private fun assertViewFullyVisible(view: View, description: String) {
        var visible = false
        device.instrumentation.runOnMainSync {
            val bounds = android.graphics.Rect()
            visible = view.getGlobalVisibleRect(bounds) && bounds.width() == view.width && bounds.height() == view.height
        }
        assertTrue("$description should be entirely visible on screen", visible)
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

    private fun nextMinuteSoon(): LocalTime = minuteSoon(leadSeconds = 15).toLocalTime()

    private fun scheduleBoth(schedule: MemberSchedule) {
        device.instrumentation.runOnMainSync {
            settings.memberSettings = MemberSettings(weekday = schedule, weekend = schedule)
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
            val clock = device.find(activity.window.decorView) { it.id == R.id.member_night_clock } as TextView?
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
