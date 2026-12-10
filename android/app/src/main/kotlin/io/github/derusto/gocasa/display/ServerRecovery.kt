package io.github.derusto.gocasa.display

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.settingsHoldHint
import io.github.derusto.gocasa.display.server.HealthCheck
import io.github.derusto.gocasa.display.server.ReconnectEpisode
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.server.ServerDiscovery
import io.github.derusto.gocasa.display.server.ServerReconnect
import java.util.Date
import java.util.concurrent.Executors

/**
 * Brings the Wall back when the saved URL stops loading: a quiet reconnect first, then the
 * "Can't reach GoCasa" screen, which retries until GoCasa answers. Changing the server is in
 * Display settings, behind the corner hold, so nobody passing the display can repoint it.
 */
internal class ServerRecovery(
    private val activity: Activity,
    private val settings: WallSettings,
    private val onReached: (SavedServer) -> Unit,
    private val hasMemberPage: (() -> Boolean)? = null,
) {
    private val episode = ReconnectEpisode()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val reconnect = ServerReconnect(
        resolve = { name -> ServerDiscovery.resolveUrl(activity, name, RESOLVE_TIMEOUT_MS) },
        isHealthy = { url -> HealthCheck.check(url) == HealthCheck.Result.OK },
    )
    private val retry = Runnable(::attempt)
    private var checking = false
    private var attempting = false
    private lateinit var retrying: TextView
    private lateinit var lastTry: TextView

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
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, activity.dp(12), 0, 0)
        }.also { addView(it, centered()) }
        // Which server and when, so a wrong saved address can be told from a GoCasa that's down.
        lastTry = TextView(activity).apply {
            setTextColor(Color.LTGRAY)
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, activity.dp(4), 0, activity.dp(24))
        }.also { addView(it, centered()) }
        addView(TextView(activity).apply {
            setText(settings.displayMode.settingsHoldHint)
            setTextColor(Color.LTGRAY)
            textSize = 18f
            gravity = Gravity.CENTER
        }, centered())
    }

    val memberBanner: View? = hasMemberPage?.let {
        LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF242424.toInt())
                cornerRadius = activity.dp(8).toFloat()
            }
            visibility = View.GONE
            addView(TextView(activity).apply {
                setText(R.string.member_retrying_banner)
                setTextColor(Color.WHITE)
                textSize = 16f
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
    }

    private fun centered() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    private val showingCantReach
        get() = cantReachScreen.visibility == View.VISIBLE || memberBanner?.visibility == View.VISIBLE

    fun loadFailed() {
        if (attempting || showingCantReach) return
        when (episode.loadFailed()) {
            ReconnectEpisode.Step.QUIET_RECONNECT -> attempt()
            ReconnectEpisode.Step.SHOW_CANT_REACH -> showCantReach()
        }
    }

    /** The Member page stays loaded during an outage, so probe even without a navigation error. */
    fun startChecking() {
        checking = true
        checkNow()
    }

    fun checkNow() {
        if (!checking || attempting) return
        main.removeCallbacks(retry)
        attempt()
    }

    fun stopChecking() {
        checking = false
        main.removeCallbacks(retry)
    }

    fun loaded() = episode.loaded()

    fun memberLoadFailed() {
        if (checking) showCantReach()
    }

    fun memberReached() {
        cantReachScreen.visibility = View.GONE
        memberBanner?.visibility = View.GONE
    }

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
                if (activity.isDestroyed || hasMemberPage != null && !checking) return@post
                if (settings.savedServer != saved) return@post
                if (reached == null) {
                    showCantReach()
                } else {
                    if (reached != saved) settings.relocateServer(reached)
                    if (hasMemberPage == null) cantReachScreen.visibility = View.GONE
                    onReached(reached)
                    if (checking) scheduleRetry()
                }
            }
        }
    }

    private fun showCantReach() {
        val saved = settings.savedServer ?: return
        retrying.setText(R.string.unreachable_retrying)
        val time = DateFormat.getTimeFormat(activity).format(Date())
        lastTry.text = activity.getString(R.string.unreachable_last_try, saved.name ?: saved.url, time)
        val keepPage = hasMemberPage?.invoke() == true
        cantReachScreen.visibility = if (keepPage) View.GONE else View.VISIBLE
        memberBanner?.visibility = if (keepPage) View.VISIBLE else View.GONE
        scheduleRetry()
    }

    private fun scheduleRetry() {
        main.removeCallbacks(retry)
        main.postDelayed(retry, RETRY_MS)
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 10_000L
        const val RETRY_MS = 10_000L
    }
}
