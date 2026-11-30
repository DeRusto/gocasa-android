package io.github.derusto.gocasa.display.setup

/**
 * Tracks one finger held on a corner of the Wall. Display settings opens after [HOLD_MILLIS]
 * unless the finger lifts, leaves the corner or a second finger lands first.
 */
class CornerHold(private val cornerSize: Float) {
    enum class Action { START, CANCEL, NONE }

    private var corner: Corner? = null

    private class Corner(val left: Boolean, val top: Boolean, val width: Float, val height: Float)

    fun down(x: Float, y: Float, width: Float, height: Float): Action {
        val left = x <= cornerSize
        val right = x >= width - cornerSize
        val top = y <= cornerSize
        val bottom = y >= height - cornerSize
        corner = if ((left || right) && (top || bottom)) Corner(left, top, width, height) else null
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

    companion object {
        const val HOLD_MILLIS = 5_000L
    }
}
