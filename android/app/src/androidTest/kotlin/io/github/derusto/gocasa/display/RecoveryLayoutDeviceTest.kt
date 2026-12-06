package io.github.derusto.gocasa.display

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.update.LatestRelease
import io.github.derusto.gocasa.display.update.UpdateChecks
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The recovery banner reserves its own row and the Wall badge has a safe header target. */
class RecoveryLayoutDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private lateinit var server: FakeGoCasa
    private var originalHomeHolders: List<String> = emptyList()

    @Before
    fun setUp() {
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "GoCasa recovery layout")
        server.pageScript = "gocasaDisplay.send({type: \"state\", screen: \"awake\", cameraWake: false});"
        settings.setupFinished = true
        settings.savedServer = SavedServer("GoCasa", "http://127.0.0.1:${server.port}/")
        settings.memberSettings = daytimeSchedule()
        val homeRole = Regex("""name=android\.app\.role\.HOME\s+holders=([^\r\n]*)""")
            .find(device.shell("dumpsys role"))?.groupValues?.get(1).orEmpty()
        originalHomeHolders = homeRole.split(',').map(String::trim).filter(String::isNotEmpty)
        device.holdHomeRole()
    }

    @After
    fun cleanUp() {
        device.finishAll()
        server.memberPageResponseGate?.countDown()
        server.close()
        settings.displayMode = DisplayMode.WALL
        settings.savedServer = null
        settings.latestRelease = null
        context.getSharedPreferences("wall", Context.MODE_PRIVATE).edit().clear().commit()
        device.shell("cmd role remove-role-holder --user 0 android.app.role.HOME ${context.packageName}")
        originalHomeHolders.forEach { holder ->
            device.shell("cmd role add-role-holder --user 0 android.app.role.HOME $holder")
        }
    }

    @Test
    fun loadingPageHasAVisibleProgressCueAndHighContrastCopy() {
        server.memberPageResponseGate = CountDownLatch(1)
        settings.showMember(3)
        val activity = device.launch(WallDisplayActivity::class.java)
        assertTrue("Member page request started", server.memberPageRequested.await(15, TimeUnit.SECONDS))
        assertTrue("loading text and progress are visible", device.waitFor(activity) { root ->
            device.find(root) { it is TextView && it.text == "Loading Member page…" }?.isShown == true &&
                device.find(root) { it is ProgressBar }?.isShown == true
        })
        device.instrumentation.runOnMainSync {
            val root = activity.window.decorView
            val copy = device.find(root) { it is TextView && it.text == "Loading Member page…" } as TextView
            assertTrue("loading text is white on black", copy.currentTextColor == Color.WHITE)
        }
    }

    @Test
    fun unavailableCopyUsesANarrowMeasureAndNamesThePinRequirement() {
        server.miaAvailable = false
        settings.showMember(3)
        val activity = device.launch(WallDisplayActivity::class.java)
        val expected = "This Member page isn't available. Ask an Admin to choose another Member. An Admin PIN is required."
        assertTrue("unavailable message shown", device.waitFor(activity, 15_000) { root ->
            device.find(root) { it is TextView && it.text == expected }?.isShown == true
        })
        var width = 0
        var maxWidth = 0
        var lines = 0
        device.instrumentation.runOnMainSync {
            val copy = device.find(activity.window.decorView) { it is TextView && it.text == expected } as TextView
            width = copy.width
            maxWidth = copy.maxWidth
            lines = copy.lineCount
        }
        assertTrue("text measure is capped at 520 dp", maxWidth == activity.dp(520) && width <= maxWidth)
        assertTrue("copy wraps to a readable narrow measure", lines > 1)
    }

    @Test
    fun memberRetryBannerDoesNotOverlapThePageAndKeepsA48DpAction() {
        settings.showMember(3)
        val activity = device.launch(WallDisplayActivity::class.java)
        assertTrue("Member page requested", server.memberPageRequested.await(15, TimeUnit.SECONDS))
        assertTrue("Member page committed", device.waitFor(activity, 10_000) { root ->
            val loading = device.find(root) { it is TextView && it.text == "Loading Member page…" }
            val page = device.find(root) { it is WebView }
            loading?.isShown == false && page?.isShown == true
        })

        server.memberPageDown = true
        device.instrumentation.runOnMainSync {
            (device.find(activity.window.decorView) { it is WebView } as WebView).reload()
        }
        assertTrue("retry banner shown", device.waitFor(activity, 10_000) { root ->
            device.find(root) { it is TextView && it.text == "GoCasa disconnected · retrying" }?.isShown == true
        })

        var pageBottom = 0
        var bannerTop = 0
        var actionHeight = 0
        device.instrumentation.runOnMainSync {
            val root = activity.window.decorView
            val page = device.find(root) { it is WebView }!!
            val bannerText = device.find(root) {
                it is TextView && it.text == "GoCasa disconnected · retrying"
            } as TextView
            val banner = bannerText.parent as View
            val pageLocation = IntArray(2)
            val bannerLocation = IntArray(2)
            page.getLocationInWindow(pageLocation)
            banner.getLocationInWindow(bannerLocation)
            pageBottom = pageLocation[1] + page.height
            bannerTop = bannerLocation[1]
            actionHeight = (device.find(root) {
                it is Button && it.isShown && it.text == "Change server"
            } as Button).height
        }
        assertTrue("banner starts after the page ends ($pageBottom >= $bannerTop)", bannerTop >= pageBottom)
        assertTrue("Change server has a 48 dp hit area ($actionHeight px)", actionHeight >= activity.dp(48))
    }

    @Test
    fun updateBadgeIsCenteredInTheHeaderAndHasA48DpHitArea() {
        settings.displayMode = DisplayMode.WALL
        val checked = java.util.concurrent.CountDownLatch(1)
        device.instrumentation.runOnMainSync {
            UpdateChecks.startDaily(context)
            UpdateChecks.checkNow(context) { checked.countDown() }
        }
        assertTrue("launch release check finished", checked.await(30, TimeUnit.SECONDS))
        settings.latestRelease = LatestRelease("99.0.0", "http://127.0.0.1:1/gocasa-display-99.0.0.apk")
        val activity = device.launch(WallDisplayActivity::class.java)
        assertTrue("update badge shown", device.waitFor(activity, 15_000) { root ->
            device.find(root) { it is TextView && it.text == "Display app update" }?.isShown == true
        })

        var centered = false
        var height = 0
        var inset = 0
        var badgeBottom = 0
        var pageTop = 0
        device.instrumentation.runOnMainSync {
            val root = activity.window.decorView
            val badge = device.find(root) { it is TextView && it.text == "Display app update" }!!
            val page = device.find(root) { it is WebView && it.isShown }!!
            val params = badge.layoutParams as FrameLayout.LayoutParams
            centered = params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL
            height = badge.height
            val location = IntArray(2)
            badge.getLocationInWindow(location)
            inset = minOf(location[0], root.width - location[0] - badge.width)
            badgeBottom = location[1] + badge.height
            val pageLocation = IntArray(2)
            page.getLocationInWindow(pageLocation)
            pageTop = pageLocation[1]
        }
        assertTrue("badge is centered in the page header", centered)
        assertTrue("badge has a 48 dp hit area", height >= activity.dp(48))
        assertTrue("badge stays away from the bezel", inset >= activity.dp(24))
        assertTrue("badge is outside the WebView ($badgeBottom <= $pageTop)", badgeBottom <= pageTop)
    }
}
