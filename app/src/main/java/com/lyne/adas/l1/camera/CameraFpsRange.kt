package com.lyne.adas.l1.camera

/**
 * Picks the AE target-fps range to request from the camera.
 *
 * The pipeline can only process as many frames as the camera delivers, so a phone that streams at
 * 30 fps caps the whole HUD at 30 regardless of how fast the models are. [choose] prefers the lowest
 * range that still reaches the request (over-shooting wastes power), and among equal rates a fixed
 * range (lower == upper), because a steady exposure is worth more than a variable one.
 *
 * Pure Kotlin (no android.util.Range) so the policy is unit-tested.
 */
object CameraFpsRange {
    fun choose(available: List<IntRange>, targetFps: Int): IntRange? {
        if (targetFps <= 0) return null
        val usable = available.filter { it.last > 0 }
        if (usable.isEmpty()) return null
        val reaching = usable.filter { it.last >= targetFps }
        val pool = reaching.ifEmpty { usable }
        val bestUpper = if (reaching.isNotEmpty()) pool.minOf { it.last } else pool.maxOf { it.last }
        val tied = pool.filter { it.last == bestUpper }
        return tied.firstOrNull { it.first == it.last } ?: tied.maxByOrNull { it.first }
    }
}