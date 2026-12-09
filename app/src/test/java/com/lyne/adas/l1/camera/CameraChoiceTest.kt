package com.lyne.adas.l1.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraChoiceTest {
    @Test
    fun backCameraLabelShowsSideFocalPixelsAndId() {
        assertEquals("后置 · 4.3mm · 12MP（#0）", CameraChoice("0", backFacing = true, focalMm = 4.25f, mp = 12).label)
    }

    @Test
    fun frontCameraIsMarkedAsSuch() {
        assertEquals("前置 · 2.0mm（#1）", CameraChoice("1", backFacing = false, focalMm = 2.0f).label)
    }

    @Test
    fun unknownFocalLengthDoesNotPrintNonsense() {
        assertEquals("后置（#2）", CameraChoice("2", backFacing = true, focalMm = 0f).label)
    }

    @Test
    fun auxLensesKeepTheirIdentityForTheLockedList() {
        val locked = CameraChoice("3", backFacing = true, focalMm = 5.0f, mp = 20, selectable = false)
        assertEquals("后置 · 5.0mm · 20MP（#3）", locked.label)
        assertFalse(locked.selectable)
        assertTrue(CameraChoice("0", backFacing = true, focalMm = 4.3f).selectable)
    }

    @Test
    fun physicalLensBehindALogicalCameraIsNamedAsSuch() {
        val lens = CameraChoice("2", backFacing = true, focalMm = 0f, selectable = false, physicalOnly = true)
        assertEquals("物理镜头（#2）", lens.label)
        assertFalse(lens.selectable)
    }
}