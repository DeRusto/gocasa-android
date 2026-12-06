package io.github.derusto.gocasa.display

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.TextView
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DeviceSetup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.TimeZone

class MemberAlarmDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private lateinit var server: FakeGoCasa
    private var originalAlarmVolume = 0

    @Before
    fun setUp() {
        originalAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        device.shell("cmd media_session volume --stream 4 --set 3")
        assertTrue("Use a low alarm volume for the device tests", audio.getStreamVolume(AudioManager.STREAM_ALARM) <= 3)
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "Alarm fixture")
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
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.instrumentation.runOnMainSync { settings.displayMode = DisplayMode.WALL }
        device.finishAll()
        if (::server.isInitialized) server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        device.shell("cmd media_session volume --stream 4 --set $originalAlarmVolume")
    }

    @Test
    fun scheduledAlarmWakesScreenOfflineAndTapStopsPlayback() {
        val display = device.launch(WallDisplayActivity::class.java)
        val mediaVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val alarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        server.down = true
        val wake = scheduleWake(alarm = true)
        assertTrue(device.waitFor(display, 95_000) { device.shownText(it, "Good morning!") })
        assertTrue("An enabled alarm must play on USAGE_ALARM", device.waitUntil(5_000, ::alarmPlaying))
        assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
        assertTrue(power.isInteractive)
        assertEquals(alarmVolume, audio.getStreamVolume(AudioManager.STREAM_ALARM))
        assertEquals(mediaVolume, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        Log.i(HARDWARE_CHECK, "GoCasa offline: green Wake screen and USAGE_ALARM playback (alarm volume $alarmVolume)")
        device.screenshot("ga18-ringing-offline", expectedBackground = 0xFF226345.toInt())

        tapCenter(display)
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
        assertFalse("Playback cannot restart after a tap", device.waitUntil(2_000, ::alarmPlaying))
        assertTrue(alarms.nextAlarmClock.triggerTime > wake)
        Log.i(HARDWARE_CHECK, "Tap stopped playback and dismissed Wake; the next alarm clock is tomorrow")
    }

    @Test
    fun tapAfterAWakeFromThePowerKeyShowsTheMemberPage() {
        // Opened at night, put to sleep by the power key (the Echo Show's mic-mute), woken at Wake time.
        // GoCasa's pages set their own background; WebView's own is black.
        server.pageScript = """document.body.style.background = "#fff""""
        scheduleWake(alarm = true)
        val display = device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        device.shell("input keyevent KEYCODE_POWER")
        assertTrue(device.waitUntil(5_000) { !power.isInteractive })
        assertTrue(device.waitUntil(95_000) { power.isInteractive })
        assertTrue(device.waitFor(display) { device.shownText(it, "Good morning!") })
        assertTrue(device.waitUntil(5_000, ::alarmPlaying))

        tapCenter(display)
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
        val pageShown = device.waitUntil(10_000) {
            device.instrumentation.uiAutomation.takeScreenshot()
                ?.let { it.getPixel(it.width / 2, it.height * 3 / 4) == Color.WHITE } == true
        }
        device.screenshot("ga20-after-wake-tap")
        assertTrue("The Member page must show after the Wake tap, not a black screen", pageShown)
    }

    @Test
    fun disabledAlarmStillShowsWakeAndIgnoresTheOtherSchedulesToggle() {
        val display = device.launch(WallDisplayActivity::class.java)
        val wake = nextWake()
        val disabled = schedule(wake.toLocalTime(), alarm = false)
        val enabled = disabled.copy(alarm = true)
        val weekend = wake.dayOfWeek.value >= 6
        save(if (weekend) MemberSettings(enabled, disabled) else MemberSettings(disabled, enabled))
        assertEquals(wake.toInstant().toEpochMilli(), alarms.nextAlarmClock.triggerTime)
        assertTrue(device.waitFor(display, 95_000) { device.shownText(it, context.getString(R.string.member_wake_continue)) })
        assertTrue(device.waitUntil(5_000) { alarms.nextAlarmClock.triggerTime > wake.toInstant().toEpochMilli() })
        assertFalse("A silent Wake cannot start alarm audio", device.waitUntil(2_000, ::alarmPlaying))
        Log.i(HARDWARE_CHECK, "Disabled current schedule: green Wake appeared silently with the other schedule enabled")
    }

    @Test
    fun changedWakeRejectsStaleDeliveryAndDisablingStopsTheCurrentAlarm() {
        val display = device.launch(WallDisplayActivity::class.java)
        val oldWake = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(120)
        val wake = oldWake.plusSeconds(60)
        val zone = ZoneId.systemDefault()
        val weekday = schedule(oldWake.atZone(zone).toLocalTime(), alarm = true)
        save(MemberSettings(weekday, weekday))
        val current = schedule(wake.atZone(zone).toLocalTime(), alarm = true)
        save(MemberSettings(current, current))
        deliverWake(oldWake)
        assertFalse("The replaced Wake time cannot ring", device.waitUntil(2_000, ::alarmPlaying))

        deliverWake(wake)
        assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
        val disabled = current.copy(alarm = false)
        save(MemberSettings(disabled, disabled))
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
        assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_wake_continue)) })
        save(MemberSettings(current, current))
        deliverWake(wake)
        assertFalse("The same Wake time cannot ring again", device.waitUntil(2_000, ::alarmPlaying))
    }

    @Test
    fun replacingTomorrowKeepsTheDueAlarmUntilAndroidDeliversIt() {
        val display = device.launch(WallDisplayActivity::class.java)
        val wake = scheduleWake(alarm = true)
        val original = alarms.nextAlarmClock
        val delivery = wake + 10_000
        val pending = wakeOperation(wake)
        // Model a due alarm Android has yet to dispatch. Keep the original PendingIntent.
        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(delivery, original.showIntent), pending)
        assertTrue(device.waitUntil(95_000) { System.currentTimeMillis() >= wake })
        device.instrumentation.runOnMainSync { MemberAlarms.schedule(context, settings) }
        assertEquals(delivery, alarms.nextAlarmClock.triggerTime)
        assertTrue(device.waitFor(display, 15_000) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
        assertTrue(alarmPlaying())
        tapCenter(display)
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
    }

    @Test
    fun tappingDuringServiceStartupDismissesWakeBeforeSoundCanStart() {
        val wake = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60)
        val current = schedule(wake.atZone(ZoneId.systemDefault()).toLocalTime(), alarm = true)
        save(MemberSettings(current, current))
        val display = device.launch(WallDisplayActivity::class.java)
        device.instrumentation.runOnMainSync {
            // Keep delivery and tap in the same main-thread turn so the service is still queued.
            receiveWake(wake)
            val title = checkNotNull(device.find(display.window.decorView) {
                it is TextView && it.isShown && it.text.toString() == "Good morning!"
            })
            val cover = generateSequence(title) { it.parent as? View }.first { it.isClickable }
            assertTrue(cover.performClick())
        }
        assertFalse("Dismissal before service promotion must prevent playback", device.waitUntil(2_000, ::alarmPlaying))
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
    }

    @Test
    fun aBedtimeEditThatStartsNightStopsTheAlarm() {
        val wake = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(120)
        val zone = ZoneId.systemDefault()
        val current = schedule(wake.atZone(zone).toLocalTime(), alarm = true)
        save(MemberSettings(current, current))
        val display = device.launch(WallDisplayActivity::class.java)
        deliverWake(wake)
        assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
        val changed = current.copy(bedtime = wake.plusSeconds(60).atZone(zone).toLocalTime())
        save(MemberSettings(changed, changed))
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
    }

    @Test
    fun alarmStopsAfterFiveMinutesAndWakeScreenCanStillBeDismissed() {
        val canLock = DeviceSetup.isDeviceAdmin(context)
        val wake = scheduleWake(alarm = true, nightLight = !canLock)
        val display = device.launch(WallDisplayActivity::class.java)
        if (canLock) {
            assertTrue("Member Night should turn the display off with device admin", device.waitUntil(10_000) { !power.isInteractive })
        }
        assertTrue("AlarmManager must start playback at Wake time", device.waitUntil(95_000, ::alarmPlaying))
        val started = SystemClock.elapsedRealtime()
        assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
        assertTrue(power.isInteractive)
        Log.i(HARDWARE_CHECK, "Scheduled Wake began playback and lit the screen (device-admin lock tested: $canLock)")
        // Android briefly marks the PCM player inactive as it wraps each chime.
        assertTrue("Alarm should stop without a tap", device.waitFor(display, 310_000) {
            device.shownText(it, context.getString(R.string.member_wake_continue))
        })
        val elapsed = SystemClock.elapsedRealtime() - started
        assertTrue("Alarm duration was ${elapsed}ms", elapsed in 295_000..310_000)
        assertFalse("Audio should stay stopped after timeout", device.waitUntil(2_000, ::alarmPlaying))
        assertTrue(alarms.nextAlarmClock.triggerTime > wake)
        device.screenshot("ga18-after-timeout", expectedBackground = 0xFF226345.toInt())
        Log.i(HARDWARE_CHECK, "Playback stopped on its own after ${elapsed}ms; green Wake stayed visible")
        tapCenter(display)
        assertTrue(device.waitFor(display) { !device.shownText(it, "Good morning!") })
    }

    @Test
    fun bootAndClockChangesReregisterWakeAndMemberModeRestoresIt() {
        val originalZone = TimeZone.getDefault()
        device.instrumentation.runOnMainSync {
            try {
                TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
                val times = MemberSettings(
                    weekday = MemberSchedule(wakeTime = LocalTime.of(7, 0), alarm = true),
                    weekend = MemberSchedule(wakeTime = LocalTime.of(9, 0)),
                )
                settings.memberSettings = times
                val registered = alarms.nextAlarmClock.triggerTime
                alarms.cancel(wakeOperation(registered))
                assertNotEquals(registered, alarms.nextAlarmClock?.triggerTime)

                val receiver = MemberAlarmReceiver()
                receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
                assertEquals(registered, alarms.nextAlarmClock.triggerTime)

                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"))
                receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
                val moved = MemberNightSchedule(times, ZoneId.systemDefault())
                    .next(Instant.now(), MemberScreen.WAKE).toEpochMilli()
                assertNotEquals(registered, moved)
                assertEquals(moved, alarms.nextAlarmClock.triggerTime)

                alarms.cancel(wakeOperation(moved))
                receiver.onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
                assertEquals(moved, alarms.nextAlarmClock.triggerTime)
                settings.displayMode = DisplayMode.WALL
                assertNotEquals(moved, alarms.nextAlarmClock?.triggerTime)
                settings.showMember(3)
                assertEquals(moved, alarms.nextAlarmClock.triggerTime)
            } finally {
                TimeZone.setDefault(originalZone)
            }
        }
    }

    @Test
    fun timezoneChangeIntoTheCurrentWakeWindowRingsOnce() {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val wake = LocalTime.now().plusMinutes(59).truncatedTo(ChronoUnit.MINUTES)
            val enabled = schedule(wake, alarm = true)
            save(MemberSettings(enabled, enabled))
            val display = device.launch(WallDisplayActivity::class.java)
            assertFalse(alarmPlaying())

            val timezoneChanged = Intent(Intent.ACTION_TIMEZONE_CHANGED)
            device.instrumentation.runOnMainSync {
                TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-1"))
                MemberAlarmReceiver().onReceive(context, timezoneChanged)
            }
            assertTrue("Entering the active Wake window must ring", device.waitUntil(5_000, ::alarmPlaying))
            assertTrue(device.waitFor(display) { device.shownText(it, context.getString(R.string.member_alarm_stop)) })
            tapCenter(display)
            assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
            device.instrumentation.runOnMainSync { MemberAlarmReceiver().onReceive(context, timezoneChanged) }
            assertFalse("A later clock event cannot replay this Wake", device.waitUntil(2_000, ::alarmPlaying))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    private fun tapCenter(display: WallDisplayActivity) {
        val metrics = display.resources.displayMetrics
        device.shell("input tap ${metrics.widthPixels / 2} ${metrics.heightPixels / 2}")
    }

    private fun nextWake(): ZonedDateTime =
        ZonedDateTime.now().plusSeconds(20).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)

    private fun scheduleWake(alarm: Boolean, nightLight: Boolean = true): Long {
        val wake = nextWake()
        val selected = schedule(wake.toLocalTime(), alarm)
        save(MemberSettings(selected, selected, nightLight))
        val expected = wake.toInstant().toEpochMilli()
        assertEquals(expected, alarms.nextAlarmClock.triggerTime)
        return expected
    }

    private fun schedule(wake: LocalTime, alarm: Boolean) =
        MemberSchedule(bedtime = wake.minusHours(10), wakeTime = wake, alarm = alarm)

    private fun save(value: MemberSettings) {
        device.instrumentation.runOnMainSync {
            settings.memberSettings = value
        }
    }

    private fun deliverWake(at: Instant) {
        device.instrumentation.runOnMainSync { receiveWake(at) }
    }

    private fun receiveWake(at: Instant) =
        MemberAlarmReceiver().onReceive(context, Intent(MemberAlarms.WAKE).putExtra(MemberAlarms.AT, at.toEpochMilli()))

    private fun wakeOperation(at: Long): PendingIntent =
        checkNotNull(MemberAlarms.wakeOperation(context, Instant.ofEpochMilli(at), PendingIntent.FLAG_NO_CREATE))

    private fun alarmPlaying(): Boolean =
        audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    private companion object {
        const val HARDWARE_CHECK = "GA18Hardware"
    }
}
