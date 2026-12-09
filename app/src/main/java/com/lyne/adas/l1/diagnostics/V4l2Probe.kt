package com.lyne.adas.l1.diagnostics

/**
 * Thin JNI wrapper around the native V4L2 probe.
 *
 * Java cannot issue ioctls, so enumerating a /dev/video node's formats and pulling one frame has to
 * happen in C. The library is optional: if it is missing (unsupported ABI, stripped build) every call
 * degrades to an "unavailable" string instead of throwing.
 */
object V4l2Probe {
    private val loaded: Boolean = try {
        System.loadLibrary("v4l2probe")
        true
    } catch (t: Throwable) {
        false
    }

    fun probe(path: String): String = if (!loaded) {
        "unavailable (native library not loaded)"
    } else {
        runCatching { nativeProbe(path) }
            .getOrElse { "unavailable (" + it.javaClass.simpleName + ": " + (it.message ?: "") + ")" }
    }

    private external fun nativeProbe(path: String): String
}