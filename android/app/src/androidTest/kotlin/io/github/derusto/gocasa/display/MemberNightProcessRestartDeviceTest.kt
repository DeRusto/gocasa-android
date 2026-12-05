package io.github.derusto.gocasa.display

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant

class MemberNightProcessRestartDeviceTest {
    private val device = DeviceTestSupport()
    private val context = device.context

    @Test
    fun durableSunriseMarkerPreventsReplayAfterProcessRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("checkWakeRestartProof") == "true")
        val settings = WallSettings(context)
        val wakeState = settings.resolveMemberNight(Instant.now())
        assertEquals(MemberScreen.WAKE, wakeState.screen)
        val wakeAt = wakeState.startedAt
        val preferences = device.shell("run-as ${context.packageName} cat shared_prefs/wall.xml")
        assertTrue(
            "The exact Wake marker must already be on disk before the restarted app launches",
            preferences.contains("<long name=\"sunriseShownAt\" value=\"${wakeAt.toEpochMilli()}\""),
        )

        val activity = device.launch(WallActivity::class.java)
        assertTrue(device.waitFor(activity, 10_000) { device.shownText(it, "Good morning!") })

        val sun = checkNotNull(device.find(activity.window.decorView) { it is MemberNightDisplay.SunriseView }) as MemberNightDisplay.SunriseView
        var state = false to 0f
        device.instrumentation.runOnMainSync { state = sun.isRising to sun.riseProgress }
        assertFalse("A process restart must not replay the sunrise", state.first)
        assertEquals(1f, state.second, 0.001f)
        assertTrue(device.waitFor(activity) { device.shownText(it, "Tap anywhere to return to your page") })
        device.finishAll()
    }
}
