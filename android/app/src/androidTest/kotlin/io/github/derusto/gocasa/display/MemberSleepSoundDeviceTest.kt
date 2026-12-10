package io.github.derusto.gocasa.display

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import java.time.Instant
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class MemberSleepSoundDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private lateinit var server: FakeGoCasa
    private var originalMediaVolume = 0
    private var originalAlarmVolume = 0

    @Before
    fun setUp() {
        originalMediaVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        originalAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        // Conservative levels: the device sits in a bedroom-sized room during these tests.
        device.shell("cmd media_session volume --stream 3 --set 3")
        device.shell("cmd media_session volume --stream 4 --set 3")
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) <= 3)
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "Sleep sound fixture")
        settings.setupFinished = true
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
        save(daytimeSchedule())
        device.instrumentation.runOnMainSync { settings.showMember(3) }
        device.holdHomeRole()
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.shell("wm dismiss-keyguard")
    }

    @After
    fun cleanUp() {
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.instrumentation.runOnMainSync { settings.displayMode = DisplayMode.WALL }
        assertTrue("Leaving Member mode must stop the sleep sound", device.waitUntil(3_000) { !sleepPlaying() })
        device.finishAll()
        if (::server.isInitialized) server.close()
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        device.shell("cmd media_session volume --stream 3 --set $originalMediaVolume")
        device.shell("cmd media_session volume --stream 4 --set $originalAlarmVolume")
    }

    @Test
    fun settingsPreviewTheAlarmAndSleepSoundAtTheirVolumes() {
        val screen = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })
        // Both volumes read as percentages; the sleep volume shows once a sound is chosen.
        fun showsPercent(kind: String) = device.waitFor(screen) { root ->
            device.find(root) { it is TextView && it.isShown && Regex("""$kind volume · \d+%""").matches(it.text) } != null
        }
        assertTrue("alarm volume in percent", showsPercent("Alarm"))

        // Releasing the alarm volume plays a short sample at that volume, then stops.
        device.instrumentation.runOnMainSync {
            val label = device.find(screen.window.decorView) { it is TextView && it.text.startsWith("Alarm volume") } as TextView
            val slider = screen.findViewById<SeekBar>(label.labelFor)
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 2f) }
            slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
        }
        assertTrue("alarm sample plays", device.waitUntil(3_000, ::alarmPlaying))
        assertTrue("alarm sample stops by itself", device.waitUntil(5_000) { !alarmPlaying() })

        // Choosing a sleep sound plays a few seconds of it, then stops.
        device.instrumentation.runOnMainSync {
            (device.find(screen.window.decorView) { it is Spinner } as Spinner).setSelection(SleepSound.RAIN.ordinal)
        }
        assertTrue("sleep sound preview plays", device.waitUntil(3_000, ::sleepPlaying))
        assertTrue("sleep volume in percent", showsPercent("Sleep sound"))
        assertTrue("sleep sound preview stops by itself", device.waitUntil(6_000) { !sleepPlaying() })
    }

    @Test
    fun settingsStaySilentDuringNightMode() {
        val now = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        val night = MemberSchedule(bedtime = now.minusHours(1), wakeTime = now.plusHours(2), alarm = false)
        save(MemberSettings(night, night))
        val screen = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Bedtime and Wake time") })
        device.instrumentation.runOnMainSync {
            val label = device.find(screen.window.decorView) { it is TextView && it.text.startsWith("Alarm volume") } as TextView
            val slider = screen.findViewById<SeekBar>(label.labelFor)
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 2f) }
            slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
        }
        assertFalse("no alarm sample at night", device.waitUntil(2_000, ::alarmPlaying))
    }

    @Test
    fun playsFromBedtimeToWakeTimeAndLeavesTheAlarmItsOwnStream() {
        val bedtime = minuteSoon(leadSeconds = 20)
        val wake = bedtime.plusMinutes(1)
        val day = MemberSchedule(bedtime.toLocalTime(), wake.toLocalTime(), alarm = true)
        save(MemberSettings(day, day, sleepSound = SleepSound.RAIN, sleepVolume = 30))
        val display = device.launch(WallDisplayActivity::class.java)
        val mediaVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        assertFalse("No sleep sound before Bedtime", sleepPlaying())

        assertTrue("Bedtime must start the sleep sound", device.waitUntil(95_000, ::sleepPlaying))
        val started = System.currentTimeMillis()
        assertTrue(started >= bedtime.toInstant().toEpochMilli())
        assertTrue(device.waitFor(display) { device.shownText(it, "End Night screen") })
        assertEquals(1, mediaPlayers())
        Log.i(HARDWARE_CHECK, "Bedtime started rain on USAGE_MEDIA ${started - bedtime.toInstant().toEpochMilli()}ms after Bedtime")

        assertTrue("Wake time must stop the sleep sound", device.waitUntil(75_000) { !sleepPlaying() })
        val stopped = System.currentTimeMillis()
        assertTrue(stopped >= wake.toInstant().toEpochMilli())
        assertTrue("The alarm rings on USAGE_ALARM", device.waitUntil(5_000, ::alarmPlaying))
        assertEquals(mediaVolume, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertFalse("Only the alarm plays at Wake time", sleepPlaying())
        Log.i(HARDWARE_CHECK, "Wake time stopped the sleep sound ${stopped - wake.toInstant().toEpochMilli()}ms after Wake; the alarm rang alone")
        device.shell("input tap 400 300")
        assertTrue(device.waitUntil(5_000) { !alarmPlaying() })
    }

    @Test
    fun keepsPlayingWhenThePageTakesAudioFocusAndTheScreenGoesOff() {
        startNight(SleepSound.WAVES)
        device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitUntil(10_000, ::sleepPlaying))

        // Chromium's WebView takes persistent AUDIOFOCUS_GAIN in this process once a page is audible.
        val page = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .build()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(page))
        try {
            assertFalse("Page audio focus must not stop the sleep sound", device.waitUntil(4_000) { !sleepPlaying() })
        } finally {
            audio.abandonAudioFocusRequest(page)
        }

        device.shell("input keyevent KEYCODE_SLEEP")
        assertTrue(device.waitUntil(5_000) { !power.isInteractive })
        assertFalse("Screen off must not stop the sleep sound", device.waitUntil(10_000) { !sleepPlaying() })
        Log.i(HARDWARE_CHECK, "Waves kept playing through page audio focus and 10 s with the screen off")
    }

    @Test
    fun keepsPlayingWhenTheWebViewItselfPlaysAudibleMedia() {
        startNight(SleepSound.WHITE_NOISE)
        val display = device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitUntil(10_000, ::sleepPlaying))
        assertEquals(1, mediaPlayers())
        assertTrue(device.waitFor(display) { webView(it)?.url?.endsWith("/members/3") == true })

        // A real audible page, so Chromium itself takes audio focus; only the gesture rule is lifted.
        // Played again until it plays, since the page may still be loading on the first try.
        val audible = device.waitUntil(20_000) {
            device.instrumentation.runOnMainSync {
                webView(display.window.decorView)?.apply {
                    settings.mediaPlaybackRequiresUserGesture = false
                    evaluateJavascript(QUIET_PAGE_TONE, null)
                }
            }
            device.waitUntil(3_000, ::pagePlaying)
        }
        assertTrue("The page must become audible: ${audio.activePlaybackConfigurations}", audible)
        assertTrue("Chromium must hold persistent audio focus for the page", device.waitUntil(5_000, ::pageHoldsFocus))
        Log.i(HARDWARE_CHECK, "Focus stack: ${focusStack().trim()}")
        // Checked through the whole window: the page keeps focus and both keep playing.
        assertFalse(
            "Page audio focus must not stop the sleep sound",
            device.waitUntil(10_000) { !sleepPlaying() || !pagePlaying() || !pageHoldsFocus() },
        )
        Log.i(HARDWARE_CHECK, "White noise kept playing for 10 s beside audible WebView media holding audio focus throughout")
    }

    @Test
    fun settingChangesSwapOrReleaseTheSound() {
        startNight(SleepSound.WHITE_NOISE)
        device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitUntil(10_000, ::sleepPlaying))

        save(settings.memberSettings.copy(sleepVolume = 10))
        assertFalse(device.waitUntil(2_000) { mediaPlayers() != 1 })
        save(settings.memberSettings.copy(sleepSound = SleepSound.RAIN))
        assertTrue("A new sound replaces the old one", device.waitUntil(3_000) { mediaPlayers() == 1 })
        save(settings.memberSettings.copy(sleepSound = SleepSound.OFF))
        assertTrue("Off releases the track", device.waitUntil(3_000) { !sleepPlaying() })
        save(settings.memberSettings.copy(sleepSound = SleepSound.RAIN, sleepVolume = 0))
        assertFalse("Zero volume plays nothing", device.waitUntil(2_000, ::sleepPlaying))
        save(settings.memberSettings.copy(sleepVolume = 20))
        assertTrue(device.waitUntil(5_000, ::sleepPlaying))
        device.instrumentation.runOnMainSync { settings.displayMode = DisplayMode.WALL }
        assertTrue("Switching to a Wall display releases the track", device.waitUntil(3_000) { !sleepPlaying() })
    }

    @Test
    fun stoppingTheServiceOrEndingTheNightReleasesItAndARestartResumesIt() {
        startNight(SleepSound.RAIN)
        assertTrue("Saving a sound during the night starts it", device.waitUntil(5_000, ::sleepPlaying))
        context.stopService(Intent(context, MemberSleepSoundService::class.java))
        assertTrue("Stopping the service releases the track", device.waitUntil(3_000) { !sleepPlaying() })

        device.instrumentation.runOnMainSync {
            MemberAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        }
        assertTrue("A restart during the night starts it again", device.waitUntil(5_000, ::sleepPlaying))
        device.instrumentation.runOnMainSync {
            settings.endMemberNight(Instant.now())
            MemberSleepSoundService.sync(context)
        }
        assertTrue("Ending the night stops it", device.waitUntil(3_000) { !sleepPlaying() })
    }

    /** Run with -e audioserverRestart 1 and, once it logs "kill audioserver now", `adb shell killall audioserver` as root. */
    @Test
    fun comesBackAfterAudioserverRestarts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("audioserverRestart") == "1")
        startNight(SleepSound.RAIN)
        device.launch(WallDisplayActivity::class.java)
        device.shell("input keyevent KEYCODE_SLEEP")
        assertTrue(device.waitUntil(10_000, ::sleepPlaying))
        val before = device.shell("pidof audioserver").trim()
        Log.i(HARDWARE_CHECK, "kill audioserver now (pid $before)")
        assertTrue("audioserver must restart", device.waitUntil(120_000) {
            device.shell("pidof audioserver").trim().let { it.isNotEmpty() && it != before }
        })
        val restarted = System.currentTimeMillis()
        assertTrue("The sleep sound must come back", device.waitUntil(30_000) {
            sleepPlaying() && System.currentTimeMillis() - restarted > 1_000
        })
        assertFalse("And keep playing", device.waitUntil(10_000) { !sleepPlaying() })
        Log.i(HARDWARE_CHECK, "Sleep sound came back ${System.currentTimeMillis() - restarted - 10_000}ms after audioserver restarted")
    }

    @Test
    fun soak() {
        val minutes = InstrumentationRegistry.getArguments().getString("soakMinutes")?.toIntOrNull() ?: 0
        assumeTrue("Run with -e soakMinutes N", minutes > 0)
        startNight(SleepSound.RAIN)
        device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitUntil(10_000, ::sleepPlaying))
        device.shell("input keyevent KEYCODE_SLEEP")
        Log.i(HARDWARE_CHECK, "Soak start: ${memory()}")
        val end = System.currentTimeMillis() + minutes * 60_000L
        var checks = 0
        // Sampled at every check, not only the logged ones, so a short spike still shows as the peak.
        var peakKb = totalPssKb()
        while (System.currentTimeMillis() < end) {
            Thread.sleep(15_000)
            assertTrue("Sleep sound stopped during the soak", sleepPlaying())
            assertEquals(1, mediaPlayers())
            peakKb = maxOf(peakKb, totalPssKb())
            if (++checks % 20 == 0) Log.i(HARDWARE_CHECK, "Soak ${checks / 4} min: ${memory()}")
        }
        Log.i(HARDWARE_CHECK, "Soak end after $minutes min: ${memory()}; peak TOTAL PSS $peakKb kB")
    }

    private fun memory(): String = device.shell("dumpsys meminfo ${context.packageName}")
        .lineSequence().firstOrNull { it.trim().startsWith("TOTAL PSS") || it.trim().startsWith("TOTAL:") }?.trim().orEmpty()

    /** The first number in the TOTAL line: the app's total PSS in kB, or 0 if it can't be read. */
    private fun totalPssKb(): Long = Regex("\\d+").find(memory())?.value?.toLongOrNull() ?: 0

    /** Night now, ending three hours from now. */
    private fun startNight(sound: SleepSound) {
        val now = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        val day = MemberSchedule(bedtime = now.minusMinutes(2), wakeTime = now.plusHours(3))
        save(MemberSettings(day, day, sleepSound = sound, sleepVolume = 30))
    }

    private fun save(value: MemberSettings) {
        device.instrumentation.runOnMainSync { settings.memberSettings = value }
    }

    private fun mediaPlayers() = audio.activePlaybackConfigurations.count {
        it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA &&
            it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MUSIC
    }

    private fun sleepPlaying() = mediaPlayers() > 0

    /** Chromium plays page media on USAGE_MEDIA without a content type; the sleep sound says MUSIC. */
    private fun pagePlaying() = audio.activePlaybackConfigurations.any {
        it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA &&
            it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_UNKNOWN
    }

    private fun webView(root: View) = device.find(root) { it is WebView } as WebView?

    /**
     * Chromium's own focus request holds the top of the stack with persistent GAIN. Reads AOSP 11's
     * `dumpsys audio` focus section: entries until the next blank line, the last on top.
     */
    private fun pageHoldsFocus() = focusStack().lines().lastOrNull { "source:" in it }?.let {
        "pack: ${context.packageName}" in it && "AudioFocusDelegate" in it && "gain: GAIN --" in it
    } == true

    private fun focusStack() = device.shell("dumpsys audio")
        .substringAfter("Audio Focus stack entries").substringBefore("\n\n")

    private fun alarmPlaying() =
        audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    private companion object {
        const val HARDWARE_CHECK = "GA19Hardware"

        /**
         * A 440 Hz tone at low volume, looped from a WAV blob the page builds itself. Ten seconds
         * long: Chromium asks only for transient focus for media under five seconds.
         */
        const val QUIET_PAGE_TONE = """
            (window.quietTone || (window.quietTone = (() => {
              const rate = 8000, samples = new Int16Array(rate * 10);
              for (let i = 0; i < samples.length; i++) samples[i] = Math.sin(2 * Math.PI * 440 * i / rate) * 3000;
              const header = new DataView(new ArrayBuffer(44));
              const text = (at, value) => [...value].forEach((c, i) => header.setUint8(at + i, c.charCodeAt(0)));
              text(0, "RIFF"); header.setUint32(4, 36 + samples.byteLength, true); text(8, "WAVEfmt ");
              header.setUint32(16, 16, true); header.setUint16(20, 1, true); header.setUint16(22, 1, true);
              header.setUint32(24, rate, true); header.setUint32(28, rate * 2, true);
              header.setUint16(32, 2, true); header.setUint16(34, 16, true);
              text(36, "data"); header.setUint32(40, samples.byteLength, true);
              const audio = new Audio(URL.createObjectURL(new Blob([header, samples], { type: "audio/wav" })));
              audio.loop = true; audio.volume = 0.2;
              return audio;
            })())).play()
        """
    }
}
