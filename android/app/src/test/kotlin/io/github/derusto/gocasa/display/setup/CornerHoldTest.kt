package io.github.derusto.gocasa.display.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class CornerHoldTest {
    // A 1000 x 600 screen with 100 px corners.
    private fun hold() = CornerHold(cornerSize = 100f)
    private val width = 1000f
    private val height = 600f

    @Test
    fun aTouchInAnyCornerStartsTheFiveSecondTimer() {
        for ((x, y) in listOf(10f to 10f, 990f to 10f, 10f to 590f, 990f to 590f)) {
            assertEquals("$x,$y", CornerHold.Action.START, hold().down(x, y, width, height))
        }
        assertEquals(5_000L, CornerHold.HOLD_MILLIS)
    }

    @Test
    fun aTouchAwayFromTheCornersDoesNothing() {
        assertEquals(CornerHold.Action.NONE, hold().down(500f, 300f, width, height))
        assertEquals(CornerHold.Action.NONE, hold().down(150f, 10f, width, height))
    }

    @Test
    fun liftingTheFingerCancels() {
        val hold = hold()
        hold.down(10f, 10f, width, height)
        assertEquals(CornerHold.Action.CANCEL, hold.up())
    }

    @Test
    fun movingOutOfTheCornerCancelsButSmallMovesDoNot() {
        val hold = hold()
        hold.down(10f, 10f, width, height)
        assertEquals(CornerHold.Action.NONE, hold.move(40f, 30f, pointers = 1))
        assertEquals(CornerHold.Action.CANCEL, hold.move(300f, 30f, pointers = 1))
        assertEquals(CornerHold.Action.NONE, hold.move(10f, 10f, pointers = 1))
    }

    @Test
    fun aSecondFingerCancels() {
        val hold = hold()
        hold.down(10f, 10f, width, height)
        assertEquals(CornerHold.Action.CANCEL, hold.move(10f, 10f, pointers = 2))
    }

    @Test
    fun liftingWithoutAHoldDoesNothing() {
        assertEquals(CornerHold.Action.NONE, hold().up())
        val hold = hold()
        hold.down(500f, 300f, width, height)
        assertEquals(CornerHold.Action.NONE, hold.up())
    }
}
