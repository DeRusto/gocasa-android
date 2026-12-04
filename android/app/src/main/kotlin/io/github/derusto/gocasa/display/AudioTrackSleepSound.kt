package io.github.derusto.gocasa.display

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log

/**
 * Streams [SleepSoundSynth] to the media stream on its own thread. It never takes audio
 * focus, so the Member page's WebView taking focus can't pause or duck it. Gain changes,
 * the start and the release ramp smoothly instead of clicking.
 */
internal class AudioTrackSleepSound(
    sound: SleepSound,
    gain: Float,
    private val onFailed: (SleepSoundOutput) -> Unit,
) : SleepSoundOutput {
    @Volatile private var target = gain
    @Volatile private var releasing = false
    private val track: AudioTrack

    init {
        val format = AudioFormat.Builder()
            .setSampleRate(SleepSoundSynth.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(
            SleepSoundSynth.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        // A quarter second: small enough for a low-RAM device, large enough not to underrun.
        val bytes = maxOf(minimum, SleepSoundSynth.SAMPLE_RATE / 4 * 2)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("Sleep sound AudioTrack didn't initialize")
        }
        Thread({ stream(SleepSoundSynth(sound)) }, "sleep-sound").start()
    }

    override fun setGain(gain: Float) {
        target = gain
    }

    /** Returns at once; the thread fades out within half a second and frees the track. */
    override fun release() {
        releasing = true
    }

    private fun stream(synth: SleepSoundSynth) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val block = ShortArray(SleepSoundSynth.SAMPLE_RATE / BLOCKS_PER_SECOND)
        var level = 0f
        var failed = false
        try {
            track.play()
            while (true) {
                val goal = if (releasing) 0f else target
                val step = if (releasing) FADE_OUT_STEP else FADE_IN_STEP
                synth.render(block, block.size)
                for (i in block.indices) {
                    level = if (level < goal) minOf(goal, level + step) else maxOf(goal, level - step)
                    block[i] = (block[i] * level).toInt().toShort()
                }
                val written = track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    Log.w(TAG, "Sleep sound write failed: $written")
                    failed = true
                    break
                }
                if (releasing && level == 0f) break
            }
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Sleep sound stopped", error)
            failed = true
        } finally {
            Log.i(TAG, "Sleep sound released after ${track.underrunCount} underruns")
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) {
                try {
                    track.pause()
                    track.flush()
                } catch (_: IllegalStateException) {
                }
            }
            track.release()
        }
        if (failed && !releasing) onFailed(this)
    }

    private companion object {
        const val TAG = "SleepSound"
        const val BLOCKS_PER_SECOND = 20
        // Full scale in four seconds up, half a second down.
        const val FADE_IN_STEP = 1f / (SleepSoundSynth.SAMPLE_RATE * 4)
        const val FADE_OUT_STEP = 1f / (SleepSoundSynth.SAMPLE_RATE / 2)
    }
}
