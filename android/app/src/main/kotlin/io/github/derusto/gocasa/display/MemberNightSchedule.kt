package io.github.derusto.gocasa.display

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class MemberScreen { DAY, NIGHT, WAKE }

internal data class MemberNightState(
    val screen: MemberScreen,
    val startedAt: Instant,
    val nextWake: Instant,
    val refreshAt: Instant,
)

/** Each time belongs to the local date on which it occurs, even across a weekend or DST change. */
internal class MemberNightSchedule(private val settings: MemberSettings, private val zone: ZoneId) {
    private fun scheduleFor(date: LocalDate) = when (date.dayOfWeek) {
        DayOfWeek.SATURDAY, DayOfWeek.SUNDAY -> settings.weekend
        else -> settings.weekday
    }

    fun wakeAlarmEnabled(at: Instant) = scheduleFor(at.atZone(zone).toLocalDate()).alarm

    private fun transition(date: LocalDate, screen: MemberScreen): Instant {
        val schedule = scheduleFor(date)
        val time = if (screen == MemberScreen.NIGHT) schedule.bedtime else schedule.wakeTime
        val local = date.atTime(time)
        // Times skipped by a spring-forward transition run at the first valid instant.
        // Shifting by the gap's duration could make Bedtime happen after Wake time.
        val gap = zone.rules.getTransition(local)?.takeIf { it.isGap }
        return gap?.instant ?: local.atZone(zone).toInstant()
    }

    fun next(now: Instant, screen: MemberScreen): Instant {
        val today = now.atZone(zone).toLocalDate()
        return generateSequence(today) { it.plusDays(1) }
            .map { transition(it, screen) }.first { it > now }
    }

    fun latest(now: Instant, screen: MemberScreen): Instant {
        val today = now.atZone(zone).toLocalDate()
        return generateSequence(today) { it.minusDays(1) }
            .map { transition(it, screen) }.first { it <= now }
    }

    fun state(
        now: Instant,
        manualBedtime: Instant? = null,
        dismissedBedtimeAt: Instant? = null,
        dismissedWakeAt: Instant? = null,
    ): MemberNightState {
        val bedtime = latest(now, MemberScreen.NIGHT)
        val wake = latest(now, MemberScreen.WAKE)
        // A manual bedtime survives recreation and an offline server. A Wake time after
        // the request ends it, even when the app missed that Wake time while stopped.
        val manual = manualBedtime?.takeIf { it >= wake }
        val nextWake = next(now, MemberScreen.WAKE)
        val nextTransition = minOf(nextWake, next(now, MemberScreen.NIGHT))
        if (manual != null || bedtime > wake && bedtime != dismissedBedtimeAt) {
            return MemberNightState(MemberScreen.NIGHT, manual ?: bedtime, nextWake, nextTransition)
        }
        val wakeEnds = wake.plus(WAKE_DURATION)
        if (wake >= bedtime && wake != dismissedWakeAt && now < wakeEnds) {
            return MemberNightState(MemberScreen.WAKE, wake, nextWake, minOf(wakeEnds, nextTransition))
        }
        return MemberNightState(MemberScreen.DAY, maxOf(bedtime, wake), nextWake, nextTransition)
    }

    companion object {
        private val WAKE_DURATION = Duration.ofMinutes(30)
    }
}
