package io.github.derusto.gocasa.display

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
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
                val written = writeAll(
                    block.size,
                    stallMillis = { if (releasing) RELEASE_STALL_MS else STALL_MS },
                    now = SystemClock::elapsedRealtime,
                    wait = Thread::sleep,
                ) { offset, length -> track.write(block, offset, length, AudioTrack.WRITE_NON_BLOCKING) }
                if (!written) {
                    Log.w(TAG, "Sleep sound write failed or the output stalled")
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
        // A sink that takes nothing this long has hung: fail so the player opens a fresh track.
        const val STALL_MS = 5_000L
        // Releasing, a hung sink mustn't keep the track: give up sooner.
        const val RELEASE_STALL_MS = 500L
    }
}

/**
 * Writes all [size] samples through [write], which may take fewer than asked, or none while the
 * output is full. Returns false on an error from [write], or when it takes nothing for
 * [stallMillis]: a blocking write would wait for ever on a hung output and never be released.
 */
internal fun writeAll(
    size: Int,
    stallMillis: () -> Long,
    now: () -> Long,
    wait: (Long) -> Unit,
    write: (offset: Int, length: Int) -> Int,
): Boolean {
    var offset = 0
    var lastProgress = now()
    while (offset < size) {
        val written = write(offset, size - offset)
        if (written < 0) return false
        if (written > 0) {
            offset += written
            lastProgress = now()
        } else {
            if (now() - lastProgress >= stallMillis()) return false
            wait(RETRY_WAIT_MS)
        }
    }
    return true
}

/** How long to wait for room in a full output: under half a 50 ms block, so the buffer never runs dry. */
private const val RETRY_WAIT_MS = 20L
