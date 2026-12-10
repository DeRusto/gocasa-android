package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.R

/** A "Saved" pill along the bottom edge that confirms an instant change, then goes away by itself. */
internal class SavedNotice(context: Context) {
    private val pill = TextView(context).apply {
        setText(R.string.settings_saved)
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
        background = GradientDrawable().apply {
            setColor(0xFF242424.toInt())
            cornerRadius = context.dp(999).toFloat()
        }
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = View.GONE
    }
    private val hide = Runnable { pill.visibility = View.GONE }

    /** [content] with the pill over its bottom edge, so it shows wherever the page is scrolled. */
    fun wrap(content: View) = FrameLayout(content.context).apply {
        addView(content)
        addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = context.dp(16)
        })
    }

    fun show() {
        pill.removeCallbacks(hide)
        pill.visibility = View.VISIBLE
        pill.postDelayed(hide, SHOWN_MS)
    }

    private companion object {
        const val SHOWN_MS = 1_500L
    }
}
