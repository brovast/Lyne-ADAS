package com.lyne.adas.l1.inference

import android.graphics.Bitmap
import android.graphics.Canvas
import com.lyne.adas.l1.config.ThermalGuard
import com.lyne.adas.l1.config.TierProfile
import com.lyne.adas.l1.logging.Log
import com.lyne.adas.l1.perf.DegradationPlan
import com.lyne.adas.l1.perf.DutyCycle
import com.lyne.adas.l1.perf.FramePacer
import com.lyne.adas.l1.perf.Pace
import com.lyne.adas.l1.perf.PerfMonitor
import com.lyne.adas.l1.perf.ThermalPolicy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns the single inference thread and a bounded in-flight budget. The camera analyzer calls
 * [submit]; if the worker is busy beyond the queue depth the frame is dropped immediately (and
 * counted) rather than blocking the analyzer.
 *
 * Every processed frame runs the object detector (collision/pedestrian warnings) plus the cheap
 * classical lane-line detector. Signs and drivable-area segmentation run on slower cadences counted in
 * object frames, and a [ThermalPolicy] sheds them first when the device heats up (see [DegradationPlan]);
 * only at the last step does the object model drop to its smaller input.
 */
class InferenceScheduler(
    private val detectors: DetectorSet,
    private val profile: TierProfile,
    private val perf: PerfMonitor,
    private val onResult: (Perception) -> Unit,
    private val recycle: (CameraFrame) -> Unit,
    laneLineEveryNth: Int = 1,
) {
    private val laneEveryNth = laneLineEveryNth.coerceAtLeast(1)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "lyne-inference").apply { priority = Thread.MAX_PRIORITY - 1 } }
    // Drivable-area segmentation is heavier; run it on its OWN thread so it never stalls object/sign.
    private val laneWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "lyne-lane") }
    private val laneBusy = AtomicBoolean(false)
    private var laneBitmap: Bitmap? = null
    private var laneCanvas: Canvas? = null
    // Lane-marking head: its own worker and bitmap so it can run faster than the drivable-area model
    // without taking its slot (the guide wants ~8 Hz; the mask is happy at 2.5 Hz).
    private val laneSegWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "lyne-laneseg") }
    private val laneSegBusy = AtomicBoolean(false)
    private var laneSegBitmap: Bitmap? = null
    private var laneSegCanvas: Canvas? = null
    private var lastLaneSegMs = 0L
    @Volatile private var lastLaneGuide: LaneLines = LaneLines.NONE

    private val inFlight = AtomicInteger(0)
    private val queueDepth = profile.inferenceQueueDepth.coerceAtLeast(1)
    @Volatile private var closed = false

    // Thermal degradation (policy evaluated on the inference thread).
    @Volatile private var thermalStatus = ThermalPolicy.STATUS_NONE
    private val lenientGuard = profile.thermalGuard == ThermalGuard.LENIENT
    // targetFps <= 0 means "no pacing" (the 狂暴 mode); the thermal yardstick still needs a number.
    private val policy = ThermalPolicy(
        (if (profile.targetFps > 0) profile.targetFps else 60).toFloat(),
        canUseSmallModel = detectors.smallObjFactory != null,
        // The beast mode is an explicit user choice: it only backs off at CRITICAL, never uses the small
        // object model, and ignores the low-fps penalty (a low fps there means "at the ceiling", not heat).
        guardFromStatus = if (lenientGuard) ThermalPolicy.STATUS_CRITICAL else ThermalPolicy.STATUS_MODERATE,
        maxLevel = if (lenientGuard) 2 else ThermalPolicy.MAX_LEVEL,
        allowFpsPenalty = !lenientGuard,
    )
    private var lastPolicyMs = 0L
    private var smallObj: Detector<List<Detection>>? = null
    private var smallObjFailed = false
    private var objFrames = 0L
    private var objInputPx = detectors.objInputPx

    // Carried-over slow-cadence results. lastLane is written by laneWorker, read by the main worker.
    @Volatile private var lastLane: LaneResult = LaneResult.EMPTY
    private var lastSign: SignResult = SignResult.NONE
    private var lastLines: LaneLines = LaneLines.NONE
    private val lastBackend = AtomicReference(detectors.obj.backend)

    // Speed-aware duty cycle: the main cause of heat was running both models flat out all the time.
    private val duty = DutyCycle(profile.targetFps)
    // Deadline pacing: a camera-period-long interval no longer costs every second frame (see FramePacer).
    private val pacer = FramePacer()
    private var lastSegMs = 0L

    /** Ego speed (m/s, NaN = unknown), once per fused frame: sets how often the models run. */
    fun setSpeed(mps: Float, nowMs: Long = System.currentTimeMillis()) { synchronized(duty) { duty.update(mps, nowMs) } }

    private fun objIntervalMs(): Long = synchronized(duty) { duty.objIntervalMs() }
    private fun segIntervalMs(): Long = synchronized(duty) { duty.segIntervalMs() }
    private val moving: Boolean get() = synchronized(duty) { duty.pace == Pace.MOVING }

    /**
     * True if a frame submitted now would be processed. The analyzer asks first so it doesn't spend
     * a YUV conversion on a frame that would be thrown away.
     */
    fun wantsFrame(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (closed || inFlight.get() >= queueDepth) return false
        return pacer.shouldAccept(nowMs, objIntervalMs())
    }

    /** OS thermal status (PowerManager.THERMAL_STATUS_*). */
    fun setThermalStatus(status: Int) { thermalStatus = status }

    /** Camera geometry hint for the lane-line detector (horizon + metric scale of the ground plane). */
    fun setLaneGeometry(horizonY: Float, tanHalfH: Float, tanHalfV: Float, cameraHeightM: Float) {
        detectors.lines?.setGeometry(horizonY, tanHalfH, tanHalfV, cameraHeightM)
    }

    /** Returns true if accepted for processing; false if dropped (analyzer should recycle). */
    fun submit(frame: CameraFrame): Boolean {
        if (closed) return false
        val now = System.currentTimeMillis()
        val interval = objIntervalMs()
        if (!pacer.shouldAccept(now, interval)) return false // paced, not a drop
        if (inFlight.get() >= queueDepth) {
            perf.frameDropped()
            return false
        }
        inFlight.incrementAndGet()
        pacer.onAccepted(now, interval)
        perf.frameSubmitted()
        try {
            worker.execute { process(frame) }
        } catch (t: Throwable) {
            inFlight.decrementAndGet()
            return false
        }
        return true
    }

    private fun updatePlan(): DegradationPlan {
        val now = System.currentTimeMillis()
        if (now - lastPolicyMs < POLICY_PERIOD_MS) return policy.plan
        lastPolicyMs = now
        val before = policy.level
        // The frame rate is only a heat signal at full pace; while stopped or crawling it is low on purpose.
        val fps = if (moving) perf.snapshotFps() else Float.NaN
        val plan = policy.update(thermalStatus, fps, now)
        if (plan.level != before) Log.i(TAG, "thermal=${ThermalPolicy.statusLabel(thermalStatus)} degrade ${before} -> ${plan.level} (${plan.label})")
        perf.degradeLevel = plan.level
        perf.degradeLabel = plan.label
        return plan
    }

    /** Object detector for this plan; sets [objInputPx] to its input edge. */
    private fun objectDetector(plan: DegradationPlan): Detector<List<Detection>> {
        if (plan.smallObjectModel && !smallObjFailed) {
            val small = smallObj ?: detectors.smallObjFactory?.invoke().also {
                smallObj = it
                if (it == null) smallObjFailed = true else Log.i(TAG, "thermal: switched to small object model ${it.name}")
            }
            if (small != null) { objInputPx = DetectorProvider.NANO_INPUT_PX; return small }
        }
        objInputPx = detectors.objInputPx
        return detectors.obj
    }

    private fun process(frame: CameraFrame) {
        val t0 = System.nanoTime()
        try {
            val plan = updatePlan()
            val objCad = profile.objectCadence.coerceAtLeast(1)
            val runObj = frame.frameId % objCad == 0L
            if (!runObj) return // not a fusion frame (see note below)
            val n = objFrames++

            val objDet = objectDetector(plan)
            val s0 = System.nanoTime()
            val detections = objDet.detect(frame)
            perf.stage("object", System.nanoTime() - s0)
            lastBackend.set(objDet.backend)

            // Painted lane lines: cheap, so they normally run on every object frame (LDW needs the rate
            // more than segmentation does); the user can halve or third the pass to save the work, and the
            // HUD's time-constant smoother keeps the drawn line continuous across the gaps.
            val lines = detectors.lines
            if (lines != null && n % laneEveryNth == 0L) {
                val s = System.nanoTime()
                try { lastLines = lines.detect(frame.bitmap) } catch (t: Throwable) { Log.e(TAG, "lines failed", t) }
                perf.stage("lines", System.nanoTime() - s)
            }

            // Dispatch the drivable-area segmenter asynchronously (own thread) if it isn't already
            // running. Copy into a private bitmap so the pooled frame can be recycled immediately.
            val laneCad = profile.laneCadence * plan.segEvery
            val nowMs = System.currentTimeMillis()
            if (!closed && laneCad > 0 && n % laneCad == 0L && nowMs - lastSegMs >= segIntervalMs() &&
                laneBusy.compareAndSet(false, true)) {
                lastSegMs = nowMs
                val priv = copyForLane(frame.bitmap)
                val laneFrame = CameraFrame(priv, frame.timestampNs, 0, frame.frameId)
                try {
                    laneWorker.execute {
                        val s = System.nanoTime()
                        try { lastLane = detectors.lane.detect(laneFrame) }
                        catch (t: Throwable) { Log.e(TAG, "lane failed", t) }
                        finally { perf.stage("lane", System.nanoTime() - s); laneBusy.set(false) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    laneBusy.set(false) // shutting down (app went to background) mid-frame
                }
            }

            // Lane markings for the HUD guide: own cadence, own thread, never blocks object/lane/sign.
            val laneSeg = detectors.laneSeg
            if (!closed && laneSeg != null && nowMs - lastLaneSegMs >= LANE_SEG_INTERVAL_MS &&
                laneSegBusy.compareAndSet(false, true)
            ) {
                lastLaneSegMs = nowMs
                val priv = copyForLaneSeg(frame.bitmap)
                val segFrame = CameraFrame(priv, frame.timestampNs, 0, frame.frameId)
                try {
                    laneSegWorker.execute {
                        val s = System.nanoTime()
                        try { lastLaneGuide = laneSeg.detect(segFrame) }
                        catch (t: Throwable) { Log.e(TAG, "lane seg failed", t) }
                        finally { perf.stage("laneSeg", System.nanoTime() - s); laneSegBusy.set(false) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    laneSegBusy.set(false)
                }
            }

            var ranSign = false
            val signCad = profile.signCadence
            if (plan.signEnabled && signCad > 0 && n % signCad == 0L) {
                val s = System.nanoTime()
                lastSign = detectors.sign.detect(frame)
                perf.stage("sign", System.nanoTime() - s)
                ranSign = true
            }

            // Frames where the object model was skipped are NOT fusion frames: feeding them as
            // "no detections" made every track register a miss and inflated FPS.
            onResult(
                Perception(
                    frameId = frame.frameId,
                    timestampNs = frame.timestampNs,
                    detections = detections,
                    lane = lastLane,
                    sign = lastSign,
                    objectBackend = lastBackend.get(),
                    ranLaneThisFrame = false, // lane runs async on its own thread
                    ranSignThisFrame = ranSign,
                    meanLuma = (detectors.obj as? ObjectDetector)?.lastMeanLuma ?: Float.NaN,
                    frame = frame,
                    laneLines = lastLines,
                    laneGuide = lastLaneGuide,
                    objectInputPx = objInputPx,
                )
            )
            perf.frameDone(System.nanoTime() - t0)
        } catch (t: Throwable) {
            Log.e(TAG, "inference failed", t)
        } finally {
            recycle(frame)
            inFlight.decrementAndGet()
        }
    }

    /** Copy the pooled frame bitmap into a private reused bitmap for the async lane worker. */
    private fun copyForLane(src: Bitmap): Bitmap {
        var bmp = laneBitmap
        if (bmp == null || bmp.width != src.width || bmp.height != src.height) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(src.width, src.height, src.config ?: Bitmap.Config.ARGB_8888)
            laneBitmap = bmp
            laneCanvas = Canvas(bmp)
        }
        laneCanvas!!.drawBitmap(src, 0f, 0f, null)
        return bmp
    }

    /** Second private bitmap for the lane-marking head (it runs concurrently with the mask model). */
    private fun copyForLaneSeg(src: Bitmap): Bitmap {
        var bmp = laneSegBitmap
        if (bmp == null || bmp.width != src.width || bmp.height != src.height) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(src.width, src.height, src.config ?: Bitmap.Config.ARGB_8888)
            laneSegBitmap = bmp
            laneSegCanvas = Canvas(bmp)
        }
        laneSegCanvas!!.drawBitmap(src, 0f, 0f, null)
        return bmp
    }

    fun close() {
        closed = true
        worker.shutdown()
        laneWorker.shutdown()
        laneSegWorker.shutdown()
        // Wait for in-flight tasks so we don't recycle interpreters while a detect() is running.
        runCatching { worker.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
        runCatching { laneWorker.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
        runCatching { laneSegWorker.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
        detectors.close()
        runCatching { smallObj?.close() }; smallObj = null
        laneBitmap?.recycle(); laneBitmap = null; laneCanvas = null
        laneSegBitmap?.recycle(); laneSegBitmap = null; laneSegCanvas = null
    }

    companion object {
        private const val TAG = "InferenceScheduler"
        private const val POLICY_PERIOD_MS = 250L
        /** Lane-marking cadence: fast enough for the guide to read as live, cheap enough on the lane thread. */
        private const val LANE_SEG_INTERVAL_MS = 120L

    }
}
