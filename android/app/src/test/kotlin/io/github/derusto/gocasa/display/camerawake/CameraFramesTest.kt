package io.github.derusto.gocasa.display.camerawake

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraFramesTest {
    @Test
    fun choosesTheFrontCameraWhenThereIsOne() {
        val cameras = listOf(
            CameraInfo("0", CameraFacing.BACK),
            CameraInfo("1", CameraFacing.FRONT),
            CameraInfo("2", CameraFacing.EXTERNAL),
        )
        assertEquals("1", chooseCamera(cameras))
    }

    @Test
    fun choosesTheOnlyCameraWhateverWayItFaces() {
        assertEquals("5", chooseCamera(listOf(CameraInfo("5", CameraFacing.EXTERNAL))))
        assertEquals("0", chooseCamera(listOf(CameraInfo("0", CameraFacing.BACK))))
    }

    @Test
    fun choosesNoCameraWithoutAFrontOrOnlyCamera() {
        assertNull(chooseCamera(emptyList()))
        assertNull(chooseCamera(listOf(CameraInfo("0", CameraFacing.BACK), CameraInfo("1", CameraFacing.EXTERNAL))))
    }

    @Test
    fun capturesAtTheSmallestSizeThatCoversTheFrame() {
        val sizes = listOf(CaptureSize(1920, 1080), CaptureSize(320, 240), CaptureSize(640, 480), CaptureSize(176, 144))
        assertEquals(CaptureSize(176, 144), chooseCaptureSize(sizes))
    }

    @Test
    fun capturesAtTheLargestSizeWhenNoneCoversTheFrame() {
        assertEquals(CaptureSize(48, 36), chooseCaptureSize(listOf(CaptureSize(32, 24), CaptureSize(48, 36))))
    }

    @Test
    fun downscalesBrightnessToSixtyFourByFortyEightByAveragingEachBlock() {
        // 128x96 with a row stride of 130: each 2x2 block averages to its block's own value.
        val width = 128
        val height = 96
        val rowStride = 130
        val plane = ByteArray(rowStride * height)
        for (y in 0 until height) for (x in 0 until width) {
            val block = (y / 2) * FRAME_WIDTH + (x / 2)
            val base = block % 250
            // The block's four pixels are base-1, base+1, base+1, base-1 (for base > 0): average base.
            val offset = if ((x + y) % 2 == 0) -1 else 1
            plane[y * rowStride + x] = (if (base == 0) 0 else base + offset).toByte()
        }
        plane[width] = 255.toByte() // Padding past the row's width is never read.

        val frame = downscaleLuma(plane, width, height, rowStride, pixelStride = 1)

        val expected = ByteArray(FRAME_WIDTH * FRAME_HEIGHT) { (it % 250).toByte() }
        assertArrayEquals(expected, frame)
    }

    @Test
    fun downscalesWithAPixelStride() {
        // A 64x48 plane with pixel stride 2 (interleaved): every value is read, the others skipped.
        val plane = ByteArray(64 * 2 * 48)
        for (i in 0 until 64 * 48) {
            plane[i * 2] = 200.toByte()
            plane[i * 2 + 1] = 7
        }
        val frame = downscaleLuma(plane, 64, 48, rowStride = 128, pixelStride = 2)
        assertTrue(frame.all { (it.toInt() and 0xFF) == 200 })
    }

    @Test
    fun letsThroughTwoFramesASecond() {
        val gate = FrameRateGate()
        val accepted = (0L..2_000L step 100L).filter { gate.accept(it) }
        assertEquals(listOf(0L, 500L, 1_000L, 1_500L, 2_000L), accepted)
    }

    @Test
    fun rejectsFramesSoonerThanHalfASecond() {
        val gate = FrameRateGate()
        assertTrue(gate.accept(1_000L))
        assertFalse(gate.accept(1_499L))
        assertTrue(gate.accept(1_500L))
    }

    @Test
    fun keepsTwoFramesASecondFromACameraThatDoesNotDivideEvenly() {
        // A 30 fps camera: frames every 33 ms, so none lands exactly on a half second.
        val gate = FrameRateGate()
        val accepted = (0L until 60_000L step 33L).count { gate.accept(it) }
        assertEquals(120, accepted)
    }

    @Test
    fun startsTheRateOverAfterAGapInFrames() {
        val gate = FrameRateGate()
        assertTrue(gate.accept(0L))
        assertTrue(gate.accept(10_000L))
        assertFalse(gate.accept(10_100L))
        assertTrue(gate.accept(10_500L))
    }
}
