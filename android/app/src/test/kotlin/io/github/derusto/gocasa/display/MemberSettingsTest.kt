package io.github.derusto.gocasa.display

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MemberSettingsTest {
    @Test
    fun settingsRoundTripWithSeparateWeekdayAndWeekendSchedules() {
        val settings = MemberSettings(
            weekday = MemberSchedule(LocalTime.of(20, 15), LocalTime.of(6, 45), alarm = true),
            weekend = MemberSchedule(LocalTime.of(22, 30), LocalTime.MIDNIGHT, alarm = false),
            nightLight = false,
            sleepSound = SleepSound.WAVES,
            sleepVolume = 73,
        )

        assertEquals(settings, MemberSettings.read(settings.encode()))
    }

    @Test
    fun oldInstallsAndDamagedRecordsUseDefaults() {
        assertEquals(MemberSettings(), MemberSettings.read(null))
        assertEquals(MemberSettings(), MemberSettings.read("invalid"))
    }

    @Test
    fun invalidStoredFieldsFallBackIndividually() {
        val settings = MemberSettings.read(
            """{"weekday":{"bedtime":"24:00","wakeTime":"06:23","alarm":true},"weekend":{"bedtime":"21:30:22"},"nightLight":"false","sleepSound":"unknown","sleepVolume":101}""",
        )
        val defaults = MemberSettings()

        assertEquals(
            defaults.copy(weekday = defaults.weekday.copy(wakeTime = LocalTime.of(6, 23), alarm = true)),
            settings,
        )
    }

    @Test
    fun writesAcceptMinutePrecisionAndVolumeEndpoints() {
        assertEquals(0, MemberSettings.read(MemberSettings(sleepVolume = 0).encode()).sleepVolume)
        assertEquals(100, MemberSettings.read(MemberSettings(sleepVolume = 100).encode()).sleepVolume)
        assertThrows(IllegalArgumentException::class.java) { MemberSettings(sleepVolume = -1) }
        assertThrows(IllegalArgumentException::class.java) { MemberSettings(sleepVolume = 101) }
        assertThrows(IllegalArgumentException::class.java) {
            MemberSchedule(LocalTime.of(20, 0, 1), LocalTime.of(7, 0))
        }
    }
}
