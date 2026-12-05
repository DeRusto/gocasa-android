package io.github.derusto.gocasa.display.update

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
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
        textSize = 16f
        minHeight = activity.dp(48)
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

    /** Centered in the page header's open space, between its title and controls. */
    val layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.CENTER_HORIZONTAL,
    ).apply { setMargins(0, activity.dp(24), 0, 0) }
    val host = FrameLayout(activity).apply {
        visibility = View.GONE
        addView(view, this@UpdateBadge.layoutParams)
    }

    init {
        UpdateChecks.addListener(onCheck)
    }

    /** The page's latest `state` screen. */
    fun showFor(newScreen: WallScreen) {
        screen = newScreen
        refresh()
    }

    fun refresh() {
        val visible = UpdateOffer.showBadge(settings.latestRelease, BuildConfig.VERSION_NAME, screen)
        view.shown(visible)
        host.shown(visible)
    }

    fun stop() = UpdateChecks.removeListener(onCheck)

    private companion object {
        const val BADGE_COLOR = 0xFF225C48.toInt()
    }
}
