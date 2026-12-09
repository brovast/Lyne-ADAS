package com.lyne.adas.l1.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.lyne.adas.l1.alerts.MutePolicy
import com.lyne.adas.l1.config.DayNightMode
import com.lyne.adas.l1.fusion.FusionResult
import com.lyne.adas.l1.fusion.Severity
import com.lyne.adas.l1.perf.PerfSnapshot
import com.lyne.adas.l1.pipeline.AdasUiState
import com.lyne.adas.l1.sensors.GnssHealth
import com.lyne.adas.l1.sensors.GnssQuality
import com.lyne.adas.l1.sensors.GnssSnapshot

/**
 * System status. Normally a calm one-liner (live dot, plus NIGHT / HOT / VIDEO TEST only when they
 * apply, and calibration progress only until it's done). With the performance panel on (developer
 * view) it shows tier, backend, mount and camera-height details.
 */
@Composable
fun StatusStrip(state: AdasUiState) {
    val p = palette()
    val live = !state.usingStub
    val auto = state.fusion?.autoCalConfidence ?: 0f
    val mountOk = state.mountPitchDeg != null && state.mountConvergence > 0.3f
    val deg = state.perf?.degradeLevel ?: 0
    var showGnss by remember { mutableStateOf(false) }
    Column(
        Modifier.background(p.chip, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(8.dp).background(if (live) p.ok else p.caution, CircleShape))
            Text(if (live) "实时" else "演示", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
            GnssChip(state.gnss) { showGnss = true }
            if (state.videoTest) StatusTag("视频测试", p.caution)
            // Dark scene detected from the camera image: warnings run in their conservative night mode.
            if (state.fusion?.lowLight == true) StatusTag("夜间", p.accent)
            if (state.showPerf) {
                Text("档位 ${state.tier.name} · ${state.perf?.backend?.name ?: "--"}", color = p.textDim, fontSize = 11.sp)
                if (deg > 0) StatusTag("过热 L$deg", p.caution)
            } else if (deg >= 2) StatusTag("过热", p.caution)
        }
        if (state.showPerf) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (mountOk) "支架 ✓" else "支架…", color = if (mountOk) p.ok else p.caution, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (auto >= 1f) "自动标定 ✓" else "自动标定 ${(auto * 100).toInt()}%",
                    color = if (auto >= 1f) p.ok else p.textDim, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                )
                Text("高 ${"%.2f".format(state.cameraHeightM * (state.fusion?.heightScale ?: 1f))}m", color = p.textDim, fontSize = 10.sp)
            }
        } else if (!mountOk || auto < 1f) {
            Text(
                if (!mountOk) "识别手机支架…" else "车流学习 · ${(auto * 100).toInt()}%",
                color = p.textDim, fontSize = 10.sp,
            )
        }
    }
    if (showGnss) GnssPanel(state.gnss) { showGnss = false }
}

