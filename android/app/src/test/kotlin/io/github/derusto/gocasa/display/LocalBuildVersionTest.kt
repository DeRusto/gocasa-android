package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalBuildVersionTest {
    @Test
    fun versionNameIsTheGivenVersionOrZeroForALocalBuild() {
        val requested = System.getProperty("displayVersion.requested").orEmpty()
        assertEquals(requested.ifEmpty { "0.0.0" }, BuildConfig.VERSION_NAME)
    }
}
