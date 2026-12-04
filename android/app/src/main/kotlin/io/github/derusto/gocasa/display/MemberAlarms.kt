package io.github.derusto.gocasa.display

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import java.time.Instant
import java.time.ZoneId

/** One alarm per local transition. The Wake time is an alarm clock even with sound off. */
internal object MemberAlarms {
    const val BEDTIME = "io.github.derusto.gocasa.display.MEMBER_BEDTIME"
    const val WAKE = "io.github.derusto.gocasa.display.MEMBER_WAKE"
    const val AT = "at"
    // Only set while the Member display is resumed. Receivers and activities run on the main thread.
    var refreshVisible: (() -> Unit)? = null

    fun schedule(context: Context, settings: WallSettings) {
        MemberAlarmService.stopIfDisabled(context, settings)
        val manager = context.getSystemService(AlarmManager::class.java)
        if (settings.displayMode != DisplayMode.MEMBER) {
            for (action in listOf(BEDTIME, WAKE)) {
                operation(context, action, PendingIntent.FLAG_NO_CREATE)?.let(manager::cancel)
            }
            return
        }

        val now = Instant.now()
        val schedule = MemberNightSchedule(settings.memberSettings, ZoneId.systemDefault())
        val bedtime = schedule.next(now, MemberScreen.NIGHT).toEpochMilli()
        val wake = schedule.next(now, MemberScreen.WAKE).toEpochMilli()
        val bedtimeAlarm = checkNotNull(operation(context, BEDTIME, PendingIntent.FLAG_UPDATE_CURRENT, bedtime))
        val wakeAlarm = checkNotNull(operation(context, WAKE, PendingIntent.FLAG_UPDATE_CURRENT, wake))

        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try {
                val showDisplay = PendingIntent.getActivity(
                    context, 0, Intent(context, WallActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(wake, showDisplay), wakeAlarm)
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, bedtime, bedtimeAlarm)
                return
            } catch (_: SecurityException) {
                // Exact alarm access can change between the check and the calls.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, wakeAlarm)
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, bedtime, bedtimeAlarm)
    }

    private fun operation(context: Context, action: String, flags: Int, at: Long? = null): PendingIntent? =
        PendingIntent.getBroadcast(
            context, 0, Intent(context, MemberAlarmReceiver::class.java).setAction(action).apply {
                if (at != null) putExtra(AT, at)
            }, flags or PendingIntent.FLAG_IMMUTABLE,
        )
}

class MemberAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = WallSettings(context)
        if (settings.displayMode != DisplayMode.MEMBER) return
        val now = Instant.ofEpochMilli(System.currentTimeMillis())
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) settings.lockedNightAt = null
        val wasLocked = settings.lockedNightAt != null
        MemberAlarms.schedule(context, settings)
        val refreshVisible = MemberAlarms.refreshVisible
        refreshVisible?.invoke()

        val expectedScreen = when (intent.action) {
            MemberAlarms.BEDTIME -> MemberScreen.NIGHT
            MemberAlarms.WAKE -> MemberScreen.WAKE
            else -> null
        }
        val state = settings.resolveMemberNight(now)
        val lightScreen = state.screen != MemberScreen.NIGHT || settings.memberSettings.nightLight
        if (expectedScreen == null) {
            // The old alarm may have been skipped by the clock change, even if power
            // rather than the Display app turned the screen off.
            if (!lightScreen || !wasLocked && state.screen != MemberScreen.WAKE) return
        } else {
            val schedule = MemberNightSchedule(settings.memberSettings, ZoneId.systemDefault())
            val alarmAt = intent.getLongExtra(MemberAlarms.AT, Long.MIN_VALUE)
            if (state.screen != expectedScreen || schedule.latest(now, expectedScreen).toEpochMilli() != alarmAt) return
            if (expectedScreen == MemberScreen.WAKE) {
                val wake = Instant.ofEpochMilli(alarmAt)
                if (settings.wakeAlarmApplies(wake, now) && now < wake.plusMillis(MemberAlarmService.DURATION_MS)) {
                    MemberAlarmService.start(context, alarmAt)
                }
            }
        }

        val power = context.getSystemService(PowerManager::class.java)
        if (!lightScreen && !power.isInteractive) return // Already off.
        if (refreshVisible == null) {
            context.startActivity(Intent(context, WallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (lightScreen && !power.isInteractive) wakeScreen(power)
    }

    @Suppress("DEPRECATION") // Same screen-on fallback as Camera wake when a background launch is refused.
    private fun wakeScreen(power: PowerManager) {
        power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "gocasa:member-transition",
        ).acquire(5_000)
    }
}
