package io.github.derusto.gocasa.display

import android.content.Context
import android.util.Log
import io.github.derusto.gocasa.display.camerawake.DEFAULT_WAKE_SENSITIVITY
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.update.LatestRelease
import java.time.Instant
import java.time.ZoneId

private const val MAX_REMEMBERED_SUNRISES = 8
private val SUNRISE_STATE_WRITE_LOCK = Any()

/** Per-device values shared by the Wall Activity and Display settings. */
internal class WallSettings(private val context: Context) {
    private val preferences = context.getSharedPreferences("wall", Context.MODE_PRIVATE)

    var displayMode: DisplayMode
        get() = DisplayMode.fromStoredValue(preferences.getString("displayMode", null))
        set(value) {
            preferences.edit().putString("displayMode", value.storedValue)
                .apply {
                    if (value == DisplayMode.WALL) {
                        remove("manualBedtime").remove("dismissedBedtimeAt").remove("dismissedWakeAt").remove("lockedNightAt")
                    }
                }.apply()
            MemberAlarms.schedule(context, this)
            MemberSleepSoundService.sync(context)
        }

    /** The GoCasa server the Wall opens, or null until one is picked. */
    var savedServer: SavedServer?
        get() = preferences.getString("serverUrl", null)?.let { SavedServer(preferences.getString("serverName", null), it) }
        set(value) = saveServer(value, keepMember = value?.url == savedServer?.url)

    /** DNS-SD rediscovered the same server at a different address. */
    fun relocateServer(server: SavedServer) = saveServer(server, keepMember = true)

    private fun saveServer(server: SavedServer?, keepMember: Boolean) {
        preferences.edit()
            .putString("serverUrl", server?.url)
            .putString("serverName", server?.name)
            .apply { if (!keepMember) remove("memberId") }
            .apply()
    }

    val memberId: Long?
        get() = preferences.getLong("memberId", 0).takeIf { it > 0 }

    fun showMember(id: Long) {
        preferences.edit()
            .putLong("memberId", id)
            .putString("displayMode", DisplayMode.MEMBER.storedValue)
            .apply()
        MemberAlarms.schedule(context, this)
        MemberSleepSoundService.sync(context)
    }

    var memberSettings: MemberSettings
        get() = MemberSettings.read(preferences.getString("memberSettings", null))
        set(value) {
            val previous = memberSettings
            preferences.edit().putString("memberSettings", value.encode()).apply()
            if (previous.weekday != value.weekday || previous.weekend != value.weekend) {
                MemberAlarms.schedule(context, this)
            }
            MemberSleepSoundService.sync(context)
        }

    private fun timestamp(key: String): Instant? =
        preferences.getLong(key, Long.MIN_VALUE).takeUnless { it == Long.MIN_VALUE }?.let(Instant::ofEpochMilli)

    fun resolveMemberNight(now: Instant): MemberNightState {
        val schedule = MemberNightSchedule(memberSettings, ZoneId.systemDefault())
        val request = timestamp("manualBedtime")
        var manual = request
        if (request != null) {
            // A backward clock correction moves an active manual bedtime with the clock.
            // Once a wake has elapsed, discard the request so it can't reappear after a correction.
            manual = request.coerceAtMost(now).takeIf { it >= schedule.latest(now, MemberScreen.WAKE) }
            if (manual != request) preferences.edit().apply {
                if (manual == null) remove("manualBedtime") else putLong("manualBedtime", manual.toEpochMilli())
            }.apply()
        }
        return schedule.state(now, manual, timestamp("dismissedBedtimeAt"), timestamp("dismissedWakeAt"))
    }

    fun startMemberBedtime(now: Instant) {
        preferences.edit().putLong("manualBedtime", now.toEpochMilli()).apply()
    }

    fun endMemberNight(now: Instant) {
        val bedtime = MemberNightSchedule(memberSettings, ZoneId.systemDefault()).latest(now, MemberScreen.NIGHT)
        preferences.edit().remove("manualBedtime").putLong("dismissedBedtimeAt", bedtime.toEpochMilli()).apply()
    }

    fun dismissMemberWake(startedAt: Instant) {
        preferences.edit().putLong("dismissedWakeAt", startedAt.toEpochMilli()).apply()
    }

    /** The Wake whose one-shot sun animation has already started, including across process restarts. */
    val sunriseShownAt: Instant?
        get() = timestamp("sunriseShownAt")

