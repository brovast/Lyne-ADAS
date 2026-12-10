package com.lyne.adas.l1.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Letterbox geometry. The S tier runs a 640-input model trained on letterboxed frames; the frame is
 * 16:9, so the padding and the box mapping back have to be exact or every detection lands offset.
 */
class LetterboxTest {

    @Test
    fun landscapeFrameIsPaddedTopAndBottom() {
        val m = Letterbox.compute(srcW = 1280, srcH = 720, target = 640)
        assertEquals(0.5f, m.scale, 1e-6f)
        assertEquals(0f, m.padX, 1e-6f)
        assertEquals(140f, m.padY, 1e-6f)
        assertEquals(640f, m.right, 1e-4f)
        assertEquals(500f, m.bottom, 1e-4f)
    }

    @Test
    fun portraitFrameIsPaddedLeftAndRight() {
        val m = Letterbox.compute(srcW = 720, srcH = 1280, target = 640)
        assertEquals(0.5f, m.scale, 1e-6f)
        assertEquals(140f, m.padX, 1e-6f)
        assertEquals(0f, m.padY, 1e-6f)
    }

    @Test
    fun projectThenUnprojectIsTheIdentity() {
        val m = Letterbox.compute(srcW = 1280, srcH = 720, target = 640)
        for (n in listOf(0.0f, 0.25f, 0.5f, 0.87f, 1.0f)) {
            assertEquals(n.toDouble(), Letterbox.unprojectX(Letterbox.projectX(n, m) / 640f, m, 640).toDouble(), 1e-5)
            assertEquals(n.toDouble(), Letterbox.unprojectY(Letterbox.projectY(n, m) / 640f, m, 640).toDouble(), 1e-5)
        }
    }

    @Test
    fun boxesInsideThePadMapOutsideTheFrame() {
        val m = Letterbox.compute(srcW = 1280, srcH = 720, target = 640)
        // 5% down the canvas is inside the top pad: it must come back negative so it can be clipped away.
        assertTrue(Letterbox.unprojectY(0.05f, m, 640) < 0f)
        assertEquals(0.0, Letterbox.unprojectY(140f / 640f, m, 640).toDouble(), 1e-5)
    }

    @Test
    fun drawRectCoversTheScaledFrame() {
        val r = Letterbox.drawRect(Letterbox.compute(1280, 720, 640))
        assertEquals(0, r[0])
        assertEquals(140, r[1])
        assertEquals(640, r[2])
        assertEquals(500, r[3])
    }
}
