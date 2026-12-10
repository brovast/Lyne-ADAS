package com.lyne.adas.l1.config

/**
 * How hard the HUD smooths its two moving overlays (painted lane lines and the green drivable
 * corridor), plus how often the lane-line detector runs.
 *
 * Every smoothing value here is a **time constant in milliseconds**, never a per-frame alpha. That is
 * the whole point: a fixed per-frame constant behaves like a different filter at 8 fps than at 60 fps,
 * and the S (狂暴) tier runs the pipeline at the camera rate with no pacing at all. With a time
 * constant the look is identical on every tier, and the beast mode can stay uncapped.
 *
 * Smoothing is display-only: the fusion stage keeps seeing the raw measurements, so warning timing
 * (LDW/FCW) is never filtered by these settings.
 */
enum class SmoothingPreset(
    val label: String,
    val blurb: String,
    /** Time constant for the painted lane lines; 0 = draw the measurement as it arrives. */
    val laneTauMs: Float,
    /** Time constant for the green drivable corridor; 0 = draw it as it is segmented. */
    val guideTauMs: Float,
) {
    OFF("关", "直接画检测结果：最跟手，噪声也最明显", 0f, 0f),
    LIGHT("轻", "只压掉高频跳动，转弯跟得紧", 60f, 120f),
    STANDARD("标准", "S 档高帧率下的推荐值", 110f, 200f),
    STRONG("强", "最稳：视觉上比实际车道略滞后", 180f, 320f),
}
