package io.github.derusto.gocasa.display

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class MemberSchedule(
    val bedtime: LocalTime = LocalTime.of(20, 0),
    val wakeTime: LocalTime = LocalTime.of(7, 0),
    val alarm: Boolean = false,
) {
    init {
        require(bedtime == bedtime.withSecond(0).withNano(0) && wakeTime == wakeTime.withSecond(0).withNano(0))
    }

    fun encode() = JSONObject()
        .put("bedtime", bedtime.toString())
        .put("wakeTime", wakeTime.toString())
        .put("alarm", alarm)

    companion object {
        fun read(json: JSONObject?): MemberSchedule {
            val defaults = MemberSchedule()
            return MemberSchedule(
                bedtime = json?.time("bedtime") ?: defaults.bedtime,
                wakeTime = json?.time("wakeTime") ?: defaults.wakeTime,
                alarm = json?.opt("alarm") as? Boolean ?: defaults.alarm,
            )
        }

        private fun JSONObject.time(key: String): LocalTime? {
            val value = opt(key) as? String ?: return null
            return try {
                LocalTime.parse(value).takeIf { it.second == 0 && it.nano == 0 }
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }
}

internal enum class SleepSound(val storedValue: String) {
    OFF("off"), WHITE_NOISE("white-noise"), RAIN("rain"), WAVES("waves"),
}

/**
 * Local settings for this device, independent of the Household's Night mode.
 * [weekendDays] use [weekend]; every other day uses [weekday].
 */
internal data class MemberSettings(
    val weekday: MemberSchedule = MemberSchedule(),
    val weekend: MemberSchedule = MemberSchedule(),
    val nightLight: Boolean = true,
    val sleepSound: SleepSound = SleepSound.OFF,
    val sleepVolume: Int = 50,
    val weekendDays: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
) {
    init {
        require(sleepVolume in VOLUME_RANGE)
    }

    fun encode(): String = JSONObject()
        .put("weekday", weekday.encode())
        .put("weekend", weekend.encode())
        .put("nightLight", nightLight)
        .put("sleepSound", sleepSound.storedValue)
        .put("sleepVolume", sleepVolume)
        .put("weekendDays", JSONArray(weekendDays.sorted().map(DayOfWeek::getValue)))
        .toString()

    companion object {
        val VOLUME_RANGE = 0..100

        fun read(stored: String?): MemberSettings {
            val defaults = MemberSettings()
            if (stored == null) return defaults
            val json = try {
                JSONObject(stored)
            } catch (_: JSONException) {
                return defaults
            }
            return MemberSettings(
                weekday = MemberSchedule.read(json.optJSONObject("weekday")),
                weekend = MemberSchedule.read(json.optJSONObject("weekend")),
                nightLight = json.opt("nightLight") as? Boolean ?: defaults.nightLight,
                sleepSound = SleepSound.entries.firstOrNull { it.storedValue == json.opt("sleepSound") }
                    ?: defaults.sleepSound,
                sleepVolume = (json.opt("sleepVolume") as? Int)?.takeIf { it in VOLUME_RANGE } ?: defaults.sleepVolume,
                weekendDays = json.optJSONArray("weekendDays")?.days() ?: defaults.weekendDays,
            )
        }

        /** ISO day numbers, Monday 1 to Sunday 7; null if any entry isn't one. */
        private fun JSONArray.days(): Set<DayOfWeek>? = (0 until length())
            .map { (opt(it) as? Int)?.takeIf { day -> day in 1..7 }?.let(DayOfWeek::of) ?: return null }
            .toSet()
    }
}
