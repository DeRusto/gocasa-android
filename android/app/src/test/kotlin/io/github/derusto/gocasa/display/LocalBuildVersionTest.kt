package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalBuildVersionTest {
    @Test
    fun localBuildWithoutReleaseTagUsesVersionZero() {
        assertEquals("0.0.0", BuildConfig.VERSION_NAME)
    }
}
