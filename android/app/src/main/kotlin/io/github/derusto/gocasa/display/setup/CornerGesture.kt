package io.github.derusto.gocasa.display.setup

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.derusto.gocasa.display.DisplayMode

/** Opens Display settings after a hold on an eligible corner. Touches still reach the page. */
internal class CornerGesture(
    private val screen: View,
    cornerSizePx: Float,
    mode: DisplayMode,
    onHeld: () -> Unit,
) {
    private val hold = CornerHold(
        cornerSize = when (mode) {
            DisplayMode.WALL -> cornerSizePx
            // A finger near the Member corner can register just past its nominal edge.
            DisplayMode.MEMBER -> cornerSizePx + ViewConfiguration.get(screen.context).scaledTouchSlop
        },
        mode = mode,
    )
    val isHolding: Boolean get() = hold.isHolding
    private val main = Handler(Looper.getMainLooper())
    private val fire = Runnable { onHeld() }

    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) main.removeCallbacks(fire) // A new gesture.
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> hold.down(event.x, event.y, screen.width.toFloat(), screen.height.toFloat())
            MotionEvent.ACTION_MOVE -> hold.move(event.x, event.y, event.pointerCount)
            MotionEvent.ACTION_POINTER_DOWN ->
                hold.move(event.getX(event.actionIndex), event.getY(event.actionIndex), event.pointerCount)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> hold.up()
            else -> CornerHold.Action.NONE
        }
        when (action) {
            CornerHold.Action.START -> main.postDelayed(fire, hold.holdMillis)
            CornerHold.Action.CANCEL -> main.removeCallbacks(fire)
            CornerHold.Action.NONE -> Unit
        }
    }

    fun stop() {
        hold.up()
        main.removeCallbacks(fire)
    }
}
