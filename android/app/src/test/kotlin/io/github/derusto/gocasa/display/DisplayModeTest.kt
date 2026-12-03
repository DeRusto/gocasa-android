package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayModeTest {
    @Test
    fun anExistingInstallWithoutAModeStaysOnWall() {
        assertEquals(DisplayMode.WALL, DisplayMode.fromStoredValue(null))
    }

    @Test
    fun anUnknownSavedModeFallsBackToWall() {
        assertEquals(DisplayMode.WALL, DisplayMode.fromStoredValue("future"))
    }

    @Test
    fun bothModesRoundTripThroughTheirStoredValue() {
        assertEquals("wall", DisplayMode.WALL.storedValue)
        assertEquals("member", DisplayMode.MEMBER.storedValue)
        assertEquals(DisplayMode.WALL, DisplayMode.fromStoredValue("wall"))
        assertEquals(DisplayMode.MEMBER, DisplayMode.fromStoredValue("member"))
    }
}
