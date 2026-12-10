package com.lyne.adas.l1.pipeline

import com.lyne.adas.l1.calibration.CameraIntrinsics
import com.lyne.adas.l1.config.DayNightMode
import com.lyne.adas.l1.config.DeviceTier
import com.lyne.adas.l1.config.SensitivityPreset
import com.lyne.adas.l1.config.TierProfile
import com.lyne.adas.l1.fusion.AdasEvent
import com.lyne.adas.l1.fusion.FusionResult
import com.lyne.adas.l1.perf.PerfSnapshot

/** Snapshot of the whole pipeline state rendered by the HUD. Updated ~per processed frame. */
data class AdasUiState(
    val cameraReady: Boolean = false,
    val error: String? = null,
    val tier: DeviceTier = DeviceTier.B,
    val profile: TierProfile = TierProfile.TIER_B,
    val probeSummary: String = "probing…",
    val usingStub: Boolean = true, // object detector is a stub (no real weights)
    val signStub: Boolean = true,  // sign classifier is a stub (no speed-limit model)
    val debugInject: Boolean = false,
    val videoTest: Boolean = false,
    val muted: Boolean = false,
    val intrinsics: CameraIntrinsics = CameraIntrinsics.DEFAULT,
    val calibrated: Boolean = false,
    val frameAspect: Float = 4f / 3f, // displayWidth/displayHeight of the analysis frame
    val fusion: FusionResult? = null,
    val perf: PerfSnapshot? = null,
    // Phase-2 UX state
    val isNight: Boolean = true,
    val dayNightMode: DayNightMode = DayNightMode.AUTO,
    val sensitivity: SensitivityPreset = SensitivityPreset.NORMAL,
    val showPerf: Boolean = false,
    /** Window flag: keep the display awake while a drive is on screen. */
    val keepScreenOn: Boolean = true,
    val session: SessionStats? = null,
    val recentEvents: List<AdasEvent> = emptyList(),
    // Geometry / calibration
    val mountPitchDeg: Float? = null,
    val mountRollDeg: Float = 0f,
    val mountConvergence: Float = 0f,
    val cameraHeightM: Float = 1.25f,
    val vehiclePreset: com.lyne.adas.l1.calibration.VehiclePreset? = null,
    val autoCalEnabled: Boolean = true,
    val distanceScale: Float = 1f,
    val rangeCheck: com.lyne.adas.l1.logging.RangeCheckState = com.lyne.adas.l1.logging.RangeCheckState(),
    // Driver-safety guidance
    val cameraHealth: com.lyne.adas.l1.camera.CameraHealth = com.lyne.adas.l1.camera.CameraHealth(),
    val deviceHints: List<com.lyne.adas.l1.perf.DeviceHint> = emptyList(),
    /** GNSS receiver snapshot: source, satellite counts, fix age (drives the 搜星 readout). */
    val gnss: com.lyne.adas.l1.sensors.GnssSnapshot = com.lyne.adas.l1.sensors.GnssSnapshot(),
    /** Which location engine the settings asked for. */
    val locationSource: com.lyne.adas.l1.config.LocationSource = com.lyne.adas.l1.config.LocationSource.AUTO,
    /** Cameras the device exposes (camera picker); empty until CameraX has enumerated them. */
    val cameras: List<com.lyne.adas.l1.camera.CameraChoice> = emptyList(),
    /** Selected camera id; null = the default back camera. */
    val cameraId: String? = null,
    /** Preferred inference backend (auto = measured winner, otherwise forced). */
    val backendChoice: com.lyne.adas.l1.config.BackendChoice = com.lyne.adas.l1.config.BackendChoice.AUTO,
    /** Display-only smoothing for the painted lane lines (see SmoothingPreset). */
    val laneSmoothing: com.lyne.adas.l1.config.SmoothingPreset = com.lyne.adas.l1.config.SmoothingPreset.STANDARD,
    /** Display-only smoothing for the green drivable corridor. */
    val guideSmoothing: com.lyne.adas.l1.config.SmoothingPreset = com.lyne.adas.l1.config.SmoothingPreset.STANDARD,
    /** Half-lane width of the green guide at the frame bottom (fraction of the image width). */
    val guideHalfLane: Float = 0.34f,
    // --- Top readout: compass / altitude + pressure / slope ---
    /** Camera heading in degrees [0,360), 0 = north; NaN until the compass has a fix. */
    val headingDeg: Float = Float.NaN,
    val headingValid: Boolean = false,
    val pressureHpa: Float = Float.NaN,
    /** Pressure altitude in metres (barometer against standard sea-level pressure). */
    val altitudeM: Float = Float.NaN,
    /** Road grade in degrees, + = climbing. */
    val slopeDeg: Float = Float.NaN,
    val showCompass: Boolean = true,
    val showEnvironment: Boolean = true,
    val showSlope: Boolean = true,
    /** Which constellations the 搜星 readout counts (GPS / 北斗 / all). */
    val constellation: com.lyne.adas.l1.config.ConstellationPref = com.lyne.adas.l1.config.ConstellationPref.ALL,
    /** Speed is held/dead-reckoned through a GPS outage, not a fresh GPS reading. */
    val speedEstimated: Boolean = false,
)
