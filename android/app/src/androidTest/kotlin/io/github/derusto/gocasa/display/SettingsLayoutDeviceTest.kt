package io.github.derusto.gocasa.display

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import io.github.derusto.gocasa.display.setup.TOUCH_TARGET_DP
import io.github.derusto.gocasa.display.setup.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.setup.DisplaySettingsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Display settings on a short landscape screen. Screenshots: `-e shotPrefix before|after`. */
class SettingsLayoutDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context
    private val settings = WallSettings(context)
    private val prefix = InstrumentationRegistry.getArguments().getString("shotPrefix", "layout")
    private lateinit var server: FakeGoCasa

    @Before
    fun setUp() {
        context.getSharedPreferences("wall", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        server = FakeGoCasa(context, "GoCasa PIN")
        settings.setupFinished = true
        settings.memberSettings = MemberSettings(
            weekday = MemberSchedule(java.time.LocalTime.of(21, 30), java.time.LocalTime.of(7, 0), alarm = true),
            weekend = MemberSchedule(java.time.LocalTime.of(23, 0), java.time.LocalTime.of(8, 30), alarm = true),
            sleepSound = SleepSound.RAIN,
        )
        settings.savedServer = SavedServer("GoCasa", "http://127.0.0.1:${server.port}/")
    }

    @After
    fun cleanUp() {
        settings.displayMode = DisplayMode.WALL
        device.finishAll()
        server.close()
        context.getSharedPreferences("wall", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun memberSettingsScreens() {
        settings.showMember(3)
        val screen = openSettings()
        pages(screen, "member-settings")
        device.clickButton(screen, "Choose Member")
        Thread.sleep(2000)
        device.screenshot("$prefix-member-chooser")
    }

    @Test
    fun longHouseholdChooser() {
        server.extraMembers = 8
        settings.showMember(3)
        val screen = openSettings()
        device.clickButton(screen, "Choose Member")
        Thread.sleep(2000)
        device.screenshot("$prefix-member-chooser-long")
        val dialog = device.resumed()?.let { it as? DisplaySettingsActivity }
        assertTrue(dialog != null)
        // The dialog is its own window: read it through accessibility.
        val list = device.instrumentation.uiAutomation.rootInActiveWindow
            .findAccessibilityNodeInfosByText("Member 4").firstOrNull()
        assertTrue("a Member row is in the list", list != null)
        val rows = device.instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("Mia")
        assertTrue("the current Member is checked", rows.any { it.isChecked })
        val scrollable = generateSequence(list) { it.parent }.any { it.isScrollable }
        assertTrue("a long household scrolls", scrollable)
    }

    @Test
    fun updateBadgeOpensSettingsAtTheUpdates() {
        settings.showMember(3)
        val screen = device.launch(
            DisplaySettingsActivity::class.java,
            android.content.Intent(context, DisplaySettingsActivity::class.java)
                .putExtra(DisplaySettingsActivity.EXTRA_SECTION, DisplaySettingsActivity.SECTION_UPDATES),
        )
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Display mode") })
        Thread.sleep(500)
        var bottom = 0
        var viewport = 0
        device.instrumentation.runOnMainSync {
            val scroll = device.find(screen.window.decorView) { it is ScrollView } as ScrollView
            val button = device.find(scroll) { it is Button && it.text.toString() == "Check now" }!!
            val location = IntArray(2)
            button.getLocationInWindow(location)
            val scrollLocation = IntArray(2)
            scroll.getLocationInWindow(scrollLocation)
            bottom = location[1] + button.height - scrollLocation[1]
            viewport = scroll.height
        }
        assertTrue("Check now ($bottom) is on screen ($viewport)", bottom in 1..viewport)
    }

    @Test
    fun wallSectionsComeInOrderOfUse() {
        assertOrder(openSettings(), "Night mode black screen", "Server and permissions", "Display mode", "Version and updates")
    }

    @Test
    fun memberSectionsComeInOrderOfUse() {
        settings.showMember(3)
        assertOrder(openSettings(), "Bedtime and Wake time", "Server and permissions", "Display mode", "Version and updates")
    }

    @Test
    fun homeScreenSwitchIsOneControlInServerAndPermissions() {
        val screen = openSettings()
        var labels = 0
        device.instrumentation.runOnMainSync {
            fun walk(view: View) {
                if (view is TextView && view.isShown && view.text.toString() == "Act as the home screen") labels++
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(screen.window.decorView)
        }
        assertEquals("one label for the one control", 1, labels)
        assertOrder(screen, "Server and permissions", "Act as the home screen", "Display mode")
    }

    /** The texts sit top to bottom in this order on the settings page. */
    private fun assertOrder(screen: Activity, vararg texts: String) {
        val tops = mutableListOf<Int>()
        device.instrumentation.runOnMainSync {
            val scroll = device.find(screen.window.decorView) { it is ScrollView } as ScrollView
            for (text in texts) {
                val view = checkNotNull(device.find(scroll) { it is TextView && it.isShown && it.text.toString() == text }) { text }
                val location = IntArray(2)
                view.getLocationInWindow(location)
                tops += location[1] + scroll.scrollY
            }
        }
        assertEquals("${texts.toList()} at $tops", tops.sorted(), tops)
    }

    @Test
    fun wallSettingsScreens() {
        pages(openSettings(), "wall-settings")
    }

    @Test
    fun memberControlsAreAtLeast48DpAndInsideTheWidth() {
        settings.showMember(3)
        assertControlsFit()
    }

    @Test
    fun wallControlsAreAtLeast48DpAndInsideTheWidth() {
        settings.displayMode = DisplayMode.WALL
        assertControlsFit()
    }

    @Test
    fun sleepVolumeIsHiddenWhileTheSoundIsOff() {
        settings.memberSettings = settings.memberSettings.copy(sleepSound = SleepSound.OFF)
        settings.showMember(3)
        val screen = openSettings()
        val volume = device.find(screen.window.decorView) { it is TextView && it.text.startsWith("Sleep sound volume") }!!
        assertTrue("hidden while Off", !volume.isShown)
        device.instrumentation.runOnMainSync {
            (device.find(screen.window.decorView) { it is Spinner } as Spinner).setSelection(SleepSound.WAVES.ordinal)
        }
        assertTrue("shown once a sound is chosen", device.waitFor(screen) { volume.isShown })
    }

    private fun assertControlsFit() {
        val screen = openSettings()
        val small = mutableListOf<String>()
        val wide = mutableListOf<String>()
        device.instrumentation.runOnMainSync {
            val root = screen.window.decorView
            val scroll = device.find(root) { it is ScrollView } as ScrollView
            val minimum = screen.dp(TOUCH_TARGET_DP) - 1
            val limit = scroll.width
            fun walk(view: View) {
                if (view is Button || view is Switch || view is Spinner || view is SeekBar) {
                    val name = (view as? TextView)?.text?.toString() ?: view.javaClass.simpleName
                    if (view.isShown && view.height < minimum) small += "$name ${view.height}"
                }
                val location = IntArray(2)
                view.getLocationInWindow(location)
                if (view.isShown && view !== scroll && location[0] + view.width > root.width) wide += view.javaClass.simpleName
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(scroll.getChildAt(0))
            assertTrue(limit > 0)
        }
        assertTrue("Controls under 48 dp: $small", small.isEmpty())
        assertTrue("Controls past the right edge: $wide", wide.isEmpty())
    }

    private fun openSettings(): Activity {
        val screen = device.launch(DisplaySettingsActivity::class.java)
        device.enterAdminPin(screen)
        assertTrue(device.waitFor(screen) { device.shownText(it, "Display mode") })
        Thread.sleep(500)
        return screen
    }

    /** One screenshot per screenful, scrolling to the end. */
    private fun pages(screen: Activity, name: String) {
        var index = 1
        while (true) {
            device.screenshot("$prefix-$name-$index")
            var more = false
            device.instrumentation.runOnMainSync {
                val scroll = device.find(screen.window.decorView) { it is ScrollView } as ScrollView
                more = scroll.canScrollVertically(1)
                if (more) scroll.scrollBy(0, scroll.height - screen.resources.displayMetrics.density.times(24).toInt())
            }
            if (!more || index >= 8) break
            Thread.sleep(600)
            index++
        }
    }
}
