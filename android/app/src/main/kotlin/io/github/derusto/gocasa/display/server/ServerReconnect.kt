package io.github.derusto.gocasa.display.server

/** The saved GoCasa server: its DNS-SD instance name (null when typed in) and the URL to open. */
internal data class SavedServer(val name: String?, val url: String)

/**
 * Finds the saved server again after its URL stopped loading: the saved URL if it answers once
 * more, else the same instance name resolved afresh. Both functions block: call off the main thread.
 */
internal class ServerReconnect(
    private val resolve: (name: String) -> String?,
    private val isHealthy: (url: String) -> Boolean,
) {
    /** The server to load, with its URL updated if it moved, or null if GoCasa can't be reached. */
    fun reach(saved: SavedServer): SavedServer? {
        if (isHealthy(saved.url)) return saved
        val name = saved.name ?: return null
        val url = resolve(name)?.takeIf(isHealthy) ?: return null
        return SavedServer(name, url)
    }
}

/**
 * When the saved URL stops loading, the Wall first reconnects quietly; failing again before a page
 * loads shows "Can't reach GoCasa", which keeps retrying until a page loads.
 */
internal class ReconnectEpisode {
    enum class Step { QUIET_RECONNECT, SHOW_CANT_REACH }

    private var quietTried = false

    fun loadFailed(): Step {
        if (quietTried) return Step.SHOW_CANT_REACH
        quietTried = true
        return Step.QUIET_RECONNECT
    }

    fun loaded() {
        quietTried = false
    }
}
