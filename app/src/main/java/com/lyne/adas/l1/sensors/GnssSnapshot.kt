package com.lyne.adas.l1.sensors

/** Coarse health of the location source, driving the driver-facing satellite readout. */
enum class GnssHealth { NO_SOURCE, SEARCHING, FIX }

/** One constellation as the GNSS receiver reports it. */
data class GnssConstellation(val name: String, val inView: Int, val used: Int, val bestCn0: Float)

/**
 * Receiver snapshot for the "searching for satellites" readout. Rebuilt at 1 Hz by the controller
 * from [GnssMonitor], so the HUD can tell three different failures apart: no source at all, a
 * receiver searching the sky, and a fix that is simply stale.
 */
data class GnssSnapshot(
    /** Where fixes come from: the platform GNSS provider or Google's fused provider (""), if none. */
    val source: String = "",
    val health: GnssHealth = GnssHealth.SEARCHING,
    val satsInView: Int = 0,
    val satsUsed: Int = 0,
    val constellations: List<GnssConstellation> = emptyList(),
    /** Strongest / mean C/N0 (dB-Hz) over the satellites in view (signal, not just the fix). */
    val bestCn0: Float = Float.NaN,
    val meanCn0: Float = Float.NaN,
    /** Age of the last fix; [Long.MAX_VALUE] when there never was one. */
    val fixAgeMs: Long = Long.MAX_VALUE,
    /** Time to first fix reported by the receiver (ms), -1 while unknown. */
    val ttffMs: Long = -1L,
    /** Why there is no fix, when known (permission missing, provider off, no source). */
    val note: String? = null,
) {
    val hasSource: Boolean get() = source.isNotEmpty()

    /** Plain-language state for the satellite panel. */
    val healthLabel: String
        get() = when {
            !hasSource -> "无定位来源"
            health == GnssHealth.FIX -> "已定位"
            satsInView > 0 -> "有星未定位"
            else -> "搜星中"
        }

    /** Compact chip text: "GNSS 9/22" (used / in view), "GNSS 搜星中" before the first satellite. */
    val label: String
        get() = when {
            !hasSource -> "GNSS 无源"
            satsInView == 0 -> "GNSS 搜星中"
            else -> "GNSS $satsUsed/$satsInView"
        }
}

/** Pure GNSS policy helpers: no Android types, so they stay JVM-unit-testable. */
object GnssQuality {
    /** A fix older than this is stale: the receiver lost the sky (tunnel, garage, urban canyon). */
    const val FIX_MAX_AGE_MS = 3_000L

    fun health(hasSource: Boolean, satsUsed: Int, fixAgeMs: Long): GnssHealth = when {
        !hasSource -> GnssHealth.NO_SOURCE
        satsUsed > 0 && fixAgeMs <= FIX_MAX_AGE_MS -> GnssHealth.FIX
        else -> GnssHealth.SEARCHING
    }

    /** GnssStatus constellation constants, spelled out so JVM unit tests need no framework stubs. */
    fun constellationName(type: Int): String = when (type) {
        1 -> "GPS"
        2 -> "SBAS"
        3 -> "GLONASS"
        4 -> "QZSS"
        5 -> "北斗"
        6 -> "伽利略"
        7 -> "IRNSS"
        else -> "其他"
    }

    fun cn0(cn0: Float): String = if (cn0.isNaN()) "--" else "%.0f".format(cn0)

    fun fixAge(ms: Long): String = when {
        ms == Long.MAX_VALUE -> "无"
        ms < 1000L -> "%.1fs".format(ms / 1000f)
        else -> "${ms / 1000}s"
    }
}