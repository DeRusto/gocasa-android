package io.github.derusto.gocasa.display

import android.content.Context
import io.github.derusto.gocasa.display.camerawake.DEFAULT_WAKE_SENSITIVITY
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.update.LatestRelease

/** Per-device values shared by the Wall Activity and Display settings. */
internal class WallSettings(context: Context) {
    private val preferences = context.getSharedPreferences("wall", Context.MODE_PRIVATE)

    var displayMode: DisplayMode
        get() = DisplayMode.fromStoredValue(preferences.getString("displayMode", null))
        set(value) = preferences.edit().putString("displayMode", value.storedValue).apply()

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
    }

    var memberSettings: MemberSettings
        get() = MemberSettings.read(preferences.getString("memberSettings", null))
        set(value) = preferences.edit().putString("memberSettings", value.encode()).apply()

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
