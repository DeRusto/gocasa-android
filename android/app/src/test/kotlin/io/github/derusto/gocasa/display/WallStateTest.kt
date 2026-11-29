package io.github.derusto.gocasa.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallStateTest {
    @Test
    fun acceptsEachGoCasaScreenAndCameraWakeValue() {
        val screens = mapOf(
            "awake" to WallScreen.AWAKE,
            "screensaver" to WallScreen.SCREENSAVER,
            "night-dim" to WallScreen.NIGHT_DIM,
            "night-black" to WallScreen.NIGHT_BLACK,
        )
        for ((screen, expected) in screens) {
            for (cameraWake in listOf(true, false)) {
                val message = """{"type":"state","screen":"$screen","cameraWake":$cameraWake}"""
                assertEquals(WallState(expected, cameraWake), WallState.fromMessage(message))
            }
        }
    }

    @Test
    fun ignoresUnknownMessageTypesAndInvalidStates() {
        for (message in listOf(
            """{"type":"startBedtime","screen":"night-black","cameraWake":true}""",
            """{"screen":"night-black","cameraWake":true}""",
            """{"type":"state","screen":"unrecognized","cameraWake":true}""",
            """{"type":"state","screen":"night-black"}""",
            """{"type":"state","screen":"night-black","cameraWake":"true"}""",
            """["state","night-black",true]""",
            "{",
        )) {
            assertNull(message, WallState.fromMessage(message))
        }
    }
}
