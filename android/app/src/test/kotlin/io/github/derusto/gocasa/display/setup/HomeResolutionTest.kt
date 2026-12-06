package io.github.derusto.gocasa.display.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeResolutionTest {
    @Test
    fun identifiesGoCasaOnlyWhenItIsTheResolvedHomeActivity() {
        assertEquals(HomeOwner.GO_CASA, resolveHomeOwner("io.github.derusto.gocasa.display"))
        assertEquals(HomeOwner.KIOSK_SATELLITE, resolveHomeOwner("me.jxl.kiosk_satellite"))
        assertEquals(HomeOwner.OTHER, resolveHomeOwner("com.android.launcher3"))
        assertEquals(HomeOwner.NONE, resolveHomeOwner(null))
    }

    @Test
    fun onlyGoCasaIsACompletedHomeCheck() {
        assertTrue(HomeOwner.GO_CASA.isGoCasa)
        assertFalse(HomeOwner.KIOSK_SATELLITE.isGoCasa)
        assertFalse(HomeOwner.OTHER.isGoCasa)
        assertFalse(HomeOwner.NONE.isGoCasa)
    }

    @Test
    fun homeLauncherDefaultsOnAndCanBeTurnedOff() {
        assertTrue(homeLauncherEnabled(defaultEnabled = true, componentState = null))
        assertFalse(homeLauncherEnabled(defaultEnabled = true, componentState = false))
        assertTrue(homeLauncherEnabled(defaultEnabled = false, componentState = true))
    }
}
