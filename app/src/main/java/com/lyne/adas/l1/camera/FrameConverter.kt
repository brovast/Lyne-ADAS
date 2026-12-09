package com.lyne.adas.l1.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Converts a CameraX analysis frame into the square detection bitmap, applying sensor rotation so the
 * result is in display orientation. Independent x/y squash preserves normalized coordinates.
 *
 * Two input formats:
 *  - RGBA_8888 (phones): one buffer copy, then a Canvas rotate+scale. All scratch is reused.
 *  - YUV_420_888 (legacy automotive HALs that reject RGBA): the frame is sampled straight into a
 *    downscaled bitmap, so the expensive YUV->RGB work happens at model scale, not at 1600x900.
 */
class FrameConverter {
    private var source: Bitmap? = null
    private var packed: ByteBuffer? = null
    private var yuvPixels: IntArray = IntArray(0)
    private val canvas = Canvas()
    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    @Volatile var displayWidth = 0
        private set
    @Volatile var displayHeight = 0
        private set

    fun convert(image: ImageProxy, dst: Bitmap, rotationDegrees: Int) {
        val w = image.width
        val h = image.height
        val src = ensureSource(w, h)
        copyRgba(image, src, w, h)
        draw(src, dst, w, h, rotationDegrees)
    }

    /**
     * YUV_420_888 path. Sub-samples by an integer factor so the intermediate bitmap stays around
     * [MAX_YUV_EDGE] on its long edge: a 1600x900 frame becomes ~400x225, and the model input is
     * smaller still, so nothing is lost - while a full-resolution conversion would cost tens of
     * milliseconds per frame on an automotive SoC.
     */
    fun convertYuv(image: ImageProxy, dst: Bitmap, rotationDegrees: Int) {
        val w = image.width
        val h = image.height
        val step = max(1, ceil(max(w, h).toFloat() / MAX_YUV_EDGE).toInt())
        val sw = max(1, w / step)
        val sh = max(1, h / step)
        val src = ensureSource(sw, sh)
        val pixels = yuvPixels.takeIf { it.size >= sw * sh } ?: IntArray(sw * sh).also { yuvPixels = it }

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRow = yPlane.rowStride
        val uRow = uPlane.rowStride
        val vRow = vPlane.rowStride
        val yPix = yPlane.pixelStride
        val uPix = uPlane.pixelStride
        val vPix = vPlane.pixelStride

        var i = 0
        for (row in 0 until sh) {
            val sy = min(h - 1, row * step)
            val yBase = sy * yRow
            val uvBase = (sy / 2) * uRow
            for (col in 0 until sw) {
                val sx = min(w - 1, col * step)
                val yv = yBuf.get(yBase + sx * yPix).toInt() and 0xFF
                val uvIdx = sx / 2
                val uv = uBuf.get(uvBase + uvIdx * uPix).toInt() and 0xFF
                val vv = vBuf.get((sy / 2) * vRow + uvIdx * vPix).toInt() and 0xFF
                pixels[i++] = yuvToArgb(yv, uv, vv)
            }
        }
        src.setPixels(pixels, 0, sw, 0, 0, sw, sh)
        draw(src, dst, sw, sh, rotationDegrees)
    }

    private fun draw(src: Bitmap, dst: Bitmap, w: Int, h: Int, rotationDegrees: Int) {
        displayWidth = if (rotationDegrees == 90 || rotationDegrees == 270) h else w
        displayHeight = if (rotationDegrees == 90 || rotationDegrees == 270) w else h
        val s = dst.width.toFloat()
        matrix.reset()
        matrix.postTranslate(-w / 2f, -h / 2f)
        matrix.postRotate(rotationDegrees.toFloat())
        matrix.postScale(s / displayWidth, s / displayHeight)
        matrix.postTranslate(s / 2f, s / 2f)
        canvas.setBitmap(dst)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(src, matrix, paint)
        canvas.setBitmap(null)
    }

    /** BT.601 limited-range YUV -> ARGB, integer maths (no per-pixel allocation). */
    private fun yuvToArgb(y: Int, u: Int, v: Int): Int {
        val c = (y - 16).coerceAtLeast(0)
        val d = u - 128
        val e = v - 128
        val r = (298 * c + 409 * e + 128) shr 8
        val g = (298 * c - 100 * d - 208 * e + 128) shr 8
        val b = (298 * c + 516 * d + 128) shr 8
        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    private fun ensureSource(w: Int, h: Int): Bitmap {
        val cur = source
        if (cur != null && cur.width == w && cur.height == h) return cur
        cur?.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { source = it }
    }

    private fun copyRgba(image: ImageProxy, dst: Bitmap, w: Int, h: Int) {
        val plane = image.planes[0]
        val rowStride = plane.rowStride
        val buffer = plane.buffer
        if (rowStride == w * 4) {
            buffer.rewind()
            dst.copyPixelsFromBuffer(buffer)
            return
        }
        val needed = w * h * 4
        val pk = packed?.takeIf { it.capacity() == needed } ?: ByteBuffer.allocateDirect(needed).also { packed = it }
        pk.rewind()
        val rowTmp = ByteArray(w * 4)
        for (row in 0 until h) {
            buffer.position(row * rowStride)
            buffer.get(rowTmp, 0, w * 4)
            pk.put(rowTmp)
        }
        pk.rewind()
        dst.copyPixelsFromBuffer(pk)
    }

    fun recycle() {
        source?.recycle()
        source = null
        packed = null
        yuvPixels = IntArray(0)
    }

    companion object {
        /** Long edge of the intermediate bitmap on the YUV path. */
        private const val MAX_YUV_EDGE = 512
    }
}