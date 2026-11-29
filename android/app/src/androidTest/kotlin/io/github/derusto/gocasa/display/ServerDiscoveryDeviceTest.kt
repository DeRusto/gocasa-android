package io.github.derusto.gocasa.display

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import io.github.derusto.gocasa.display.server.SavedServer
import java.io.File
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Server discovery and recovery on a real device or emulator, against stand-in GoCasa servers. */
class ServerDiscoveryDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings = WallSettings(context)
    private val servers = mutableListOf<FakeGoCasa>()
    private val activities = mutableListOf<Activity>()

    @Before
    fun forgetServer() {
        settings.savedServer = null
    }

    @After
    fun cleanUp() {
        activities.forEach { instrumentation.runOnMainSync { it.finish() } }
        servers.forEach(FakeGoCasa::close)
        settings.savedServer = null
    }

    @Test
    fun pickerListsFoundServersAndSavesTheOneConnected() {
        val picker = launch(ServerPickerActivity::class.java)
        screenshot("picker-looking")
        assertTrue(waitFor(picker) { shownText(it, "Looking for GoCasa…") })

        val first = advertise("GoCasa Kitchen", "v1.2.0")
        assertTrue("one server", waitFor(picker) { shownText(it, first.name) && shownText(it, "GoCasa is on this network.") })
        assertEquals("never connects silently", null, settings.savedServer)
        screenshot("picker-one")

        val second = advertise("GoCasa Old", "v1.1.1")
        assertTrue("several servers", waitFor(picker) { shownText(it, second.name) && shownText(it, "Pick your GoCasa server.") })
        assertTrue(shownText(picker.window.decorView, "GoCasa too old. Update GoCasa so the Wall display works fully."))
        assertTrue(shownText(picker.window.decorView, "Enter address"))
        screenshot("picker-several")

        val connect = find(picker.window.decorView) { it is Button && it.contentDescription == "Connect ${first.name}" }!!
        instrumentation.runOnMainSync { connect.performClick() }
        val saved = settings.savedServer!!
        assertEquals(first.name, saved.name)
        assertTrue(saved.url, Regex("""http://[0-9.]+:${first.port}/""").matches(saved.url))
    }

    @Test
    fun wallReResolvesTheSavedNameWhenItsUrlStopsLoading() {
        val moved = advertise("GoCasa Moved", "v1.2.0")
        settings.savedServer = SavedServer(moved.name, "http://127.0.0.1:${unusedPort()}/")

        launch(WallActivity::class.java)
        assertTrue("saved URL follows the server", waitUntil(30_000) { settings.savedServer?.url?.endsWith(":${moved.port}/") == true })
        assertEquals(moved.name, settings.savedServer?.name)
        Thread.sleep(3_000)
        screenshot("wall-after-re-resolve")
    }

    @Test
    fun wallShowsCantReachWhenTheNameDoesNotResolve() {
        settings.savedServer = SavedServer("GoCasa Gone", "http://127.0.0.1:${unusedPort()}/")
        val wall = launch(WallActivity::class.java)
        assertTrue(waitFor(wall, 30_000) { shownText(it, "Can't reach GoCasa") && shownText(it, "Trying GoCasa Gone again…") })
        screenshot("wall-cant-reach")
    }

    @Test
    fun cantReachKeepsRetryingAManualServerBehindAProxyUntilItAnswers() {
        val proxied = advertise("GoCasa Proxied", "v1.2.0").apply { down = true }
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${proxied.port}/")
        val wall = launch(WallActivity::class.java)
        assertTrue("502 shows Can't reach", waitFor(wall, 30_000) { shownText(it, "Can't reach GoCasa") })

        proxied.down = false
        assertTrue("the retry brings the Wall back", waitFor(wall, 30_000) { root ->
            !shownText(root, "Can't reach GoCasa") && find(root) { it is WebView && it.isShown } != null
        })
        assertEquals(SavedServer(null, "http://127.0.0.1:${proxied.port}/"), settings.savedServer)
    }

    private fun advertise(name: String, ver: String) = FakeGoCasa(context, name, ver).also { servers += it }

    private fun <T : Activity> launch(type: Class<T>): T {
        val intent = Intent(context, type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        @Suppress("UNCHECKED_CAST")
        return (instrumentation.startActivitySync(intent) as T).also { activities += it }
    }

    private fun waitFor(activity: Activity, timeoutMs: Long = 20_000, check: (View) -> Boolean) = waitUntil(timeoutMs) {
        var result = false
        instrumentation.runOnMainSync { result = check(activity.window.decorView) }
        result
    }

    private fun waitUntil(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            Thread.sleep(250)
        }
        return check()
    }

    private fun shownText(root: View, text: String) = find(root) { it is TextView && it.isShown && it.text.toString() == text } != null

    private fun find(view: View, match: (View) -> Boolean): View? {
        if (match(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), match)?.let { return it }
        return null
    }

    private fun unusedPort() = ServerSocket(0).use { it.localPort }

    /** Saved for the proof: `adb pull /sdcard/Android/data/<package>/files/`. */
    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
