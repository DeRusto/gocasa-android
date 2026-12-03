package io.github.derusto.gocasa.display.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class GoCasaApiTest {
    private lateinit var server: HttpServer
    private lateinit var api: GoCasaApi
    private val received = LinkedBlockingQueue<Request>()

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        api = GoCasaApi("http://127.0.0.1:${server.address.port}/house/")
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun listsAdminsOnlyFromTheSavedServerPath() {
        serve("members", 200, """
            [
              {"id": 3, "name": "Mia", "color": "#f4a261", "avatarUrl": "/members/3/avatar", "admin": false},
              {"id": 42, "name": "Sam", "color": "#2a9d8f", "avatarUrl": null, "admin": true}
            ]
        """.trimIndent())
        assertEquals(listOf(DisplayMember(42, "Sam", admin = true)), api.admins())
        assertEquals(Request("GET", null, ""), request())
        assertEquals(
            listOf(DisplayMember(3, "Mia", admin = false), DisplayMember(42, "Sam", admin = true)),
            api.members(),
        )
    }

    @Test
    fun anEmptyListAndAFailedRequestAreDifferent() {
        serve("members", 200, "[]")
        assertEquals(emptyList<DisplayMember>(), api.admins())
        server.removeContext("/house/api/v1/members")
        serve("members", 503, "offline")
        assertNull(api.admins())
    }

    @Test
    fun onlyAnExplicitYesUnlocksAndThePinKeepsLeadingZeros() {
        serve("pin", 200, """{"result":"yes"}""")
        assertEquals(PinResult.YES, api.verify(42, "0042"))
        val request = request()
        assertEquals("POST", request.method)
        assertEquals("application/json", request.contentType)
        val json = JSONObject(request.body)
        assertEquals(42, json.getInt("memberId"))
        assertEquals("0042", json.get("pin"))
    }

    @Test
    fun distinguishesWrongFromBlocked() {
        serve("pin", 200, """{"result":"no"}""")
        assertEquals(PinResult.NO, api.verify(42, "0000"))
        server.removeContext("/house/api/v1/pin")
        serve("pin", 200, """{"result":"blocked"}""")
        assertEquals(PinResult.BLOCKED, api.verify(42, "0000"))
    }

    @Test
    fun unexpectedResponsesAndUnreachableServerFailClosed() {
        for ((code, body) in listOf(400 to "", 503 to """{"result":"yes"}""", 200 to "bad", 200 to """{"result":true}""")) {
            serve("pin", code, body)
            assertEquals(PinResult.UNAVAILABLE, api.verify(42, "0042"))
            server.removeContext("/house/api/v1/pin")
        }
        server.stop(0)
        assertEquals(PinResult.UNAVAILABLE, api.verify(42, "0042"))
    }

    @Test
    fun doesNotSendThePinToARedirect() {
        server.createContext("/house/api/v1/pin") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("Location", "/house/api/v1/other")
            exchange.sendResponseHeaders(307, -1)
            exchange.close()
        }
        serve("other", 200, """{"result":"yes"}""")
        assertEquals(PinResult.UNAVAILABLE, api.verify(42, "0042"))
        assertNull(received.poll())
    }

    private fun serve(endpoint: String, code: Int, body: String) {
        server.createContext("/house/api/v1/$endpoint") { exchange ->
            received.add(exchange.request())
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    private fun HttpExchange.request() = Request(
        requestMethod,
        requestHeaders.getFirst("Content-Type"),
        requestBody.bufferedReader().use { it.readText() },
    )

    private fun request(): Request = checkNotNull(received.poll(1, TimeUnit.SECONDS))

    private data class Request(val method: String, val contentType: String?, val body: String)
}
