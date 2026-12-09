package com.lyne.adas.l1.camera

/** Pixel format the camera HAL accepts for the analysis stream. */
enum class CaptureFormat { RGBA, YUV }

/**
 * Chooses the analysis output format from what the HAL actually lists.
 *
 * RGBA_8888 is the cheapest for this pipeline (one copy, no colour conversion), but legacy
 * automotive HALs commonly expose nothing but YUV_420_888 / PRIVATE / JPEG at a single fixed size -
 * on such a unit CameraX binds, then the HAL rejects the session with "Illegal argument to HAL
 * module" and no frame ever arrives. Pure Kotlin so the decision is unit-tested.
 */
object CaptureFormatChooser {
    fun choose(rgbaSizes: Int, yuvSizes: Int): CaptureFormat? = when {
        rgbaSizes > 0 -> CaptureFormat.RGBA
        yuvSizes > 0 -> CaptureFormat.YUV
        else -> null
    }
}