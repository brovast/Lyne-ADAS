package com.lyne.adas.l1.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2Interop
import android.os.Build
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.lyne.adas.l1.logging.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Binds CameraX Preview + ImageAnalysis (RGBA_8888, KEEP_ONLY_LATEST) to a lifecycle. Analysis runs
 * at a modest target resolution decoupled from the preview; the analyzer downscales further to the
 * model input. Backpressure is handled by KEEP_ONLY_LATEST + the analyzer's drop-on-busy policy.
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
) {
    private val analyzerExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "lyne-analyzer") }
    private var provider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager

    /**
     * A 180-degree flip keeps the window in landscape, so nothing recreates the use cases: the new
     * display rotation has to be pushed into them, or the preview and the analysed frame stay upside
     * down (and the model would see a rotated road).
     */
    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val r = currentRotation()
            previewUseCase?.targetRotation = r
            analysisUseCase?.targetRotation = r
            Log.i(TAG, "display rotation -> $r (preview+analysis retargeted)")
        }
    }

    @Suppress("DEPRECATION")
    private fun currentRotation(): Int = try {
        if (Build.VERSION.SDK_INT >= 30) context.display?.rotation ?: android.view.Surface.ROTATION_90
        else (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation
    } catch (_: Throwable) { android.view.Surface.ROTATION_90 }

    /**
     * Enumerate EVERY camera the OS exposes - on a triple-rear phone that is three rear devices, not
     * just the one CameraX picks by default - and mark which ones CameraX can actually open.
     *
     * Asynchronous because both the CameraManager list and the provider need CameraX initialised.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun availableCameras(onReady: (List<CameraChoice>) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cp = future.get()
                provider = cp
                val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                val bindable = cp.availableCameraInfos
                    .mapNotNull { info -> runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull() }
                    .toSet()
                val ids = try { manager?.cameraIdList ?: emptyArray() } catch (_: Throwable) { emptyArray() }
                val list = ids.mapNotNull { id -> describe(manager, id, bindable.contains(id)) }
                    .sortedWith(compareBy({ !it.backFacing }, { it.focalMm }, { it.id }))
                    .toMutableList()
                // On multi-camera phones the extra rear lenses often sit BEHIND the logical camera: the OS
                // reports them only as physical ids and refuses to open them for a third-party app. List
                // them anyway so the picker shows the real hardware instead of one rear lens.
                val physical = LinkedHashSet<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ids.forEach { id ->
                        runCatching { manager?.getCameraCharacteristics(id)?.physicalCameraIds }
                            .getOrNull()?.let { physical += it }
                    }
                }
                physical.removeAll(ids.toSet())
                physical.sorted().forEach { id -> list += CameraChoice(id, backFacing = true, focalMm = 0f, selectable = false, physicalOnly = true) }
                Log.i(TAG, "cameras: " + list.joinToString { "${it.label}${if (it.selectable) "" else "(仅系统可用)"} " } +
                    "| CameraX binds ${bindable.size}/${ids.size}")
                onReady(list)
            } catch (t: Throwable) {
                Log.w(TAG, "camera enumeration failed", t)
                onReady(emptyList())
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Read one camera's facing / focal length / sensor pixels; null when the OS hides it. */
    private fun describe(manager: CameraManager?, id: String, selectable: Boolean): CameraChoice? = try {
        val c = manager?.getCameraCharacteristics(id) ?: return null
        val facing = c.get(CameraCharacteristics.LENS_FACING)
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val mp = if (pixels != null) Math.round(pixels.width * pixels.height / 1_000_000f) else 0
        CameraChoice(id, facing == CameraCharacteristics.LENS_FACING_BACK, focal, mp, selectable)
    } catch (t: Throwable) {
        Log.w(TAG, "camera $id not readable", t)
        null
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun describe(info: CameraInfo): CameraChoice {
        val camera2 = Camera2CameraInfo.from(info)
        val focal = try {
            camera2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        } catch (_: Throwable) { 0f }
        return CameraChoice(camera2.cameraId, info.lensFacing == CameraSelector.LENS_FACING_BACK, focal)
    }

    /**
     * The AE frame-rate range to request for this camera: the chosen one, or null when the device
     * offers nothing usable (or no rate was asked for).
     */
    /** The camera that will actually be opened: the saved one, else the default back camera, else any. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun resolveCameraId(cameraId: String?, cp: ProcessCameraProvider): String? = cameraId ?: runCatching {
        (cp.availableCameraInfos.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            ?: cp.availableCameraInfos.firstOrNull())
            ?.let { Camera2CameraInfo.from(it).cameraId }
    }.getOrNull()

    /**
     * Which analysis output format this HAL accepts. A legacy automotive HAL lists only YUV/PRIVATE/JPEG
     * at a single fixed size; asking for RGBA there makes the HAL reject the whole session.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun captureFormat(cameraId: String?, cp: ProcessCameraProvider): CaptureFormat? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val id = resolveCameraId(cameraId, cp) ?: return null
        val map = runCatching {
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull() ?: return null
        val rgba = runCatching { map.getOutputSizes(android.graphics.PixelFormat.RGBA_8888)?.size ?: 0 }.getOrDefault(0)
        val yuv = runCatching { map.getOutputSizes(android.graphics.ImageFormat.YUV_420_888)?.size ?: 0 }.getOrDefault(0)
        val chosen = CaptureFormatChooser.choose(rgba, yuv)
        Log.i(TAG, "camera $id supports rgba=${rgba > 0} yuv=${yuv > 0} -> ${chosen ?: "default"}")
        return chosen
    }

    /** The exact output size the HAL accepts for [format]; legacy units support exactly one. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun halSize(cameraId: String?, cp: ProcessCameraProvider, format: CaptureFormat): Size? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val id = resolveCameraId(cameraId, cp) ?: return null
        val map = runCatching {
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull() ?: return null
        val sizes = runCatching {
            map.getOutputSizes(
                if (format == CaptureFormat.YUV) android.graphics.ImageFormat.YUV_420_888
                else android.graphics.PixelFormat.RGBA_8888,
            )
        }.getOrNull() ?: return null
        val landscape = sizes.filter { it.width >= it.height }
        return (landscape.ifEmpty { sizes.toList() }).maxByOrNull { it.width.toLong() * it.height }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun requestFpsRange(cameraId: String?, targetFps: Int, cp: ProcessCameraProvider): IntRange? {
        if (targetFps <= 0) return null
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val id = resolveCameraId(cameraId, cp) ?: return null
        val ranges = runCatching {
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.map { it.lower..it.upper }
        }.getOrNull() ?: return null
        val chosen = CameraFpsRange.choose(ranges, targetFps)
        if (chosen == null) Log.w(TAG, "camera $id exposes no AE fps range; keeping the default rate")
        return chosen
    }

    /** The saved camera, or the default back camera when it is missing / unset. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun selectorFor(cp: ProcessCameraProvider, cameraId: String?): CameraSelector {
        if (cameraId == null) return CameraSelector.DEFAULT_BACK_CAMERA
        val wanted = CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { describe(it).id == cameraId } }
            .build()
        val present = try { wanted.filter(cp.availableCameraInfos).isNotEmpty() } catch (_: Throwable) { false }
        if (!present) {
            Log.w(TAG, "camera $cameraId not available; using the default back camera")
            return CameraSelector.DEFAULT_BACK_CAMERA
        }
        return wanted
    }

    fun start(
        previewView: PreviewView?,
        analyzer: ImageAnalysis.Analyzer,
        analysisTarget: Size = Size(640, 480),
        videoCapture: VideoCapture<Recorder>? = null,
        onReady: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
        onDashcamBound: (Boolean) -> Unit = {},
        cameraId: String? = null,
        /** AE target frame rate to request (0 = leave the camera alone). */
        targetFps: Int = 0,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cp = future.get()
                provider = cp

                val rotation = currentRotation()
                val format = captureFormat(cameraId, cp) ?: CaptureFormat.RGBA
                // Legacy HALs accept one fixed size only: ask for exactly that, for BOTH streams.
                val halTarget = halSize(cameraId, cp, format)
                val analysisSize = halTarget ?: analysisTarget
                Log.i(TAG, "analysis size=$analysisSize (hal=${halTarget ?: "none"}) format=$format")
                val resolution = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(analysisSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build()
                val previewResolution = halTarget?.let {
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(it, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build()
                }
                val preview = Preview.Builder().setTargetRotation(rotation)
                    .apply { if (previewResolution != null) setResolutionSelector(previewResolution) }
                    .build().also { p -> previewView?.let { p.surfaceProvider = it.surfaceProvider } }

                val fpsRange = requestFpsRange(cameraId, targetFps, cp)
                val analysisBuilder = ImageAnalysis.Builder()
                    .setTargetRotation(rotation)
                    .setResolutionSelector(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(
                        if (format == CaptureFormat.YUV) ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888
                        else ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888,
                    )
                Log.i(TAG, "analysis format=$format target=$analysisTarget")
                if (fpsRange != null) {
                    // The camera, not the models, is often the ceiling: ask for a faster AE range so the
                    // pipeline can actually see more than 30 frames per second.
                    Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        android.util.Range(fpsRange.first, fpsRange.last),
                    )
                    Log.i(TAG, "analysis AE fps range=${fpsRange.first}..${fpsRange.last}")
                }
                val analysis = analysisBuilder.build()
                    .also { it.setAnalyzer(analyzerExecutor, analyzer) }
                previewUseCase = preview
                analysisUseCase = analysis
                displayManager?.registerDisplayListener(displayListener, null)

                var selector = selectorFor(cp, cameraId)
                cp.unbindAll()
                var dashcamBound = false
                var previewBound = true

                fun bindUseCases(sel: CameraSelector, withPreview: Boolean, withVideo: Boolean) {
                    val cases = ArrayList<androidx.camera.core.UseCase>(3)
                    if (withPreview) cases += preview
                    cases += analysis
                    if (withVideo && videoCapture != null) cases += videoCapture
                    cp.bindToLifecycle(lifecycleOwner, sel, *cases.toTypedArray())
                }

                /** Preview+analysis(+video), then without video, then analysis alone (legacy car HALs). */
                fun bind(sel: CameraSelector) {
                    dashcamBound = false
                    previewBound = true
                    try {
                        bindUseCases(sel, withPreview = true, withVideo = videoCapture != null)
                        dashcamBound = videoCapture != null
                        Log.i(TAG, "camera bound (preview+analysis${if (dashcamBound) "+dashcam" else ""}); size=$analysisSize")
                    } catch (t: Throwable) {
                        Log.w(TAG, "preview+analysis(+video) bind failed; retrying without video", t)
                        cp.unbindAll()
                        try {
                            bindUseCases(sel, withPreview = true, withVideo = false)
                            Log.i(TAG, "camera bound (preview+analysis); size=$analysisSize")
                        } catch (t2: Throwable) {
                            // Some automotive HALs reject the two-stream combination outright; the pipeline
                            // only needs the analysis stream, so keep it running and say so.
                            Log.w(TAG, "two-stream bind rejected by the HAL; analysis only", t2)
                            cp.unbindAll()
                            bindUseCases(sel, withPreview = false, withVideo = false)
                            previewBound = false
                            Log.i(TAG, "camera bound (analysis only); size=$analysisSize")
                        }
                    }
                }
                try {
                    bind(selector)
                } catch (t: Throwable) {
                    // Auxiliary lenses (macro/depth/aux tele) are listed by the OS but several ROMs refuse
                    // to open them for third-party apps: keep the app running on the main camera instead.
                    if (cameraId == null) throw t
                    Log.w(TAG, "camera $cameraId could not be opened; falling back to the default back camera", t)
                    cp.unbindAll()
                    selector = CameraSelector.DEFAULT_BACK_CAMERA
                    bind(selector)
                }
                Log.i(TAG, "camera bound; id=${cameraId ?: "default"} preview=$previewBound dashcam=$dashcamBound size=$analysisSize")
                onReady()
                onDashcamBound(dashcamBound)
            } catch (t: Throwable) {
                if (targetFps > 0) {
                    // 60 fps + preview + video is more than some HALs will accept: drop the request and retry
                    // once, so the app still runs at the device's default rate.
                    Log.w(TAG, "bind with ${targetFps}fps failed; retrying without the frame-rate request", t)
                    start(previewView, analyzer, analysisTarget, videoCapture, onReady, onError, onDashcamBound, cameraId, 0)
                } else {
                    Log.e(TAG, "camera start failed", t)
                    onError(t)
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        try { displayManager?.unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
        previewUseCase = null
        analysisUseCase = null
        try { provider?.unbindAll() } catch (t: Throwable) { Log.w(TAG, "unbind failed", t) }
    }

    fun shutdown() {
        stop()
        analyzerExecutor.shutdown()
    }

    companion object { private const val TAG = "CameraController" }
}
