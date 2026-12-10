package io.github.derusto.gocasa.display

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.derusto.gocasa.display.server.ServerDiscovery
import java.io.Closeable
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * A stand-in GoCasa on this device: answers `/healthz` and serves a page naming itself, and
 * optionally advertises [ServerDiscovery.serviceType] with NsdManager under [requestedName].
 */
internal class FakeGoCasa(context: Context, requestedName: String, ver: String? = null) : Closeable {
    private val socket = ServerSocket(0)
    private val nsd = context.getSystemService(NsdManager::class.java)
    val port get() = socket.localPort
    var name: String = requestedName
        private set

    /** While true, every request gets the 502 a proxy gives in front of a stopped GoCasa. */
    @Volatile var down = false

    /** Script the page runs on load, such as a Bridge `state`. */
    @Volatile var pageScript = ""
    @Volatile var memberPageDown = false
    @Volatile var memberPageResponseGate: CountDownLatch? = null
    val memberPageRequested = CountDownLatch(1)
    private val failedMemberRequests = AtomicInteger()
    val memberPageFailures get() = failedMemberRequests.get()
    @Volatile var miaAvailable = true

    /** Extra active Members after Mia and Sam, to test a longer household. */
    @Volatile var extraMembers = 0

    /** A second Admin, Alex, so the PIN screen needs its Admin chooser. */
    @Volatile var secondAdmin = false
    @Volatile var pinResult = "yes"
    @Volatile var pinChecks = 0

    private val registration = object : NsdManager.RegistrationListener {
        val registered = CountDownLatch(1)

        override fun onServiceRegistered(info: NsdServiceInfo) {
            name = info.serviceName
            registered.countDown()
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) =
            error("Couldn't advertise $requestedName: $errorCode")

        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
    }

    init {
        thread(isDaemon = true) { serve() }
        if (ver != null) {
            val info = NsdServiceInfo().apply {
                serviceName = requestedName
                serviceType = ServerDiscovery.serviceType
                port = socket.localPort
                setAttribute("txtvers", "1")
                setAttribute("ver", ver)
            }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
            check(registration.registered.await(10, TimeUnit.SECONDS)) { "$requestedName wasn't advertised" }
        }
    }

    private fun serve() {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: return
            thread(isDaemon = true) {
                client.use {
                    val input = it.getInputStream().bufferedReader()
                    val requestLine = input.readLine().orEmpty()
                    val headers = generateSequence(input::readLine).takeWhile { it.isNotEmpty() }.toList()
                    val isMembers = requestLine.startsWith("GET /api/v1/members ")
                    val isPin = requestLine.startsWith("POST /api/v1/pin ")
                    val memberId = Regex("""GET /members/(\d+) """).find(requestLine)?.groupValues?.get(1)
                    if (memberId != null) {
                        memberPageRequested.countDown()
                        memberPageResponseGate?.await()
                    }
                    val unavailable = memberId == "3" && !miaAvailable
                    val noResponse = down || memberId != null && memberPageDown
                    val status = when {
                        noResponse -> "502 Bad Gateway"
                        unavailable -> "404 Not Found"
                        else -> "200 OK"
                    }
                    val body = if (noResponse) {
                        "proxy error"
                    } else if (isMembers) {
                        val mia = """{"id":3,"name":"Mia","color":"#f4a261","avatarUrl":null,"admin":false},"""
                        val extra = (1..extraMembers).joinToString("") {
                            ",{\"id\":${10 + it},\"name\":\"Member ${it + 3}\",\"color\":\"#264653\",\"avatarUrl\":null,\"admin\":false}"
                        }
                        val alex = if (secondAdmin) """,{"id":2,"name":"Alex","color":"#e76f51","avatarUrl":null,"admin":true}""" else ""
                        """[${if (miaAvailable) mia else ""}{"id":1,"name":"Sam","color":"#2a9d8f","avatarUrl":null,"admin":true}$alex$extra]"""
                    } else if (isPin) {
                        val length = headers.first { it.startsWith("Content-Length:", ignoreCase = true) }
                            .substringAfter(':').trim().toInt()
                        val attempt = JSONObject(CharArray(length) { input.read().toChar() }.concatToString())
                        pinChecks++
                        val result = if (attempt.getLong("memberId") == 1L && attempt.getString("pin") == "0042") {
                            pinResult
                        } else {
                            "no"
                        }
                        JSONObject().put("result", result).toString()
                    } else if (requestLine.startsWith("GET /healthz ")) {
                        "ok\n"
                    } else if (unavailable) {
                        "<h1>This Member page isn't available. Ask an Admin to choose another Member.</h1>"
                    } else if (memberId != null) {
                        "<h1>Member $memberId</h1><script>$pageScript</script>"
                    } else {
                        "<!doctype html><title>$name</title><body style=\"background:#fff;font:32px sans-serif\"><h1>$name on port $port</h1><script>$pageScript</script>"
                    }
                    val type = when {
                        isMembers || isPin -> "application/json"
                        body == "ok\n" -> "text/plain"
                        else -> "text/html"
                    }
                    val bytes = body.toByteArray()
                    it.getOutputStream().write(
                        ("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
                            "Connection: close\r\n\r\n").toByteArray() + bytes,
                    )
                    if (memberId != null && noResponse) failedMemberRequests.incrementAndGet()
                }
            }
        }
    }

    override fun close() {
        if (registration.registered.count == 0L) runCatching { nsd.unregisterService(registration) }
        socket.close()
    }
}
