package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Test

class MemberSunriseHistoryTest {
    @Test
    fun keepsCurrentWakeWhenClockMovesBackBeyondRememberedDates() {
        val prior = (100L..107L).toList()

        val updated = MemberSunriseHistory.append(prior, 92L)

        assertEquals(listOf(101L, 102L, 103L, 104L, 105L, 106L, 107L, 92L), updated)
        assertEquals(92L, MemberSunriseHistory.decode(MemberSunriseHistory.encode(updated)).last())
    }
}
