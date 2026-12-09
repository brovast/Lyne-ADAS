package com.lyne.adas.l1.diagnostics

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.camera2.CameraDevice
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.DisplayMetrics
import android.util.Size
import com.lyne.adas.l1.BuildConfig
import com.lyne.adas.l1.logging.Log
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Is there even a camera on this head unit?" self-check.
 *
 * A crash log cannot answer that, so this object probes it directly and writes the answer as one
 * plain-text report (or the same facts as JSON): build, screen, Camera2 enumeration, the camera
 * permission, USB descriptors (UVC is interface class 14, or the 239/2/1 interface association
 * wrapper), the vendor /dev/video* nodes, and LiteRT backend availability.
 *
 * Every probe runs inside its own try/catch and writes `unavailable (<exception type>: <message>)` on
 * failure, so one dead API never takes the whole report down. Nothing leaves the device unless the
 * user shares it: [share] hands the text to the system share sheet as EXTRA_TEXT, with no file and
 * no FileProvider, so there is nothing to grant and nothing to clean up.
 */
object DeviceDiagnostics {

    private const val TAG = "DeviceDiagnostics"

    /** Probe /dev/video0 .. /dev/video7: a UVC or vendor V4L2 driver publishes its nodes there. */
    private const val VIDEO_NODES = 8

    /** Long single-line values (fingerprint, USB names) are truncated so the report stays readable. */
    private const val MAX_VALUE = 120

    /** An interface-association (IAD) wrapper carries video inside a composite device: 239/2/1. */
    private const val IAD_SUBCLASS_COMMON = 2
    private const val IAD_PROTOCOL_IAD = 1

    /** Text-report section headings, keyed by the `group.` prefix of every fact. */
    private val TITLES = linkedMapOf(
        "build" to "构建 / 系统",
        "screen" to "屏幕",
        "permission" to "摄像头权限",
        "camera" to "Camera2 枚举",
        "usb" to "USB 设备",
        "node" to "设备节点 /dev/video*",
        "v4l2" to "V4L2 直采探测（首个可打开节点）",
        "backend" to "推理后端（LiteRT）",
        "verdict" to "结论",
    )

    /** The full human-readable report, as shared. */
    fun collect(ctx: Context): String = render(probe(ctx)).also { Log.i(TAG, "report:\n$it") }

    /** The same probe rendered as JSON, for developers who want to diff two head units. */
    fun collectJson(ctx: Context): String = json(probe(ctx))

