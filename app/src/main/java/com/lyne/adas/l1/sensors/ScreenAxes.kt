package com.lyne.adas.l1.sensors

/**
 * Maps device gravity (x, y) onto screen axes (right, up) for each display rotation.
 *
 * The mount estimator needs the tilt as the *screen* shows it: with a car HUD the phone can be mounted
 * either way round, and a 180-degree flip keeps the window in landscape, so nothing tells the IMU
 * about it except the display rotation. Pure Kotlin so the mapping is unit-tested.
 *
 * Values match android.view.Surface.ROTATION_*.
 */
object ScreenAxes {
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    fun rightUp(rotation: Int, gx: Float, gy: Float): Pair<Float, Float> = when (rotation) {
        ROTATION_90 -> -gy to gx
        ROTATION_270 -> gy to -gx
        ROTATION_180 -> -gx to -gy
        else -> gx to gy
    }
}