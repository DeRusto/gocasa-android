package io.github.derusto.gocasa.display.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.derusto.gocasa.display.BuildConfig
import io.github.derusto.gocasa.display.WallScreen
import io.github.derusto.gocasa.display.WallSettings
import java.util.concurrent.Executors

/** What a check found, and whether the Wall's badge shows it. */
internal object UpdateOffer {
    /** [latest] if it is newer than the [installed] versionName. */
    fun offered(latest: LatestRelease?, installed: String) = latest?.takeIf { ReleaseCheck.isNewer(it.version, installed) }

    /** The corner badge: a newer release, hidden in Night mode. */
    fun showBadge(latest: LatestRelease?, installed: String, screen: WallScreen?) =
        offered(latest, installed) != null && screen != WallScreen.NIGHT_DIM && screen != WallScreen.NIGHT_BLACK

    /** The release to keep after a check: a failed check keeps what an earlier one found. */
    fun afterCheck(previous: LatestRelease?, result: ReleaseCheck.Result) = when (result) {
        is ReleaseCheck.Result.Checked -> result.release
        ReleaseCheck.Result.Failed -> previous
    }
}

/**
 * Checks `releases/latest` on launch, every 24 h while the app runs, and on "Check now". Keeps the
 * latest stable release in [WallSettings]. Call on the main thread; listeners are called on it.
 */
internal object UpdateChecks {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()
    private var daily: Runnable? = null
    private var checking: MutableList<(ReleaseCheck.Result) -> Unit>? = null

    /** The release on offer: stored by a check and newer than this build. */
    fun offered(context: Context) = UpdateOffer.offered(WallSettings(context).latestRelease, BuildConfig.VERSION_NAME)

    /** The launch check and the daily ones after it. Only the first call in a process does anything. */
    fun startDaily(context: Context) {
        if (daily != null) return
        val app = context.applicationContext
        daily = object : Runnable {
            override fun run() {
                checkNow(app)
                main.postDelayed(this, DAY_MS)
            }
        }.also(Runnable::run)
    }

    /** Checks now; [onDone] hears how it went. A check already running is joined, not repeated. */
    fun checkNow(context: Context, onDone: (ReleaseCheck.Result) -> Unit = {}) {
        checking?.let { return it.plusAssign(onDone) }
        val waiting = mutableListOf(onDone).also { checking = it }
        val settings = WallSettings(context.applicationContext)
        worker.execute {
            val result = ReleaseCheck.fetch(BuildConfig.RELEASES_API)
            main.post {
                settings.latestRelease = UpdateOffer.afterCheck(settings.latestRelease, result)
                checking = null
                listeners.toList().forEach { it() }
                waiting.forEach { it(result) }
            }
        }
    }

    /** [listener] hears each finished check. */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }
}
