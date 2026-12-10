package io.github.derusto.gocasa.display

import kotlin.math.ceil

/** Text sizes for the Member Night and Good morning screens, in px, kept apart so they can be tested. */
internal object MemberNightSizing {
    /** Height of a line of text as a share of its size. */
    const val LINE_HEIGHT = 1.25f

    /** The share of the Good morning screen's height its text may use; the sunrise keeps the rest. */
    const val MORNING_TEXT_SHARE = 0.6f

    /** The Good morning message and tap cue sizes. */
    data class MorningText(val message: Float, val cue: Float)

    fun clockTextSize(width: Float, height: Float, reservedBottom: Float, measureAt: (Float) -> Float): Float {
        val availableHeight = (height - reservedBottom).coerceAtLeast(0f)
        val size = minOf(availableHeight * 0.82f, width * 0.32f)
        val measured = measureAt(size)
        return if (measured > width * 0.86f) size * (width * 0.86f / measured) else size
    }

    fun availableNightHeight(screenHeight: Int, topMargin: Int, bottomReserve: Int) =
        (screenHeight - topMargin - bottomReserve).coerceAtLeast(0)

    fun availableClockHeight(panelHeight: Int, wakeHeight: Int, hintHeight: Int, spacing: Int) =
        (panelHeight - wakeHeight - hintHeight - spacing).coerceAtLeast(0)

    /**
     * Good morning's message and tap cue grow with the system [fontScale]. The message stays on one
     * line, and when the two would take more than their share of the height, both shrink together.
     * [messageWidthAt] and [cueWidthAt] measure each text on one line at a size.
     */
    fun morningText(
        width: Float,
        height: Float,
        fontScale: Float,
        reservedBottom: Float,
        messageWidthAt: (Float) -> Float,
        cueWidthAt: (Float) -> Float,
    ): MorningText {
        val lineWidth = width * 0.9f
        var message = minOf(height * 0.17f, width * 0.105f) * fontScale
        var cue = (height * 0.06f).coerceIn(20f, 32f) * fontScale
        message = minOf(message, message * lineWidth / messageWidthAt(message))
        val room = (height - reservedBottom).coerceAtLeast(0f) * MORNING_TEXT_SHARE
        // Shrinking can unwrap the cue, so settle over a few rounds.
        repeat(4) {
            val cueLines = ceil(cueWidthAt(cue) / lineWidth).coerceAtLeast(1f)
            val used = (message + cue * cueLines) * LINE_HEIGHT
            if (used <= room) return MorningText(message, cue)
            val shrink = room / used
            message *= shrink
            cue *= shrink
        }
        return MorningText(message, cue)
    }
}
