package com.lyne.adas.l1.perf

/**
 * Deadline-based frame pacer.
 *
 * The old rule was `now - lastAccept >= interval`, evaluated on every camera frame. Because a camera
 * delivers on its own clock (~33 ms), an interval equal to that period lost every second frame to
 * jitter, and a slightly longer interval lost two of three: a 30 fps camera + a 30 fps target ran at 15.
 *
 * Here the next frame is *due* at a scheduled time, and a frame that arrives within [toleranceMs] of
 * that time is accepted. Accepting early does not move the schedule (no compounding), accepting late
 * restarts it (no burst catch-up), and an interval of 0 or less means unlimited - no pacing at all.
 *
 * Pure Kotlin so the pacing policy is unit-tested without a camera.
 */
class FramePacer(private val toleranceMs: Long = DEFAULT_TOLERANCE_MS) {
    private var nextDueMs = 0L

    fun reset() { nextDueMs = 0L }

    /** True if a frame arriving now may be processed. [intervalMs] <= 0 disables pacing. */
    fun shouldAccept(nowMs: Long, intervalMs: Long): Boolean {
        if (intervalMs <= 0L) return true
        // A jump to a slower cadence must not keep a far-future deadline and stall the pipeline.
        if (nextDueMs > nowMs + intervalMs) nextDueMs = nowMs
        return nowMs >= nextDueMs - toleranceMs
    }

    /** Record the accepted frame: keep the schedule when early, rebase when late. */
    fun onAccepted(nowMs: Long, intervalMs: Long) {
        if (intervalMs <= 0L) { nextDueMs = nowMs; return }
        nextDueMs = nextDueMs.coerceAtLeast(nowMs) + intervalMs
    }

    companion object {
        /** A bit more than half a 60 fps camera period: absorbs arrival jitter without overshooting the target. */
        const val DEFAULT_TOLERANCE_MS = 12L
    }
}