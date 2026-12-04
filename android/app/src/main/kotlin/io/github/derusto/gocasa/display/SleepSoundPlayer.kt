package io.github.derusto.gocasa.display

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

    /** An output reported it stopped. Returns false, changing nothing, if it was already replaced or released. */
    fun failed(failed: SleepSoundOutput): Boolean {
        if (failed !== output) return false
        release()
        return true
    }

    fun release() {
        output?.release()
        output = null
        sound = null
    }
}
