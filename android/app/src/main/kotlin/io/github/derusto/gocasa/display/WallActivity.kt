package io.github.derusto.gocasa.display

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import io.github.derusto.gocasa.display.server.SavedServer

class WallActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var webView: WebView
    private lateinit var blackOverlay: View
    private lateinit var recovery: ServerRecovery
    private var shownServer: SavedServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        settings = WallSettings(this)
        webView = WebView(this).apply {
            webViewClient = WallWebViewClient()
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
        }
        blackOverlay = View(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true // Consume touches while Night mode shows the black screen.
        }
        recovery = ServerRecovery(this, settings, ::load, ::pickServer)
        setContentView(FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(-1, -1))
            addView(recovery.cantReachScreen, FrameLayout.LayoutParams(-1, -1))
            addView(blackOverlay, FrameLayout.LayoutParams(-1, -1))
        })

        // Without a server, onResume opens the picker.
        val server = settings.savedServer ?: return
        shownServer = server
        originOf(server)?.let { origin ->
            WallBridge.install(webView, origin, ::showState)
        }
        webView.loadUrl(server.url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent) // onResume follows and shows a newly picked server.
    }

    override fun onResume() {
        super.onResume()
        reopenIfServerChanged()
    }

    private fun reopenIfServerChanged() {
        val server = settings.savedServer ?: return pickServer()
        if (server != shownServer) load(server)
    }

    private fun load(server: SavedServer) {
        // The Bridge is tied to one origin, so a new origin reopens the Wall from scratch.
        if (originOf(server) != originOf(shownServer)) return recreate()
        shownServer = server
        webView.loadUrl(server.url) // Shown again once the page loads.
    }

    private fun originOf(server: SavedServer?) = server?.let { WallBridge.originOf(Uri.parse(it.url)) }

    private fun pickServer() {
        startActivity(Intent(this, ServerPickerActivity::class.java))
    }

    private inner class WallWebViewClient : WebViewClient() {
        private var failed = false

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            failed = false
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) loadFailed(view)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            // A proxy in front of a stopped GoCasa answers 502, 503 or 504.
            if (request.isForMainFrame && response.statusCode >= 500) loadFailed(view)
        }

        private fun loadFailed(view: WebView) {
            failed = true
            // Hide the error page while the Wall reconnects.
            view.visibility = View.INVISIBLE
            recovery.loadFailed()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (failed) return
            view.visibility = View.VISIBLE
            recovery.loaded()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION") // Immersive mode is also needed on API 28 and 29.
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun showState(state: WallState) {
        // GoCasa's dim clock has a full-page wake link. Keep it tappable.
        val useOverlay = state.screen == WallScreen.NIGHT_BLACK && !tryLockScreen()
        blackOverlay.visibility = if (useOverlay) View.VISIBLE else View.GONE
        webView.importantForAccessibility = if (useOverlay) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }

        val brightness = when {
            useOverlay || state.screen == WallScreen.NIGHT_DIM -> 0.01f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }

    private fun tryLockScreen(): Boolean {
        if (!settings.realOff) return false
        val policy = getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(this, WallDeviceAdminReceiver::class.java)
        if (!policy.isAdminActive(admin)) return false
        return try {
            policy.lockNow()
            true
        } catch (_: SecurityException) {
            // The grant can be revoked between the check and lockNow().
            false
        }
    }

    override fun onDestroy() {
        recovery.stop()
        (webView.parent as FrameLayout).removeView(webView)
        webView.destroy()
        super.onDestroy()
    }
}
