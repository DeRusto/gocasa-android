package io.github.derusto.gocasa.display.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
    @Test
    fun manualEntryDefaultsToHttpAndPort8080() {
        assertEquals("http://gocasa:8080/", ServerAddress.fromUserInput("gocasa"))
        assertEquals("http://192.168.1.20:8080/", ServerAddress.fromUserInput(" 192.168.1.20 "))
        assertEquals("http://gocasa.local:8080/", ServerAddress.fromUserInput("GoCasa.local"))
    }

    @Test
    fun manualEntryKeepsAGivenPort() {
        assertEquals("http://192.168.1.20:9000/", ServerAddress.fromUserInput("192.168.1.20:9000"))
        assertEquals("http://[fd00::20]:9000/", ServerAddress.fromUserInput("[fd00::20]:9000"))
        assertEquals("http://[fd00::20]:8080/", ServerAddress.fromUserInput("[fd00::20]"))
    }

    @Test
    fun manualEntryTakesAFullUrlAsGiven() {
        assertEquals("http://gocasa.lan/", ServerAddress.fromUserInput("http://gocasa.lan"))
        assertEquals("https://home.example.com/", ServerAddress.fromUserInput("https://home.example.com/"))
        assertEquals("http://gocasa.lan:8080/", ServerAddress.fromUserInput("HTTP://gocasa.lan:8080"))
        assertEquals("http://gocasa.lan/casa/", ServerAddress.fromUserInput("http://gocasa.lan/casa"))
    }

    @Test
    fun manualEntryRejectsWhatIsNotAnAddress() {
        for (input in listOf(
            "", "   ", "go casa", "ftp://gocasa", "gocasa:0", "gocasa:70000", "gocasa:port",
            "http://", "fd00::20", "http://gocasa.lan/?x=1", "http://gocasa.lan/#top",
            "http://user@gocasa.lan/",
        )) {
            assertNull(input, ServerAddress.fromUserInput(input))
        }
    }

    @Test
    fun discoveredServiceOpensItsResolvedAddressAndPort() {
        assertEquals("http://192.168.1.20:8080/", ServerAddress.forService("192.168.1.20", 8080))
        assertEquals("http://[fd00::20]:8080/", ServerAddress.forService("fd00::20", 8080))
    }

    @Test
    fun healthzIsAtTheServerRoot() {
        assertEquals("http://gocasa:8080/healthz", ServerAddress.healthzOf("http://gocasa:8080/"))
        assertEquals("http://gocasa.lan/casa/healthz", ServerAddress.healthzOf("http://gocasa.lan/casa/"))
    }
}
