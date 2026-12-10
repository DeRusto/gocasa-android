package io.github.derusto.gocasa.display

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.derusto.gocasa.display.setup.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.File
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Launching, waiting, finding views and screenshots, shared by the device tests. */
internal class DeviceTestSupport {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    private val activities = mutableListOf<Activity>()

    fun <T : Activity> launch(type: Class<T>, intent: Intent = Intent(context, type)): T {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        @Suppress("UNCHECKED_CAST")
        return (instrumentation.startActivitySync(intent) as T).also { activities += it }
    }

    /** Finishes every activity of the app the test left open. */
    fun finishAll() {
        instrumentation.runOnMainSync {
            (activities + Stage.entries.flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) })
                .distinct().forEach { it.finish() }
        }
        activities.clear()
        Thread.sleep(500)
    }

    /** The activity of the app on screen now, if any. */
    fun resumed(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        return found
    }

    fun waitForResumed(type: Class<out Activity>, timeoutMs: Long = 20_000): Activity? {
        waitUntil(timeoutMs) { type.isInstance(resumed()) }
        return resumed()?.takeIf(type::isInstance)
    }

    fun waitFor(activity: Activity, timeoutMs: Long = 20_000, check: (View) -> Boolean) = waitUntil(timeoutMs) {
        var result = false
        instrumentation.runOnMainSync { result = check(activity.window.decorView) }
        result
    }

    fun waitUntil(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            Thread.sleep(250)
        }
        return check()
    }

    fun clickButton(activity: Activity, label: String) {
        fun button(root: View) = find(root) { it is Button && it.isShown && it.text.toString() == label } as Button?
        check(waitFor(activity, 10_000) { button(it)?.let { button -> button.isShown && button.isEnabled } == true }) {
            "Button \"$label\" is unavailable"
        }
        instrumentation.runOnMainSync { button(activity.window.decorView)!!.performClick() }
    }

    fun enterAdminPin(activity: Activity, digits: String = "0042") {
        digits.forEach { clickButton(activity, it.toString()) }
        clickButton(activity, "Unlock settings")
    }

    fun canCheckLandscapePinPadFit(): Boolean {
        val config = context.resources.configuration
        return config.screenWidthDp >= 780 && config.screenHeightDp >= 320 && config.fontScale <= 1f
    }

    fun assertPinPadFits(submitLabel: String, status: String, windowRoot: () -> View?) {
        val labels = (0..9).map(Int::toString) + listOf("⌫", submitLabel, "Back to display")
        val clipped = mutableListOf<String>()
        val undersized = mutableListOf<String>()
        var canScroll = false
        instrumentation.runOnMainSync {
            val root = windowRoot()
            if (root == null) {
                clipped += "PIN pad window"
                return@runOnMainSync
            }
            val scroll = find(root) { it is ScrollView }
            canScroll = scroll?.canScrollVertically(1) == true || scroll?.canScrollVertically(-1) == true
            val controls = labels.associateWith { label ->
                find(root) { it is Button && it.text.toString() == label }
            } + ("Admin chooser" to find(root) { it is Spinner })
            val messages = listOf("●", status).associateWith { label ->
                find(root) { it is TextView && it.text.toString() == label }
            }
            val minimumTarget = root.context.dp(48)
            for ((label, view) in controls + messages) {
                val visible = Rect()
                if (view == null || !view.getLocalVisibleRect(visible) ||
                    visible != Rect(0, 0, view.width, view.height)
                ) {
                    clipped += label
                }
                if (label in controls && view != null && (view.height < minimumTarget || view.width < minimumTarget)) {
                    undersized += label
                }
            }
        }
        assertTrue("Missing or clipped PIN pad elements: $clipped", clipped.isEmpty())
        assertTrue("PIN pad controls smaller than 48 dp: $undersized", undersized.isEmpty())
        assertFalse("The PIN pad needs vertical scrolling", canScroll)
    }

    fun shownText(root: View, text: String) = find(root) { it is TextView && it.isShown && it.text.toString() == text } != null

    fun find(view: View, match: (View) -> Boolean): View? {
        if (match(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), match)?.let { return it }
        return null
    }

    /** Runs [command] as the shell user and returns its output. */
    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    /** Makes the Display app the Home app, as First-run setup's Home app step does. */
    fun holdHomeRole() {
        shell("cmd role add-role-holder --user 0 android.app.role.HOME ${context.packageName}")
    }

    /**
     * Makes another installed launcher the Home app, so GoCasa is no longer the Home Android resolves.
     * Removing GoCasa's role alone isn't enough on every device: LineageOS 18.1 on the Echo Show still
     * resolves Home to GoCasa then. Returns false when no other launcher is installed.
     */
    fun giveHomeToAnotherLauncher(): Boolean {
        val other = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
            .lines().map(String::trim).filter { "/" in it }.map { it.substringBefore('/') }
            .firstOrNull { it != context.packageName && it != "com.android.settings" } ?: return false
        shell("cmd role add-role-holder --user 0 android.app.role.HOME $other")
        return true
    }

    /** Saved for the proof: `adb pull /sdcard/Android/data/<package>/files/`. */
    fun screenshot(name: String, expectedBackground: Int? = null) {
        instrumentation.waitForIdleSync()
        var bitmap = instrumentation.uiAutomation.takeScreenshot()
        if (expectedBackground != null) {
            check(waitUntil(5_000) {
                bitmap = instrumentation.uiAutomation.takeScreenshot()
                bitmap?.let { it.getPixel(it.width / 8, it.height / 8) == expectedBackground } == true
            }) { "The expected background did not reach the display compositor" }
        }
        val capture = bitmap ?: return
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            capture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}

/**
 * The start of a minute just ahead, at least [leadSeconds] away, for tests that wait for a scheduled
 * time. Within 5 minutes of midnight it first waits until just after it, so the time and the few
 * minutes after it that a test schedules all fall on one date.
 */
internal fun minuteSoon(leadSeconds: Long): ZonedDateTime {
    val now = ZonedDateTime.now()
    val untilMidnight = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone))
    if (untilMidnight < Duration.ofMinutes(5)) Thread.sleep(untilMidnight.toMillis() + 1_000)
    return ZonedDateTime.now().plusSeconds(leadSeconds).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
}

/** A fixture that shows the Member page at any hour the device tests run. */
internal fun daytimeSchedule(now: LocalTime = LocalTime.now()): MemberSettings {
    val minute = now.truncatedTo(ChronoUnit.MINUTES)
    val day = MemberSchedule(bedtime = minute.plusHours(4), wakeTime = minute.minusHours(2))
    return MemberSettings(weekday = day, weekend = day)
}
