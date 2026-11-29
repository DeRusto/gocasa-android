package io.github.derusto.gocasa.display

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

class WallActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var webView: WebView
    private lateinit var blackOverlay: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        settings = WallSettings(this)
        webView = WebView(this).apply {
            webViewClient = WebViewClient()
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
        }
        blackOverlay = View(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true // Consume touches while Night mode shows the black screen.
        }
        setContentView(FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(-1, -1))
            addView(blackOverlay, FrameLayout.LayoutParams(-1, -1))
        })

        val serverUrl = settings.serverUrl
        WallBridge.originOf(Uri.parse(serverUrl))?.let { origin ->
            WallBridge.install(webView, origin, ::showState)
        }
        webView.loadUrl(serverUrl)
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
        val useOverlay = state.screen == WallScreen.NIGHT_BLACK && !lockScreen()
        blackOverlay.visibility = if (useOverlay) View.VISIBLE else View.GONE
        webView.importantForAccessibility = if (useOverlay) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }

        val brightness = when {
            useOverlay -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
            state.screen == WallScreen.NIGHT_DIM -> 0.01f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }

    private fun lockScreen(): Boolean {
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
        (webView.parent as FrameLayout).removeView(webView)
        webView.destroy()
        super.onDestroy()
    }
}
