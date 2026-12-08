package com.lyne.adas.l1.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyne.adas.l1.calibration.VehiclePreset
import com.lyne.adas.l1.pipeline.AdasUiState
import kotlin.math.abs

/**
 * Guided calibration. Monocular range needs three numbers: where the horizon is (mount pitch/roll,
 * measured live from the gravity sensor), how high the camera sits above the road (vehicle preset or
 * slider; refined automatically from traffic), and the camera field of view (read from the device).
 * An optional known-gap fine-tune and the auto-calibration controls finish the flow.
 */
@Composable
fun CalibrationScreen(
    state: AdasUiState,
    onSetFov: (Float?) -> Unit,
    onSetScale: (Float) -> Unit,
    onSetHeight: (Float, VehiclePreset?) -> Unit,
    onSetAutoCal: (Boolean) -> Unit,
    onResetAutoCal: () -> Unit,
    onStartRangeCheck: (Float) -> Unit,
    onShareAccuracy: () -> Unit,
    onClose: () -> Unit,
) {
    val p = palette()
    val intr = state.intrinsics
    var step by remember { mutableIntStateOf(0) }
    val last = 4

    Column(Modifier.fillMaxSize().background(p.background).padding(horizontal = 20.dp, vertical = 14.dp)) {
        ScreenHeader("标定  ${step + 1}/${last + 1}", onClose)
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (step) {
                0 -> {
                    StepTitle("固定手机")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        LevelBubble(state.mountPitchDeg, state.mountRollDeg)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val pitch = state.mountPitchDeg
                            val roll = state.mountRollDeg
                            Reading("俯仰（向下）", pitch?.let { "%.1f°".format(it) } ?: "--", pitch != null && pitch in -2f..12f)
                            Reading("横滚", "%.1f°".format(roll), abs(roll) < 3f)
                            Text(
                                "横屏放置，后置镜头不被遮挡，牢牢固定在挡风玻璃上沿中间位置。" +
                                    "略微向下对准，让路面占据画面下半部分。Lyne 会从重力" +
                                    "传感器测量俯仰与横滚并自动补偿；横滚越接近水平，精度越高。",
                                color = p.textDim, fontSize = 13.sp,
                            )
                        }
                    }
                }
                1 -> {
                    StepTitle("摄像头高度")
                    Text("地面平面测距依赖摄像头离地高度。先选择车型；若已知支架的精确高度，可再微调。", color = p.textDim, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        VehiclePreset.entries.forEach { v -> Chip(v.label, state.vehiclePreset == v) { onSetHeight(v.cameraHeightM, v) } }
                    }
                    SliderRow("支架高度（m）", state.cameraHeightM, 0.8f, 3.0f) { onSetHeight(it, null) }
                    Text("随后自动标定会用车流不断修正（当前 ×${"%.2f".format(state.fusion?.heightScale ?: 1f)}）。", color = p.textDim, fontSize = 12.sp)
                }
                2 -> {
                    StepTitle("视场角")
                    Text("来源：${if (intr.fromDevice) "摄像头硬件（有效像素阵列）" else "默认值；你的手机没有上报"}", color = p.textDim, fontSize = 12.sp)
                    Text("${"%.1f".format(intr.horizontalFovDeg)}°", color = p.text, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Chip("–1°", false) { onSetFov(intr.horizontalFovDeg - 1f) }
                        Chip("+1°", false) { onSetFov(intr.horizontalFovDeg + 1f) }
                        Chip("重置", false) { onSetFov(null) }
                    }
                    Text("仅当主摄使用广角或变焦镜头时才需要改动这一项。", color = p.textDim, fontSize = 12.sp)
                }
                3 -> RangeCheckStep(state, onStartRangeCheck, onSetScale, onShareAccuracy)
                else -> {
                    StepTitle("自动标定")
                    SwitchRow(
                        "车流学习",
                        "在许多普通车辆上比对地面平面测距与尺寸测距，逐步修正摄像头高度。全程在本机运行。",
                        state.autoCalEnabled, onSetAutoCal,
                    )
                    val conf = state.fusion?.autoCalConfidence ?: 0f
                    Text("进度：${(conf * 100).toInt()}%   高度 ×${"%.2f".format(state.fusion?.heightScale ?: 1f)}", color = p.text, fontSize = 14.sp)
                    PillButton("重置学习数据", p.caution, onResetAutoCal)
                    Text("距离是带 ± 不确定度的估计值。置信度低的估计不会触发硬预警。", color = p.textDim, fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (step > 0) PillButton("上一步", p.textDim) { step-- } else Spacer(Modifier.width(1.dp))
            if (step < last) PillButton("下一步", p.accent) { step++ } else PillButton("完成", p.accent, onClose)
        }
    }
}

