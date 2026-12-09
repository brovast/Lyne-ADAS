package com.lyne.adas.l1.config

/** Preferred inference backend order; the engine still validates and falls back. */
enum class BackendPreference { NNAPI_THEN_GPU, GPU_THEN_NNAPI, XNNPACK_ONLY }

/**
 * How hard thermal management may cut the pipeline. LENIENT only reacts at CRITICAL and never trades
 * the object model (it is the 狂暴 tier's explicit "squeeze the phone" deal; the OS still throttles).
 */
enum class ThermalGuard { STANDARD, LENIENT }

/** Bitmap config used for the downscaled detection frame. RGB565 halves memory bandwidth. */
enum class PixelFormat { ARGB_8888, RGB_565 }

/**
 * All per-tier tuning lives here as data so behaviour is declarative and runtime-tunable,
 * never scattered through the pipeline. Cadence values are "run every Nth frame"; 0 = disabled.
 * [targetFps] <= 0 means "no pacing at all" (the 狂暴 mode): the pipeline runs every frame the camera
 * delivers and only the queue depth can hold work back.
 */
data class TierProfile(
    val tier: DeviceTier,
    /** Square detection-input edge in px, decoupled from preview resolution. */
    val inputResolution: Int,
    val targetFps: Int,
    val objectCadence: Int,
    val laneCadence: Int,
    val signCadence: Int,
    val backendPreference: BackendPreference,
    val inferenceThreads: Int,
    val pixelFormat: PixelFormat,
    /** Use the smaller "nano" model variants bundled for weak devices. */
    val useNanoModels: Boolean,
    /** Run the real drivable-area seg model (A/B). Tier C uses the lighter classical segmenter. */
    val useSegModel: Boolean,
    val allowDashcam: Boolean,
    val features: FeatureFlags,
    /** Max in-flight frames before the analyzer drops (counts as a dropped frame). */
    val inferenceQueueDepth: Int = 1,
    /** Thermal policy for this tier: STANDARD, or LENIENT for the opt-in beast mode. */
    val thermalGuard: ThermalGuard = ThermalGuard.STANDARD,
    /** AE target frame rate to request from the camera; 0 = leave the device default (usually 30). */
    val cameraTargetFps: Int = 0,
) {
    companion object {
        /**
         * Unlocked / 狂暴: never auto-selected, only forced from the developer options.
         *
         * Everything artificial is removed rather than tuned: no frame pacing at all (targetFps = 0),
         * every detector on every frame, the biggest analysis frame, three frames in flight so the
         * analyzer never waits for the worker, and all CPU threads. Whatever the device cannot keep up
         * with shows up as capacity drops in the perf overlay - that is the honest hardware ceiling.
         * Thermal throttling still applies: this squeezes the phone, it does not burn it.
         */
        val TIER_S = TierProfile(
            tier = DeviceTier.S,
            inputResolution = 512,
            targetFps = 0, // unlimited: no duty-cycle pacing
            objectCadence = 1,
            laneCadence = 1,
            signCadence = 1,
            backendPreference = BackendPreference.NNAPI_THEN_GPU,
            inferenceThreads = 6,
            pixelFormat = PixelFormat.ARGB_8888,
            useNanoModels = false,
            useSegModel = true,
            allowDashcam = true,
            features = FeatureFlags.ALL,
            inferenceQueueDepth = 3,
            thermalGuard = ThermalGuard.LENIENT,
            cameraTargetFps = 60, // ask the camera for 60 fps: the pipeline is otherwise capped at 30
        )

        val TIER_A = TierProfile(
            tier = DeviceTier.A,
            inputResolution = 384,
            targetFps = 30,
            objectCadence = 1,
            laneCadence = 2,
            signCadence = 5,
            backendPreference = BackendPreference.NNAPI_THEN_GPU,
            inferenceThreads = 4,
            pixelFormat = PixelFormat.ARGB_8888,
            useNanoModels = false,
            useSegModel = true,
            allowDashcam = true,
            features = FeatureFlags.ALL,
        )

        val TIER_B = TierProfile(
            tier = DeviceTier.B,
            inputResolution = 256,
            targetFps = 15,
            objectCadence = 1,
            laneCadence = 1,        // seg runs async on its own thread; busy-guard throttles it
            signCadence = 8,
            backendPreference = BackendPreference.NNAPI_THEN_GPU,
            inferenceThreads = 2,
            pixelFormat = PixelFormat.ARGB_8888,
            useNanoModels = true,   // 256-input YOLOv8n -> ~35% less compute than 320 for faster FPS
            useSegModel = true,
            allowDashcam = true,
            features = FeatureFlags.ALL,
        )

        val TIER_C = TierProfile(
            tier = DeviceTier.C,
            inputResolution = 256,
            targetFps = 8,
            objectCadence = 1,
            laneCadence = 6,
            signCadence = 0, // TSR off on entry devices
            backendPreference = BackendPreference.XNNPACK_ONLY,
            inferenceThreads = 2,
            pixelFormat = PixelFormat.RGB_565,
            useNanoModels = true,
            useSegModel = false,    // entry devices: lighter classical segmenter
            allowDashcam = false,
            features = FeatureFlags(
                fcw = true,
                vru = true,
                ldw = true,        // kept but on long cadence
                headway = true,
                tsr = false,
            ),
        )

        fun forTier(tier: DeviceTier): TierProfile = when (tier) {
            DeviceTier.S -> TIER_S
            DeviceTier.A -> TIER_A
            DeviceTier.B -> TIER_B
            DeviceTier.C -> TIER_C
        }
    }
}