@Composable
private fun StatusTag(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
        modifier = Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/**
 * Satellite readout: "GPS 9/22" (used / in view) once the receiver sees satellites, "GPS 搜星中"
 * before the first one, red when the phone has no location source at all. Tap for the full panel.
 */
@Composable
fun GnssChip(gnss: GnssSnapshot, onClick: () -> Unit = {}) {
    val p = palette()
    val color = when (gnss.health) {
        GnssHealth.FIX -> p.ok
        GnssHealth.SEARCHING -> p.caution
        GnssHealth.NO_SOURCE -> p.critical
    }
    Row(
        Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Text(
            gnss.label, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/**
 * Full GNSS diagnostics: which source is in use, how many satellites are visible vs used, signal
 * strength and fix age. This is what tells a driver whether the phone is still searching (drive out
 * into the open, wait a minute) or whether the phone cannot locate at all (permissions/ROM).
 */
@Composable
fun GnssPanel(gnss: GnssSnapshot, onDismiss: () -> Unit) {
    val p = palette()
    val statusColor = when (gnss.health) {
        GnssHealth.FIX -> p.ok
        GnssHealth.SEARCHING -> p.caution
        GnssHealth.NO_SOURCE -> p.critical
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 460.dp).background(p.surface, RoundedCornerShape(16.dp))
                .clickable(onClick = onDismiss).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("GPS 搜星状态", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Black)
            GnssRow("状态", gnss.healthLabel, statusColor)
            GnssRow("定位来源", gnss.source.ifEmpty { "无（未启动或缺权限）" }, if (gnss.hasSource) p.text else p.critical)
            GnssRow("卫星", "${gnss.satsUsed} 颗已定位 / ${gnss.satsInView} 颗可见", p.text)
            GnssRow(
                "信号",
                "最强 ${GnssQuality.cn0(gnss.bestCn0)} · 平均 ${GnssQuality.cn0(gnss.meanCn0)} dB-Hz",
                p.text,
            )
            GnssRow(
                "定位时效",
                GnssQuality.fixAge(gnss.fixAgeMs) +
                    (if (gnss.ttffMs >= 0) " · 首次定位 ${gnss.ttffMs / 1000}s" else ""),
                p.text,
            )
            if (gnss.constellations.isEmpty()) {
                Text(
                    "尚未收到卫星信号 — 开到空旷处、避开地下车库与高楼之间，等 30~60 秒。",
                    color = p.caution, fontSize = 11.sp,
                )
            } else {
                gnss.constellations.forEach { c ->
                    GnssRow(c.name, "${c.used}/${c.inView} 颗 · ${GnssQuality.cn0(c.bestCn0)} dB-Hz", p.textDim)
                }
            }
            gnss.note?.let { Text(it, color = p.caution, fontSize = 11.sp) }
            Text("点任意处关闭", color = p.textDim, fontSize = 10.sp)
        }
    }
}

@Composable
private fun GnssRow(label: String, value: String, valueColor: Color) {
    val p = palette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.textDim, fontSize = 12.sp, modifier = Modifier.width(64.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Lead vehicle readout: distance with honest uncertainty and relative (closing) speed. */
@Composable
fun LeadCard(f: FusionResult?) {
    val p = palette()
    val d = f?.leadDistanceM ?: return
    val sigma = f.leadSigmaM
    val closing = f.leadClosingMps
    val color = when (f.fcw) { Severity.CRITICAL -> p.critical; Severity.CAUTION -> p.caution; else -> p.text }
    Row(
        Modifier.background(p.chip, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("前车", color = p.textDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Spacer(Modifier.width(8.dp))
        Text("${d.toInt()}", color = color, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(" m", color = p.textDim, fontSize = 12.sp)
        if (sigma != null && sigma >= 1f) Text("  ±${sigma.toInt()}", color = p.textDim, fontSize = 12.sp)
        if (closing != null && kotlin.math.abs(closing) >= 0.6f) {
            Spacer(Modifier.width(12.dp))
            val kph = (closing * 3.6f).toInt()
            Text(
                if (closing > 0) "▼ $kph km/h" else "▲ ${-kph} km/h",
                color = if (closing > 0) p.caution else p.ok, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
        }
        if (f.showBraking()) {
            Spacer(Modifier.width(10.dp))
            Text(
                "刹车", color = p.background, fontSize = 12.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.background(p.critical, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
fun PerfPanel(perf: PerfSnapshot) {
    val p = palette()
    Column(
        Modifier.background(p.chip, RoundedCornerShape(10.dp)).padding(10.dp, 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text("${"%.1f".format(perf.fps)} FPS", color = p.ok, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        // Camera arrival rate vs processed rate is the number that tells whether the ceiling is the
        // camera, the conversion or the models - the old panel could not distinguish them.
        Text("相机 ${"%.0f".format(perf.cameraFps)} · 转换 ${stage(perf, "convert")}ms · 总 ${"%.0f".format(perf.totalMs)}ms", color = p.textDim, fontSize = 10.sp)
        Text("目标 ${stage(perf, "object")} · 车道 ${stage(perf, "lane")} · 车道线 ${stage(perf, "lines")} · 标志 ${stage(perf, "sign")}", color = p.textDim, fontSize = 10.sp)
        Text("节流跳过 ${perf.pacedSkipped} · 容量丢帧 ${perf.droppedFrames} · 无缓冲 ${perf.noBufferFrames}", color = p.textDim, fontSize = 10.sp)
        Text("内存 ${perf.heapUsedMb}/${perf.heapMaxMb}MB · 温 ${perf.thermal} · 降级 ${perf.degradeLabel}",
            color = if (perf.degradeLevel > 0) p.caution else p.textDim, fontSize = 10.sp)
    }
}

private fun stage(p: PerfSnapshot, name: String): String = p.stageMs[name]?.let { "%.0f".format(it) } ?: "-"

@Composable
fun ControlBar(
    state: AdasUiState,
    modifier: Modifier = Modifier,
    onToggleMute: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSession: () -> Unit,
    onCycleDayNight: () -> Unit,
) {
    val p = palette()
    val dnIcon = when (state.dayNightMode) {
        DayNightMode.AUTO -> Icons.Filled.BrightnessAuto
        DayNightMode.DAY -> Icons.Filled.LightMode
        DayNightMode.NIGHT -> Icons.Filled.Brightness4
    }
    Row(
        modifier.padding(10.dp).background(p.chip, RoundedCornerShape(28.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconAction(
            if (state.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
            if (state.muted) "取消静音。${MutePolicy.MUTE_NOTE}" else "静音提醒音。${MutePolicy.MUTE_NOTE}",
            if (state.muted) p.caution else p.text, onToggleMute)
        IconAction(dnIcon, "日间/夜间", p.text, onCycleDayNight)
        IconAction(Icons.Filled.Timeline, "行程", p.text, onOpenSession)
        IconAction(Icons.Filled.Straighten, "标定", if (state.calibrated) p.text else p.caution, onOpenCalibration)
        IconAction(Icons.Filled.Settings, "设置", p.text, onOpenSettings)
    }
}

@Composable
private fun IconAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp)) }
}