@Composable
private fun StepTitle(t: String) {
    Text(t, color = palette().text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Reading(label: String, value: String, ok: Boolean) {
    val p = palette()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = p.textDim, fontSize = 13.sp)
        Text(value, color = if (ok) p.ok else p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Spirit-level style indicator: bubble offset by roll (x) and pitch (y). Green when level enough. */
@Composable
private fun LevelBubble(pitchDeg: Float?, rollDeg: Float) {
    val p = palette()
    val ok = pitchDeg != null && pitchDeg in -2f..12f && abs(rollDeg) < 3f
    Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(130.dp)) {
            val r = size.minDimension / 2f
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(p.surfaceAlt, r)
            drawCircle(p.line, r * 0.35f, c, style = Stroke(2f * density))
            drawLine(p.line, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1.5f * density)
            drawLine(p.line, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1.5f * density)
            // target: ~5 deg down sits at centre
            val bx = (rollDeg / 10f).coerceIn(-1f, 1f) * r * 0.8f
            val by = (((pitchDeg ?: 5f) - 5f) / 10f).coerceIn(-1f, 1f) * r * 0.8f
            drawCircle(if (ok) p.ok else p.caution, r * 0.16f, Offset(c.x + bx, c.y + by))
        }
    }
}

/**
 * Parked accuracy test: measure the gap to a parked car (rear bumper to the PHONE, not your bumper),
 * pick it, record 5 s. Repeat at several gaps; results are listed and saved to rangecheck.csv.
 */
@Composable
private fun RangeCheckStep(
    state: AdasUiState,
    onStart: (Float) -> Unit,
    onSetScale: (Float) -> Unit,
    onShare: () -> Unit,
) {
    val p = palette()
    val rc = state.rangeCheck
    var trueM by remember { mutableFloatStateOf(10f) }
    StepTitle("静止测距校验")
    Text(
        "把车停在目标车后方，量出从对方后保险杠到手机的距离（卷尺或激光测距仪）。" +
            "选定该距离后开始记录。在 5–40 m 的几个间距上重复，可得到更完整的结论。",
        color = p.textDim, fontSize = 13.sp,
    )
    val live = state.fusion?.leadDistanceM
    Text(live?.let { "实时前车：${"%.1f".format(it)} m" + (state.fusion?.leadSigmaM?.let { s -> "  ±${"%.1f".format(s)}" } ?: "") } ?: "视野中没有前车",
        color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(5f, 10f, 15f, 20f, 30f, 40f).forEach { d -> Chip("${d.toInt()} m", trueM == d) { trueM = d } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip("–0.5", false) { trueM = (trueM - 0.5f).coerceAtLeast(1f) }
        Text("${"%.1f".format(trueM)} m", color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Chip("+0.5", false) { trueM = (trueM + 0.5f).coerceAtMost(120f) }
        Spacer(Modifier.width(8.dp))
        if (rc.running) Text("记录中 ${(rc.progress * 100).toInt()}%", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        else PillButton("记录 5 s", p.accent) { onStart(trueM) }
    }
    rc.message?.let { Text(it, color = p.caution, fontSize = 13.sp) }
    rc.last?.let { r ->
        val good = kotlin.math.abs(r.errorPct) <= 10f
        Text(
            "实测 ${"%.1f".format(r.medianM)} m，对比 ${"%.1f".format(r.trueM)} m  →  ${"%+.1f".format(r.errorM)} m (${"%+.0f".format(r.errorPct)}%)" +
                "   分布 ${"%.1f".format(r.p10M)}–${"%.1f".format(r.p90M)} m",
            color = if (good) p.ok else p.caution, fontSize = 14.sp, fontWeight = FontWeight.Bold,
        )
    }
    if (rc.history.size > 1) {
        val mae = rc.history.map { kotlin.math.abs(it.errorM) }.average()
        Text("${rc.history.size} 次校验 · 平均绝对误差 ${"%.1f".format(mae)} m", color = p.text, fontSize = 13.sp)
        rc.history.takeLast(6).forEach { r ->
            Text("${"%.1f".format(r.trueM)} m → ${"%.1f".format(r.medianM)} m (${"%+.0f".format(r.errorPct)}%)", color = p.textDim, fontSize = 12.sp)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("微调：", color = p.textDim, fontSize = 12.sp)
        Chip("–3%", false) { onSetScale(0.97f) }
        Chip("+3%", false) { onSetScale(1.03f) }
        Chip("重置", false) { onSetScale(1.0f) }
        Text("×${"%.2f".format(state.distanceScale)}", color = p.textDim, fontSize = 12.sp)
    }
    PillButton("分享结果 (CSV)", p.text, onShare)
    Text("可在电脑上用 tools/validate_accuracy.py static rangecheck.csv 分析", color = p.textDim, fontSize = 11.sp)
}
