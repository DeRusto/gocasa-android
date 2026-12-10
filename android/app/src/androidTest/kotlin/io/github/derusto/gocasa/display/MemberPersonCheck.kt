package io.github.derusto.gocasa.display

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.derusto.gocasa.display.server.SavedServer
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * A guided run for a person at the device: the amber Night screen, the mic-mute button, the
 * green Wake screen with the alarm at the device's own alarm volume, then mic-mute and a tap.
 * It only logs what happened (tag [TAG]); the person reports what they saw and heard.
 *
 * Run alone with `-e personCheckMinutes N` (minutes of Night screen before Wake time).
 */
class MemberPersonCheck {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private lateinit var server: FakeGoCasa
    private val minutes =
        InstrumentationRegistry.getArguments().getString("personCheckMinutes")?.toLongOrNull() ?: 0

    @Before
    fun setUp() {
        // Skipped before touching the device unless asked for.
        assumeTrue("Run with -e personCheckMinutes N", minutes > 0)
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "Person check")
        // GoCasa's pages set their own background; WebView's own is black.
        server.pageScript = """document.body.style.background = "#fff""""
        settings.setupFinished = true
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        device.holdHomeRole()
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.shell("wm dismiss-keyguard")
    }

    @After
    fun cleanUp() {
        if (!::server.isInitialized) return
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.instrumentation.runOnMainSync { settings.displayMode = DisplayMode.WALL }
        device.finishAll()
        server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun nightMicMuteWakeAndTap() {
        val wake = ZonedDateTime.now().plusMinutes(minutes).truncatedTo(ChronoUnit.MINUTES)
        val day = MemberSchedule(bedtime = wake.toLocalTime().minusHours(8), wakeTime = wake.toLocalTime(), alarm = true)
        device.instrumentation.runOnMainSync {
            settings.memberSettings = MemberSettings(day, day)
            settings.showMember(3)
        }
        val display = device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        log("Amber Night screen up; Wake time at $wake, alarm volume ${audio.getStreamVolume(AudioManager.STREAM_ALARM)}")

        val wakeAt = wake.toInstant().toEpochMilli()
        log("Press mic-mute now")
        if (device.waitUntil(wakeAt - System.currentTimeMillis()) { !power.isInteractive }) {
            log("Screen went off during the Night screen")
        }
        // Only a screen that is off at Wake time shows that Wake time turned it on.
        device.waitUntil(wakeAt - System.currentTimeMillis()) { false }
        val offAtWake = !power.isInteractive
        if (!offAtWake) {
            log("Screen was already on at Wake time, so Wake time didn't wake it")
        } else {
            assertTrue("Wake time must turn the screen on", device.waitUntil(90_000) { power.isInteractive })
            log("Screen off at Wake time came on ${System.currentTimeMillis() - wakeAt}ms after it")
        }
        assertTrue(device.waitFor(display, 30_000) { device.shownText(it, "Good morning!") })
        assertTrue("The alarm must sound", device.waitUntil(10_000, ::alarmPlaying))
        log(
            if (offAtWake) "Wake time turned the screen on with Good morning! and the alarm"
            else "Good morning! and the alarm came at Wake time on a screen that was already on",
        )
        if (device.waitUntil(300_000) { !alarmPlaying() }) log("Alarm stopped")

        log("Press mic-mute, then double-tap the screen")
        if (device.waitUntil(300_000) { !power.isInteractive }) {
            log("Screen went off in the day")
            if (device.waitUntil(300_000) { power.isInteractive }) log("Screen came back on")
            else log("Screen stayed off for 5 minutes")
        } else {
            log("Screen never went off in the day")
        }
    }

    private fun alarmPlaying() =
        audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    private fun log(message: String) = Log.i(TAG, message)

    private companion object {
        const val TAG = "MemberPersonCheck"
    }
}
