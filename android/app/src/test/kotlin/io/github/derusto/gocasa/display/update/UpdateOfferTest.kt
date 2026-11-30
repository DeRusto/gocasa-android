package io.github.derusto.gocasa.display.update

import io.github.derusto.gocasa.display.WallScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateOfferTest {
    private val newer = LatestRelease("1.2.0", "https://dl.example/gocasa-display-1.2.0.apk")

    @Test
    fun aNewerReleaseIsOffered() {
        assertEquals(newer, UpdateOffer.offered(newer, installed = "1.1.0"))
    }

    @Test
    fun theInstalledReleaseOrAnOlderOneIsNotOffered() {
        // Still stored from before this version was installed.
        assertNull(UpdateOffer.offered(newer, installed = "1.2.0"))
        assertNull(UpdateOffer.offered(newer, installed = "1.3.0"))
        assertNull(UpdateOffer.offered(null, installed = "1.1.0"))
    }

    @Test
    fun theBadgeShowsWhileAwakeOrOnTheScreensaverAndBeforeThePageSaysItsState() {
        assertTrue(UpdateOffer.showBadge(newer, "1.1.0", WallScreen.AWAKE))
        assertTrue(UpdateOffer.showBadge(newer, "1.1.0", WallScreen.SCREENSAVER))
        assertTrue(UpdateOffer.showBadge(newer, "1.1.0", null))
    }

    @Test
    fun theBadgeHidesInNightMode() {
        assertFalse(UpdateOffer.showBadge(newer, "1.1.0", WallScreen.NIGHT_DIM))
        assertFalse(UpdateOffer.showBadge(newer, "1.1.0", WallScreen.NIGHT_BLACK))
    }

    @Test
    fun noBadgeWithoutANewerRelease() {
        assertFalse(UpdateOffer.showBadge(null, "1.1.0", WallScreen.AWAKE))
        assertFalse(UpdateOffer.showBadge(newer, "1.2.0", WallScreen.AWAKE))
    }

    @Test
    fun aCheckReplacesWhatWasFoundAndAFailedOneKeepsIt() {
        val older = LatestRelease("1.1.5", "https://dl.example/gocasa-display-1.1.5.apk")
        assertEquals(newer, UpdateOffer.afterCheck(older, ReleaseCheck.Result.Checked(newer)))
        assertNull(UpdateOffer.afterCheck(older, ReleaseCheck.Result.Checked(null)))
        assertEquals(older, UpdateOffer.afterCheck(older, ReleaseCheck.Result.Failed))
    }
}
