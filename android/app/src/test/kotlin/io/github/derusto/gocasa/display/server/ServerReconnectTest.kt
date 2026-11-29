package io.github.derusto.gocasa.display.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerReconnectTest {
    private val oldUrl = "http://192.168.1.20:8080/"
    private val newUrl = "http://192.168.1.31:8080/"
    private val resolved = mutableListOf<String>()

    private fun reconnect(found: String?, healthy: Set<String>) = ServerReconnect(
        resolve = { name -> resolved += name; found },
        isHealthy = { it in healthy },
    )

    @Test
    fun keepsTheSavedUrlWhenItAnswersAgain() {
        val saved = SavedServer("GoCasa", oldUrl)
        assertEquals(saved, reconnect(found = null, healthy = setOf(oldUrl)).reach(saved))
        assertEquals(emptyList<String>(), resolved)
    }

    @Test
    fun reResolvesTheSameInstanceNameWhenTheSavedUrlFails() {
        val saved = SavedServer("GoCasa (2)", oldUrl)
        assertEquals(SavedServer("GoCasa (2)", newUrl), reconnect(newUrl, setOf(newUrl)).reach(saved))
        assertEquals(listOf("GoCasa (2)"), resolved)
    }

    @Test
    fun failsWhenTheNameCannotBeResolved() {
        assertNull(reconnect(found = null, healthy = emptySet()).reach(SavedServer("GoCasa", oldUrl)))
    }

    @Test
    fun failsWhenTheResolvedAddressDoesNotAnswer() {
        assertNull(reconnect(found = newUrl, healthy = emptySet()).reach(SavedServer("GoCasa", oldUrl)))
    }

    @Test
    fun aManuallyEnteredServerHasNoNameToReResolve() {
        assertNull(reconnect(found = newUrl, healthy = setOf(newUrl)).reach(SavedServer(null, oldUrl)))
        assertEquals(emptyList<String>(), resolved)
    }
}
