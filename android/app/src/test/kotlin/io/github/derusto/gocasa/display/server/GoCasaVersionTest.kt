package io.github.derusto.gocasa.display.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoCasaVersionTest {
    @Test
    fun releasesBeforeTheMinimumAreTooOld() {
        for (ver in listOf("v1.1.1", "1.1.1", "v1.0.0", "v0.9.9")) assertTrue(ver, GoCasaVersion.isTooOld(ver))
    }

    @Test
    fun theMinimumAndLaterReleasesAreNotTooOld() {
        for (ver in listOf("v1.2.0", "1.2.0", "v1.2.1", "v1.10.0", "v2.0.0")) {
            assertFalse(ver, GoCasaVersion.isTooOld(ver))
        }
    }

    @Test
    fun versionsThatAreNotPlainReleasesAreNeverTooOld() {
        // Builds from GoCasa's main branch report "dev" or a Go pseudo-version.
        for (ver in listOf(null, "", "dev", "v1.1.2-0.20261128120000-abcdef123456", "v1.2.0-rc.1", "1.2")) {
            assertFalse(ver.toString(), GoCasaVersion.isTooOld(ver))
        }
    }
}
