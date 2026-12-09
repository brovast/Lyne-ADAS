package com.lyne.adas.l1.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureFormatChooserTest {
    @Test
    fun phonesKeepTheCheapRgbaPath() {
        assertEquals(CaptureFormat.RGBA, CaptureFormatChooser.choose(rgbaSizes = 12, yuvSizes = 12))
    }

    @Test
    fun legacyAutomotiveHalFallsBackToYuv() {
        // The G6SA head unit: RGBA absent, YUV present at a single fixed size.
        assertEquals(CaptureFormat.YUV, CaptureFormatChooser.choose(rgbaSizes = 0, yuvSizes = 1))
    }

    @Test
    fun noSupportedFormatIsReportedAsUnknown() {
        assertNull(CaptureFormatChooser.choose(rgbaSizes = 0, yuvSizes = 0))
    }
}