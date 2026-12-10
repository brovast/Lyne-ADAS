package com.lyne.adas.l1.inference

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Letterbox geometry: scale a frame into a square model input preserving its aspect ratio (grey pads
 * on the short side) and map the model's boxes back to the source image.
 *
 * Stretching a 16:9 frame into a square input changes every object's aspect ratio. YOLO models are
 * trained on letterboxed images, so inference has to match: a stretched pedestrian is 1.8x too wide
 * and scores lower than the same pedestrian letterboxed. Pure Kotlin so the mapping is unit-tested.
 */
object Letterbox {

    /** Geometry of one letterbox fill. Coordinates are in input pixels unless said otherwise. */
    class Meta(
        val scale: Float,
        val padX: Float,
        val padY: Float,
        val srcW: Int,
        val srcH: Int,
    ) {
        /** Left/top/right/bottom of the drawn region inside the square canvas. */
        val left: Float get() = padX
        val top: Float get() = padY
        val right: Float get() = padX + srcW * scale
        val bottom: Float get() = padY + srcH * scale
    }

    fun compute(srcW: Int, srcH: Int, target: Int): Meta {
        if (srcW <= 0 || srcH <= 0 || target <= 0) return Meta(1f, 0f, 0f, srcW.coerceAtLeast(1), srcH.coerceAtLeast(1))
        val s = min(target.toFloat() / srcW, target.toFloat() / srcH)
        val padX = (target - srcW * s) / 2f
        val padY = (target - srcH * s) / 2f
        return Meta(s, padX, padY, srcW, srcH)
    }

    /** Input-pixel x of a source-normalized x. */
    fun projectX(nx: Float, m: Meta): Float = m.padX + nx * m.srcW * m.scale

    fun projectY(ny: Float, m: Meta): Float = m.padY + ny * m.srcH * m.scale

    /** Model-normalized x (of the square canvas) back to source-normalized x. */
    fun unprojectX(nx: Float, m: Meta, target: Int): Float {
        val px = nx * target
        val denom = m.scale * m.srcW
        return if (denom <= 0f) 0f else (px - m.padX) / denom
    }

    fun unprojectY(ny: Float, m: Meta, target: Int): Float {
        val py = ny * target
        val denom = m.scale * m.srcH
        return if (denom <= 0f) 0f else (py - m.padY) / denom
    }

    /** Integer draw rect inside the canvas, for Canvas.drawBitmap. */
    fun drawRect(m: Meta): IntArray = intArrayOf(
        m.padX.roundToInt(), m.padY.roundToInt(),
        m.right.roundToInt(), m.bottom.roundToInt(),
    )
}
