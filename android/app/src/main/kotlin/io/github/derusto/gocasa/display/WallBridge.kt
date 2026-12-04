package io.github.derusto.gocasa.display

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject

internal enum class WallScreen(val wireValue: String) {
    AWAKE("awake"),
    SCREENSAVER("screensaver"),
    NIGHT_DIM("night-dim"),
    NIGHT_BLACK("night-black"),
}

internal data class WallState(val screen: WallScreen, val cameraWake: Boolean) {
    companion object {
        fun fromMessage(message: String): WallState? {
            val json = try {
                JSONObject(message)
            } catch (_: JSONException) {
                return null
            }
            if (json.opt("type") != "state") return null
            val screen = WallScreen.entries.firstOrNull { it.wireValue == json.opt("screen") }
                ?: return null
            val cameraWake = json.opt("cameraWake") as? Boolean ?: return null
            return WallState(screen, cameraWake)
        }
    }
}

/** The app's side of the Bridge to the page that is loaded now. */
internal class WallPage {
    // The reply channel of the page that last sent a message. GoCasa sends `state` after every
    // load, so this is the page on screen. Main thread only.
    internal var replyProxy: JavaScriptReplyProxy? = null

    /** Tells the page there was a Camera wake. Dropped if no page has spoken yet. */
    // A reply proxy only exists once install() found WEB_MESSAGE_LISTENER supported.
    @SuppressLint("RequiresFeature")
    fun sendWake() {
        replyProxy?.postMessage(WAKE_MESSAGE)
    }

    companion object {
        const val WAKE_MESSAGE = """{"type":"wake"}"""
    }
}

internal object WallBridge {
    private const val TRANSPORT = "gocasaDisplayTransport"

    fun install(
        webView: WebView,
        origin: String,
        onState: ((WallState) -> Unit)? = null,
        onBedtime: (() -> Unit)? = null,
    ): WallPage? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return null
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return null

        val page = WallPage()
        val allowedOrigins = setOf(origin)
        WebViewCompat.addWebMessageListener(webView, TRANSPORT, allowedOrigins) {
                _, message, sourceOrigin, isMainFrame, replyProxy ->
            if (!isMainFrame || originOf(sourceOrigin) != origin) return@addWebMessageListener
            val data = message.data ?: return@addWebMessageListener
            if (onState != null) {
                page.replyProxy = replyProxy
                WallState.fromMessage(data)?.let(onState)
            }
            if (onBedtime != null && isStartBedtime(data)) onBedtime()
        }

        // GoCasa checks for the Bridge as soon as its page scripts run.
        WebViewCompat.addDocumentStartJavaScript(
            webView,
            """
            (() => {
                if (window !== window.top) return;
                const transport = window.$TRANSPORT;
                const bridge = {
                    build: "apk",
                    version: ${JSONObject.quote(BuildConfig.VERSION_NAME)},
                    send(message) { transport.postMessage(JSON.stringify(message)); },
                    onmessage: null
                };
                transport.onmessage = event => {
                    if (typeof bridge.onmessage === "function") bridge.onmessage(event);
                };
                window.gocasaDisplay = bridge;
            })();
            """.trimIndent(),
            allowedOrigins,
        )
        return page
    }

    internal fun isStartBedtime(message: String): Boolean = try {
        JSONObject(message).opt("type") == "startBedtime"
    } catch (_: JSONException) {
        false
    }

    fun originOf(uri: Uri): String? {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val port = uri.port
        val defaultPort = if (scheme == "http") 80 else 443
        val portSuffix = if (port == -1 || port == defaultPort) "" else ":$port"
        return "$scheme://$host$portSuffix"
    }
}
