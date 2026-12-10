package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import io.github.derusto.gocasa.display.AudioTrackSleepSound
import io.github.derusto.gocasa.display.MemberScreen
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.SleepSound
import io.github.derusto.gocasa.display.SleepSoundOutput
import io.github.derusto.gocasa.display.SleepSoundPlan
import io.github.derusto.gocasa.display.WallSettings
import java.time.Instant

/**
 * Lets Member settings be heard while they are set: a short sample of the wake alarm or the
 * sleep sound once a control settles, never during Night mode.
 */
internal class VolumePreview(private val context: Context, private val settings: WallSettings) {
    private val main = Handler(Looper.getMainLooper())
    private var alarm: MediaPlayer? = null
    private var sleep: SleepSoundOutput? = null
    private var pendingSleep: Pair<SleepSound, Int>? = null
    private val stopAlarm = Runnable {
        alarm?.release()
        alarm = null
    }
    private val stopSleep = Runnable {
        sleep?.release()
        sleep = null
    }
    private val playAlarm = Runnable(::startAlarm)
    private val playSleep = Runnable { pendingSleep?.let { (sound, volume) -> startSleep(sound, volume) } }

    /** The alarm stream's volume changed: play the wake alarm briefly once the slider settles. */
    fun alarmSoon() = settle(playAlarm)

    /** The sleep sound or its volume changed: play it briefly once the control settles. */
    fun sleepSoon(sound: SleepSound, volume: Int) {
        pendingSleep = sound to volume
        settle(playSleep)
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        stopAlarm.run()
        stopSleep.run()
    }

    private fun settle(play: Runnable) {
        main.removeCallbacks(play)
        main.postDelayed(play, SETTLE_MS)
    }

    private fun startAlarm() {
        main.removeCallbacks(stopAlarm)
        stopAlarm.run()
        if (atNight()) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        alarm = MediaPlayer.create(context, R.raw.member_wake_alarm, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)
            ?.apply { start() }
        main.postDelayed(stopAlarm, ALARM_MS)
    }

    private fun startSleep(sound: SleepSound, volume: Int) {
        main.removeCallbacks(stopSleep)
        stopSleep.run()
        if (sound == SleepSound.OFF || atNight()) return
        // A preview that can't open just stays silent; the setting is saved either way.
        sleep = runCatching { AudioTrackSleepSound(sound, SleepSoundPlan.gain(volume)) { } }.getOrNull()
        main.postDelayed(stopSleep, SLEEP_MS)
    }

    private fun atNight() = settings.resolveMemberNight(Instant.now()).screen == MemberScreen.NIGHT

    private companion object {
        const val SETTLE_MS = 300L
        const val ALARM_MS = 2_000L
        const val SLEEP_MS = 3_000L
    }
}
