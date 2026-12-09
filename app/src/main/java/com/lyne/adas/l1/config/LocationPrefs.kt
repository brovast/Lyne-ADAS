package com.lyne.adas.l1.config

/** Where location fixes may come from. Chosen in settings, applied when the pipeline starts. */
enum class LocationSource(val label: String, val blurb: String) {
    AUTO("自动", "有 Google 服务时用融合定位，否则用系统 GNSS"),
    FRAMEWORK("系统 GNSS", "只用系统定位，不依赖 Google 服务"),
    FUSED("Google 融合", "只用融合定位：更省电，但没有 Google 服务的机型拿不到定位"),
}

/**
 * Which constellations the satellite readout counts. Android exposes no API to switch the receiver's
 * constellations on or off (that is a vendor/HAL setting), so this is the *reporting and scoring*
 * preference: which satellites the 搜星 panel lists and which ones a fix must contain to count as
 * "located" for that preference.
 */
enum class ConstellationPref(val label: String, val blurb: String) {
    ALL("全部", "GPS、北斗、GLONASS、伽利略全部计入"),
    GPS_BDS("GPS + 北斗", "只计 GPS 与北斗（含卫星增强）"),
    BDS_ONLY("仅北斗", "只计北斗（BDS）"),
    GPS_ONLY("仅 GPS", "只计 GPS（含 SBAS）"),
}

/** Constellation selection policy, kept free of Android types so it stays unit-testable. */
object ConstellationFilter {
    /** GnssStatus constellation constants. */
    const val GPS = 1
    const val SBAS = 2
    const val GLONASS = 3
    const val QZSS = 4
    const val BDS = 5
    const val GALILEO = 6
    const val IRNSS = 7

    fun allows(pref: ConstellationPref, type: Int): Boolean = when (pref) {
        ConstellationPref.ALL -> true
        // SBAS rides on GPS; 北斗 has its own augmentation, so it is not counted under GPS-only.
        ConstellationPref.GPS_BDS -> type == GPS || type == SBAS || type == BDS
        ConstellationPref.BDS_ONLY -> type == BDS
        ConstellationPref.GPS_ONLY -> type == GPS || type == SBAS
    }
}