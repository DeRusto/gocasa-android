package io.github.derusto.gocasa.display.server

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException

/** Turns what Server discovery found, or what someone typed, into the GoCasa URL to open. */
internal object ServerAddress {
    private const val DEFAULT_PORT = 8080

    /**
     * Accepts `host`, `host:port` or a full `http(s)://` URL. Without a scheme the address gets
     * `http://` and, without a port, port 8080; a full URL is taken as given. Returns null when the
     * input isn't a server address.
     */
    fun fromUserInput(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val hasScheme = text.contains("://")
        val uri = try {
            URI(if (hasScheme) text else "http://$text")
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        // URI leaves an unparseable authority (such as "gocasa:port") in a registry-based form.
        if (uri.port == -1 && uri.rawAuthority != uri.host) return null
        val port = when {
            uri.port != -1 -> uri.port.takeIf { it in 1..65535 } ?: return null
            hasScheme -> -1
            else -> DEFAULT_PORT
        }
        val path = uri.rawPath.orEmpty().let { if (it.endsWith("/")) it else "$it/" }
        return URI(scheme, null, host, port, null, null, null).toString() + path
    }

    /** The URL of a discovered server: `http://<resolved address>:<port>/`, never its `BASE_URL`. */
    fun forService(address: String, port: Int): String {
        val host = if (address.contains(':')) "[$address]" else address
        return "http://$host:$port/"
    }

    /** The address to open from those a service resolved to: IPv4 first, never link-local IPv6. */
    fun preferredAddress(addresses: List<InetAddress>): String? {
        val usable = addresses.filterNot { it is Inet6Address && it.isLinkLocalAddress }
        return (usable.firstOrNull { it is Inet4Address } ?: usable.firstOrNull())?.hostAddress
    }

    fun healthzOf(serverUrl: String): String = serverUrl + "healthz"
}
