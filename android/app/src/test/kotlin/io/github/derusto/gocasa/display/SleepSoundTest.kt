package io.github.derusto.gocasa.display

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundTest {
    private val schedule = MemberSchedule(bedtime = LocalTime.of(20, 0), wakeTime = LocalTime.of(7, 0))
    private val rain = MemberSettings(schedule, schedule, sleepSound = SleepSound.RAIN, sleepVolume = 40)
    private val utc = ZoneId.of("UTC")
    private val bedtime = Instant.parse("2026-12-03T20:00:00Z")
    private val wake = Instant.parse("2026-12-04T07:00:00Z")

    private fun plan(
        at: Instant,
        settings: MemberSettings = rain,
        mode: DisplayMode = DisplayMode.MEMBER,
        manualBedtime: Instant? = null,
        dismissedBedtimeAt: Instant? = null,
    ) = SleepSoundPlan.of(mode, settings, MemberNightSchedule(settings, utc).state(at, manualBedtime, dismissedBedtimeAt))

    @Test
    fun playsTheChosenSoundFromBedtimeUntilWakeTime() {
        assertNull(plan(bedtime.minusMillis(1)))
        assertEquals(SleepSoundPlan(SleepSound.RAIN, SleepSoundPlan.gain(40), wake), plan(bedtime))
        assertEquals(wake, plan(bedtime)?.checkAgainAt)
        assertEquals(SleepSound.RAIN, plan(wake.minusMillis(1))?.sound)
        assertNull(plan(wake))
        assertNull(plan(wake.plusSeconds(3600)))
    }

    @Test
    fun eachSoundIsPlayedAsChosen() {
        for (sound in listOf(SleepSound.WHITE_NOISE, SleepSound.RAIN, SleepSound.WAVES)) {
            assertEquals(sound, plan(bedtime, rain.copy(sleepSound = sound))?.sound)
        }
    }

    @Test
    fun offSilentVolumeOrWallModePlayNothing() {
        assertNull(plan(bedtime, rain.copy(sleepSound = SleepSound.OFF)))
        assertNull(plan(bedtime, rain.copy(sleepVolume = 0)))
        assertNull(plan(bedtime, mode = DisplayMode.WALL))
    }

    @Test
    fun theBedtimeButtonStartsItAndEndingTheNightEarlyStopsIt() {
        val afternoon = Instant.parse("2026-12-03T16:00:00Z")
        assertNull(plan(afternoon))
        // It plays from the button press and checks again at the scheduled Bedtime, where it carries on.
        val pressed = plan(afternoon, manualBedtime = afternoon.minusSeconds(60))
        assertEquals(SleepSound.RAIN, pressed?.sound)
        assertEquals(bedtime, pressed?.checkAgainAt)
        assertNull(plan(bedtime.plusSeconds(60), dismissedBedtimeAt = bedtime))
    }

    @Test
    fun volumeFollowsALoudnessCurveAndStaysConservative() {
        assertEquals(0f, SleepSoundPlan.gain(0), 0f)
        assertEquals(1f, SleepSoundPlan.gain(100), 0f)
        assertEquals(0.25f, SleepSoundPlan.gain(50), 0.0001f)
        val gains = MemberSettings.VOLUME_RANGE.map(SleepSoundPlan::gain)
        assertTrue(gains.zipWithNext().all { (a, b) -> b > a })
    }
}
