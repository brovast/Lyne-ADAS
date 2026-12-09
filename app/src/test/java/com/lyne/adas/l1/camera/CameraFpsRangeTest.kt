package com.lyne.adas.l1.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraFpsRangeTest {
    private val typical = listOf(15..30, 30..30, 24..30, 60..60)

    @Test
    fun asksForSixtyWhenTheDeviceHasIt() {
        assertEquals(60..60, CameraFpsRange.choose(typical, targetFps = 60))
    }

    @Test
    fun aThirtyTargetUsesTheFixedThirtyRange() {
        assertEquals(30..30, CameraFpsRange.choose(typical, targetFps = 30))
    }

    @Test
    fun whenSixtyIsUnavailableItUsesTheFastestRangeItHas() {
        val device = listOf(15..30, 30..30)
        assertEquals(30..30, CameraFpsRange.choose(device, targetFps = 60))
        val slow = listOf(10..15)
        assertEquals(10..15, CameraFpsRange.choose(slow, targetFps = 60))
    }

    @Test
    fun aVariableRangeCanStillSatisfyTheTarget() {
        val device = listOf(15..30, 24..60)
        assertEquals(24..60, CameraFpsRange.choose(device, targetFps = 60))
    }

    @Test
    fun noRequestMeansLeaveTheCameraAlone() {
        assertNull(CameraFpsRange.choose(typical, targetFps = 0))
        assertNull(CameraFpsRange.choose(emptyList(), targetFps = 60))
    }
}