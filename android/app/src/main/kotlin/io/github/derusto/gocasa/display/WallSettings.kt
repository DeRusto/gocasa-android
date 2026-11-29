package io.github.derusto.gocasa.display

import android.content.Context
import io.github.derusto.gocasa.display.camerawake.DEFAULT_WAKE_SENSITIVITY

/** Per-device values shared by the Wall Activity and Display settings. */
internal class WallSettings(context: Context) {
    private val preferences = context.getSharedPreferences("wall", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = preferences.getString("serverUrl", null) ?: BuildConfig.WALL_SERVER_URL
        set(value) = preferences.edit().putString("serverUrl", value).apply()

    var realOff: Boolean
        get() = preferences.getBoolean("realOff", true)
        set(value) = preferences.edit().putBoolean("realOff", value).apply()

    /** Wake sensitivity: the score that wakes the screen. Display settings sets it. */
    var wakeSensitivity: Double
        get() = preferences.getFloat("wakeSensitivity", DEFAULT_WAKE_SENSITIVITY.toFloat()).toDouble()
        set(value) = preferences.edit().putFloat("wakeSensitivity", value.toFloat()).apply()
}
