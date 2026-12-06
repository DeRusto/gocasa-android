package io.github.derusto.gocasa.display

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.time.Duration
import java.time.Instant

/**
 * Plays the Member display's sleep sound from Bedtime to Wake time as a mediaPlayback
 * foreground service, so it keeps playing with the screen off and on a low-RAM device.
 * It reads the settings and the Night schedule itself and releases everything the
 * moment they no longer call for a sound.
 */
class MemberSleepSoundService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val nextCheck = Runnable { reconcile() }
    private val player = SleepSoundPlayer { sound, gain ->
        AudioTrackSleepSound(sound, gain, onFailed = { output -> main.post { onOutputFailed(output) } })
    }
    private var wakeLock: PowerManager.WakeLock? = null
    private var promoted = false
    private var finishing = false
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Promote first, even if the plan has already ended: stopping a service that was
        // started in the foreground before it promotes itself crashes the app.
        startForeground(NOTIFICATION_ID, notification())
        promoted = true
        // A start that arrives after finish() but before onDestroy keeps this instance:
        // stopSelf(startId) ignores a stop older than the newest start.
        finishing = false
        lastStartId = startId
        reconcile()
        // If the low-RAM killer ends the process mid-night, Android restarts the service and it resumes.
        return START_STICKY
    }

    private fun reconcile() {
        main.removeCallbacks(nextCheck)
        val now = Instant.ofEpochMilli(System.currentTimeMillis())
        val plan = SleepSoundPlan.current(WallSettings(this), now) ?: return finish()
        if (!player.play(plan)) return retryLater()
        val left = Duration.between(now, plan.checkAgainAt).toMillis()
        holdCpu(left + WAKE_LOCK_MARGIN_MS)
        // The Bedtime and Wake alarms also call sync. This timer is the fallback, and
        // the hourly cap catches a clock change that delivers no broadcast.
        main.postDelayed(nextCheck, left.coerceIn(1, MAX_CHECK_MS))
    }

    /** The audio thread must keep feeding the track with the screen off. */
    private fun holdCpu(forMs: Long) {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gocasa:sleep-sound")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(forMs.coerceIn(WAKE_LOCK_MARGIN_MS, MAX_WAKE_LOCK_MS))
    }

    /** The track failed or couldn't open, say while audioserver restarts: stay in the foreground and try again. */
    private fun onOutputFailed(output: SleepSoundOutput) {
        // Ignore a late report from a track already replaced, or from a destroyed service.
        if (!finishing && player.failed(output)) retryLater()
    }

    private fun retryLater() {
        Log.w(TAG, "Sleep sound failed; retrying in ${RETRY_MS / 1000} s")
        player.release()
        main.removeCallbacks(nextCheck)
        holdCpu(RETRY_MS + WAKE_LOCK_MARGIN_MS)
        main.postDelayed(nextCheck, RETRY_MS)
    }

    private fun finish() {
        finishing = true
        release()
        stopSelf(lastStartId)
    }

    private fun release() {
        main.removeCallbacks(nextCheck)
        player.release()
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.member_sleep_sound), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
            },
        )
        val showDisplay = PendingIntent.getActivity(
            this, 0, Intent(this, WallDisplayActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.member_sleep_sound_playing))
            .setContentIntent(showDisplay)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        finishing = true
        release()
        if (current === this) current = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    internal companion object {
        private const val TAG = "MemberSleepSound"
        private const val CHANNEL = "member-sleep-sound"
        private const val NOTIFICATION_ID = 4
        private const val MAX_CHECK_MS = 60 * 60_000L
        private const val RETRY_MS = 5_000L
        private const val WAKE_LOCK_MARGIN_MS = 60_000L
        private const val MAX_WAKE_LOCK_MS = 2 * MAX_CHECK_MS

        // Main thread only. Set from onCreate to onDestroy.
        private var current: MemberSleepSoundService? = null

        /** Starts, updates or stops the sleep sound to match the settings and schedule now. */
        fun sync(context: Context) {
            val app = context.applicationContext
            if (Looper.myLooper() != Looper.getMainLooper()) {
                Handler(Looper.getMainLooper()).post { sync(app) }
                return
            }
            val running = current
            when {
                // A queued start reads the newest settings when it runs.
                running != null && !running.promoted -> return
                running != null && !running.finishing -> return running.reconcile()
            }
            val plan = SleepSoundPlan.current(WallSettings(app), Instant.ofEpochMilli(System.currentTimeMillis()))
                ?: return
            try {
                app.startForegroundService(Intent(app, MemberSleepSoundService::class.java))
            } catch (error: IllegalStateException) {
                // Android 12+ may refuse a start from the background; the Night screen retries when shown.
                Log.w(TAG, "Couldn't start sleep sound for ${plan.sound}", error)
            }
        }
    }
}
