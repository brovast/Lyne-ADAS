package com.lyne.adas.l1.sensors

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenAxesTest {
    @Test
    fun uprightLandscapeKeepsDeviceAxes() {
        assertEquals(2f to 3f, ScreenAxes.rightUp(ScreenAxes.ROTATION_0, 2f, 3f))
    }

    @Test
    fun theTwoLandscapeOrientationsAreOpposite() {
        val a = ScreenAxes.rightUp(ScreenAxes.ROTATION_90, 0.4f, 9.6f)
        val b = ScreenAxes.rightUp(ScreenAxes.ROTATION_270, 0.4f, 9.6f)
        assertEquals(-a.first, b.first, 1e-6f)
        assertEquals(-a.second, b.second, 1e-6f)
    }

    @Test
    fun flippingThePhoneUpsideDownInvertsBothAxes() {
        val a = ScreenAxes.rightUp(ScreenAxes.ROTATION_0, 0.4f, 9.6f)
        val b = ScreenAxes.rightUp(ScreenAxes.ROTATION_180, 0.4f, 9.6f)
        assertEquals(-a.first, b.first, 1e-6f)
        assertEquals(-a.second, b.second, 1e-6f)
    }

    @Test
    fun gravityStaysGravityForEveryRotation() {
        // Mapping is a rotation, so the magnitude of the tilt vector is preserved.
        listOf(ScreenAxes.ROTATION_0, ScreenAxes.ROTATION_90, ScreenAxes.ROTATION_180, ScreenAxes.ROTATION_270)
            .forEach { r ->
                val (right, up) = ScreenAxes.rightUp(r, 0.6f, -9.7f)
                assertEquals(0.6f * 0.6f + 9.7f * 9.7f, right * right + up * up, 1e-3f)
            }
    }
}