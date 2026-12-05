package io.github.derusto.gocasa.display

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import io.github.derusto.gocasa.display.server.GoCasaApi
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.button
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.shown
import io.github.derusto.gocasa.display.setup.text
import java.util.concurrent.Executors

/** One Member page and the native controls needed when that page can't be shown. */
internal class MemberDisplay(
    private val activity: Activity,
    settings: WallSettings,
    openSettings: () -> Unit,
    pickServer: () -> Unit,
    onOutageChanged: (Boolean) -> Unit,
    private val onBedtime: () -> Unit,
    private val holdingSettingsCorner: () -> Boolean,
) {
    val memberId = settings.memberId
    var server = settings.savedServer
        private set
    private val webClient = MemberWebViewClient()
    private var webView: WebView? = null
    private var committed = false
    private var retained = false
    private var reloadNeeded = false
    private var active = false
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val recovery = ServerRecovery(
        activity, settings, ::serverReached, pickServer,
        hasMemberPage = { committed || retained }, onMemberOutageChanged = onOutageChanged,
    )
    private val snapshot = ImageView(activity).apply {
        visibility = View.GONE
        scaleType = ImageView.ScaleType.FIT_XY
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val loading = message(
        if (memberId == null) R.string.member_none_selected else R.string.member_loading_page,
        if (memberId == null) R.string.member_choose else null,
        openSettings,
        showProgress = memberId != null,
    )
    private val unavailable = message(R.string.member_unavailable, R.string.member_choose_another, openSettings, maxTextWidthDp = 520).apply {
        visibility = View.GONE
    }
    private val page = FrameLayout(activity).apply {
        setBackgroundColor(Color.BLACK)
        addView(loading, FrameLayout.LayoutParams(-1, -1))
        addView(snapshot, FrameLayout.LayoutParams(-1, -1))
        addView(unavailable, FrameLayout.LayoutParams(-1, -1))
        addView(recovery.cantReachScreen, FrameLayout.LayoutParams(-1, -1))
    }
    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(recovery.memberBanner, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }

    fun resume() {
        active = true
        recovery.startChecking()
    }

    fun pause() {
        active = false
        recovery.stopChecking()
    }

    fun close() {
        pause()
        recovery.stop()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
        removeWebView()
    }

    private fun message(
        copy: Int,
        action: Int?,
        openSettings: () -> Unit,
        showProgress: Boolean = false,
        maxTextWidthDp: Int? = null,
    ) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.BLACK)
        setPadding(activity.dp(24), activity.dp(24), activity.dp(24), activity.dp(24))
        if (showProgress) addView(ProgressBar(activity).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(0xFF80CBC4.toInt())
        }, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)).apply {
            bottomMargin = activity.dp(16)
        })
        val textParams = maxTextWidthDp?.let {
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        text(size = 24f, color = Color.WHITE, value = activity.getString(copy), params = textParams).apply {
            gravity = Gravity.CENTER
            maxTextWidthDp?.let { maxWidth = activity.dp(it) }
        }
        if (action != null) button(action, onClick = openSettings)
    }

    private fun serverReached(reached: SavedServer) {
        val moved = reached.url != server?.url
        server = reached
        val id = memberId ?: return recovery.memberReached()
        if (moved) {
            keepLastPage()
            removeWebView()
        }

        // Live page updates may fail with 404 after a Member is archived. The authoritative
        // v1 list also detects deletion or a change to pet, even if the WebView hasn't navigated.
        worker.execute {
            val members = GoCasaApi(reached.url).members()
            main.post {
                if (!active || server != reached) return@post
                val showingUnavailable = unavailable.visibility == View.VISIBLE
                // A failed list request can't reverse a confirmed unavailable state.
                val needsFirstLoad = webView == null && (!showingUnavailable || members != null)
                when {
                    members != null && members.none { it.id == id } -> showUnavailable()
                    reloadNeeded || needsFirstLoad -> loadPage(reached, id)
                    committed || showingUnavailable -> recovery.memberReached()
                }
            }
        }
    }

    private fun loadPage(reached: SavedServer, id: Long) {
        reloadNeeded = false
        val web = webView ?: WebView(activity).apply {
            webViewClient = webClient
            // The text-selection toolbar can cancel a hold over the page.
            setOnLongClickListener { holdingSettingsCorner() }
            setBackgroundColor(Color.BLACK)
            visibility = View.INVISIBLE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            WallBridge.originOf(Uri.parse(reached.url))?.let { origin ->
                val page = this
                WallBridge.install(page, origin, onBedtime = {
                    if (active && committed && webView === page && Uri.parse(page.url.orEmpty()).path == Uri.parse(reached.url).path + "members/" + id) onBedtime()
                })
            }
            page.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
            webView = this
        }
        // GoCasa supplies the page, and recognizes the APK by the Bridge.
        webClient.load(web, reached.url + "members/" + id)
    }

    private fun showUnavailable() {
        reloadNeeded = false
        unavailable.shown(true)
        loading.shown(false)
        clearSnapshot()
        removeWebView()
        recovery.memberReached()
    }

    private fun removeWebView() {
        committed = false
        webView?.let {
            page.removeView(it)
            it.destroy()
        }
        webView = null
    }

    // In-page navigations (for example a form submission) can replace the document with a
    // network error. Keep the last rendering until the next successful document is ready.
    private fun keepLastPage() {
        val web = webView ?: return
        if (!committed || retained || web.width <= 0 || web.height <= 0) return
        val bitmap = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
        web.draw(Canvas(bitmap))
        snapshot.setImageBitmap(bitmap)
        snapshot.shown(true)
        retained = true
    }

    private fun clearSnapshot() {
        snapshot.shown(false)
        snapshot.setImageDrawable(null)
        retained = false
    }

    private inner class MemberWebViewClient : WebViewClient() {
        private var failed = false

        fun load(page: WebView, url: String) {
            // WebView can report a main-frame HTTP error before onPageStarted.
            failed = false
            page.loadUrl(url)
        }

        override fun onPageStarted(page: WebView, url: String?, favicon: Bitmap?) {
            if (page !== webView) return
            keepLastPage()
            committed = false
        }

        override fun onReceivedError(page: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (page === webView && request.isForMainFrame) failPage(page)
        }

        override fun onReceivedHttpError(page: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (page !== webView || !request.isForMainFrame) return
            val memberUrl = server?.url + "members/" + memberId
            if (response.statusCode == 404 && request.url.toString() == memberUrl) {
                // Wait until this callback returns before destroying the WebView.
                failed = true
                main.post { if (webView === page) showUnavailable() }
            } else if (response.statusCode >= 500) {
                failPage(page)
            }
        }

        private fun failPage(page: WebView) {
            keepLastPage()
            failed = true
            committed = false
            page.visibility = View.INVISIBLE
            reloadNeeded = true
            recovery.memberLoadFailed()
        }

        override fun onPageCommitVisible(page: WebView, url: String?) {
            if (failed || page !== webView) return
            committed = true
            reloadNeeded = false
            page.shown(true)
            loading.shown(false)
            clearSnapshot()
            unavailable.shown(false)
            recovery.memberReached()
        }
    }
}
