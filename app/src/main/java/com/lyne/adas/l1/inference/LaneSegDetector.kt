package com.lyne.adas.l1.inference

import android.content.Context
import com.lyne.adas.l1.config.AdasConfig
import com.lyne.adas.l1.config.BackendPreference
import com.lyne.adas.l1.logging.Log
import org.tensorflow.lite.DataType
import java.nio.ByteBuffer

/**
 * Lane-marking segmentation (TwinLiteNet's lane head, exported separately from the drivable-area head).
 *
 * Per sampled image row it reports the x of the ego lane's left and right markings, so the HUD can draw
 * a ribbon that hugs the paint instead of fitting straight lines through edge peaks. This is the model
 * counterpart of [LaneLineCore]: the classical detector cannot tell a lane marking from a guardrail or a
 * road arrow, which is exactly the failure that made the guide wander.
 *
 * The result carries geometry only — no metres, no offset: those still come from the drivable-area head so
 * lane-departure logic is untouched.
 */
class LaneSegDetector(
    context: Context,
    modelPath: String,
    config: AdasConfig,
    pref: BackendPreference,
    threads: Int,
) : Detector<LaneLines> {

    override val name = "twinlite-lane"
    override val isStub = false

    private val engine = LiteRtEngine.create(ModelAssets.loadModel(context, modelPath), pref, threads)
    override val backend: Backend get() = engine.backend
    private val pre = TensorPreprocessor(engine.inputShape, engine.inputDataType, engine.inputScale, engine.inputZeroPoint)

    private val shape = engine.outputShapes[0]
    private val nhwc = shape[3] <= shape[1]
    private val oh = if (nhwc) shape[1] else shape[2]
    private val ow = if (nhwc) shape[2] else shape[3]
    private val oc = if (nhwc) shape[3] else shape[1]
    private val elementCount = shape.fold(1) { a, b -> a * b }
    private val scratch = FloatArray(elementCount)

    private val rows = FloatArray(OUT_ROWS)
    private val leftX = FloatArray(OUT_ROWS)
    private val rightX = FloatArray(OUT_ROWS)

    init { Log.i(name, "out=${shape.joinToString("x")} nhwc=$nhwc backend=$backend") }

    override fun detect(frame: CameraFrame): LaneLines {
        pre.fill(frame.bitmap, engine.inputBuffer)
        engine.run()
        dequantize(engine.outputBuffers[0], engine.outputDataTypes[0], engine.outputScales[0], engine.outputZeroPoints[0])

        var both = 0
        var withPaint = 0
        for (i in 0 until OUT_ROWS) {
            val t = i / (OUT_ROWS - 1f)
            val ny = TOP_Y + (BOTTOM_Y - TOP_Y) * t
            rows[i] = ny
            val py = (ny * (oh - 1)).toInt().coerceIn(0, oh - 1)
            // Average a thin vertical band: a single model row is noisy on dashed paint.
            val y0 = (py - 1).coerceAtLeast(0); val y1 = (py + 1).coerceAtMost(oh - 1)
            var l = Float.NaN; var r = Float.NaN
            var runStart = -1
            var lastOn = -2
            for (x in 0 until ow) {
                var votes = 0
                for (y in y0..y1) if (isLane(y, x)) votes++
                val on = votes >= 1
                if (on) {
                    if (runStart < 0) { runStart = x } else if (x - lastOn > RUN_GAP) {
                        // close the current run before starting a new one
                        val c = ((runStart + lastOn) * 0.5f + 0.5f) / ow
                        if (c < 0.5f - CENTRE_DEAD && (l.isNaN() || c > l)) l = c
                        else if (c > 0.5f + CENTRE_DEAD && (r.isNaN() || c < r)) r = c
                        runStart = x
                    }
                    lastOn = x
                }
            }
            if (runStart >= 0 && lastOn >= runStart) {
                val c = ((runStart + lastOn) * 0.5f + 0.5f) / ow
                if (c < 0.5f - CENTRE_DEAD && (l.isNaN() || c > l)) l = c
                else if (c > 0.5f + CENTRE_DEAD && (r.isNaN() || c < r)) r = c
            }
            leftX[i] = l
            rightX[i] = r
            if (!l.isNaN() || !r.isNaN()) withPaint++
            if (!l.isNaN() && !r.isNaN() && r - l > 0.02f) both++
        }

        // Confidence is "of the rows that show lane paint, how many gave both boundaries": a frame that is
        // mostly bonnet or sky must not drag the score down and hide a perfectly good lane.
        val conf = if (withPaint == 0) 0f else both.toFloat() / withPaint
        return LaneLines(
            rows, leftX, rightX, conf, conf, conf, Float.NaN,
            Float.NaN, Float.NaN, Float.NaN, 0f, false, false,
        )
    }

    private fun isLane(y: Int, x: Int): Boolean =
        if (oc >= 2) at(y, x, 1) > LANE_THRESHOLD else at(y, x, 0) > LANE_THRESHOLD

    private fun at(y: Int, x: Int, c: Int): Float =
        if (nhwc) scratch[(y * ow + x) * oc + c] else scratch[(c * oh + y) * ow + x]

    private fun dequantize(buf: ByteBuffer, type: DataType, scale: Float, zp: Int) {
        buf.rewind()
        when (type) {
            DataType.FLOAT32 -> { val fb = buf.asFloatBuffer(); var i = 0; while (i < elementCount) { scratch[i] = fb.get(); i++ } }
            DataType.UINT8 -> { var i = 0; while (i < elementCount) { scratch[i] = ((buf.get().toInt() and 0xFF) - zp) * scale; i++ } }
            else -> { var i = 0; while (i < elementCount) { scratch[i] = (buf.get().toInt() - zp) * scale; i++ } }
        }
        buf.rewind()
    }

    override fun close() = engine.close()

    private companion object {
        const val OUT_ROWS = 32
        /** Sample from just above the ego lane to the bottom of the frame. */
        const val TOP_Y = 0.18f
        const val BOTTOM_Y = 0.92f
        const val LANE_THRESHOLD = 0.5f
        /** Pixels this far apart still belong to one marking (dashes, motion blur). */
        const val RUN_GAP = 2
        /** A boundary must sit at least this far from the image centre to count as left/right. */
        const val CENTRE_DEAD = 0.03f
    }
}
