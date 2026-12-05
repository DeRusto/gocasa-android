package io.github.derusto.gocasa.display

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.derusto.gocasa.display.camerawake.CameraWakeAction
import io.github.derusto.gocasa.display.camerawake.CameraWakeService
import io.github.derusto.gocasa.display.camerawake.cameraWakeAction
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.CornerGesture
import io.github.derusto.gocasa.display.setup.DeviceSetup
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.setup.SetupActivity
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.screenOnLaunch
import io.github.derusto.gocasa.display.setup.shouldPromptForCamera
import io.github.derusto.gocasa.display.update.UpdateBadge
import io.github.derusto.gocasa.display.update.UpdateChecks

class WallActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var mode: DisplayMode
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
    private lateinit var recovery: ServerRecovery
    private var shownServer: SavedServer? = null
    private lateinit var corner: CornerGesture
    private lateinit var updateBadge: UpdateBadge
    private lateinit var member: MemberDisplay
    private lateinit var memberNight: MemberNightDisplay
    private val resumeMember = { member.resume() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        settings = WallSettings(this)
        mode = settings.displayMode
        UpdateChecks.startDaily(this)
        if (mode == DisplayMode.MEMBER) showMember(savedInstanceState) else showWall(savedInstanceState)
    }

    private fun showMember(savedInstanceState: Bundle?) {
        CameraWakeService.stop(this)
        val sunriseStartedAt = savedInstanceState?.getLong(KEY_SUNRISE_STARTED_AT, -1L)
            ?.takeIf { it >= 0L }
            ?.let(java.time.Instant::ofEpochMilli)
        memberNight = MemberNightDisplay(this, settings, ::pickServer, sunriseStartedAt)
        member = MemberDisplay(
            this, settings, ::openSettings, ::pickServer, memberNight::outageChanged, memberNight::startBedtime,
        ) { corner.isHolding }
        showDisplay(memberNight.wrap(member.view))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (mode == DisplayMode.MEMBER && ::memberNight.isInitialized) {
            memberNight.sunriseStartedAt?.let { outState.putLong(KEY_SUNRISE_STARTED_AT, it.toEpochMilli()) }
        }
        super.onSaveInstanceState(outState)
    }

    private fun showWall(savedInstanceState: Bundle?) {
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
        updateBadge = UpdateBadge(this)
        showDisplay(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(updateBadge.host, LinearLayout.LayoutParams(-1, dp(72)))
            addView(FrameLayout(this@WallActivity).apply {
                addView(webView, FrameLayout.LayoutParams(-1, -1))
                addView(recovery.cantReachScreen, FrameLayout.LayoutParams(-1, -1))
                addView(blackOverlay, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        })

        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
        CameraWakeService.wallListener = onCameraWake
        // A Wall the wake had to create. Not again after a rotation.
        if (savedInstanceState == null && intent.action == ACTION_CAMERA_WAKE) onCameraWake()

        // Without a server, onResume opens setup.
        val server = settings.savedServer ?: return
        shownServer = server
        originOf(server)?.let { origin ->
            page = WallBridge.install(webView, origin, ::showState)
        }
        webView.loadUrl(server.url)
    }

    private fun showDisplay(screen: View) {
        setContentView(screen)
        corner = CornerGesture(screen, CORNER_DP * resources.displayMetrics.density, mode, ::openSettings)
    }

    private fun openSettings() {
        startActivity(Intent(this, DisplaySettingsActivity::class.java))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent) // onResume follows and shows a newly picked server.
    }

    override fun onResume() {
        super.onResume()
        if (mode != settings.displayMode) {
            if (settings.displayMode == DisplayMode.MEMBER) CameraWakeService.stop(this)
            recreate()
            return
        }
        // First-run setup until it has finished, then a lost server or Home app reopens that step.
        screenOnLaunch(settings.setupFinished, DeviceSetup.status(this))?.let { return SetupActivity.open(this, it) }
        val server = settings.savedServer ?: return
        if (mode == DisplayMode.WALL) {
            updateBadge.refresh() // Display settings may have checked.
            if (server != shownServer) load(server)
        } else if (server != member.server || settings.memberId != member.memberId) {
            recreate()
        } else {
            memberNight.resume()
            CameraWakeService.whenReleased(resumeMember)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        corner.onTouch(event)
        if (mode == DisplayMode.MEMBER) memberNight.touchPage()
        return super.dispatchTouchEvent(event)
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

    override fun onStart() {
        super.onStart()
        visible = true
        updateCameraWake()
    }

    override fun onPause() {
        corner.stop()
        if (mode == DisplayMode.MEMBER) {
            CameraWakeService.forgetReleaseListener(resumeMember)
            member.pause()
            memberNight.pause()
        }
        super.onPause()
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    // Sent once the screen is on and the page has said its state (a Wall the wake had to create
    // waits for its page to load).
    private fun sendPendingWake() {
        if (settings.displayMode != DisplayMode.WALL || !wakePending || cameraWake == null) return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        wakePending = false
        if (cameraWake == true) page?.sendWake()
    }

    private fun cameraPermitted() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    // GoCasa turned Camera wake on, but the camera was refused or skipped in setup: ask once.
    private fun promptForCameraOnce(state: WallState) {
        if (!visible || !shouldPromptForCamera(state.cameraWake, cameraPermitted(), settings.cameraPromptShown)) return
        settings.cameraPromptShown = true
        DeviceSetup.askForCamera(this, REQUEST_CAMERA)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == REQUEST_CAMERA) updateCameraWake()
    }

    private fun updateCameraWake() {
        if (settings.displayMode == DisplayMode.MEMBER) {
            CameraWakeService.stop(this)
            return
        }
        val permitted = cameraPermitted()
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
        if (settings.displayMode != DisplayMode.WALL) return
        cameraWake = state.cameraWake
        promptForCameraOnce(state)
        updateCameraWake()
        sendPendingWake()
        updateBadge.showFor(state.screen)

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

    private fun tryLockScreen() = settings.realOff && DeviceSetup.lockScreen(this)

    override fun onDestroy() {
        corner.stop()
        if (mode == DisplayMode.WALL) {
            recovery.stop()
            unregisterReceiver(screenOn)
            updateBadge.stop()
            if (CameraWakeService.wallListener === onCameraWake) CameraWakeService.wallListener = null
            (webView.parent as FrameLayout).removeView(webView)
            webView.destroy()
        } else {
            member.close()
        }
        super.onDestroy()
    }

    companion object {
        /** The Camera wake service's launch of the Wall. */
        const val ACTION_CAMERA_WAKE = "io.github.derusto.gocasa.display.CAMERA_WAKE"
        private const val REQUEST_CAMERA = 1
        private const val CORNER_DP = 64
        private const val KEY_SUNRISE_STARTED_AT = "member.sunrise.startedAt"
    }
}
