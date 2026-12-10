package io.github.derusto.gocasa.display.setup

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import io.github.derusto.gocasa.display.DisplayMode

/**
 * Opens Display settings after a hold on an eligible corner. Touches still reach the page.
 * A second into the hold, a cue in that corner shows the hold filling up.
 */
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
    private val cue = CornerHoldCue(screen.context)
    private val fire = Runnable {
        cue.hide()
        onHeld()
    }
    private val showCue = Runnable {
        val (left, top) = hold.heldCorner ?: return@Runnable
        cue.show(screen.rootView as ViewGroup, left, top, hold.holdMillis - CUE_DELAY_MS)
    }

    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) cancel() // A new gesture.
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> hold.down(event.x, event.y, screen.width.toFloat(), screen.height.toFloat())
            MotionEvent.ACTION_MOVE -> hold.move(event.x, event.y, event.pointerCount)
            MotionEvent.ACTION_POINTER_DOWN ->
                hold.move(event.getX(event.actionIndex), event.getY(event.actionIndex), event.pointerCount)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> hold.up()
            else -> CornerHold.Action.NONE
        }
        when (action) {
            CornerHold.Action.START -> {
                main.postDelayed(fire, hold.holdMillis)
                main.postDelayed(showCue, CUE_DELAY_MS)
            }
            CornerHold.Action.CANCEL -> cancel()
            CornerHold.Action.NONE -> Unit
        }
    }

    fun stop() {
        hold.up()
        cancel()
    }

    private fun cancel() {
        main.removeCallbacks(fire)
        main.removeCallbacks(showCue)
        cue.hide()
    }

    private companion object {
        /** A brief touch in a corner shows nothing; a deliberate hold shows the cue. */
        const val CUE_DELAY_MS = 1_000L
    }
}
