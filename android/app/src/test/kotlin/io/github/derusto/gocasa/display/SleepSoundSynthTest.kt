package io.github.derusto.gocasa.display

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundSynthTest {
    private val rate = SleepSoundSynth.SAMPLE_RATE
    private val sounds = listOf(SleepSound.WHITE_NOISE, SleepSound.RAIN, SleepSound.WAVES)

    private fun render(sound: SleepSound, seconds: Int, seed: Long = 7): ShortArray {
        val out = ShortArray(rate * seconds)
        SleepSoundSynth(sound, seed).render(out, out.size)
        return out
    }

    private fun rms(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
        var sum = 0.0
        for (i in from until to) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (to - from)) / Short.MAX_VALUE
    }

    @Test
    fun blocksJoinWithoutAGapOrRestart() {
        for (sound in sounds) {
            val whole = render(sound, 2)
            val pieces = ShortArray(whole.size)
            val synth = SleepSoundSynth(sound, 7)
            var at = 0
            for (size in generateSequence(997) { it }.takeWhile { at < whole.size }) {
                val chunk = ShortArray(minOf(size, whole.size - at))
                synth.render(chunk, chunk.size)
                chunk.copyInto(pieces, at)
                at += chunk.size
            }
            assertArrayEquals(sound.name, whole, pieces)
        }
    }

    @Test
    fun everySoundIsAudibleWithoutClipping() {
        for (sound in sounds) {
            val samples = render(sound, 30)
            val level = rms(samples)
            assertTrue("$sound rms $level", level in 0.05..0.4)
            val clipped = samples.count { abs(it.toInt()) >= Short.MAX_VALUE }
            assertTrue("$sound clipped $clipped", clipped < samples.size / 10_000)
        }
    }

    @Test
    fun whiteNoiseIsBrightestAndWavesAreDeepest() {
        // The mean sample-to-sample step against the level: high for flat noise, low for rumble.
        fun brightness(sound: SleepSound): Double {
            val samples = render(sound, 10)
            var steps = 0.0
            for (i in 1 until samples.size) steps += abs(samples[i] - samples[i - 1]).toDouble()
            return steps / samples.size / Short.MAX_VALUE / rms(samples)
        }
        val white = brightness(SleepSound.WHITE_NOISE)
        val rain = brightness(SleepSound.RAIN)
        val waves = brightness(SleepSound.WAVES)
        assertTrue("white $white rain $rain waves $waves", white > rain && rain > waves)
    }

    @Test
    fun wavesSwellAndFadeWhileWhiteNoiseStaysEven() {
        fun swing(sound: SleepSound): Double {
            val samples = render(sound, 40)
            val seconds = (0 until 40).map { rms(samples, it * rate, (it + 1) * rate) }
            return seconds.max() / seconds.min()
        }
        assertTrue(swing(SleepSound.WAVES) > 3)
        assertTrue(swing(SleepSound.WHITE_NOISE) < 1.1)
    }

    @Test
    fun rainHasDropsAboveItsHiss() {
        fun crest(sound: SleepSound): Double {
            val samples = render(sound, 10)
            return samples.maxOf { abs(it.toInt()) }.toDouble() / Short.MAX_VALUE / rms(samples)
        }
        assertTrue(crest(SleepSound.RAIN) > crest(SleepSound.WHITE_NOISE))
    }
}
