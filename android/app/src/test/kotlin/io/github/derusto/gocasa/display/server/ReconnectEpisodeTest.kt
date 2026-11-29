package io.github.derusto.gocasa.display.server

import io.github.derusto.gocasa.display.server.ReconnectEpisode.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectEpisodeTest {
    @Test
    fun theFirstFailureReconnectsQuietly() {
        assertEquals(Step.QUIET_RECONNECT, ReconnectEpisode().loadFailed())
    }

    @Test
    fun failingAgainBeforeAPageLoadsShowsCantReach() {
        val episode = ReconnectEpisode()
        episode.loadFailed()
        assertEquals(Step.SHOW_CANT_REACH, episode.loadFailed())
        assertEquals(Step.SHOW_CANT_REACH, episode.loadFailed())
    }

    @Test
    fun aLoadedPageStartsAFreshEpisode() {
        val episode = ReconnectEpisode()
        episode.loadFailed()
        episode.loaded()
        assertEquals(Step.QUIET_RECONNECT, episode.loadFailed())
    }
}
