package io.github.derusto.gocasa.display

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.VolumeShaper
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.time.Instant

/** Owns the tone and its deadline even if the display Activity goes away. */
class MemberAlarmService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stopSelf() }
    private var player: MediaPlayer? = null
    private var ramp: VolumeShaper? = null
    private var focus: AudioFocusRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (player != null) return START_NOT_STICKY

        // A delivered alarm may have been disabled while the service was being started.
        // Meet the foreground-service deadline even if playback is canceled below.
        startForeground(NOTIFICATION_ID, notification())
        val at = Instant.ofEpochMilli(intent?.getLongExtra(MemberAlarms.AT, Long.MIN_VALUE) ?: Long.MIN_VALUE)
        val now = Instant.now()
        val settings = WallSettings(this)
        if (!canStart(settings, at, now) || !settings.claimWakeAlarm(at)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        try {
            play(attributes)
            ringingAt = at
            main.postDelayed(timeout, DURATION_MS)
            MemberAlarms.refreshVisible?.invoke()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Couldn't play Wake alarm", error)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun play(attributes: AudioAttributes) {
        val tone = checkNotNull(MediaPlayer.create(this, R.raw.member_wake_alarm, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE))
        player = tone
        val audio = getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .build()
        if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = request
        tone.setOnErrorListener { _, _, _ ->
            stopSelf()
            true
        }
        tone.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
        tone.isLooping = true
        // Ramp this player only. The device's alarm stream remains at the level the user set.
        ramp = tone.createVolumeShaper(
            VolumeShaper.Configuration.Builder()
                .setDuration(10_000)
                .setCurve(floatArrayOf(0f, 1f), floatArrayOf(0.15f, 1f))
                .build(),
        ).also { it.apply(VolumeShaper.Operation.PLAY) }
        tone.start()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.member_alarm), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
            },
        )
        val showDisplay = PendingIntent.getActivity(
            this, 0, Intent(this, WallDisplayActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.member_alarm_ringing))
            .setContentIntent(showDisplay)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        main.removeCallbacks(timeout)
        ramp?.close()
        player?.release()
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        val wasRinging = ringingAt != null
        ringingAt = null
        if (wasRinging) MemberAlarms.refreshVisible?.invoke()
        super.onDestroy()
    }

    internal companion object {
        const val DURATION_MS = 5 * 60_000L
        private const val TAG = "MemberAlarmService"
        private const val CHANNEL = "member-wake-alarm"
        private const val NOTIFICATION_ID = 3

        // The display and service share the main thread. The service is the only owner of playback.
        var ringingAt: Instant? = null
            private set

        fun canStart(settings: WallSettings, at: Instant, now: Instant) =
            now < at.plusMillis(DURATION_MS) && settings.wakeAlarmApplies(at, now)

        fun start(context: Context, at: Long) {
            try {
                context.startForegroundService(
                    Intent(context, MemberAlarmService::class.java).putExtra(MemberAlarms.AT, at),
                )
            } catch (error: IllegalStateException) {
                // The silent Wake screen still works if the OS refuses a background start.
                Log.w(TAG, "Couldn't start Wake alarm service", error)
            }
        }

        fun stop(context: Context) {
            // A queued start must reach startForeground, then check whether Wake was
            // dismissed. Android treats stopping it before promotion as a crash.
            if (ringingAt == null) return
            context.stopService(Intent(context, MemberAlarmService::class.java))
        }

        fun stopIfDisabled(context: Context, settings: WallSettings) {
            val at = ringingAt ?: return
            if (!settings.wakeAlarmApplies(at, Instant.now())) stop(context)
        }
    }
}
