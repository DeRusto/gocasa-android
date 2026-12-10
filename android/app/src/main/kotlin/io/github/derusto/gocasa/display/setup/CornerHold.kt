package io.github.derusto.gocasa.display.setup

import io.github.derusto.gocasa.display.DisplayMode

/**
 * Tracks one finger held on a corner. The Member display uses only top-left.
 * Lifting, leaving the corner or adding a second finger cancels the hold.
 */
internal class CornerHold(private val cornerSize: Float, private val mode: DisplayMode) {
    enum class Action { START, CANCEL, NONE }

    val holdMillis = if (mode == DisplayMode.MEMBER) 3_000L else 5_000L

    private var corner: Corner? = null
    val isHolding: Boolean get() = corner != null

    /** The held corner as (left, top), or null with no hold. */
    val heldCorner: Pair<Boolean, Boolean>? get() = corner?.let { it.left to it.top }

    private class Corner(val left: Boolean, val top: Boolean, val width: Float, val height: Float)

    fun down(x: Float, y: Float, width: Float, height: Float): Action {
        val left = x <= cornerSize
        val right = x >= width - cornerSize
        val top = y <= cornerSize
        val bottom = y >= height - cornerSize
        val allowed = if (mode == DisplayMode.MEMBER) left && top else (left || right) && (top || bottom)
        corner = if (allowed) Corner(left, top, width, height) else null
        return if (corner != null) Action.START else Action.NONE
    }

    fun move(x: Float, y: Float, pointers: Int): Action {
        val held = corner ?: return Action.NONE
        val inX = if (held.left) x <= cornerSize else x >= held.width - cornerSize
        val inY = if (held.top) y <= cornerSize else y >= held.height - cornerSize
        return if (pointers == 1 && inX && inY) Action.NONE else cancel()
    }

    fun up(): Action = if (corner != null) cancel() else Action.NONE

    private fun cancel(): Action {
        corner = null
        return Action.CANCEL
    }
}
