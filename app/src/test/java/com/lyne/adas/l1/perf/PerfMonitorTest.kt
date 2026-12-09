package com.lyne.adas.l1.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfMonitorTest {
    @Test
    fun droppedPacedAndNoBufferAreCountedSeparately() {
        val p = PerfMonitor()
        p.framePaced(); p.framePaced()
        p.frameNoBuffer()
        p.frameDropped()
        val s = p.snapshot()
        assertEquals(2L, s.pacedSkipped)
        assertEquals(1L, s.noBufferFrames)
        assertEquals(1L, s.droppedFrames)
        assertEquals(0L, s.processedFrames)
    }

    @Test
    fun firstStageSampleIsTakenVerbatim() {
        val p = PerfMonitor()
        p.stage("convert", 7_400_000L)
        assertEquals(7.4f, p.snapshot().stageMs.getValue("convert"), 0.01f)
    }

    @Test
    fun cameraRateFollowsArrivals() {
        val p = PerfMonitor()
        repeat(6) { p.frameArrived(); Thread.sleep(20L) }
        val fps = p.snapshot().cameraFps
        assertTrue("camera rate should be measured", fps > 10f)
    }

    @Test
    fun processedRateAndTotalAreReported() {
        val p = PerfMonitor()
        p.frameDone(30_000_000L)
        Thread.sleep(50L)
        p.frameDone(30_000_000L)
        val s = p.snapshot()
        assertEquals(2L, s.processedFrames)
        assertTrue("per-frame cost is reported", s.totalMs > 0f)
        assertTrue("processed rate is measured", s.fps > 0f)
    }
}