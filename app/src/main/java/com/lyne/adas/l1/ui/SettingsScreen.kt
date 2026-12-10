package com.lyne.adas.l1.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyne.adas.l1.BuildConfig
import com.lyne.adas.l1.config.AdasConfig
import com.lyne.adas.l1.config.DayNightMode
import com.lyne.adas.l1.config.BackendChoice
import com.lyne.adas.l1.config.ConstellationPref
import com.lyne.adas.l1.config.DeviceTier
import com.lyne.adas.l1.config.LaneGrid
import com.lyne.adas.l1.config.LocationSource
import com.lyne.adas.l1.config.SafetyDisclaimer
import com.lyne.adas.l1.config.SensitivityPreset
import com.lyne.adas.l1.config.SmoothingPreset
import com.lyne.adas.l1.inference.LiteRtEngine
import com.lyne.adas.l1.logging.CrashReporter
import com.lyne.adas.l1.pipeline.AdasUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: AdasUiState,
    config: AdasConfig,
    onApplyConfig: (AdasConfig) -> Unit,
    onSetSensitivity: (SensitivityPreset) -> Unit,
    onSetTier: (DeviceTier?) -> Unit,
    onSetDayNight: (DayNightMode) -> Unit,
    onTogglePerf: () -> Unit,
    onToggleKeepScreenOn: () -> Unit,
    onShareAccuracyLog: () -> Unit,
    onClose: () -> Unit,
    onSetLocationSource: (LocationSource) -> Unit = {},
    onSetConstellation: (ConstellationPref) -> Unit = {},
    onSetCamera: (String?) -> Unit = {},
    onSetBackend: (BackendChoice) -> Unit = {},
    onOpenCalibration: () -> Unit = {},
    onOpenClips: () -> Unit = {},
    /** Home-screen (launcher) role: offered as a home app, and holding it right now. */
    launcherOffered: Boolean = false,
    launcherIsHome: Boolean = false,
    onSetLauncher: (Boolean) -> Unit = {},
    onOpenHomeAppSettings: () -> Unit = {},
    /** Extra cards supplied by the host (e.g. the car Bluetooth reminder). */
    extraCards: @Composable () -> Unit = {},
) {
    val p = palette()
    var showDev by rememberSaveable { mutableStateOf(false) }
    var showSafety by rememberSaveable { mutableStateOf(false) }

    LyneScaffold("设置", onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {

            SectionLabel("预警")
            SurfaceCard {
                ListRow("灵敏度", state.sensitivity.blurb(), Icons.Filled.Tune)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SensitivityPreset.entries.forEach { s -> Chip(s.label(), state.sensitivity == s) { onSetSensitivity(s) } }
                }
                RowDivider()
                SwitchRow("语音播报", "播放简短提示，例如“刹车”与“行人”", config.voiceAlerts, Icons.AutoMirrored.Filled.VolumeUp) {
                    onApplyConfig(config.copy(voiceAlerts = it))
                }
            }

            SectionLabel("显示")
            SurfaceCard {
                ListRow("主题", "自动：跟随车外光线", Icons.Filled.DarkMode)
                SwitchRow(
                    "运行时保持屏幕常亮",
                    "驾驶界面显示期间不自动熄屏；关闭后按系统休眠时间熄屏",
                    state.keepScreenOn, Icons.Filled.LightMode,
                ) { onToggleKeepScreenOn() }
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DayNightMode.entries.forEach { m -> Chip(m.label(), state.dayNightMode == m) { onSetDayNight(m) } }
                }
                RowDivider()
                ListRow("车道线平滑", config.laneLineSmoothing.blurb, Icons.Filled.Tune)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmoothingPreset.entries.forEach { s ->
                        Chip(s.label, config.laneLineSmoothing == s) { onApplyConfig(config.copy(laneLineSmoothing = s)) }
                    }
                }
                RowDivider()
                ListRow("引导线平滑", config.guideSmoothing.blurb, Icons.Filled.Speed)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmoothingPreset.entries.forEach { s ->
                        Chip(s.label, config.guideSmoothing == s) { onApplyConfig(config.copy(guideSmoothing = s)) }
                    }
                }
                RowDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    SliderRow("引导线宽度", config.guideHalfLane, 0.12f, 0.5f) {
                        onApplyConfig(config.copy(guideHalfLane = it))
                    }
                    Text(
                        "未跟踪到车道线时，绿色引导线按这个半车道宽参数化绘制（透视收敛到消失点）。" +
                            "支架越低、视场越宽，画面底部的车道看起来越宽，可在这里对齐实际车道。",
                        color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    )
                }
                RowDivider()
                ListRow("车道线检测频率", laneEveryBlurb(config.laneLineEveryNth), Icons.Filled.Memory)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(1, 2, 3).forEach { n ->
                        Chip(if (n == 1) "每帧" else "每 $n 帧", config.laneLineEveryNth == n) {
                            onApplyConfig(config.copy(laneLineEveryNth = n))
                        }
                    }
                }
                RowDivider()
                ListRow("车道线精细度", config.laneGrid.blurb, Icons.Filled.Straighten)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LaneGrid.entries.forEach { g ->
                        Chip(g.label, config.laneGrid == g) { onApplyConfig(config.copy(laneGrid = g)) }
                    }
                }
                RowDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    SliderRow("锁线保持（ms）", config.laneHoldMs.toFloat(), 150f, 500f, format = "%.0f") {
                        onApplyConfig(config.copy(laneHoldMs = it.toInt()))
                    }
                    Text(
                        "车道线被前车、阴影或虚线空隙打断时，在这个时长内沿用上一次的位置，而不是立刻消失。",
                        color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    )
                }
                RowDivider()
                SwitchRow(
                    "缺失侧补全",
                    "只测到一侧时，按记忆车道宽补画另一侧；补出来的线是虚化的，也不参与车道偏离判定",
                    config.laneSynthesizeMissing, Icons.Filled.Tune,
                ) { onApplyConfig(config.copy(laneSynthesizeMissing = it)) }
                Text(
                    "以上车道线选项对所有设备档位生效。平滑只作用于画面：车道偏离与碰撞预警始终用检测器的原始测量，不会被滞后。",
                    color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                )
                Text(
                    "S 档不限速时画面跳动最明显，把上面几项调稳即可；想看真实抖动就把平滑选“关”。",
                    color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                )
            }

            SectionLabel("顶部仪表")
            SurfaceCard {
                SwitchRow(
                    "指南针刻度",
                    "屏幕顶部显示朝向刻度带：方向取手机罗盘，指向摄像头（也就是车头）方向",
                    config.compassEnabled, Icons.Filled.GpsFixed,
                ) { onApplyConfig(config.copy(compassEnabled = it)) }
                RowDivider()
                SwitchRow(
                    "海拔与气压",
                    "指南针下方显示气压高度与大气压；没有气压计的手机会自动不显示",
                    config.environmentEnabled, Icons.Filled.Speed,
                ) { onApplyConfig(config.copy(environmentEnabled = it)) }
                RowDivider()
                SwitchRow(
                    "坡度",
                    "显示道路坡度，上坡为正；由 IMU 俯仰变化估算，持续很久的长坡会逐渐归零",
                    config.slopeEnabled, Icons.Filled.Straighten,
                ) { onApplyConfig(config.copy(slopeEnabled = it)) }
            }

            SectionLabel("主屏幕")
            SurfaceCard {
                SwitchRow(
                    "把 Lyne 设为主屏幕",
                    when {
                        launcherIsHome -> "正在作为主屏幕：按 Home 键直接回到行车界面"
                        launcherOffered -> "已开启，但还不是默认主屏幕：可在系统页面里选择 Lyne"
                        else -> "开启后按系统提示设为默认主屏幕，从任何应用按 Home 都回到行车界面"
                    },
                    launcherOffered, Icons.Filled.Home,
                ) { onSetLauncher(it) }
                RowDivider()
                ListRow(
                    "系统主屏幕设置",
                    if (launcherIsHome) "当前由 Lyne 担任；可在这里改回系统启动器" else "打开系统的主屏幕设置",
                    Icons.Filled.Settings, onClick = onOpenHomeAppSettings,
                ) { Chevron() }
                Text(
                    "关掉上面的开关会立即把主屏幕交还给系统启动器。车机或固定车载使用时建议保持开启，免得按 Home 回到空白桌面。",
                    color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                )
            }

            SectionLabel("定位")
            SurfaceCard {
                var showGnss by remember { mutableStateOf(false) }
                ListRow(
                    "GPS 搜星状态",
                    "${state.gnss.healthLabel} · 已定位 ${state.gnss.satsUsed}/${state.gnss.satsInView} 颗 · ${state.gnss.source.ifEmpty { "未启动" }}",
                    Icons.Filled.GpsFixed,
                    iconTint = when (state.gnss.health) {
                        com.lyne.adas.l1.sensors.GnssHealth.FIX -> p.ok
                        com.lyne.adas.l1.sensors.GnssHealth.SEARCHING -> p.caution
                        com.lyne.adas.l1.sensors.GnssHealth.NO_SOURCE -> p.critical
                    },
                    onClick = { showGnss = true },
                ) { Chevron() }
                if (showGnss) GnssPanel(state.gnss) { showGnss = false }
                RowDivider()
                ListRow("定位来源", state.locationSource.blurb, Icons.Filled.MyLocation)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LocationSource.entries.forEach { s -> Chip(s.label, state.locationSource == s) { onSetLocationSource(s) } }
                }
                RowDivider()
                ListRow("星座", state.constellation.blurb, Icons.Filled.SatelliteAlt)
                FlowRow(
                    Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConstellationPref.entries.forEach { c -> Chip(c.label, state.constellation == c) { onSetConstellation(c) } }
                }
                Text(
                    "Android 不开放按星座开关硬件接收，北斗始终参与定位；这里决定搜星面板与“已定位”判定的统计口径。",
                    color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                )
            }

            SectionLabel("摄像头")
            SurfaceCard {
                // Only worth showing when the phone really has more than one camera: on a single-camera
                // device the extra row is noise, and the default back camera is already the right answer.
                if (state.cameras.size > 1) {
                    val selectable = state.cameras.filter { it.selectable }
                    val locked = state.cameras.filter { !it.selectable }
                    val current = state.cameras.firstOrNull { it.id == state.cameraId }?.label ?: "自动（后置主摄）"
                    ListRow("摄像头", current, Icons.Filled.PhotoCamera)
                    // Every camera the OS exposes is listed; the ones CameraX cannot open are named so the
                    // driver sees the whole hardware instead of wondering why only one rear lens exists.
                    Text(
                        "本机共 ${state.cameras.size} 颗摄像头（可选 ${selectable.size} 颗）",
                        color = p.textDim, fontSize = 11.sp,
                        modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 6.dp),
                    )
                    FlowRow(
                        Modifier.padding(start = 66.dp, end = 16.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Chip("自动", state.cameraId == null) { onSetCamera(null) }
                        selectable.forEach { c -> Chip(c.label, state.cameraId == c.id) { onSetCamera(c.id) } }
                    }
                    if (locked.isNotEmpty()) {
                        Text(
                            "系统未开放给第三方应用：" + locked.joinToString("、") { it.label },
                            color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 6.dp),
                        )
                    }
                    Text(
                        "主摄视场最标准，超广角能拍到更多车道但距离会偏大；换摄像头会重新标定。",
                        color = p.textDim, fontSize = 11.sp, lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp),
                    )
                    RowDivider()
                }
                ListRow(
                    "标定", if (state.calibrated) "支架、摄像头高度与精度检查" else "尚未设置：选择车型以获得准确的测距",
                    Icons.Filled.Straighten, iconTint = if (state.calibrated) p.accent else p.caution, onClick = onOpenCalibration,
                ) { Chevron() }
                RowDivider()
                SwitchRow("事件录像", "每次严重预警前后保存一段录像", config.dashcamEnabled, Icons.Filled.Videocam) {
                    onApplyConfig(config.copy(dashcamEnabled = it))
                }
                RowDivider()
                ListRow("已存片段", "播放或分享录像片段", Icons.Filled.Movie, onClick = onOpenClips) { Chevron() }
            }

            extraCards()

            SectionLabel("关于")
            SurfaceCard {
                ListRow("安全信息", "Lyne 只预警，从不控制车辆", Icons.Filled.Shield, onClick = { showSafety = !showSafety }) {
                    Icon(if (showSafety) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = p.textDim)
                }
                AnimatedVisibility(showSafety) {
                    Column(Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SafetyDisclaimer.POINTS.forEach { Text("•  $it", color = p.textDim, fontSize = 13.sp, lineHeight = 18.sp) }
                    }
                }
                RowDivider()
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                ListRow("隐私政策", "全部在本机运行：无需账号，也不上传数据。", Icons.Filled.Lock,
                    onClick = { runCatching { uri.openUri(PRIVACY_URL) } }) { Chevron() }
                RowDivider()
                ListRow("版本", "Lyne ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Icons.Filled.Info)
            }

            SectionLabel("高级")
            SurfaceCard {
                ListRow("开发者选项", "诊断、日志、台架测试与阈值", Icons.Filled.Code, onClick = { showDev = !showDev }) {
                    Icon(if (showDev) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = p.textDim)
                }
                AnimatedVisibility(showDev) { DeveloperOptions(state, config, onApplyConfig, onSetTier, onTogglePerf, onShareAccuracyLog, onSetBackend) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeveloperOptions(
    state: AdasUiState,
    config: AdasConfig,
    onApplyConfig: (AdasConfig) -> Unit,
    onSetTier: (DeviceTier?) -> Unit,
    onTogglePerf: () -> Unit,
    onShareAccuracyLog: () -> Unit,
    onSetBackend: (BackendChoice) -> Unit = {},
) {
    val p = palette()
    val ctx = LocalContext.current
    Column {
        RowDivider()
        SwitchRow("性能浮层", "在行车页面显示 FPS、延迟、内存与温控状态", state.showPerf, Icons.Filled.Speed) { onTogglePerf() }
        RowDivider()
        SwitchRow(
            "视频测试模式",
            "用于把手机对准屏幕上的行车视频：按固定速度处理，并冻结自动标定",
            config.videoTestMode, Icons.Filled.Movie,
        ) { onApplyConfig(config.copy(videoTestMode = it)) }
        if (config.videoTestMode) {
            FlowRow(Modifier.padding(start = 66.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 50, 80, 110).forEach { k -> Chip("$k km/h", config.videoTestSpeedKph == k) { onApplyConfig(config.copy(videoTestSpeedKph = k)) } }
            }
        }
        RowDivider()
        SwitchRow("精度日志（CSV）", "逐帧的前车距离、不确定度、碰撞时间与车速", config.accuracyLog, Icons.Filled.BugReport) {
            onApplyConfig(config.copy(accuracyLog = it))
        }
        if (config.accuracyLog) Column(Modifier.padding(start = 66.dp, bottom = 12.dp)) {
            LyneButton("分享最新 CSV", onShareAccuracyLog, style = ButtonStyle.TONAL)
        }
        RowDivider()
        SwitchRow("事件附记（JSONL）", "每条预警一行，可在行程页面导出", config.emitRovixSidecar, Icons.Filled.Code) {
            onApplyConfig(config.copy(emitRovixSidecar = it))
        }
        RowDivider()
        SwitchRow("合成演示", "动态测试车辆、车道与标志，便于在室内验证显示效果", config.debugInjectSynthetic, Icons.Filled.Movie) {
            onApplyConfig(config.copy(debugInjectSynthetic = it))
        }
        val crashes = remember { CrashReporter.list(ctx).size }
        if (crashes > 0) {
            RowDivider()
            ListRow("崩溃报告", "本机已保存 $crashes 份", Icons.Filled.BugReport, iconTint = p.caution, onClick = { CrashReporter.share(ctx) }) {
                Text("分享", color = p.accent, fontWeight = FontWeight.SemiBold)
            }
        }
        RowDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("阈值", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            SliderRow("碰撞提醒（TTC s）", config.ttcCautionSec, 1.5f, 4f) { onApplyConfig(config.copy(ttcCautionSec = it)) }
            SliderRow("碰撞紧急（TTC s）", config.ttcCriticalSec, 0.8f, 2.5f) { onApplyConfig(config.copy(ttcCriticalSec = it)) }
            SliderRow("跟车过近预警（车距 s）", config.headwayWarnSec, 0.5f, 2.5f) { onApplyConfig(config.copy(headwayWarnSec = it)) }
            SliderRow("检测置信度", config.objectScoreThreshold, 0.25f, 0.7f) { onApplyConfig(config.copy(objectScoreThreshold = it)) }
            Spacer(Modifier.height(8.dp))
            Text("设备档位（重建推理管线）", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("自动", false) { onSetTier(null) }
                DeviceTier.entries.forEach { t -> Chip(t.label, state.tier == t) { onSetTier(t) } }
            }
            Text(state.probeSummary, color = p.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
            Text("推理后端", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            val current = state.perf?.backend?.name
            val wanted = when (state.backendChoice) {
                BackendChoice.AUTO -> null
                BackendChoice.GPU -> "GPU"
                BackendChoice.NNAPI -> "NNAPI"
                BackendChoice.CPU -> "XNNPACK_CPU"
            }
            Text(
                when {
                    wanted == null -> "当前 ${current ?: "-"}（实测选出）"
                    current == null -> "已选择 ${state.backendChoice.label}（等待首个模型加载）"
                    current == wanted -> "当前 $current（已按上面选项固定）"
                    // The forced backend is not what is running: say so instead of pretending it worked.
                    else -> "已选择 ${state.backendChoice.label}，但本机回退到了 $current"
                },
                color = if (wanted != null && current != null && current != wanted) p.caution else p.textDim,
                fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BackendChoice.entries.forEach { b -> Chip(b.label, state.backendChoice == b) { onSetBackend(b) } }
            }
            Text(state.backendChoice.blurb, color = p.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            // Why the engine ended on its backend: which candidates were unavailable or slower.
            val decision = LiteRtEngine.decisionSummary
            if (decision.isNotEmpty()) {
                Text("上次实测：$decision", color = p.textDim, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = palette().textDim)

private fun SensitivityPreset.label() = when (this) {
    SensitivityPreset.CALM -> "安静"; SensitivityPreset.NORMAL -> "标准"; SensitivityPreset.AGGRESSIVE -> "警觉"
}

private fun SensitivityPreset.blurb() = when (this) {
    SensitivityPreset.CALM -> "误报最少：需要更多证据才播报"
    SensitivityPreset.NORMAL -> "日常驾驶的均衡节奏"
    SensitivityPreset.AGGRESSIVE -> "对较弱的证据也会响应：提示音会更频繁"
}

private fun laneEveryBlurb(n: Int) = when (n) {
    1 -> "每帧：最跟手，占用的算力也最多"
    2 -> "每 2 帧：省一份算力，画面仍然连续"
    else -> "每 $n 帧：最省电，测量比画面落后约 ${n * 16} ms"
}

private fun DayNightMode.label() = when (this) {
    DayNightMode.AUTO -> "自动"; DayNightMode.DAY -> "白天"; DayNightMode.NIGHT -> "夜间"
}

/** Section card with a title, for host-supplied cards (e.g. the car reminder). */
@Composable
fun Card(title: String, content: @Composable () -> Unit) {
    SectionLabel(title)
    SurfaceCard { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
}

@Composable
fun SwitchRow(label: String, hint: String?, value: Boolean, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    val p = palette()
    ListRow(label, hint, icon, onClick = { onChange(!value) }) {
        Switch(
            checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = p.accent, checkedThumbColor = p.background,
                uncheckedTrackColor = p.surfaceAlt, uncheckedThumbColor = p.textDim, uncheckedBorderColor = p.line,
            ),
        )
    }
}

@Composable
fun SwitchRow(label: String, hint: String?, value: Boolean, onChange: (Boolean) -> Unit) = SwitchRow(label, hint, value, null, onChange)

@Composable
fun SliderRow(label: String, value: Float, min: Float, max: Float, format: String = "%.2f", onCommit: (Float) -> Unit) {
    val p = palette()
    var live by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = p.textDim, fontSize = 13.sp)
            Text(format.format(live), color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = live, onValueChange = { live = it }, valueRange = min..max,
            onValueChangeFinished = { onCommit(live) },
            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.surfaceAlt),
        )
    }
}

private const val PRIVACY_URL = "https://sherin-sef-ai.github.io/Lyne-ADAS/privacy.html"
