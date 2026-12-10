package io.github.derusto.gocasa.display

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberNightScheduleTest {
    private val weekday = MemberSchedule(bedtime = LocalTime.of(20, 0), wakeTime = LocalTime.of(7, 0))
    private val weekend = MemberSchedule(bedtime = LocalTime.of(22, 0), wakeTime = LocalTime.of(9, 0))
    private val settings = MemberSettings(weekday, weekend)
    private val utc = ZoneId.of("UTC")
    private val schedule = MemberNightSchedule(settings, utc)

    @Test
    fun eachTransitionUsesItsOwnDateAcrossTheWeekend() {
        val fridayBedtime = at("2026-12-04T20:00:00Z")
        val saturdayWake = at("2026-12-05T09:00:00Z")
        val sundayBedtime = at("2026-12-06T22:00:00Z")
        val mondayWake = at("2026-12-07T07:00:00Z")

        assertEquals(MemberScreen.DAY, schedule.state(fridayBedtime.minusMillis(1)).screen)
        assertEquals(MemberScreen.NIGHT, schedule.state(fridayBedtime).screen)
        assertEquals(saturdayWake, schedule.state(fridayBedtime).nextWake)
        assertEquals(MemberScreen.NIGHT, schedule.state(saturdayWake.minusMillis(1)).screen)
        assertEquals(MemberScreen.WAKE, schedule.state(saturdayWake).screen)
        assertEquals(MemberScreen.DAY, schedule.state(sundayBedtime.minusMillis(1)).screen)
        assertEquals(MemberScreen.NIGHT, schedule.state(sundayBedtime).screen)
        assertEquals(mondayWake, schedule.state(sundayBedtime).nextWake)
    }

    @Test
    fun aFridayAndSaturdayWeekendUsesTheWeekendScheduleOnThoseDays() {
        val fridaySaturday = MemberNightSchedule(
            settings.copy(weekendDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)),
            utc,
        )
        // Thursday is a weekday; Friday and Saturday use the weekend times; Sunday is a weekday again.
        assertEquals(at("2026-12-03T20:00:00Z"), fridaySaturday.next(at("2026-12-03T12:00:00Z"), MemberScreen.NIGHT))
        assertEquals(at("2026-12-04T22:00:00Z"), fridaySaturday.next(at("2026-12-04T12:00:00Z"), MemberScreen.NIGHT))
        assertEquals(at("2026-12-05T09:00:00Z"), fridaySaturday.next(at("2026-12-05T00:00:00Z"), MemberScreen.WAKE))
        assertEquals(at("2026-12-06T07:00:00Z"), fridaySaturday.next(at("2026-12-06T00:00:00Z"), MemberScreen.WAKE))
    }

    @Test
    fun withNoWeekendDaysEveryDayUsesTheWeekdaySchedule() {
        val everyDay = MemberNightSchedule(settings.copy(weekendDays = emptySet()), utc)
        assertEquals(at("2026-12-05T07:00:00Z"), everyDay.next(at("2026-12-05T00:00:00Z"), MemberScreen.WAKE))
    }

    @Test
    fun wakeExpiresAtThirtyMinutesAndTapDismissesOnlyThatWake() {
        val wake = at("2026-12-05T09:00:00Z")
        val timeout = wake.plusSeconds(30 * 60)
        assertEquals(timeout, schedule.state(wake).refreshAt)
        assertEquals(MemberScreen.WAKE, schedule.state(timeout.minusMillis(1)).screen)
        assertEquals(MemberScreen.DAY, schedule.state(timeout).screen)
        assertEquals(MemberScreen.DAY, schedule.state(wake.plusSeconds(5), dismissedWakeAt = wake).screen)
        assertEquals(MemberScreen.WAKE, schedule.state(wake.plusSeconds(86_400), dismissedWakeAt = wake).screen)
    }

    @Test
    fun manualBedtimeStartsNowAndEndsAtTheNextWakeEvenAfterLateResume() {
        val manual = at("2026-12-04T15:30:00Z")
        val wake = at("2026-12-05T09:00:00Z")
        assertEquals(MemberScreen.DAY, schedule.state(manual).screen)
        assertEquals(manual, schedule.state(manual, manualBedtime = manual).startedAt)
        assertEquals(MemberScreen.NIGHT, schedule.state(wake.minusSeconds(1), manualBedtime = manual).screen)
        assertEquals(MemberScreen.WAKE, schedule.state(wake, manualBedtime = manual).screen)
        assertEquals(MemberScreen.DAY, schedule.state(wake.plusSeconds(1800), manualBedtime = manual).screen)
    }

    @Test
    fun endingNightSuppressesTheCurrentBedtimeButKeepsTheNextTransitions() {
        val bedtime = at("2026-12-04T20:00:00Z")
        val wake = at("2026-12-05T09:00:00Z")
        assertEquals(MemberScreen.DAY, schedule.state(bedtime.plusSeconds(60), dismissedBedtimeAt = bedtime).screen)
        assertEquals(MemberScreen.WAKE, schedule.state(wake, dismissedBedtimeAt = bedtime).screen)
        assertEquals(MemberScreen.NIGHT, schedule.state(at("2026-12-05T22:00:00Z"), dismissedBedtimeAt = bedtime).screen)
        assertEquals(MemberScreen.NIGHT, schedule.state(at("2026-12-03T22:00:00Z"), dismissedBedtimeAt = bedtime).screen)
    }

    @Test
    fun editsAndTimezoneChangesRecomputeFromTheCurrentSchedule() {
        val now = at("2026-12-05T08:00:00Z")
        val edited = settings.copy(weekend = weekend.copy(wakeTime = LocalTime.of(8, 15)))
        assertEquals(at("2026-12-05T09:00:00Z"), schedule.state(now).nextWake)
        assertEquals(at("2026-12-05T08:15:00Z"), MemberNightSchedule(edited, utc).state(now).nextWake)
        assertEquals(
            at("2026-12-05T16:15:00Z"),
            MemberNightSchedule(edited, ZoneId.of("America/Los_Angeles")).state(now).nextWake,
        )
    }

    @Test
    fun springGapMovesWakeForwardAndFallOverlapRunsItOnce() {
        val localZone = ZoneId.of("America/Los_Angeles")
        val spring = MemberNightSchedule(settings.copy(weekend = weekend.copy(wakeTime = LocalTime.of(2, 30))), localZone)
        assertEquals(
            at("2026-03-08T10:00:00Z"),
            spring.next(at("2026-03-08T09:00:00Z"), MemberScreen.WAKE),
        )
        val fall = MemberNightSchedule(settings.copy(weekend = weekend.copy(wakeTime = LocalTime.of(1, 30))), localZone)
        assertEquals(at("2026-11-01T08:30:00Z"), fall.next(at("2026-11-01T08:00:00Z"), MemberScreen.WAKE))
        assertEquals(at("2026-11-02T15:00:00Z"), fall.next(at("2026-11-01T09:00:00Z"), MemberScreen.WAKE))
    }

    @Test
    fun springGapDoesNotMoveBedtimePastWakeAndBackIntoNight() {
        val spring = MemberNightSchedule(
            settings.copy(weekend = MemberSchedule(bedtime = LocalTime.of(2, 30), wakeTime = LocalTime.of(3, 0))),
            ZoneId.of("America/Los_Angeles"),
        )
        assertEquals(MemberScreen.WAKE, spring.state(at("2026-03-08T10:00:00Z")).screen)
        assertEquals(MemberScreen.DAY, spring.state(at("2026-03-08T11:00:00Z")).screen)
        assertEquals(MemberScreen.DAY, spring.state(at("2026-03-08T22:00:00Z")).screen)
    }

    @Test
    fun bedtimeBridgeOnlyAcceptsItsMessageType() {
        assertTrue(WallBridge.isStartBedtime("""{"type":"startBedtime"}"""))
        assertFalse(WallBridge.isStartBedtime("""{"type":"state","screen":"night-black"}"""))
        assertFalse(WallBridge.isStartBedtime("""{"type":"wake"}"""))
        assertFalse(WallBridge.isStartBedtime("startBedtime"))
    }

    private fun at(value: String) = Instant.parse(value)
}
