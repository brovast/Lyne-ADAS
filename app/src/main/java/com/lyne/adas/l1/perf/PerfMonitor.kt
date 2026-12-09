package com.lyne.adas.l1.perf

import com.lyne.adas.l1.inference.Backend
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Immutable snapshot rendered by the PerfOverlay. */
data class PerfSnapshot(
    val fps: Float,
    val totalMs: Float,
    val stageMs: Map<String, Float>,
    val droppedFrames: Long,
    val processedFrames: Long,
    /** Frames the camera actually handed the analyzer (exposure-rate truth). */
    val cameraFps: Float = 0f,
    /** Frames skipped by the duty-cycle gate before any conversion work. */
    val pacedSkipped: Long = 0,
    /** Frames dropped because the image pool was empty. */
    val noBufferFrames: Long = 0,
    val heapUsedMb: Int,
    val heapMaxMb: Int,
    val backend: Backend,
    val tierName: String,
    val inputResolution: Int,
    val thermal: String,
    /** Thermal degradation level (0 = full pipeline) and a short description of what is shed. */
    val degradeLevel: Int = 0,
    val degradeLabel: String = "full",
)

/**
 * Lock-light performance counters updated from the inference thread, read from the UI thread.
 * FPS and latencies are exponential moving averages so the overlay is stable, not jittery.
 */
class PerfMonitor {
    private val stageEma = ConcurrentHashMap<String, Float>()
    @Volatile private var fpsEma = 0f
    @Volatile private var totalMsEma = 0f
    @Volatile private var lastFrameNs = 0L
    @Volatile private var cameraFpsEma = 0f
    @Volatile private var lastArrivalNs = 0L
    private val processed = AtomicLong(0)
    private val dropped = AtomicLong(0)
    private val paced = AtomicLong(0)
    private val noBuffer = AtomicLong(0)

    // Set by the controller; surfaced in the snapshot.
    @Volatile var backend: Backend = Backend.XNNPACK_CPU
    @Volatile var tierName: String = "?"
    @Volatile var inputResolution: Int = 0
    @Volatile var thermal: String = "none"
    @Volatile var degradeLevel: Int = 0
    @Volatile var degradeLabel: String = "full"

    private val alpha = 0.15f

    fun frameSubmitted() {}

    /**
     * A frame arrived from the camera. The interval between arrivals is the only honest camera frame
     * rate we can see: it separates "the camera delivers 30 fps" from "we only process 15 of them".
     */
    fun frameArrived() {
        val now = System.nanoTime()
        if (lastArrivalNs != 0L) {
            val intervalMs = (now - lastArrivalNs) / 1_000_000f
            if (intervalMs > 0f) {
                val instFps = 1000f / intervalMs
                cameraFpsEma = if (cameraFpsEma == 0f) instFps else cameraFpsEma + alpha * (instFps - cameraFpsEma)
            }
        }
        lastArrivalNs = now
    }

    /** Frame skipped by the duty-cycle gate (pacing), not a capacity drop. */
    fun framePaced() { paced.incrementAndGet() }

    /** Frame lost because the bitmap pool was empty. */
    fun frameNoBuffer() { noBuffer.incrementAndGet() }

    /** Frame lost because the inference queue was full (real capacity drop). */
    fun frameDropped() { dropped.incrementAndGet() }

    fun stage(name: String, nanos: Long) {
        val ms = nanos / 1_000_000f
        stageEma.merge(name, ms) { old, new -> old + alpha * (new - old) }
    }

    fun frameDone(totalNanos: Long) {
        processed.incrementAndGet()
        val now = System.nanoTime()
        if (lastFrameNs != 0L) {
            val intervalMs = (now - lastFrameNs) / 1_000_000f
            if (intervalMs > 0f) {
                val instFps = 1000f / intervalMs
                fpsEma = if (fpsEma == 0f) instFps else fpsEma + alpha * (instFps - fpsEma)
            }
        }
        lastFrameNs = now
        val totalMs = totalNanos / 1_000_000f
        totalMsEma = if (totalMsEma == 0f) totalMs else totalMsEma + alpha * (totalMs - totalMsEma)
    }

    /** Current processed-frame rate (EMA) without building a snapshot. */
    fun snapshotFps(): Float = fpsEma

    fun snapshot(): PerfSnapshot {
        val rt = Runtime.getRuntime()
        val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).toInt()
        val maxMb = (rt.maxMemory() / (1024 * 1024)).toInt()
        return PerfSnapshot(
            fps = fpsEma,
            totalMs = totalMsEma,
            stageMs = HashMap(stageEma),
            droppedFrames = dropped.get(),
            processedFrames = processed.get(),
            cameraFps = cameraFpsEma,
            pacedSkipped = paced.get(),
            noBufferFrames = noBuffer.get(),
            heapUsedMb = usedMb,
            heapMaxMb = maxMb,
            backend = backend,
            tierName = tierName,
            inputResolution = inputResolution,
            thermal = thermal,
            degradeLevel = degradeLevel,
            degradeLabel = degradeLabel,
        )
    }
}
