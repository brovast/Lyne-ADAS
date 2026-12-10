package com.lyne.adas.l1.inference

import android.content.Context
import com.lyne.adas.l1.config.AdasConfig
import com.lyne.adas.l1.config.BackendPreference
import com.lyne.adas.l1.config.ObjectProfile
import com.lyne.adas.l1.logging.Log
import org.tensorflow.lite.DataType
import java.nio.ByteBuffer

/**
 * YOLOv8n INT8 object detector. Handles both common export layouts ([1,C,N] channels-first and
 * [1,N,C]) and both coordinate conventions (normalized 0..1 or input-pixel). All scratch buffers
 * are allocated once and reused; only the small result list is created per frame.
 */
class ObjectDetector(
    context: Context,
    modelPath: String,
    labelsPath: String,
    private val config: AdasConfig,
    pref: BackendPreference,
    threads: Int,
    private val profile: ObjectProfile = ObjectProfile(),
) : Detector<List<Detection>> {

    override val name = "yolo:" + modelPath.substringAfterLast('/')
    override val isStub = false

    private val engine = LiteRtEngine.create(ModelAssets.loadModel(context, modelPath), pref, threads)
    override val backend: Backend get() = engine.backend

    private val pre = TensorPreprocessor(engine.inputShape, engine.inputDataType, engine.inputScale, engine.inputZeroPoint)

    private val labels: List<String> = ModelAssets.loadLabels(context, labelsPath)
    /** Label index -> class, resolved once (exact labels, see [LabelMap]). */
    private val classTable: Array<ObjectClass> = LabelMap.tableFor(labels)

    /**
     * Per-class confidence floors resolved once by model label. The classes whose false positives cost
     * the most (pedestrians, two-wheelers) get a lower floor than vehicles, so recall on the rare road
     * users is not bought with vehicle false positives. Unlisted labels fall back to the profile floor.
     */
    private val labelFloor: FloatArray = FloatArray(labels.size) { i ->
        profile.classThresholds[LabelMap.normalize(labels[i])] ?: profile.confFloor
    }
    /** The dev-screen sensitivity slider scales the floors; exactly 1.0 at its default. */
    private val floorScale = config.objectScoreThreshold / AdasConfig.DEFAULT.objectScoreThreshold

    /** Input edge of this model in px (used upstream for the box-size range cue). */
    val inputPx: Int get() = pre.inputWidth
    private val shape = engine.outputShapes[0]            // [1, C, N] or [1, N, C]
    private val channelsFirst = shape[1] <= shape[2]
    private val numChannels = if (channelsFirst) shape[1] else shape[2]
    private val numBoxes = if (channelsFirst) shape[2] else shape[1]
    private val numClasses = (numChannels - 4).coerceAtLeast(1)
    private val elementCount = shape.fold(1) { a, b -> a * b }
    private val scratch = FloatArray(elementCount)

    init {
        Log.i(name, "out=${shape.joinToString("x")} channelsFirst=$channelsFirst classes=$numClasses backend=$backend")
    }

    override fun detect(frame: CameraFrame): List<Detection> {
        // Letterboxed tiers must preprocess the same way the model was trained (aspect preserved);
        // the decoder below undoes the padding so the rest of the pipeline still sees normalized
        // coordinates of the camera frame.
        if (profile.letterbox) pre.fillLetterbox(frame.bitmap, engine.inputBuffer)
        else pre.fill(frame.bitmap, engine.inputBuffer)
        engine.run()
        dequantizeOutput(engine.outputBuffers[0], engine.outputDataTypes[0], engine.outputScales[0], engine.outputZeroPoints[0])

        val dets = ArrayList<Detection>(16)
        val lb = pre.letterbox
        val target = pre.inputWidth
        for (n in 0 until numBoxes) {
            var best = -1
            var bestScore = 0f
            for (c in 0 until numClasses) {
                val s = at(4 + c, n)
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best < 0) continue
            val floor = (if (best < labelFloor.size) labelFloor[best] else profile.confFloor) * floorScale
            if (bestScore < floor) continue
            var xc = at(0, n); var yc = at(1, n); var w = at(2, n); var h = at(3, n)
            // Normalize if the export emits input-pixel coordinates.
            if (xc > 1.5f || w > 1.5f) {
                val iw = engine.inputShape[2].toFloat(); val ih = engine.inputShape[1].toFloat()
                xc /= iw; w /= iw; yc /= ih; h /= ih
            }
            var x1 = xc - w / 2f; var y1 = yc - h / 2f
            var x2 = xc + w / 2f; var y2 = yc + h / 2f
            if (lb != null) {
                x1 = Letterbox.unprojectX(x1, lb, target); x2 = Letterbox.unprojectX(x2, lb, target)
                y1 = Letterbox.unprojectY(y1, lb, target); y2 = Letterbox.unprojectY(y2, lb, target)
            }
            val box = BBox(
                x1.coerceIn(0f, 1f), y1.coerceIn(0f, 1f),
                x2.coerceIn(0f, 1f), y2.coerceIn(0f, 1f),
            )
            if (box.area <= 0f) continue
            dets.add(Detection(mapClass(best), bestScore, box))
        }
        // A person sitting on a motorcycle/bicycle is its rider, not a pedestrian.
        return RiderMerge.merge(nms(dets))
    }

    /** Mean frame luminance (0..1) sampled during preprocessing of the last [detect] call. */
    val lastMeanLuma: Float get() = pre.meanLuma

    /** Read element [channel, box] from the dequantized scratch honoring layout. */
    private fun at(channel: Int, box: Int): Float =
        if (channelsFirst) scratch[channel * numBoxes + box] else scratch[box * numChannels + channel]

    private fun dequantizeOutput(buf: ByteBuffer, type: DataType, scale: Float, zp: Int) {
        buf.rewind()
        when (type) {
            DataType.FLOAT32 -> { val fb = buf.asFloatBuffer(); var i = 0; while (i < elementCount) { scratch[i] = fb.get(); i++ } }
            DataType.UINT8 -> { var i = 0; while (i < elementCount) { scratch[i] = ((buf.get().toInt() and 0xFF) - zp) * scale; i++ } }
            else -> { var i = 0; while (i < elementCount) { scratch[i] = (buf.get().toInt() - zp) * scale; i++ } } // INT8
        }
        buf.rewind()
    }

    private fun mapClass(idx: Int): ObjectClass = if (idx in classTable.indices) classTable[idx] else ObjectClass.UNKNOWN

    private fun nms(dets: ArrayList<Detection>): ArrayList<Detection> {
        if (dets.size <= 1) return dets
        dets.sortByDescending { it.score }
        val keep = ArrayList<Detection>(dets.size.coerceAtMost(config.maxDetections))
        val removed = BooleanArray(dets.size)
        for (i in dets.indices) {
            if (removed[i]) continue
            val a = dets[i]
            keep.add(a)
            if (keep.size >= config.maxDetections) break
            for (j in i + 1 until dets.size) {
                if (removed[j]) continue
                val b = dets[j]
                // Vehicles are NMS'd as one group: the model often scores the same truck as both "truck"
                // and "bus" (or an SUV as car/truck); class-wise NMS kept both and split the track.
                if (nmsGroup(a.cls) == nmsGroup(b.cls) && a.box.iou(b.box) > config.nmsIouThreshold) removed[j] = true
            }
        }
        return keep
    }

    private fun nmsGroup(c: ObjectClass): Int = when {
        c.isVehicle -> 1
        c == ObjectClass.MOTORCYCLE || c == ObjectClass.BICYCLE -> 2
        c == ObjectClass.ANIMAL -> 3 // own group: never suppresses (or is suppressed by) a road user
        else -> 10 + c.ordinal
    }

    override fun close() = engine.close()
}
