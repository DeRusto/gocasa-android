package io.github.derusto.gocasa.display

import android.Manifest
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import io.github.derusto.gocasa.display.camerawake.CameraWakeAction
import io.github.derusto.gocasa.display.camerawake.CameraWakeService
import io.github.derusto.gocasa.display.camerawake.cameraWakeAction

class WallActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var webView: WebView
    private lateinit var blackOverlay: View
    private var page: WallPage? = null

    // The page's last cameraWake, null until it has sent a state.
    private var cameraWake: Boolean? = null
    private var visible = false

    // A Camera wake happened; tell the page once the screen is on.
    private var wakePending = false
    private val onCameraWake = {
        wakePending = true
        sendPendingWake()
    }
    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = sendPendingWake()
    }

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
            page = WallBridge.install(webView, origin, ::showState)
        }
        webView.loadUrl(serverUrl)
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
        CameraWakeService.wallListener = onCameraWake
        // A Wall the wake had to create. Not again after a rotation.
        if (savedInstanceState == null && intent.action == ACTION_CAMERA_WAKE) onCameraWake()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        updateCameraWake()
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    // Sent once the screen is on and the page has said its state (a Wall the wake had to create
    // waits for its page to load).
    private fun sendPendingWake() {
        if (!wakePending || cameraWake == null) return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        wakePending = false
        if (cameraWake == true) page?.sendWake()
    }

    private fun updateCameraWake() {
        val permitted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        when (cameraWakeAction(cameraWake, visible, permitted)) {
            CameraWakeAction.START -> CameraWakeService.start(this)
            CameraWakeAction.STOP -> CameraWakeService.stop(this)
            CameraWakeAction.NONE -> Unit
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
        cameraWake = state.cameraWake
        updateCameraWake()
        sendPendingWake()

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
        unregisterReceiver(screenOn)
        if (CameraWakeService.wallListener === onCameraWake) CameraWakeService.wallListener = null
        (webView.parent as FrameLayout).removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        /** The Camera wake service's launch of the Wall. */
        const val ACTION_CAMERA_WAKE = "io.github.derusto.gocasa.display.CAMERA_WAKE"
    }
}