    /** Opens the system share sheet with the report as plain text. Returns false if the sheet failed. */
    fun share(ctx: Context): Boolean = try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "分享设备自检报告")
            putExtra(Intent.EXTRA_TEXT, collect(ctx))
        }
        ctx.startActivity(Intent.createChooser(intent, "分享设备自检报告").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (t: Throwable) {
        Log.w(TAG, "share failed: ${t.message}", t)
        false
    }

    /**
     * Queries every item once and returns ordered `group.key` facts, so the text renderer, the JSON
     * renderer and the verdict all read the same values.
     */
    private fun probe(ctx: Context): Map<String, String> {
        val f = LinkedHashMap<String, String>()
        f["report.title"] = "Lyne ADAS 设备与摄像头自检报告"
        f["report.time"] = "生成时间: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        f["report.app"] = "应用: " + BuildConfig.APPLICATION_ID + " " + BuildConfig.VERSION_NAME +
            " (" + BuildConfig.VERSION_CODE + ") " + BuildConfig.BUILD_TYPE
        f["report.rule"] = "规则: 每项都真实查询；查不到的写 unavailable 与原因，不猜测。"

        // --- build / system ---
        f["build.manufacturer"] = guard { text(Build.MANUFACTURER) }
        f["build.model"] = guard { text(Build.MODEL) }
        f["build.device"] = guard { text(Build.DEVICE) }
        f["build.sdkInt"] = guard { Build.VERSION.SDK_INT.toString() }
        f["build.release"] = guard { text(Build.VERSION.RELEASE) }
        f["build.abis"] = guard { text(Build.SUPPORTED_ABIS.joinToString(", ")) }
        f["build.display"] = guard { text(Build.DISPLAY) }
        f["build.fingerprint"] = guard { text(Build.FINGERPRINT) }

        // --- screen ---
        f["screen.size"] = guard {
            val dm: DisplayMetrics = ctx.resources.displayMetrics
            dm.widthPixels.toString() + " x " + dm.heightPixels + " px"
        }
        f["screen.density"] = guard {
            val dm: DisplayMetrics = ctx.resources.displayMetrics
            "dpi=" + dm.densityDpi + " density=" + dm.density + " xdpi=" + dm.xdpi + " ydpi=" + dm.ydpi
        }
        f["screen.orientation"] = guard {
            val o: Int = ctx.resources.configuration.orientation
            when (o) {
                Configuration.ORIENTATION_LANDSCAPE -> "landscape（横屏）"
                Configuration.ORIENTATION_PORTRAIT -> "portrait（竖屏）"
                else -> "unknown (" + o + ")"
            }
        }

        // --- camera permission (enumeration does not need it, opening a session does) ---
        val cameraPermission = guard {
            if (ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) "granted"
            else "denied"
        }
        f["permission.camera"] = cameraPermission
        f["permission.note"] = "Camera2 枚举不需要该权限；打开预览/取流才需要。"

        // --- Camera2 enumeration ---
        var cameraCount: Int? = null
        val manager: CameraManager? = try {
            ctx.getSystemService(CameraManager::class.java)
        } catch (t: Throwable) {
            f["camera.service"] = unavailable(t)
            null
        }
        if (manager == null) {
            if (!f.containsKey("camera.service")) {
                f["camera.service"] = "unavailable (CameraManager service is null: no camera hardware registered)"
            }
            f["camera.count"] = unavailableBecause("没有 CameraManager 服务")
        } else {
            val ids: Array<String>? = try {
                manager.cameraIdList
            } catch (t: Throwable) {
                f["camera.error"] = unavailable(t)
                null
            }
            cameraCount = ids?.size
            f["camera.count"] = if (ids == null) unavailableBecause("getCameraIdList() 抛异常，见 camera.error")
            else ids.size.toString()
            f["camera.ids"] = when {
                ids == null -> unavailableBecause("getCameraIdList() 抛异常")
                ids.isEmpty() -> "none"
                else -> ids.joinToString(", ")
            }
            if (ids != null) for (id in ids) {
                cameraDetail(manager, id, f)
                // Real open attempt: enumeration proves the device exists, not that we may use it.
                f["camera.id" + id + ".open"] = cameraOpen(manager, id)
            }
        }

        // --- USB descriptors ---
        var anyUvc = false
        val usb: UsbManager? = try {
            ctx.getSystemService(UsbManager::class.java)
        } catch (t: Throwable) {
            f["usb.service"] = unavailable(t)
            null
        }
        if (usb == null) {
            if (!f.containsKey("usb.service")) f["usb.service"] = unavailableBecause("UsbManager 服务为空（无 USB host 支持）")
            f["usb.count"] = unavailableBecause("没有 UsbManager 服务")
            f["usb.uvc"] = "unavailable (无法枚举 USB)"
        } else {
            val devices: List<UsbDevice>? = try {
                usb.deviceList.values.toList()
            } catch (t: Throwable) {
                f["usb.error"] = unavailable(t)
                null
            }
            f["usb.count"] = if (devices == null) unavailableBecause("UsbManager.deviceList 抛异常")
            else devices.size.toString()
            if (devices == null) {
                f["usb.uvc"] = unavailableBecause("UsbManager.deviceList 抛异常")
            } else {
                for (i in devices.indices) {
                    if (usbDetail(devices[i], i, f)) anyUvc = true
                }
                f["usb.uvc"] = if (anyUvc) "yes（存在 UVC 类接口）" else "no（未见 class 14 / 239-2-1 接口）"
            }
            f["usb.note"] = "枚举描述符不需要 USB 授权；openDevice 才需要用户在系统弹窗里授权。"
        }

        // --- /dev/video* nodes: canRead() is usually false, exists() still proves a driver is there ---
        var presentNodes = 0
        f["node.probe"] = "/dev/video0 .. /dev/video" + (VIDEO_NODES - 1)
        // First node an app can actually open: the only one worth probing natively.
        var v4l2Node: String? = null
        for (i in 0 until VIDEO_NODES) {
            val path = "/dev/video" + i
            val exists = guard { File(path).exists().toString() }
            if (exists == "true") presentNodes++
            f["node.video" + i + ".path"] = path
            f["node.video" + i + ".exists"] = exists
            if (exists == "true") {
                f["node.video" + i + ".readable"] = guard { File(path).canRead().toString() }
                f["node.video" + i + ".length"] = guard { File(path).length().toString() + " B" }
                f["node.video" + i + ".mode"] = nodeMode(path)
                // The decisive test for the vendor V4L2 path: can an app process open() the node at all?
                val open = nodeOpen(path)
                f["node.video" + i + ".open"] = open
                if (v4l2Node == null && open.startsWith("ok")) v4l2Node = path
            }
        }
        f["node.present"] = presentNodes.toString()

        // --- native V4L2 probe: formats, sizes, and exactly one captured frame ---
        val node = v4l2Node
        f["v4l2.node"] = node ?: "none（没有可被应用打开的节点）"
        if (node != null) {
            V4l2Probe.probe(node).lines().forEachIndexed { i, line -> f["v4l2.l" + i] = line }
        }

        // --- inference backend availability ---
        f["backend.arm64"] = guard { if (Build.SUPPORTED_ABIS.any { it.startsWith("arm64") }) "yes" else "no" }
        f["backend.gpuDelegate"] = try {
            val compat = CompatibilityList()
            val supported = try { compat.isDelegateSupportedOnThisDevice } finally { compat.close() }
            if (supported) "supported" else "not supported on this device"
        } catch (t: Throwable) {
            unavailable(t)
        }
        f["backend.nnapiDelegate"] = try {
            NnApiDelegate().close()
            "constructible"
        } catch (t: Throwable) {
            unavailable(t)
        }

        // --- verdict: the rules are hard-coded on purpose, they are the decision this report exists for ---
        // A: Camera2 sees >= 1 camera       -> the standard Camera2 / CameraX stack is usable.
        // B: 0 cameras but UVC on USB       -> the unit hides its cameras from Camera2; capture over UVC.
        // C: 0 cameras, no UVC, nodes exist -> only the vendor V4L2 path; no standard SDK route.
        // D: none of the above              -> this device exposes no camera to apps at all.
        // A failed enumeration (cameraCount == null) is reported as undecidable instead of guessed.
        val count = cameraCount ?: -1
        val openValues = f.filterKeys { it.startsWith("camera.id") && it.endsWith(".open") }.values
        val openOk = openValues.count { it == "ok" }
        val openFailed = openValues.count { it != "ok" && !it.startsWith("timeout") }
        val nodeOpenOk = f.filterKeys { it.startsWith("node.video") && it.endsWith(".open") }.values
            .count { it.startsWith("ok") }
        f["verdict.v4l2"] = if (nodeOpenOk > 0)
            "V4L2: " + nodeOpenOk + " 个 /dev/video 节点可被应用打开 → 直采可行（需 NDK 做 ioctl）"
        else "V4L2: 没有节点能被应用打开 → 直采不可行（权限 / SELinux 拒绝）"
        f["verdict.headline"] = when {
            count < 0 -> "无法判定：Camera2 枚举本身失败，请看 camera.error / camera.service"
            count > 0 && openOk > 0 && anyUvc -> "Camera2 枚举到 " + count + " 个相机且可 open，USB 上同时有 UVC 接口（两条路径都可用）"
            count > 0 && openOk > 0 -> "Camera2 枚举到 " + count + " 个相机且可成功 open：可走标准 Camera2 / CameraX 路径"
            count > 0 && openFailed > 0 -> "Camera2 枚举到 " + count + " 个相机，但 openCamera 全部被拒（厂商 HAL 限制）：标准路径不可用，看 verdict.v4l2"
            anyUvc -> "Camera2 枚举到 0 个相机，但 USB 上存在 UVC 类接口：可走 UVC 采集"
            presentNodes > 0 -> "Camera2 枚举到 0 个相机、USB 无 UVC 接口，但存在 /dev/video* 节点：只有厂商 V4L2 通路"
            else -> "既无 Camera2 相机，也无 UVC 接口与 /dev/video 节点：该设备未向应用暴露摄像头"
        }
        f["verdict.permission"] = if (cameraPermission == "granted") "摄像头权限已授予"
        else "摄像头权限未授予：能枚举相机，但打开预览会被系统拒绝"
        f["verdict.next"] = "把这份报告发给开发者时，请说明机型，以及出现问题时插着的 USB 摄像头型号。"

        return f
    }

    /** Writes one camera's characteristics. A failure lands on its own keys, never rethrown. */
    private fun cameraDetail(manager: CameraManager, id: String, f: LinkedHashMap<String, String>) {
        val c: CameraCharacteristics = try {
            manager.getCameraCharacteristics(id)
        } catch (t: Throwable) {
            f["camera." + id + ".error"] = unavailable(t)
            return
        }
        f["camera." + id + ".lensFacing"] = guard {
            val facing: Int? = c.get(CameraCharacteristics.LENS_FACING)
            when (facing) {
                null -> unavailableBecause("无 LENS_FACING 键")
                CameraMetadata.LENS_FACING_BACK -> "BACK"
                CameraMetadata.LENS_FACING_FRONT -> "FRONT"
                CameraMetadata.LENS_FACING_EXTERNAL -> "EXTERNAL"
                else -> "unknown (" + facing + ")"
            }
        }
        f["camera." + id + ".sensorPixelArray"] = guard {
            val size: Size? = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            if (size == null) unavailableBecause("无 SENSOR_INFO_PIXEL_ARRAY_SIZE 键")
            else size.width.toString() + " x " + size.height
        }
        f["camera." + id + ".sensorActiveArray"] = guard {
            val rect: Rect? = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            if (rect == null) unavailableBecause("无 SENSOR_INFO_ACTIVE_ARRAY_SIZE 键")
            else rect.width().toString() + " x " + rect.height() + " (left=" + rect.left + " top=" + rect.top + ")"
        }
        f["camera." + id + ".focalLengths"] = guard {
            val focal: FloatArray? = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            if (focal == null || focal.isEmpty()) unavailableBecause("无 LENS_INFO_AVAILABLE_FOCAL_LENGTHS 键")
            else focal.joinToString(", ") { v -> String.format(Locale.US, "%.2f mm", v) }
        }
        f["camera." + id + ".hardwareLevel"] = guard {
            val level: Int? = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            when (level) {
                null -> unavailableBecause("无 INFO_SUPPORTED_HARDWARE_LEVEL 键")
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                else -> "unknown (" + level + ")"
            }
        }
    }

    /** Writes one USB device plus its interfaces. Returns true when any interface looks like UVC. */
    private fun usbDetail(d: UsbDevice, index: Int, f: LinkedHashMap<String, String>): Boolean {
        val prefix = "usb." + index + "."
        f[prefix + "name"] = guard { d.deviceName ?: unavailableBecause("无设备名") }
        f[prefix + "vendorProduct"] = guard {
            "vendorId=0x" + Integer.toHexString(d.vendorId).uppercase(Locale.US) + " (" + d.vendorId + ")" +
                " productId=0x" + Integer.toHexString(d.productId).uppercase(Locale.US) + " (" + d.productId + ")"
        }
        f[prefix + "class"] = guard {
            "deviceClass=" + d.deviceClass + " (0x" + Integer.toHexString(d.deviceClass).uppercase(Locale.US) + ")" +
                " deviceSubclass=" + d.deviceSubclass + " deviceProtocol=" + d.deviceProtocol
        }
        val count = guard { d.interfaceCount.toString() }
        f[prefix + "interfaces"] = count
        val interfaces = count.toIntOrNull() ?: 0
        var uvc = false
        for (j in 0 until interfaces) {
            val face: UsbInterface? = try {
                d.getInterface(j)
            } catch (t: Throwable) {
                null
            }
            val key = prefix + "interface." + j
            if (face == null) {
                f[key] = unavailableBecause("getInterface(" + j + ") 抛异常或为空")
                continue
            }
            val clsText = guard { face.interfaceClass.toString() }
            val subText = guard { face.interfaceSubclass.toString() }
            val protoText = guard { face.interfaceProtocol.toString() }
            val video = isVideoInterface(clsText.toIntOrNull(), subText.toIntOrNull(), protoText.toIntOrNull())
            if (video) uvc = true
            f[key] = "class=" + clsText + " (" + className(clsText.toIntOrNull()) + ") subclass=" + subText +
                " protocol=" + protoText + (if (video) " -> UVC" else "")
        }
        f[prefix + "uvc"] = if (uvc) "yes" else "no"
        return uvc
    }

    /** UVC is interface class 14 (USB_CLASS_VIDEO), or the 239/2/1 interface association wrapper. */
    private fun isVideoInterface(cls: Int?, sub: Int?, proto: Int?): Boolean {
        if (cls == UsbConstants.USB_CLASS_VIDEO) return true
        return cls == UsbConstants.USB_CLASS_MISC && sub == IAD_SUBCLASS_COMMON && proto == IAD_PROTOCOL_IAD
    }

    /**
     * A real open() on a V4L2 node. This is what decides whether direct V4L2 capture is possible:
     * a permission or SELinux refusal shows up here as an errno, long before any ioctl matters.
     */
    private fun nodeOpen(path: String): String = try {
        val fd = Os.open(path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK, 0)
        try { Os.close(fd) } catch (_: Throwable) {}
        "ok (O_RDWR)"
    } catch (rw: ErrnoException) {
        // Capture only needs read access, so try the weaker mode before calling it denied.
        try {
            val fd = Os.open(path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK, 0)
            try { Os.close(fd) } catch (_: Throwable) {}
            "ok (O_RDONLY only; O_RDWR -> ${errnoText(rw)})"
        } catch (ro: ErrnoException) {
            "denied (${errnoText(rw)} / readonly ${errnoText(ro)})"
        }
    } catch (t: Throwable) {
        unavailable(t)
    }

    private fun errnoText(e: ErrnoException): String =
        "errno=${e.errno} " + runCatching { OsConstants.errnoName(e.errno) }.getOrDefault("?")

    /**
     * Tries a real openCamera(). Some automotive HALs list devices in Camera2 and then refuse every
     * third-party open with BAD_VALUE - the enumeration alone cannot tell you that, this can.
     */
    private fun cameraOpen(manager: CameraManager, id: String): String {
        val thread = HandlerThread("lyne-camera-probe").apply { start() }
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("timeout (2 s 内无回调)")
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    result.set("ok")
                    runCatching { camera.close() }
                    latch.countDown()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    result.set("disconnected")
                    runCatching { camera.close() }
                    latch.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    result.set("onError($error)")
                    runCatching { camera.close() }
                    latch.countDown()
                }
            }, Handler(thread.looper))
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        } catch (t: Throwable) {
            // CameraAccessException / ServiceSpecificException: the message carries the HAL's reason.
            result.set(t.javaClass.simpleName + ": " + (t.message ?: ""))
        } finally {
            runCatching { thread.quitSafely() }
        }
        return result.get()
    }

    /** Octal permission bits from Os.stat, or `exists-only (...)` when the platform denies the syscall. */
    private fun nodeMode(path: String): String = try {
        val st: StructStat = Os.stat(path)
        "0" + Integer.toOctalString(st.st_mode and 0x1FF) + " uid=" + st.st_uid + " gid=" + st.st_gid
    } catch (t: Throwable) {
        "exists-only (" + t.javaClass.simpleName + ")"
    }

    private fun className(cls: Int?): String = when (cls) {
        0 -> "PER_INTERFACE"   // UsbConstants.USB_CLASS_PER_INTERFACE
        1 -> "AUDIO"           // UsbConstants.USB_CLASS_AUDIO
        3 -> "HID"             // UsbConstants.USB_CLASS_HID
        UsbConstants.USB_CLASS_VIDEO -> "VIDEO"
        UsbConstants.USB_CLASS_MISC -> "MISC"
        UsbConstants.USB_CLASS_WIRELESS_CONTROLLER -> "WIRELESS_CONTROLLER"
        else -> "other"
    }

    /** Runs one probe: a failure becomes report text, never an exception that ends the report. */
    private fun guard(block: () -> String): String = try {
        block()
    } catch (t: Throwable) {
        unavailable(t)
    }

    private fun unavailable(t: Throwable): String =
        "unavailable (" + t.javaClass.simpleName + ": " + (t.message ?: "no message").take(MAX_VALUE) + ")"

    private fun unavailableBecause(why: String): String = "unavailable (" + why + ")"

    /** A present-but-empty build value is as unusable as a missing one; long values are truncated. */
    private fun text(value: String?): String =
        if (value.isNullOrBlank()) unavailableBecause("系统没有提供该值") else value.take(MAX_VALUE)

    /** Text report: one heading per group, then `key: value` rows in probe order. */
    private fun render(facts: Map<String, String>): String = buildString {
        var group = ""
        for ((key, value) in facts) {
            val head = key.substringBefore(".")
            if (head != group) {
                group = head
                val title = TITLES[group]
                if (title != null) {
                    if (isNotEmpty()) append("\n")
                    append("== ").append(title).append(" ==\n")
                }
            }
            if (group == "report") {
                append(value).append("\n")
            } else {
                append("  ").append(key.substringAfter(".").replace(".", " · ")).append(": ").append(value).append("\n")
            }
        }
    }

    /** JSON report: the same facts as one flat "group.key" object. */
    private fun json(facts: Map<String, String>): String = buildString {
        append("{\n")
        var first = true
        for ((key, value) in facts) {
            if (!first) append(",\n")
            first = false
            append("  \"").append(jsonEscape(key)).append("\": \"").append(jsonEscape(value)).append("\"")
        }
        append("\n}")
    }

    private fun jsonEscape(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
            }
        }
    }
}
