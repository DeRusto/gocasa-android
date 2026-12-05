package io.github.derusto.gocasa.display.update

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.BuildConfig
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.WallScreen
import io.github.derusto.gocasa.display.WallSettings
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.shown

/** The Wall's small corner badge for a newer Display app, hidden in Night mode. Tapping it opens Display settings. */
internal class UpdateBadge(private val activity: Activity) {
    private val settings = WallSettings(activity)
    private var screen: WallScreen? = null
    private val onCheck = ::refresh

    val view = TextView(activity).apply {
        setText(R.string.update_badge)
        setTextColor(Color.WHITE)
        textSize = 13f
        val padX = activity.dp(12)
        val padY = activity.dp(8)
        setPadding(padX, padY, padX, padY)
        background = GradientDrawable().apply {
            setColor(BADGE_COLOR)
            setStroke(activity.dp(1), Color.WHITE)
            cornerRadius = activity.dp(999).toFloat()
        }
        setOnClickListener {
            activity.startActivity(
                Intent(activity, DisplaySettingsActivity::class.java)
                    .putExtra(DisplaySettingsActivity.EXTRA_SECTION, DisplaySettingsActivity.SECTION_UPDATES),
            )
        }
        shown(false)
    }

    /** The page header leaves open space here, above its controls and content. */
    val layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.END,
    ).apply { setMargins(0, activity.dp(24), activity.dp(32), 0) }

    init {
        UpdateChecks.addListener(onCheck)
    }

    /** The page's latest `state` screen. */
    fun showFor(newScreen: WallScreen) {
        screen = newScreen
        refresh()
    }

    fun refresh() = view.shown(UpdateOffer.showBadge(settings.latestRelease, BuildConfig.VERSION_NAME, screen))

    fun stop() = UpdateChecks.removeListener(onCheck)

    private companion object {
        const val BADGE_COLOR = 0xFF225C48.toInt()
    }
}
