package io.github.derusto.gocasa.display.setup

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.R

/**
 * A ring that fills in the held corner until Display settings open, with a line saying to keep
 * holding. It takes no touches, so the page and the hold underneath carry on.
 */
internal class CornerHoldCue(context: Context) {
    private val ring = Ring(context)
    private val view = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0xCC000000.toInt())
        setPadding(context.dp(12), context.dp(8), context.dp(16), context.dp(8))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
        addView(ring, LinearLayout.LayoutParams(context.dp(40), context.dp(40)))
        addView(TextView(context).apply {
            setText(R.string.settings_hold_keep)
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(context.dp(12), 0, 0, 0)
        })
    }
    private var fill: ValueAnimator? = null

    /** Shows the cue in the held corner of [root], filling over [millis]. */
    fun show(root: ViewGroup, left: Boolean, top: Boolean, millis: Long) {
        if (view.parent !== root) {
            (view.parent as? ViewGroup)?.removeView(view)
            root.addView(view, FrameLayout.LayoutParams(-2, -2))
        }
        val margin = root.context.dp(MARGIN_DP)
        view.layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
            gravity = (if (left) Gravity.START else Gravity.END) or (if (top) Gravity.TOP else Gravity.BOTTOM)
            setMargins(margin, margin, margin, margin)
        }
        view.visibility = View.VISIBLE
        fill?.cancel()
        fill = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = millis
            interpolator = LinearInterpolator()
            addUpdateListener { ring.progress = it.animatedValue as Float }
            start()
        }
    }

    fun hide() {
        fill?.cancel()
        fill = null
        view.visibility = View.GONE
    }

    private class Ring(context: Context) : View(context) {
        var progress = 0f
            set(value) {
                field = value
                invalidate()
            }
        private val stroke = context.dp(5).toFloat()
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = 0x55FFFFFF
        }
        private val filled = Paint(track).apply {
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
        }
        private val bounds = RectF()

        override fun onDraw(canvas: Canvas) {
            bounds.set(stroke / 2, stroke / 2, width - stroke / 2, height - stroke / 2)
            canvas.drawArc(bounds, 0f, 360f, false, track)
            canvas.drawArc(bounds, -90f, 360f * progress, false, filled)
        }
    }

    private companion object {
        const val MARGIN_DP = 72
    }
}
