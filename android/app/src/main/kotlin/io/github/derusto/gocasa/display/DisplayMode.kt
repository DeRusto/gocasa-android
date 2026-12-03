package io.github.derusto.gocasa.display

/** A device has one display mode. An older install with no saved choice is a Wall display. */
internal enum class DisplayMode(val storedValue: String) {
    WALL("wall"),
    MEMBER("member");

    companion object {
        fun fromStoredValue(value: String?): DisplayMode = entries.firstOrNull { it.storedValue == value } ?: WALL
    }
}
