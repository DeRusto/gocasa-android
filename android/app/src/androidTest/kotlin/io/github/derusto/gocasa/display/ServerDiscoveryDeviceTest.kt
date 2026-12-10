package io.github.derusto.gocasa.display

import android.view.View
import android.webkit.WebView
import android.widget.Button
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.server.ServerDiscovery
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Server discovery and recovery on a real device or emulator, against stand-in GoCasa servers. */
class ServerDiscoveryDeviceTest {
    private val device = DeviceTestSupport()
    private val instrumentation = device.instrumentation
    private val context = device.context
    private val settings = WallSettings(context)
    private val servers = mutableListOf<FakeGoCasa>()

    @Before
    fun forgetServer() {
        settings.displayMode = DisplayMode.WALL
        settings.savedServer = null
        // These tests are about the Wall after setup, so setup mustn't open over it.
        settings.setupFinished = true
        device.holdHomeRole()
        // Stand-in servers only: a real GoCasa on this network must not show up in the picker.
        ServerDiscovery.serviceType = TEST_SERVICE_TYPE
    }

    @After
    fun cleanUp() {
        device.finishAll()
        servers.forEach(FakeGoCasa::close)
        settings.savedServer = null
        ServerDiscovery.serviceType = REAL_SERVICE_TYPE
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

        launch(WallDisplayActivity::class.java)
        assertTrue("saved URL follows the server", waitUntil(30_000) { settings.savedServer?.url?.endsWith(":${moved.port}/") == true })
        assertEquals(moved.name, settings.savedServer?.name)
        Thread.sleep(3_000)
        screenshot("wall-after-re-resolve")
    }

    @Test
    fun wallShowsCantReachWhenTheNameDoesNotResolve() {
        settings.savedServer = SavedServer("GoCasa Gone", "http://127.0.0.1:${unusedPort()}/")
        val wall = launch(WallDisplayActivity::class.java)
        assertTrue(waitFor(wall, 30_000) { shownText(it, "Can't reach GoCasa") && shownText(it, "Trying to reconnect to GoCasa…") })
        // The fix is behind the corner hold, so the screen says how to reach it instead of offering it to anyone.
        assertTrue(shownText(wall.window.decorView, "To open Display settings, hold any corner for 5 seconds."))
        assertTrue("names the server and the last try", showsLastTry(wall, "GoCasa Gone"))
        assertFalse(shownText(wall.window.decorView, "Change server"))
        screenshot("wall-cant-reach")
    }

    @Test
    fun cantReachKeepsRetryingAManualServerBehindAProxyUntilItAnswers() {
        val proxied = advertise("GoCasa Proxied", "v1.2.0").apply { down = true }
        settings.savedServer = SavedServer(null, "http://127.0.0.1:${proxied.port}/")
        val wall = launch(WallDisplayActivity::class.java)
        assertTrue("502 shows Can't reach", waitFor(wall, 30_000) { shownText(it, "Can't reach GoCasa") })
        assertTrue("a server without a name is named by its address", showsLastTry(wall, "http://127.0.0.1:${proxied.port}/"))

        proxied.down = false
        assertTrue("the retry brings the Wall back", waitFor(wall, 30_000) { root ->
            !shownText(root, "Can't reach GoCasa") && find(root) { it is WebView && it.isShown } != null
        })
        assertEquals(SavedServer(null, "http://127.0.0.1:${proxied.port}/"), settings.savedServer)
    }

    private fun advertise(name: String, ver: String) = FakeGoCasa(context, name, ver).also { servers += it }

    private fun <T : android.app.Activity> launch(type: Class<T>) = device.launch(type)

    private fun waitFor(activity: android.app.Activity, timeoutMs: Long = 20_000, check: (View) -> Boolean) =
        device.waitFor(activity, timeoutMs, check)

    private fun waitUntil(timeoutMs: Long, check: () -> Boolean) = device.waitUntil(timeoutMs, check)

    private fun shownText(root: View, text: String) = device.shownText(root, text)

    private fun showsLastTry(activity: android.app.Activity, server: String) = waitFor(activity, 5_000) { root ->
        find(root) { it is android.widget.TextView && it.isShown && it.text.startsWith("$server · last tried ") } != null
    }

    private fun find(view: View, match: (View) -> Boolean) = device.find(view, match)

    private fun unusedPort() = ServerSocket(0).use { it.localPort }

    private fun screenshot(name: String) = device.screenshot(name)

    private companion object {
        const val REAL_SERVICE_TYPE = "_gocasa._tcp"
        const val TEST_SERVICE_TYPE = "_gocasatest._tcp"
    }
}
