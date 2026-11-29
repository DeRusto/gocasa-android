package io.github.derusto.gocasa.display.server

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthCheckTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val url get() = "http://127.0.0.1:${server.address.port}/"

    private fun answer(path: String, status: Int, body: String) {
        server.createContext(path) { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun gocasaAnsweringHealthzPasses() {
        answer("/healthz", 200, "ok\n")
        server.start()
        assertEquals(HealthCheck.Result.OK, HealthCheck.check(url))
    }

    @Test
    fun aServerWithoutHealthzIsNotGoCasa() {
        answer("/", 404, "not found")
        server.start()
        assertEquals(HealthCheck.Result.NOT_GOCASA, HealthCheck.check(url))
    }

    @Test
    fun aServerErrorCountsAsUnreachableNotAsSomethingElse() {
        // GoCasa answers 503 while its database doesn't; a proxy answers 502 while GoCasa is down.
        answer("/healthz", 503, "starting")
        server.start()
        assertEquals(HealthCheck.Result.UNREACHABLE, HealthCheck.check(url))
    }

    @Test
    fun aRedirectMeansTheFullAddressIsNeeded() {
        server.createContext("/healthz") { exchange ->
            exchange.responseHeaders.add("Location", "https://gocasa.example.com/healthz")
            exchange.sendResponseHeaders(301, -1)
            exchange.close()
        }
        server.start()
        assertEquals(HealthCheck.Result.REDIRECTED, HealthCheck.check(url))
    }

    @Test
    fun nothingListeningIsUnreachable() {
        server.start()
        val closedUrl = url
        server.stop(0)
        assertEquals(HealthCheck.Result.UNREACHABLE, HealthCheck.check(closedUrl))
    }
}
