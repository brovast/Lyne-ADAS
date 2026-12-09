package com.lyne.adas.l1.camera

import com.lyne.adas.l1.logging.Log

/**
 * JNI bridge to the direct V4L2 capture used on head units whose camera HAL refuses third-party
 * opens. Java has no ioctl, so open/S_FMT/REQBUFS/DQBUF all live in native code.
 *
 * Every call degrades politely: a missing library or an unusual driver answers null/false instead
 * of throwing, because this path is a fallback that must never take the app down.
 */
object V4l2Capture {
    private val loaded: Boolean = try {
        System.loadLibrary("v4l2capture")
        true
    } catch (t: Throwable) {
        Log.w("V4l2Capture", "native capture library unavailable: ${t.message}")
        false
    }

    val available: Boolean get() = loaded

    /** A started stream: fd plus what the driver actually agreed to. */
    class Session(
        val fd: Int,
        val pixfmt: Int,
        val width: Int,
        val height: Int,
        val stride: Int,
        val summary: String,
    )

    /** Opens the node, or null with a logged reason. */
    fun open(path: String): Int? {
        if (!loaded) return null
        val reply = runCatching { nativeOpen(path) }.getOrElse { return null }
        if (!reply.startsWith("ok: ")) {
            Log.w("V4l2Capture", "open $path: $reply")
            return null
        }
        return reply.removePrefix("ok: ").trim().toIntOrNull()
    }

    /** Negotiates a format and starts streaming; null when the driver accepted nothing. */
    fun start(fd: Int, wantWidth: Int, wantHeight: Int): Session? {
        val reply = runCatching { nativeStart(fd, wantWidth, wantHeight) }.getOrElse { return null }
        if (!reply.startsWith("ok: ")) {
            Log.w("V4l2Capture", "start: $reply")
            return null
        }
        // "ok: NV12 1920x1080 stride=1920 bufs=3"
        val parts = reply.removePrefix("ok: ").trim().split(' ')
        val fourcc = parts.getOrNull(0) ?: return null
        val (w, h) = parts.getOrNull(1)?.split('x')?.let {
            (it.getOrNull(0)?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.toIntOrNull() ?: 0)
        } ?: return null
        val stride = parts.firstOrNull { it.startsWith("stride=") }?.removePrefix("stride=")?.toIntOrNull() ?: w
        if (w <= 0 || h <= 0) return null
        return Session(fd, fourccCode(fourcc), w, h, stride, reply.removePrefix("ok: ").trim())
    }

    /** 1 = frame converted into [out], 0 = timeout, negative = error. */
    fun grab(s: Session, out: IntArray, outW: Int, outH: Int, timeoutMs: Int = 1000): Int =
        runCatching {
            nativeGrab(s.fd, s.pixfmt, s.width, s.height, s.stride, out, outW, outH, timeoutMs)
        }.getOrElse { -99 }

    fun stop(fd: Int) { runCatching { nativeStop(fd) } }

    fun close(fd: Int) { runCatching { nativeClose(fd) } }

    /** Four-byte little-endian pixel format code, the value the driver expects back. */
    private fun fourccCode(text: String): Int {
        if (text.length < 4) return 0
        return (text[0].code) or (text[1].code shl 8) or (text[2].code shl 16) or (text[3].code shl 24)
    }

    private external fun nativeOpen(path: String): String
    private external fun nativeStart(fd: Int, wantWidth: Int, wantHeight: Int): String
    private external fun nativeGrab(
        fd: Int, pixfmt: Int, srcW: Int, srcH: Int, stride: Int,
        out: IntArray, outW: Int, outH: Int, timeoutMs: Int,
    ): Int
    private external fun nativeStop(fd: Int)
    private external fun nativeClose(fd: Int)
}