package io.github.derusto.gocasa.display

import android.content.Context

/** Per-device values shared by the Wall Activity and Display settings. */
internal class WallSettings(context: Context) {
    private val preferences = context.getSharedPreferences("wall", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = preferences.getString("serverUrl", null) ?: BuildConfig.WALL_SERVER_URL
        set(value) = preferences.edit().putString("serverUrl", value).apply()

    var realOff: Boolean
        get() = preferences.getBoolean("realOff", true)
        set(value) = preferences.edit().putBoolean("realOff", value).apply()
}
