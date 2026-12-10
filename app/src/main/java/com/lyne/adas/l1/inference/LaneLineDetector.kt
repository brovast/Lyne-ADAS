package com.lyne.adas.l1.inference

import android.graphics.Bitmap
import com.lyne.adas.l1.config.AdasConfig

/**
 * Thin Android adapter around [LaneLineCore]: copies the analysis bitmap's pixels into a reused buffer
 * and runs the pure detector. Cheap (a few ms on the 256 px frame), so it runs on the inference thread
 * with every object frame. Geometry hints may be set from any thread.
 */
class LaneLineDetector(config: AdasConfig) {
    private val core = LaneLineCore(
        gw = config.laneGrid.gw,
        gh = config.laneGrid.gh,
        holdMs = config.laneHoldMs.toFloat(),
        synthesize = config.laneSynthesizeMissing,
    )
    private var pixels = IntArray(0)
    private var lastNs = 0L

    fun setGeometry(horizonY: Float, tanHalfH: Float, tanHalfV: Float, cameraHeightM: Float) =
        core.setGeometry(horizonY, tanHalfH, tanHalfV, cameraHeightM)

    fun detect(bmp: Bitmap): LaneLines {
        val w = bmp.width; val h = bmp.height
        if (pixels.size != w * h) { pixels = IntArray(w * h); core.reset() }
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        // The core's tracking constants are time constants: hand it the real interval, measured on this
        // (single inference) thread, so it behaves the same at any cadence the tier asks for.
        val now = System.nanoTime()
        val dtMs = if (lastNs == 0L) LaneLineCore.DEFAULT_DT_MS else (now - lastNs) / 1e6f
        lastNs = now
        return core.detect(pixels, w, h, dtMs)
    }

    val lastPointCount: Int get() = core.lastPointCount
}
