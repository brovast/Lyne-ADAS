package com.lyne.adas.l1.config

/**
 * Single typed source of truth for thresholds, model paths and feature flags.
 * Defaults are sane and field-tested-conservative; [DebugSettings] mutates a copy at runtime.
 * Per-tier knobs live in [TierProfile]; this holds tier-independent tuning.
 */
data class AdasConfig(
    // --- Model asset paths (under assets/models/). Nano variants used on Tier C. ---
    val objectModel: String = "models/object_yolov8n_int8.tflite",
    val objectModelNano: String = "models/object_yolov8n_nano_int8.tflite",
    /**
     * S-tier object model: YOLOv8s COCO at 640, letterboxed (see [com.lyne.adas.l1.config.ObjectProfile]).
     * COCO-80 classes; [objectLabelsCoco] is its label order. Bundled because the beast tier is the one
     * that can afford a real backbone.
     */
    val objectModelHighRes: String = "models/object_yolov8s_coco_fp16.tflite",
    /** Labels of [objectModelHighRes], in model output order (COCO-80). */
    val objectLabelsCoco: String = "models/object_labels_coco.txt",
    /**
     * Optional UFLD-style lane model. **Not bundled** in the APK: when the asset is absent,
     * [com.lyne.adas.l1.inference.DetectorProvider] falls back to the classical lane path
     * ([com.lyne.adas.l1.inference.LaneLineDetector] + the drivable-area mask), which is what ships.
     * Drop a compatible `.tflite` here to move lane departure onto the model path.
     */
    val laneModel: String = "models/lane_ufld_int8.tflite",
    val laneModelNano: String = "models/lane_ufld_nano_int8.tflite",
    /** Drivable-area segmentation model (TwinLiteNet). Used for the green carpet + LDW on Tier A/B. */
    val drivableSegModel: String = "models/drivable_twinlite.tflite",
    /**
     * TwinLiteNet's lane-line head, exported separately (the drivable-area model above keeps only its own
     * head). Feeds the green guide; absent = the guide falls back to painted lines, then to the parametric
     * ego lane.
     */
    val laneSegModel: String = "models/lane_twinlite.tflite",
    val signModel: String = "models/sign_mobilenetv3_int8.tflite",
    val objectLabels: String = "models/object_labels.txt",
    val signLabels: String = "models/sign_labels.txt",

    // --- Forward Collision Warning ---
    val ttcCautionSec: Float = 2.7f,
    val ttcCriticalSec: Float = 1.5f,
    /** Below this distance-estimate confidence [0,1], FCW caution is downgraded (no hard alert). */
    val minDistanceConfidence: Float = 0.40f,

    // --- Headway / tailgating ---
    val headwayWarnSec: Float = 1.0f,
    val headwayCriticalSec: Float = 0.6f,

    // --- Lane Departure ---
    /** Fraction of half-lane-width at which an unsignaled crossing warns. */
    val ldwOffsetWarnFrac: Float = 0.85f,
    /** Lateral speed (m/s, from IMU + lane-offset rate) above which a deliberate maneuver is inferred. */
    val ldwManeuverLateralMps: Float = 0.55f,
    val ldwMinLaneConfidence: Float = 0.40f,

    // --- Traffic Sign / overspeed ---
    val overspeedToleranceKph: Int = 5,
    val signMinConfidence: Float = 0.60f,
    /** How long a recognized speed limit stays "current" without re-confirmation. */
    val signStaleMs: Long = 30_000L,

    // --- Object detection decode ---
    val objectScoreThreshold: Float = 0.40f,
    val nmsIouThreshold: Float = 0.50f,
    val maxDetections: Int = 50,

    // --- Pipeline / safety ---
    /** Detection is gated to the ego-path band (fraction of frame width around centre). */
    val egoPathHalfWidthFrac: Float = 0.28f,
    /** Multiplier on alert onset hold times (time-based persistence). >1 = calmer, <1 = quicker. */
    val alertHoldScale: Float = 1.0f,

    // --- Alerts output ---
    /** Spoken alerts ("Brake", "Pedestrian ahead") via the offline system TTS. */
    val voiceAlerts: Boolean = true,
    /** Per-frame lead-vehicle CSV (distance, sigma, cues, TTC, speed) for accuracy validation. */
    val accuracyLog: Boolean = false,

    // --- Debug / dev ---
    val debugInjectSynthetic: Boolean = false,
    /**
     * Bench test against recorded driving footage on a screen: assume [videoTestSpeedKph] instead of
     * GPS, fixed mount geometry instead of the IMU, no yaw, and auto-calibration frozen.
     */
    val videoTestMode: Boolean = false,
    val videoTestSpeedKph: Int = 50,
    val showPerfOverlay: Boolean = false,
    /** Keep the display awake while the driving screen is visible (window FLAG_KEEP_SCREEN_ON). */
    val keepScreenOn: Boolean = true,
    val emitRovixSidecar: Boolean = true,
    val dashcamEnabled: Boolean = false, // feature-flagged OFF by default
    val dashcamSeconds: Int = 12,

    // --- Painted lane lines (classical detector; every tier) ---
    /** Analysis grid of the line detector: finer keeps far and dashed markings, coarser saves CPU. */
    val laneGrid: LaneGrid = LaneGrid.FINE,
    /** How long a tracked line survives without a fresh measurement, in ms (bridges glare and dashes). */
    val laneHoldMs: Int = 300,
    /**
     * Draw the side that is not currently measured from the remembered lane width. Display only: the
     * offset and confidence that drive lane-departure warnings still come from real measurements.
     */
    val laneSynthesizeMissing: Boolean = true,

    /**
     * Half-lane width of the green guide at the bottom of the frame, as a fraction of the image width.
     * The guide is drawn parametrically while no painted line is tracked, so this is the one number that
     * ties it to the real lane on a given mount (a low dash mount sees a wider lane at the frame bottom).
     */
    val guideHalfLane: Float = 0.34f,

    // --- Top-of-screen readout (all optional; they read sensors only, never the pipeline) ---
    /** Compass ribbon showing the camera's heading. */
    val compassEnabled: Boolean = true,
    /** Altitude and barometric pressure under the compass (needs the phone's barometer). */
    val environmentEnabled: Boolean = true,
    /** Road grade in degrees under the compass, from the IMU. */
    val slopeEnabled: Boolean = true,

    // --- HUD display smoothing (display-only; the fusion stage always sees the raw measurements) ---
    /** Time constant for the painted lane lines, in ms (never a per-frame alpha: see [SmoothingPreset]). */
    val laneLineSmoothing: SmoothingPreset = SmoothingPreset.STANDARD,
    /** Time constant for the green drivable corridor. */
    val guideSmoothing: SmoothingPreset = SmoothingPreset.STANDARD,
    /**
     * Run the painted-lane detector every Nth inference frame (1 = every frame).
     * At 60 fps every 2nd frame halves that pass for one frame of extra latency; the display smoother
     * keeps the drawn line continuous either way.
     */
    val laneLineEveryNth: Int = 2,
) {
    companion object {
        val DEFAULT = AdasConfig()
    }
}
