package io.github.derusto.gocasa.display.camerawake

import java.io.File
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs test-vectors/camera-wake.json, the vectors the Extension build's tests run too. */
class CameraWakeDetectorTest {
    private val vectors = JSONObject(File(System.getProperty("cameraWakeVectors")!!).readText())
    private val frames: Map<String, ByteArray> = vectors.getJSONObject("frames").let { encoded ->
        encoded.keys().asSequence().associateWith { Base64.getDecoder().decode(encoded.getString(it)) }
    }

    @Test
    fun frameSizeAndDefaultWakeSensitivityMatchTheSharedVectors() {
        assertEquals(vectors.getInt("width"), FRAME_WIDTH)
        assertEquals(vectors.getInt("height"), FRAME_HEIGHT)
        assertEquals(vectors.getDouble("defaultWakeSensitivity"), DEFAULT_WAKE_SENSITIVITY, 0.0)
    }

    @Test
    fun everySharedVectorCaseGivesTheExpectedScoresAndWakes() {
        val cases = vectors.getJSONArray("cases")
        assertTrue("the vectors file has no cases", cases.length() > 0)
        for (c in 0 until cases.length()) {
            val vectorCase = cases.getJSONObject(c)
            val name = vectorCase.getString("name")
            val detector = if (vectorCase.has("wakeSensitivity")) {
                CameraWakeDetector(cameraStartedAtMillis = 0, wakeSensitivity = vectorCase.getDouble("wakeSensitivity"))
            } else {
                CameraWakeDetector(cameraStartedAtMillis = 0)
            }
            val steps = vectorCase.getJSONArray("steps")
            for (s in 0 until steps.length()) {
                val step = steps.getJSONObject(s)
                val frameName = step.getString("frame")
                val at = step.getLong("t")
                val result = detector.onFrame(frames.getValue(frameName), at)
                val where = "$name: frame \"$frameName\" at $at ms"
                if (step.isNull("score")) {
                    assertNull("score of $where", result.score)
                } else {
                    assertEquals("score of $where", step.getDouble("score"), result.score!!, 1e-9)
                }
                assertEquals("wake on $where", step.getBoolean("wake"), result.wake)
            }
        }
    }

    @Test
    fun wakeSensitivityCanChangeWhileTheCameraRuns() {
        val detector = CameraWakeDetector(cameraStartedAtMillis = 0, wakeSensitivity = 30.0)
        detector.onFrame(frames.getValue("gray100"), 3000)
        assertFalse(detector.onFrame(frames.getValue("topHalf124"), 3500).wake)
        detector.wakeSensitivity = 12.0
        assertTrue(detector.onFrame(frames.getValue("gray100"), 4000).wake)
    }

    @Test
    fun aFrameOfTheWrongSizeIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { frameScore(ByteArray(10), ByteArray(10)) }
        val detector = CameraWakeDetector(cameraStartedAtMillis = 0)
        assertThrows(IllegalArgumentException::class.java) {
            detector.onFrame(ByteArray(FRAME_WIDTH * FRAME_HEIGHT + 1), 0)
        }
    }
}
