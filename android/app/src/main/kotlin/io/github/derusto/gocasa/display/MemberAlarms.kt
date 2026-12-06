package io.github.derusto.gocasa.display

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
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

    fun schedule(context: Context, settings: WallSettings, deliveredWake: Instant? = null) {
        MemberAlarmService.stopIfDisabled(context, settings)
        val manager = context.getSystemService(AlarmManager::class.java)
        val registeredWakes = settings.registeredMemberWakes
        if (registeredWakes.isEmpty()) {
            // Before the alarm tone was added, all Wake deliveries shared one PendingIntent.
            operation(context, WAKE, PendingIntent.FLAG_NO_CREATE)?.let(manager::cancel)
        }
        if (settings.displayMode != DisplayMode.MEMBER) {
            operation(context, BEDTIME, PendingIntent.FLAG_NO_CREATE)?.let(manager::cancel)
            registeredWakes.forEach { wakeOperation(context, it, PendingIntent.FLAG_NO_CREATE)?.let(manager::cancel) }
            settings.registeredMemberWakes = emptySet()
            return
        }

        val now = Instant.now()
        val schedule = MemberNightSchedule(settings.memberSettings, ZoneId.systemDefault())
        val bedtime = schedule.next(now, MemberScreen.NIGHT).toEpochMilli()
        val nextWake = schedule.next(now, MemberScreen.WAKE)
        val wake = nextWake.toEpochMilli()
        val bedtimeAlarm = checkNotNull(operation(context, BEDTIME, PendingIntent.FLAG_UPDATE_CURRENT, bedtime))
        val wakeAlarm = checkNotNull(wakeOperation(context, nextWake))

        // Rescheduling can run just as a Wake becomes due. Keep that delivery intact
        // until Android sends it, while allowing the following Wake to be registered.
        val dueWake = schedule.latest(now, MemberScreen.WAKE).takeIf {
            it in registeredWakes && it != deliveredWake && now < it.plusMillis(MemberAlarmService.DURATION_MS)
        }
        val keep = setOfNotNull(dueWake, nextWake)
        (registeredWakes - keep).forEach { wakeOperation(context, it, PendingIntent.FLAG_NO_CREATE)?.let(manager::cancel) }
        if (registeredWakes != keep) settings.registeredMemberWakes = keep

        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try {
                val showDisplay = PendingIntent.getActivity(
                    context, 0, Intent(context, WallDisplayActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
                val registered = manager.nextAlarmClock
                if (nextWake !in registeredWakes || registered?.triggerTime != wake || registered.showIntent != showDisplay) {
                    manager.setAlarmClock(AlarmManager.AlarmClockInfo(wake, showDisplay), wakeAlarm)
                }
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
    fun wakeOperation(context: Context, at: Instant, flags: Int = 0): PendingIntent? =
        PendingIntent.getBroadcast(
            context, 0, Intent(context, MemberAlarmReceiver::class.java).setAction(WAKE).apply {
                data = Uri.fromParts("member-wake", at.toEpochMilli().toString(), null)
                putExtra(AT, at.toEpochMilli())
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
        val alarmAt = intent.getLongExtra(MemberAlarms.AT, Long.MIN_VALUE)
        val deliveredWake = if (intent.action == MemberAlarms.WAKE) Instant.ofEpochMilli(alarmAt) else null
        MemberAlarms.schedule(context, settings, deliveredWake)
        // Bedtime, Wake time, a restart or a clock change: start or stop the sleep sound to match.
        MemberSleepSoundService.sync(context)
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
            if (state.screen != expectedScreen || schedule.latest(now, expectedScreen).toEpochMilli() != alarmAt) return
        }

        // If a clock adjustment jumps just past Wake, the old registration may never
        // deliver. Use the same eligibility and dismissal checks as a regular delivery.
        val wake = when (intent.action) {
            MemberAlarms.WAKE -> deliveredWake
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> state.startedAt.takeIf {
                state.screen == MemberScreen.WAKE
            }
            else -> null
        }
        if (wake != null && MemberAlarmService.canStart(settings, wake, now)) {
            MemberAlarmService.start(context, wake.toEpochMilli())
        }

        val power = context.getSystemService(PowerManager::class.java)
        if (!lightScreen && !power.isInteractive) return // Already off.
        if (refreshVisible == null) {
            context.startActivity(Intent(context, WallDisplayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
