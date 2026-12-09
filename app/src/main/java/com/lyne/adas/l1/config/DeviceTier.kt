package com.lyne.adas.l1.config

/**
 * Coarse hardware classification chosen at runtime by the capability probe.
 * The same APK runs on every tier; only the [TierProfile] differs.
 */
enum class DeviceTier(val label: String) {
    /** Unlocked / 狂暴: every capability maxed, for a phone the driver wants squeezed to its limit. */
    S("S 狂暴"),

    /** Flagship / NPU or strong GPU, >=6GB RAM, >=6 perf cores. Full feature set. */
    A("A"),

    /** Mid-range (Snapdragon 6-series class, ~4GB RAM). Reference real-time target. */
    B("B"),

    /** Entry / Android Go class (2-3GB RAM, weak/absent accelerator). Survival mode. */
    C("C");

    companion object {
        fun fromName(name: String?): DeviceTier? = entries.firstOrNull { it.name == name }
    }
}