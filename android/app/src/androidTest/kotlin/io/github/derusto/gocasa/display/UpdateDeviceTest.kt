package io.github.derusto.gocasa.display

import android.app.Activity
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import io.github.derusto.gocasa.display.update.LatestRelease
import io.github.derusto.gocasa.display.update.UpdateChecks
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** The Wall's update badge, and Display settings' Check now and Update, on a device. */
class UpdateDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private var goCasa: FakeGoCasa? = null
    private var apkServer: ServerSocket? = null

    @Before
    fun setUp() {
        settings.displayMode = DisplayMode.WALL
        device.holdHomeRole()
        settings.setupFinished = true
        // Let the launch check (against GitHub) finish first, so it can't overwrite what a test stores.
        val checked = CountDownLatch(1)
        device.instrumentation.runOnMainSync {
            UpdateChecks.startDaily(context)
            UpdateChecks.checkNow(context) { checked.countDown() }
        }
        checked.await(30, TimeUnit.SECONDS)
        settings.latestRelease = null
        val server = FakeGoCasa(context, "GoCasa Update", "v1.2.0").also { goCasa = it }
        server.pageScript = """gocasaDisplay.send({type: "state", screen: "awake", cameraWake: false});"""
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${server.port}/")
    }

    @After
    fun cleanUp() {
        device.finishAll()
        goCasa?.close()
        apkServer?.close()
        settings.savedServer = null
        settings.latestRelease = null
    }

    @Test
    fun aNewerReleaseShowsTheBadgeExceptInNightModeAndTheBadgeOpensDisplaySettings() {
        settings.latestRelease = LatestRelease("99.0.0", "http://127.0.0.1:1/gocasa-display-99.0.0.apk")
        val wall = openWall()
        assertTrue("badge while awake", device.waitFor(wall) { badge(it)?.isShown == true })
        device.screenshot("wall-update-badge")

        sendState(wall, "night-dim")
        assertTrue("no badge on the dim clock", device.waitFor(wall, 5_000) { badge(it)?.isShown == false })
        device.screenshot("wall-night-dim-no-badge")
        sendState(wall, "screensaver")
        assertTrue("badge on the screensaver", device.waitFor(wall, 5_000) { badge(it)?.isShown == true })

        device.instrumentation.runOnMainSync { badge(wall.window.decorView)!!.performClick() }
        val displaySettings = device.waitForResumed(DisplaySettingsActivity::class.java, 5_000)!!
        assertTrue(device.waitFor(displaySettings) { device.shownText(it, "Enter an Admin PIN to open Display settings.") })
        device.enterAdminPin(displaySettings)
        assertTrue(device.waitFor(displaySettings, 5_000) { root ->
            device.shownText(root, "Version 99.0.0 is available. Tap Update to download it, then confirm the install.")
        })
        assertTrue("Update", device.waitFor(displaySettings, 5_000) { button(it, "Update")?.isShown == true })
        device.screenshot("display-settings-update")
    }

    @Test
    fun noBadgeWithoutANewerRelease() {
        settings.latestRelease = LatestRelease(BuildConfig.VERSION_NAME, "http://127.0.0.1:1/gocasa-display.apk")
        val wall = openWall()
        Thread.sleep(2_000)
        var shown = true
        device.instrumentation.runOnMainSync { shown = badge(wall.window.decorView)?.isShown == true }
        assertTrue("no badge", !shown)
    }

    @Test
    fun checkNowReadsGitHubsLatestRelease() {
        val displaySettings = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(displaySettings)
        click(displaySettings, "Check now")
        // No stable release yet answers 404: up to date. Once one exists, this build (0.0.0) is older.
        assertTrue("the check finishes", device.waitFor(displaySettings, 20_000) { root ->
            device.shownText(root, "You're up to date.") ||
                device.find(root) { it is TextView && it.isShown && it.text.matches(Regex("Version .* is available.*")) } != null
        })
        device.screenshot("display-settings-check-now")
    }

    // Android kills the app when "Install unknown apps" changes, and the test with it, so the grant
    // is set from outside: run once without it and once with it.
    @Test
    fun withInstallUnknownAppsAllowedUpdateDownloadsAndOpensTheInstaller() {
        assumeTrue("run with: adb shell appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow", installAllowed())
        settings.latestRelease = LatestRelease("99.0.0", serveApk())
        val displaySettings = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(displaySettings)

        click(displaySettings, "Update")
        assertTrue("the installer opens", device.waitUntil(30_000) { onTop("packageinstaller") })
        device.screenshot("system-installer")
        device.shell("input keyevent KEYCODE_BACK")
        assertTrue(device.waitFor(displaySettings, 10_000) { root ->
            device.shownText(root, "Confirm the update in the installer that opened.")
        })
    }

    @Test
    fun installPermissionResultWaitsForUnlockAfterSettingsIsRecreated() {
        assumeFalse("run with: adb shell appops set ${context.packageName} REQUEST_INSTALL_PACKAGES default", installAllowed())
        settings.latestRelease = LatestRelease("99.0.0", "http://127.0.0.1:1/gocasa-display-99.0.0.apk")
        val displaySettings = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(displaySettings)
        click(displaySettings, "Update")
        assertTrue("Install unknown apps opens", device.waitUntil(10_000) { onTop("com.android.settings") })
        device.screenshot("install-unknown-apps")
        device.instrumentation.runOnMainSync { displaySettings.recreate() }
        device.shell("input keyevent KEYCODE_BACK")
        assertTrue(device.waitUntil(10_000) {
            device.resumed()?.let { it is DisplaySettingsActivity && it !== displaySettings } == true
        })
        val recreatedSettings = device.resumed()!!
        device.enterAdminPin(recreatedSettings)
        assertTrue(device.waitFor(recreatedSettings, 10_000) { root ->
            device.shownText(root, "To update, allow GoCasa Display to \"Install unknown apps\", then tap Update again.")
        })
    }

    private fun openWall(): Activity {
        val wall = device.launch(WallDisplayActivity::class.java)
        assertTrue(device.waitFor(wall) { root -> (device.find(root) { it is WebView } as WebView?)?.progress == 100 })
        return wall
    }

    private fun sendState(wall: Activity, screen: String) = device.instrumentation.runOnMainSync {
        (device.find(wall.window.decorView) { it is WebView } as WebView)
            .evaluateJavascript("""gocasaDisplay.send({type: "state", screen: "$screen", cameraWake: false});""", null)
    }

    private fun badge(root: View) = device.find(root) { it is TextView && it.text.toString() == "Display app update" }

    private fun button(root: View, label: String) =
        device.find(root) { it is Button && it.text.toString() == label } as Button?

    private fun click(activity: Activity, label: String) {
        assertTrue("$label is shown", device.waitFor(activity, 10_000) { root ->
            button(root, label)?.let { it.isShown && it.isEnabled } == true
        })
        device.instrumentation.runOnMainSync { button(activity.window.decorView, label)!!.performClick() }
    }

    private fun onTop(packagePart: String) =
        device.shell("dumpsys activity activities").lines().any { "ResumedActivity" in it && packagePart in it }

    private fun installAllowed() = context.packageManager.canRequestPackageInstalls()

    /** Serves this test's own app APK, as a release asset would be, and returns its URL. */
    private fun serveApk(): String {
        val apk = File(context.applicationInfo.sourceDir).readBytes()
        val socket = ServerSocket(0).also { apkServer = it }
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: Exception) { return@thread }
                thread(isDaemon = true) {
                    client.use {
                        val input = it.getInputStream().bufferedReader()
                        while (input.readLine()?.isNotEmpty() == true) Unit // The request's headers.
                        it.getOutputStream().apply {
                            write(("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\n" +
                                "Content-Length: ${apk.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(apk)
                            flush()
                        }
                    }
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}/gocasa-display-99.0.0.apk"
    }
}
