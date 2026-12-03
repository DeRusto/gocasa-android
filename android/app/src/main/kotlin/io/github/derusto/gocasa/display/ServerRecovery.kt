package io.github.derusto.gocasa.display

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.server.HealthCheck
import io.github.derusto.gocasa.display.server.ReconnectEpisode
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.server.ServerDiscovery
import io.github.derusto.gocasa.display.server.ServerReconnect
import java.util.concurrent.Executors

/**
 * Brings the Wall back when the saved URL stops loading: a quiet reconnect first, then the
 * "Can't reach GoCasa" screen, which retries until GoCasa answers and offers to pick again.
 */
internal class ServerRecovery(
    private val activity: Activity,
    private val settings: WallSettings,
    private val onReached: (SavedServer) -> Unit,
    onPickAgain: () -> Unit,
) {
    private val episode = ReconnectEpisode()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val reconnect = ServerReconnect(
        resolve = { name -> ServerDiscovery.resolveUrl(activity, name, RESOLVE_TIMEOUT_MS) },
        isHealthy = { url -> HealthCheck.check(url) == HealthCheck.Result.OK },
    )
    private val retry = Runnable(::attempt)
    private val probe = object : Runnable {
        override fun run() {
            if (!attempting && !showingCantReach) attempt()
            main.postDelayed(this, RETRY_MS)
        }
    }
    private var attempting = false
    private lateinit var retrying: TextView

    /** The "Can't reach GoCasa" screen, hidden until a quiet reconnect fails. */
    val cantReachScreen: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true
        addView(TextView(activity).apply {
            text = activity.getString(R.string.unreachable_title)
            textSize = 32f
            setTextColor(Color.WHITE)
        }, centered())
        retrying = TextView(activity).apply {
            setTextColor(Color.LTGRAY)
            val dp = activity.resources.displayMetrics.density
            setPadding(0, (12 * dp).toInt(), 0, (24 * dp).toInt())
        }.also { addView(it, centered()) }
        addView(Button(activity).apply {
            text = activity.getString(R.string.unreachable_pick_again)
            setOnClickListener { onPickAgain() }
        }, centered())
    }

    private fun centered() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    val showingCantReach get() = cantReachScreen.visibility == View.VISIBLE

    fun loadFailed() {
        if (attempting || showingCantReach) return
        when (episode.loadFailed()) {
            ReconnectEpisode.Step.QUIET_RECONNECT -> attempt()
            ReconnectEpisode.Step.SHOW_CANT_REACH -> showCantReach()
        }
    }

    /** The native Member display has no WebView to report a load failure. */
    fun startChecking() {
        main.removeCallbacks(probe)
        probe.run()
    }

    fun stopChecking() = main.removeCallbacks(probe)

    fun loaded() = episode.loaded()

    fun stop() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
    }

    private fun attempt() {
        val saved = settings.savedServer ?: return
        attempting = true
        worker.execute {
            val reached = reconnect.reach(saved)
            main.post {
                attempting = false
                if (activity.isDestroyed) return@post
                when {
                    reached != null -> reach(saved, reached)
                    showingCantReach -> main.postDelayed(retry, RETRY_MS)
                    else -> showCantReach()
                }
            }
        }
    }

    private fun reach(saved: SavedServer, reached: SavedServer) {
        // Only save the server we tried, in case someone picked another meanwhile.
        if (settings.savedServer != saved) return
        if (reached != saved) settings.savedServer = reached
        cantReachScreen.visibility = View.GONE
        onReached(reached)
    }

    private fun showCantReach() {
        val saved = settings.savedServer ?: return
        retrying.text = activity.getString(R.string.unreachable_retrying, saved.name ?: saved.url)
        cantReachScreen.visibility = View.VISIBLE
        main.removeCallbacks(retry)
        main.postDelayed(retry, RETRY_MS)
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 10_000L
        const val RETRY_MS = 10_000L
    }
}
