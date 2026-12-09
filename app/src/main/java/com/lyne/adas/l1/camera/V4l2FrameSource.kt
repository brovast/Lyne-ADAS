package com.lyne.adas.l1.camera

import android.graphics.Bitmap
import com.lyne.adas.l1.inference.CameraFrame
import com.lyne.adas.l1.inference.InferenceScheduler
import com.lyne.adas.l1.logging.Log
import com.lyne.adas.l1.perf.PerfMonitor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Direct V4L2 capture source: the head-unit counterpart of [FrameAnalyzer].
 *
 * Camera2 is unusable on units whose vendor HAL refuses third-party opens (the G6SA answers
 * BAD_VALUE at openCamera), but the raw /dev/video nodes stay openable. This pulls NV12/YUYV frames
 * straight from the driver, converts them while downscaling into the pooled detection bitmap, and
 * feeds the very same [InferenceScheduler] the CameraX path uses - so everything downstream
 * (tracking, fusion, HUD, alerts) is untouched.
 *
 * The loop never blocks on the pool: when no buffer is free the frame is drained and counted, the
 * same drop policy as STRATEGY_KEEP_ONLY_LATEST.
 */
class V4l2FrameSource(
    private val pool: ImageBuffers,
    private val scheduler: InferenceScheduler,
    private val perf: PerfMonitor,
    /** Optional image-health hook, same contract as the CameraX analyzer's. */
    private val onStats: ((FrameStats) -> Unit)? = null,
) {
    private val stats = FrameStats()
    private val running = AtomicBoolean(false)
    @Volatile private var thread: Thread? = null
    @Volatile private var session: V4l2Capture.Session? = null
    private var pixels = IntArray(0)
    private val discard = IntArray(4)
    private var frameId = 0L

    @Volatile var displayWidth = 0
        private set
    @Volatile var displayHeight = 0
        private set

    val isRunning: Boolean get() = running.get()
    val info: String get() = session?.summary ?: "-"

    /** Opens [path] and starts the capture thread. Returns false when the node cannot be used. */
    fun start(path: String, wantWidth: Int = 1920, wantHeight: Int = 1080): Boolean {
        if (!V4l2Capture.available) {
            Log.w(TAG, "native capture library missing; cannot use $path")
            return false
        }
        val fd = V4l2Capture.open(path) ?: return false
        val s = V4l2Capture.start(fd, wantWidth, wantHeight)
        if (s == null) {
            V4l2Capture.close(fd)
            return false
        }
        session = s
        displayWidth = s.width
        displayHeight = s.height
        Log.i(TAG, "v4l2 capture on $path: ${s.summary}")
        running.set(true)
        val t = Thread({ loop(s) }, "lyne-v4l2")
        t.priority = Thread.NORM_PRIORITY + 1
        thread = t
        t.start()
        return true
    }

    fun stop() {
        running.set(false)
        runCatching { thread?.join(1200) }
        thread = null
        session?.let { s ->
            V4l2Capture.stop(s.fd)
            V4l2Capture.close(s.fd)
        }
        session = null
    }

    private fun loop(s: V4l2Capture.Session) {
        var frames = 0L
        var lastLogMs = System.currentTimeMillis()
        while (running.get()) {
            perf.frameArrived()
            if (!scheduler.wantsFrame()) {
                // Paced: drain one frame so the driver never runs out of buffers, but skip the convert.
                perf.framePaced()
                V4l2Capture.grab(s, discard, 2, 2, GRAB_TIMEOUT_MS)
                continue
            }
            val dst = pool.acquire()
            if (dst == null) {
                perf.frameNoBuffer()
                V4l2Capture.grab(s, discard, 2, 2, GRAB_TIMEOUT_MS)
                continue
            }
            val convertStart = System.nanoTime()
            val got = grabInto(s, dst)
            perf.stage("convert", System.nanoTime() - convertStart)
            if (got != 1) {
                pool.release(dst)
                if (got < 0) {
                    Log.w(TAG, "grab failed code=$got; stopping")
                    running.set(false)
                    break
                }
                continue
            }
            if (onStats != null) {
                try {
                    stats.computeArgb(pixels, dst.width, dst.height)
                    onStats.invoke(stats)
                } catch (t: Throwable) {
                    Log.w(TAG, "stats failed", t)
                }
            }
            val frame = CameraFrame(dst, timestampNs = System.nanoTime(), rotationDegrees = 0, frameId = frameId++)
            if (!scheduler.submit(frame)) pool.release(dst)
            frames++
            val now = System.currentTimeMillis()
            if (now - lastLogMs >= 5000L) {
                Log.i(TAG, "v4l2 frames=${frames} (${s.summary})")
                lastLogMs = now
            }
        }
        Log.i(TAG, "v4l2 capture loop ended")
    }

    /** Converts one driver frame straight into [dst] (downscaled, no intermediate full-size bitmap). */
    private fun grabInto(s: V4l2Capture.Session, dst: Bitmap): Int {
        val need = dst.width * dst.height
        if (pixels.size != need) pixels = IntArray(need)
        val r = V4l2Capture.grab(s, pixels, dst.width, dst.height, GRAB_TIMEOUT_MS)
        if (r != 1) return r
        dst.setPixels(pixels, 0, dst.width, 0, 0, dst.width, dst.height)
        return 1
    }

    /** Order the driver-facing nodes are tried in: the two the vendor HAL itself uses come first. */
    companion object {
        private const val TAG = "V4l2FrameSource"
        private const val GRAB_TIMEOUT_MS = 1000
        val CANDIDATE_NODES = listOf("/dev/video0", "/dev/video2", "/dev/video1")
    }
}