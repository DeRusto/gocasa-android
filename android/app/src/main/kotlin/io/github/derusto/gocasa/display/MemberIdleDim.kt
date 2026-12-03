package io.github.derusto.gocasa.display

import android.os.Handler
import android.os.Looper
import android.view.Window

/** Member displays stay on and dim only their own window after five idle minutes. */
internal class MemberIdleDim(private val window: Window) {
    private val main = Handler(Looper.getMainLooper())
    private val dim = Runnable { setBrightness(0.2f) }

    fun touch() {
        setBrightness(1f)
        main.removeCallbacks(dim)
        main.postDelayed(dim, IDLE_MS)
    }

    fun pause() = main.removeCallbacks(dim)

    private fun setBrightness(brightness: Float) {
        val attributes = window.attributes
        if (attributes.screenBrightness != brightness) {
            attributes.screenBrightness = brightness
            window.attributes = attributes
        }
    }

    private companion object {
        const val IDLE_MS = 5 * 60_000L
    }
}
