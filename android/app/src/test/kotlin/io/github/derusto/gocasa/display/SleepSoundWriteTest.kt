package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundWriteTest {
    private var clock = 0L
    private val now = { clock }
    private val wait = { millis: Long -> clock += millis }

    @Test
    fun writesTheWholeBlockAcrossShortWrites() {
        val takes = ArrayDeque(listOf(300, 0, 500, 200))
        val offsets = mutableListOf<Int>()
        val done = writeAll(1_000, stallMillis = { 5_000 }, now, wait) { offset, _ ->
            offsets += offset
            takes.removeFirst()
        }
        assertTrue(done)
        assertEquals(listOf(0, 300, 300, 800), offsets)
    }

    @Test
    fun aSinkThatTakesNothingFailsAfterTheStallLimit() {
        val done = writeAll(1_000, stallMillis = { 5_000 }, now, wait) { _, _ -> 0 }
        assertFalse(done)
        assertTrue("gives up at the limit, not long after: $clock", clock in 5_000..5_100)
    }

    @Test
    fun releasingGivesUpOnAStalledSinkSooner() {
        var releasing = false
        val done = writeAll(1_000, stallMillis = { if (releasing) 500 else 5_000 }, now, wait) { _, _ ->
            releasing = true
            0
        }
        assertFalse(done)
        assertTrue("the shorter limit applies: $clock", clock in 500..600)
    }

    @Test
    fun anErrorFromTheSinkFailsAtOnce() {
        assertFalse(writeAll(1_000, stallMillis = { 5_000 }, now, wait) { _, _ -> -6 })
        assertEquals(0L, clock)
    }

    @Test
    fun progressResetsTheStallTimer() {
        var lastTake = 0L
        // Takes 100 every 4 s: slow, but never stalled for 5 s.
        val done = writeAll(300, stallMillis = { 5_000 }, now, wait) { _, _ ->
            if (clock - lastTake >= 4_000) 100.also { lastTake = clock } else 0
        }
        assertTrue(done)
        assertTrue("three slow takes: $clock", clock in 12_000..12_100)
    }
}
