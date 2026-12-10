package com.lyne.adas.l1.config

/**
 * Analysis grid of the classical painted-lane detector ([com.lyne.adas.l1.inference.LaneLineCore]).
 *
 * The grid is sampled over the region below the horizon; its row count decides how densely a dashed
 * marking in the distance is sampled, and therefore how far away a lane still reads as a continuous
 * line. Finer grids cost proportionally more CPU (a few milliseconds, not tens).
 */
enum class LaneGrid(val label: String, val gw: Int, val gh: Int, val blurb: String) {
    STANDARD("标准", 160, 40, "省电：远处虚线与斑马线的采样密度较低"),
    FINE("精细", 256, 72, "采样点 2.6 倍：远处与间断车道线更不易丢，CPU 略高"),
}
