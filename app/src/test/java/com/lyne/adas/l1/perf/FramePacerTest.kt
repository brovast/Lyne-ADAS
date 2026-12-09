package com.lyne.adas.l1.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    /** Feeds arrivals at a fixed period and counts how many the pacer lets through. */
    private fun acceptedOver(intervalMs: Long, cameraPeriodMs: Long, durationMs: Long = 1_000L): Int {
        val pacer = FramePacer()
        var count = 0
        var t = 0L
        while (t <= durationMs) {
            if (pacer.shouldAccept(t, intervalMs)) { pacer.onAccepted(t, intervalMs); count++ }
            t += cameraPeriodMs
        }
        return count
    }

    @Test
    fun cameraPeriodLongIntervalNoLongerHalvesTheRate() {
        // The old `now - lastAccept >= interval` rule turned a 30 fps camera + 33 ms target into 15 fps.
        val n = acceptedOver(intervalMs = 33L, cameraPeriodMs = 33L)
        assertTrue("30 fps target on a 30 fps camera should stay near 30, got $n", n >= 28)
    }

    @Test
    fun pacingStillThrottlesWhenTheTargetIsLower() {
        val half = acceptedOver(intervalMs = 66L, cameraPeriodMs = 33L)
        assertTrue("66 ms target on a 33 ms camera should be ~15, got $half", half in 13..16)
        val eighth = acceptedOver(intervalMs = 125L, cameraPeriodMs = 33L)
        assertTrue("125 ms target should be ~8, got $eighth", eighth in 7..9)
    }

    @Test
    fun unlimitedIntervalAcceptsEveryFrame() {
        assertEquals(31, acceptedOver(intervalMs = 0L, cameraPeriodMs = 33L))
        assertTrue(FramePacer().shouldAccept(nowMs = 0L, intervalMs = -1L))
    }

    @Test
    fun lateAcceptDoesNotBurstCatchUp() {
        val pacer = FramePacer()
        assertTrue(pacer.shouldAccept(0L, 33L)); pacer.onAccepted(0L, 33L)
        // The worker was busy for 200 ms: the next accept restarts the schedule instead of replaying it.
        assertTrue(pacer.shouldAccept(200L, 33L)); pacer.onAccepted(200L, 33L)
        assertFalse("must not immediately accept again", pacer.shouldAccept(205L, 33L))
    }

    @Test
    fun slowingDownRebasesInsteadOfStalling() {
        val pacer = FramePacer()
        assertTrue(pacer.shouldAccept(0L, 33L)); pacer.onAccepted(0L, 33L) // due at 33
        // Pace switches to STOPPED (250 ms): the old deadline must not be reused as "now + 250".
        assertTrue(pacer.shouldAccept(40L, 250L))
    }
}