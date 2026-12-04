package io.github.derusto.gocasa.display

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundPlayerTest {
    private val wake = Instant.parse("2026-12-04T07:00:00Z")
    private val opened = mutableListOf<FakeOutput>()
    private var failNext = false
    private val player = SleepSoundPlayer { sound, gain ->
        if (failNext) throw IllegalStateException("no audio")
        FakeOutput(sound, gain).also(opened::add)
    }

    private class FakeOutput(val sound: SleepSound, var level: Float) : SleepSoundOutput {
        var released = false
        override fun setGain(gain: Float) { level = gain }
        override fun release() {
            check(!released)
            released = true
        }
    }

    @Test
    fun startsOnceAndChangesVolumeInPlace() {
        assertTrue(player.play(SleepSoundPlan(SleepSound.RAIN, 0.2f, wake)))
        assertTrue(player.play(SleepSoundPlan(SleepSound.RAIN, 0.6f, wake)))
        assertEquals(1, opened.size)
        assertEquals(0.6f, opened[0].level)
        assertFalse(opened[0].released)
    }

    @Test
    fun aNewSoundReleasesTheOldOneFirst() {
        player.play(SleepSoundPlan(SleepSound.RAIN, 0.2f, wake))
        player.play(SleepSoundPlan(SleepSound.WAVES, 0.2f, wake))
        assertEquals(listOf(SleepSound.RAIN, SleepSound.WAVES), opened.map { it.sound })
        assertTrue(opened[0].released)
        assertFalse(opened[1].released)
    }

    @Test
    fun noPlanReleasesTheSoundAndStaysReleased() {
        player.play(SleepSoundPlan(SleepSound.WHITE_NOISE, 0.2f, wake))
        assertFalse(player.play(null))
        assertFalse(player.play(null))
        player.release()
        assertTrue(opened.single().released)
    }

    @Test
    fun aFailedOutputMeansNothingIsPlaying() {
        failNext = true
        assertFalse(player.play(SleepSoundPlan(SleepSound.WAVES, 0.2f, wake)))
        failNext = false
        assertTrue(player.play(SleepSoundPlan(SleepSound.WAVES, 0.2f, wake)))
        assertEquals(1, opened.size)
    }

    @Test
    fun aLateFailureOfAReplacedOutputLeavesTheNewOneAlone() {
        player.play(SleepSoundPlan(SleepSound.RAIN, 0.2f, wake))
        val old = opened[0]
        player.play(SleepSoundPlan(SleepSound.WAVES, 0.2f, wake))
        assertFalse(player.failed(old))
        assertFalse(opened[1].released)
        assertTrue(player.failed(opened[1]))
        assertTrue(opened[1].released)
    }
}