    fun hasShownSunrise(at: Instant) = at.toEpochMilli().toString() in
        preferences.getStringSet("sunriseShownWakes", emptySet()).orEmpty() || sunriseShownAt == at

    fun markSunriseShown(at: Instant) {
        val key = at.toEpochMilli().toString()
        val wakes = preferences.getStringSet("sunriseShownWakes", emptySet()).orEmpty().toMutableSet().apply { add(key) }
            .sortedByDescending(String::toLong).take(MAX_REMEMBERED_SUNRISES).toSet()
        val editor = preferences.edit()
            .putLong("sunriseShownAt", at.toEpochMilli())
            .putStringSet("sunriseShownWakes", wakes)
        // SharedPreferences.apply updates the in-memory value immediately, so a recreated
        // Activity won't replay. Commit on a worker so Wake delivery and alarm startup stay clear.
        editor.apply()
        Thread({
            synchronized(SUNRISE_STATE_WRITE_LOCK) {
                val latest = preferences.getLong("sunriseShownAt", at.toEpochMilli())
                val latestWakes = preferences.getStringSet("sunriseShownWakes", wakes).orEmpty().toSet()
                if (!preferences.edit()
                        .putLong("sunriseShownAt", latest)
                        .putStringSet("sunriseShownWakes", latestWakes)
                        .commit()
                ) {
                    Log.e("WallSettings", "Could not persist the Member sunrise marker")
                }
            }
        }, "member-sunrise-state").apply {
            isDaemon = true
            start()
        }
    }

    fun wakeAlarmApplies(at: Instant, now: Instant): Boolean {
        if (displayMode != DisplayMode.MEMBER) return false
        val state = resolveMemberNight(now)
        if (state.screen != MemberScreen.WAKE || state.startedAt != at) return false
        val schedule = MemberNightSchedule(memberSettings, ZoneId.systemDefault())
        return schedule.wakeAlarmEnabled(at)
    }

    fun claimWakeAlarm(at: Instant): Boolean {
        if (timestamp("lastWakeAlarm") == at) return false
        preferences.edit().putLong("lastWakeAlarm", at.toEpochMilli()).apply()
        return true
    }

    var lockedNightAt: Instant?
        get() = timestamp("lockedNightAt")
        set(value) = preferences.edit().apply {
            if (value == null) remove("lockedNightAt") else putLong("lockedNightAt", value.toEpochMilli())
        }.apply()

    var registeredMemberWakes: Set<Instant>
        get() = preferences.getStringSet("registeredMemberWakes", emptySet()).orEmpty()
            .mapNotNullTo(mutableSetOf()) { it.toLongOrNull()?.let(Instant::ofEpochMilli) }
        set(value) = preferences.edit().putStringSet(
            "registeredMemberWakes", value.mapTo(mutableSetOf()) { it.toEpochMilli().toString() },
        ).apply()

    var realOff: Boolean
        get() = preferences.getBoolean("realOff", true)
        set(value) = preferences.edit().putBoolean("realOff", value).apply()

    /** First-run setup has reached Done once. After that, launch only reopens a lost required step. */
    var setupFinished: Boolean
        get() = preferences.getBoolean("setupFinished", false)
        set(value) = preferences.edit().putBoolean("setupFinished", value).apply()

    /** The camera permission has been asked for at least once, from setup or the Wall. */
    var cameraAsked: Boolean
        get() = preferences.getBoolean("cameraAsked", false)
        set(value) = preferences.edit().putBoolean("cameraAsked", value).apply()

    /** The Wall's one-time camera prompt, for a `state` with Camera wake on, has been shown. */
    var cameraPromptShown: Boolean
        get() = preferences.getBoolean("cameraPromptShown", false)
        set(value) = preferences.edit().putBoolean("cameraPromptShown", value).apply()

    /** Wake sensitivity: the score that wakes the screen. Display settings sets it. */
    var wakeSensitivity: Double
        get() = preferences.getFloat("wakeSensitivity", DEFAULT_WAKE_SENSITIVITY.toFloat()).toDouble()
        set(value) = preferences.edit().putFloat("wakeSensitivity", value.toFloat()).apply()

    /** The latest stable release the last update check found, or null if it found none. */
    var latestRelease: LatestRelease?
        get() {
            val version = preferences.getString("latestVersion", null) ?: return null
            return LatestRelease(version, preferences.getString("latestApkUrl", null) ?: return null)
        }
        set(value) = preferences.edit()
            .putString("latestVersion", value?.version)
            .putString("latestApkUrl", value?.apkUrl)
            .apply()
}
