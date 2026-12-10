package com.lyne.adas.l1.config

import android.content.Context

/**
 * Persists user-tunable settings so they survive restarts. Uses SharedPreferences for synchronous
 * load at startup, consistent with CalibrationStore/TierSelector. Holds the tunable [AdasConfig]
 * subset plus sensitivity preset, day/night mode and the onboarding flag.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("lyne_settings", Context.MODE_PRIVATE)

    var onboarded: Boolean
        get() = prefs.getBoolean(K_ONBOARDED, false)
        set(v) = prefs.edit().putBoolean(K_ONBOARDED, v).apply()

    /** Version of the safety disclaimer the user explicitly accepted (0 = never). */
    var disclaimerAcceptedVersion: Int
        get() = prefs.getInt(K_DISCLAIMER, 0)
        set(v) = prefs.edit().putInt(K_DISCLAIMER, v).apply()

    /** "Remind me to start Lyne when my car connects" (Bluetooth). Off by default. */
    var carReminder: Boolean
        get() = prefs.getBoolean(K_CAR_REMIND, false)
        set(v) = prefs.edit().putBoolean(K_CAR_REMIND, v).apply()

    /** Specific car Bluetooth device (address + display name); null = any car-audio device. */
    var carDeviceAddress: String?
        get() = prefs.getString(K_CAR_ADDR, null)
        set(v) = prefs.edit().putString(K_CAR_ADDR, v).apply()
    var carDeviceName: String?
        get() = prefs.getString(K_CAR_NAME, null)
        set(v) = prefs.edit().putString(K_CAR_NAME, v).apply()

    var lastCarNotifyMs: Long
        get() = prefs.getLong(K_CAR_LAST, 0L)
        set(v) = prefs.edit().putLong(K_CAR_LAST, v).apply()

    var sensitivity: SensitivityPreset
        get() = runCatching { SensitivityPreset.valueOf(prefs.getString(K_SENS, "NORMAL")!!) }.getOrDefault(SensitivityPreset.NORMAL)
        set(v) = prefs.edit().putString(K_SENS, v.name).apply()

    var dayNightMode: DayNightMode
        get() = runCatching { DayNightMode.valueOf(prefs.getString(K_DN, "AUTO")!!) }.getOrDefault(DayNightMode.AUTO)
        set(v) = prefs.edit().putString(K_DN, v.name).apply()

    /** Which location engine to use (auto / platform GNSS / Google fused). */
    var locationSource: LocationSource
        get() = runCatching { LocationSource.valueOf(prefs.getString(K_LOC_SRC, "AUTO")!!) }.getOrDefault(LocationSource.AUTO)
        set(v) = prefs.edit().putString(K_LOC_SRC, v.name).apply()

    /** Preferred inference backend (auto = measured winner, otherwise a forced override). */
    var backendChoice: BackendChoice
        get() = runCatching { BackendChoice.valueOf(prefs.getString(K_BACKEND, "AUTO")!!) }.getOrDefault(BackendChoice.AUTO)
        set(v) = prefs.edit().putString(K_BACKEND, v.name).apply()

    /** Selected physical camera id; null = the device's default back camera. */
    var cameraId: String?
        get() = prefs.getString(K_CAMERA, null)
        set(v) = prefs.edit().apply { if (v == null) remove(K_CAMERA) else putString(K_CAMERA, v) }.apply()

    /** Which constellations the satellite readout counts (GPS / 北斗 / all). */
    var constellation: ConstellationPref
        get() = runCatching { ConstellationPref.valueOf(prefs.getString(K_CONST, "ALL")!!) }.getOrDefault(ConstellationPref.ALL)
        set(v) = prefs.edit().putString(K_CONST, v.name).apply()

    /** Build an AdasConfig from stored values, defaulting to the current sensitivity preset. */
    fun loadConfig(): AdasConfig {
        val d = sensitivity.apply(AdasConfig.DEFAULT)
        return d.copy(
            ttcCautionSec = prefs.getFloat(K_TTC_C, d.ttcCautionSec),
            ttcCriticalSec = prefs.getFloat(K_TTC_X, d.ttcCriticalSec),
            headwayWarnSec = prefs.getFloat(K_HW_W, d.headwayWarnSec),
            headwayCriticalSec = prefs.getFloat(K_HW_X, d.headwayCriticalSec),
            objectScoreThreshold = prefs.getFloat(K_SCORE, d.objectScoreThreshold),
            overspeedToleranceKph = prefs.getInt(K_OVSP, d.overspeedToleranceKph),
            egoPathHalfWidthFrac = prefs.getFloat(K_EGO, d.egoPathHalfWidthFrac),
            debugInjectSynthetic = prefs.getBoolean(K_INJECT, d.debugInjectSynthetic),
            videoTestMode = prefs.getBoolean(K_VIDEO, d.videoTestMode),
            videoTestSpeedKph = prefs.getInt(K_VIDEO_SPD, d.videoTestSpeedKph),
            showPerfOverlay = prefs.getBoolean(K_PERF, d.showPerfOverlay),
            keepScreenOn = prefs.getBoolean(K_KEEP_SCREEN, d.keepScreenOn),
            emitRovixSidecar = prefs.getBoolean(K_ROVIX, d.emitRovixSidecar),
            dashcamEnabled = prefs.getBoolean(K_DASH, d.dashcamEnabled),
            voiceAlerts = prefs.getBoolean(K_VOICE, d.voiceAlerts),
            accuracyLog = prefs.getBoolean(K_ACCLOG, d.accuracyLog),
            laneLineSmoothing = runCatching {
                SmoothingPreset.valueOf(prefs.getString(K_LANE_SMOOTH, d.laneLineSmoothing.name)!!)
            }.getOrDefault(d.laneLineSmoothing),
            guideSmoothing = runCatching {
                SmoothingPreset.valueOf(prefs.getString(K_GUIDE_SMOOTH, d.guideSmoothing.name)!!)
            }.getOrDefault(d.guideSmoothing),
            laneLineEveryNth = prefs.getInt(K_LANE_EVERY, d.laneLineEveryNth).coerceIn(1, 4),
            laneGrid = runCatching {
                LaneGrid.valueOf(prefs.getString(K_LANE_GRID, d.laneGrid.name)!!)
            }.getOrDefault(d.laneGrid),
            laneHoldMs = prefs.getInt(K_LANE_HOLD, d.laneHoldMs).coerceIn(80, 800),
            laneSynthesizeMissing = prefs.getBoolean(K_LANE_SYNTH, d.laneSynthesizeMissing),
            guideHalfLane = prefs.getFloat(K_GUIDE_HALF, d.guideHalfLane).coerceIn(0.12f, 0.5f),
            compassEnabled = prefs.getBoolean(K_COMPASS, d.compassEnabled),
            environmentEnabled = prefs.getBoolean(K_ENV, d.environmentEnabled),
            slopeEnabled = prefs.getBoolean(K_SLOPE, d.slopeEnabled),
        )
    }

    fun saveConfig(c: AdasConfig) {
        prefs.edit()
            .putFloat(K_TTC_C, c.ttcCautionSec).putFloat(K_TTC_X, c.ttcCriticalSec)
            .putFloat(K_HW_W, c.headwayWarnSec).putFloat(K_HW_X, c.headwayCriticalSec)
            .putFloat(K_SCORE, c.objectScoreThreshold).putInt(K_OVSP, c.overspeedToleranceKph)
            .putFloat(K_EGO, c.egoPathHalfWidthFrac)
            .putBoolean(K_INJECT, c.debugInjectSynthetic)
            .putBoolean(K_VIDEO, c.videoTestMode).putInt(K_VIDEO_SPD, c.videoTestSpeedKph).putBoolean(K_PERF, c.showPerfOverlay).putBoolean(K_KEEP_SCREEN, c.keepScreenOn)
            .putBoolean(K_ROVIX, c.emitRovixSidecar).putBoolean(K_DASH, c.dashcamEnabled)
            .putBoolean(K_VOICE, c.voiceAlerts).putBoolean(K_ACCLOG, c.accuracyLog)
            .putString(K_LANE_SMOOTH, c.laneLineSmoothing.name).putString(K_GUIDE_SMOOTH, c.guideSmoothing.name)
            .putInt(K_LANE_EVERY, c.laneLineEveryNth)
            .putString(K_LANE_GRID, c.laneGrid.name).putInt(K_LANE_HOLD, c.laneHoldMs)
            .putBoolean(K_LANE_SYNTH, c.laneSynthesizeMissing)
            .putFloat(K_GUIDE_HALF, c.guideHalfLane)
            .putBoolean(K_COMPASS, c.compassEnabled).putBoolean(K_ENV, c.environmentEnabled)
            .putBoolean(K_SLOPE, c.slopeEnabled)
            .apply()
    }

    /** Apply a preset to the stored config and remember the choice. */
    fun applyPreset(preset: SensitivityPreset): AdasConfig {
        sensitivity = preset
        val c = preset.apply(loadConfig())
        saveConfig(c)
        return c
    }

    companion object {
        private const val K_ONBOARDED = "onboarded"
        private const val K_DISCLAIMER = "disclaimer_ver"
        private const val K_CAR_REMIND = "car_bt_remind"
        private const val K_CAR_ADDR = "car_bt_addr"
        private const val K_CAR_NAME = "car_bt_name"
        private const val K_CAR_LAST = "car_bt_last"
        private const val K_SENS = "sensitivity"
        private const val K_DN = "daynight"
        private const val K_LOC_SRC = "loc_source"
        private const val K_CONST = "constellation"
        private const val K_CAMERA = "camera_id"
        private const val K_BACKEND = "backend"
        private const val K_TTC_C = "ttc_caution"
        private const val K_TTC_X = "ttc_critical"
        private const val K_HW_W = "hw_warn"
        private const val K_HW_X = "hw_crit"
        private const val K_SCORE = "obj_score"
        private const val K_OVSP = "overspeed_tol"
        private const val K_EGO = "ego_half"
        private const val K_INJECT = "inject"
        private const val K_PERF = "perf"
        private const val K_KEEP_SCREEN = "keep_screen_on"
        private const val K_ROVIX = "rovix"
        private const val K_DASH = "dashcam"
        private const val K_VIDEO = "video_test"
        private const val K_VIDEO_SPD = "video_test_kph"
        private const val K_VOICE = "voice"
        private const val K_ACCLOG = "acc_log"
        private const val K_LANE_SMOOTH = "lane_smooth"
        private const val K_GUIDE_SMOOTH = "guide_smooth"
        private const val K_LANE_EVERY = "lane_every"
        private const val K_LANE_GRID = "lane_grid"
        private const val K_LANE_HOLD = "lane_hold_ms"
        private const val K_LANE_SYNTH = "lane_synth"
        private const val K_GUIDE_HALF = "guide_half"
        private const val K_COMPASS = "compass_on"
        private const val K_ENV = "env_on"
        private const val K_SLOPE = "slope_on"
    }
}
