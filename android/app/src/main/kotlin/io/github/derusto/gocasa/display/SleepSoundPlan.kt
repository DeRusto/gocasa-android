package io.github.derusto.gocasa.display

import java.time.Instant

/** What the sleep sound should be doing now: a sound and gain until [checkAgainAt], or nothing. */
internal data class SleepSoundPlan(val sound: SleepSound, val gain: Float, val checkAgainAt: Instant) {
    companion object {
        /** It plays only on the Night screen, from Bedtime (or the page's Bedtime button) until Wake time. */
        fun of(mode: DisplayMode, settings: MemberSettings, state: MemberNightState): SleepSoundPlan? {
            if (mode != DisplayMode.MEMBER || state.screen != MemberScreen.NIGHT) return null
            if (settings.sleepSound == SleepSound.OFF || settings.sleepVolume == 0) return null
            return SleepSoundPlan(settings.sleepSound, gain(settings.sleepVolume), state.refreshAt)
        }

        fun current(settings: WallSettings, now: Instant) =
            of(settings.displayMode, settings.memberSettings, settings.resolveMemberNight(now))

        /** A squared curve, so the low half of the slider holds the quiet levels a bedroom needs. */
        fun gain(volume: Int): Float {
            val share = volume.coerceIn(MemberSettings.VOLUME_RANGE).toFloat() / MemberSettings.VOLUME_RANGE.last
            return share * share
        }
    }
}

internal interface SleepSoundOutput {
    fun setGain(gain: Float)
    fun release()
}

/** Keeps at most one output open and swaps or releases it to match each plan. */
internal class SleepSoundPlayer(private val open: (SleepSound, Float) -> SleepSoundOutput) {
    private var sound: SleepSound? = null
    private var output: SleepSoundOutput? = null

    /** Returns whether a sound is playing afterwards. */
    fun play(plan: SleepSoundPlan?): Boolean {
        if (plan == null) {
            release()
            return false
        }
        val playing = output
        if (playing != null && sound == plan.sound) {
            playing.setGain(plan.gain)
            return true
        }
        release()
        output = try {
            open(plan.sound, plan.gain)
        } catch (_: RuntimeException) {
            return false
        }
        sound = plan.sound
        return true
    }

    fun release() {
        output?.release()
        output = null
        sound = null
    }
}
