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
