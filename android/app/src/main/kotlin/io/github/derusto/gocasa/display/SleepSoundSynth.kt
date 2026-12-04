package io.github.derusto.gocasa.display

import java.util.SplittableRandom
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Generates the built-in sleep sounds as an endless stream, so there is no loop seam and
 * nothing to load. Blocks continue one another exactly, whatever their sizes.
 */
internal class SleepSoundSynth(private val sound: SleepSound, seed: Long = System.nanoTime()) {
    private val random = SplittableRandom(seed)
    private val pink = DoubleArray(7)
    private var drop = 0.0
    private var dropDecay = 0.0
    private var brown = 0.0
    private var rumble = 0.0
    private var wavePosition = 0
    private var waveLength = 0

    fun render(out: ShortArray, frames: Int) {
        for (i in 0 until frames) {
            out[i] = (next().coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun next(): Double = when (sound) {
        SleepSound.OFF -> 0.0
        SleepSound.WHITE_NOISE -> white() * 0.3
        SleepSound.RAIN -> rain()
        SleepSound.WAVES -> waves()
    }

    private fun white() = random.nextDouble() * 2 - 1

    /** Paul Kellet's economical pink filter: about -3 dB per octave. */
    private fun pink(): Double {
        val w = white()
        pink[0] = 0.99886 * pink[0] + w * 0.0555179
        pink[1] = 0.99332 * pink[1] + w * 0.0750759
        pink[2] = 0.96900 * pink[2] + w * 0.1538520
        pink[3] = 0.86650 * pink[3] + w * 0.3104856
        pink[4] = 0.55000 * pink[4] + w * 0.5329522
        pink[5] = -0.7616 * pink[5] - w * 0.0168980
        val out = pink[0] + pink[1] + pink[2] + pink[3] + pink[4] + pink[5] + pink[6] + w * 0.5362
        pink[6] = w * 0.115926
        return out * 0.11
    }

    /** A soft pink hiss with short drops landing on it at random. */
    private fun rain(): Double {
        if (random.nextDouble() < DROPS_PER_SECOND / SAMPLE_RATE) {
            drop = 0.15 + random.nextDouble() * 0.45
            dropDecay = exp(-1.0 / (SAMPLE_RATE * (0.002 + random.nextDouble() * 0.008)))
        }
        val splash = drop * white()
        drop *= dropDecay
        return pink() * 0.45 + splash
    }

    /** Deep rumble and a little foam, swelling and washing back every 7 to 12 seconds. */
    private fun waves(): Double {
        if (wavePosition >= waveLength) {
            wavePosition = 0
            waveLength = ((7 + random.nextDouble() * 5) * SAMPLE_RATE).toInt()
        }
        val phase = wavePosition++.toDouble() / waveLength
        val swell = if (phase < CREST) {
            sin(PI / 2 * phase / CREST).let { it * it }
        } else {
            cos(PI / 2 * (phase - CREST) / (1 - CREST)).let { it * it }
        }
        val level = 0.06 + 0.94 * swell
        brown = (brown + white() * 0.02) * 0.998
        rumble += (brown - rumble) * 0.15
        val foam = pink() * swell * swell * swell
        return (rumble * 1.2 + foam * 0.25) * level
    }

    companion object {
        const val SAMPLE_RATE = 22_050
        private const val DROPS_PER_SECOND = 40.0
        private const val CREST = 0.35
    }
}
