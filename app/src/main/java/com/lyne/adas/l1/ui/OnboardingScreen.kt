package com.lyne.adas.l1.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyne.adas.l1.R
import com.lyne.adas.l1.calibration.VehiclePreset
import com.lyne.adas.l1.config.SafetyDisclaimer

private enum class Step { WELCOME, SAFETY, MOUNT, PERMISSIONS, VEHICLE }

/**
 * First-run setup, laid out for a landscape phone: an illustration panel on the left, the step on
 * the right, and a single primary action. Safety must be accepted and camera granted to continue;
 * location is recommended but can be skipped.
 */
@Composable
fun OnboardingScreen(
    cameraGranted: Boolean,
    locationGranted: Boolean,
    locationOn: Boolean,
    onTurnOnLocation: () -> Unit,
    disclaimerAccepted: Boolean,
    onAcceptDisclaimer: () -> Unit,
    onRequestPermissions: () -> Unit,
    onFinish: () -> Unit,
    vehicle: VehiclePreset? = null,
    onPickVehicle: (VehiclePreset) -> Unit = {},
) {
    val p = palette()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = Step.entries
    val step = steps[index]
    BackHandler(enabled = index > 0) { index-- }

    Row(Modifier.fillMaxSize().background(p.background)) {
        // Illustration panel.
        Box(
            Modifier.weight(0.42f).fillMaxHeight()
                .background(Brush.linearGradient(listOf(p.accent.copy(alpha = 0.22f), p.background))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_lyne_lockup), "Lyne", tint = p.text,
                modifier = Modifier.align(Alignment.TopStart).padding(28.dp).size(width = 120.dp, height = 36.dp))
            AnimatedContent(step, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "art") { s ->
                Box(Modifier.size(150.dp).clip(CircleShape).background(p.surface), contentAlignment = Alignment.Center) {
                    Icon(s.icon(), null, tint = p.accent, modifier = Modifier.size(72.dp))
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).padding(28.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                steps.indices.forEach { i ->
                    val w by animateDpAsState(if (i == index) 24.dp else 8.dp, label = "dot")
                    Box(Modifier.height(8.dp).width(w).clip(RoundedCornerShape(4.dp)).background(if (i <= index) p.accent else p.surfaceAlt))
                }
            }
        }

        // Step content.
        Column(Modifier.weight(0.58f).fillMaxHeight().padding(horizontal = 32.dp, vertical = 20.dp)) {
            AnimatedContent(
                step,
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(tween(260)) { it / 6 * dir } + fadeIn(tween(260))) togetherWith fadeOut(tween(120))
                },
                modifier = Modifier.weight(1f), label = "step",
            ) { s ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Text("第 ${s.ordinal + 1} 步 / 共 ${steps.size} 步", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(s.title(), color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(s.body(), color = p.textDim, fontSize = 14.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(14.dp))
                    when (s) {
                        Step.WELCOME -> Features()
                        Step.SAFETY -> Safety(disclaimerAccepted, onAcceptDisclaimer)
                        Step.MOUNT -> MountTips()
                        Step.PERMISSIONS -> Permissions(cameraGranted, locationGranted, locationOn, onRequestPermissions, onTurnOnLocation)
                        Step.VEHICLE -> Vehicles(vehicle, onPickVehicle)
                    }
                }
            }
            val canAdvance = when (step) {
                Step.SAFETY -> disclaimerAccepted
                Step.PERMISSIONS -> cameraGranted
                else -> true
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) LyneButton("返回", { index-- }, style = ButtonStyle.TEXT)
                Spacer(Modifier.weight(1f))
                val last = index == steps.lastIndex
                LyneButton(
                    if (last) "开始行车" else "继续",
                    { if (last) onFinish() else index++ },
                    icon = Icons.AutoMirrored.Filled.ArrowForward, enabled = canAdvance,
                )
            }
        }
    }
}

private fun Step.icon(): ImageVector = when (this) {
    Step.WELCOME -> Icons.Filled.VerifiedUser
    Step.SAFETY -> Icons.Filled.Shield
    Step.MOUNT -> Icons.Filled.PhoneAndroid
    Step.PERMISSIONS -> Icons.Filled.LocationOn
    Step.VEHICLE -> Icons.Filled.DirectionsCar
}

private fun Step.title() = when (this) {
    Step.WELCOME -> "你的第二双眼睛"
    Step.SAFETY -> SafetyDisclaimer.TITLE
    Step.MOUNT -> "固定手机"
    Step.PERMISSIONS -> "摄像头与定位"
    Step.VEHICLE -> "你开什么车？"
}

private fun Step.body() = when (this) {
    Step.WELCOME -> "Lyne 通过手机摄像头观察路面，提醒你注意碰撞、行人、骑行者与车道偏移。一切都在手机上运行：无需账号、不上云，离线也能用。"
    Step.SAFETY -> "Lyne 是驾驶辅助工具，不是自动驾驶。请阅读并接受以下要点。"
    Step.MOUNT -> "支架装得好，预警才准。Lyne 会从传感器读取手机倾角并自动补偿。"
    Step.PERMISSIONS -> "Lyne 需要摄像头看路，需要定位获取车速。没有车速，就无法区分对向或超车车流与真正的危险。任何数据都不会离开手机。"
    Step.VEHICLE -> "Lyne 用摄像头离地高度判断距离。之后可在标定中修改，行车过程中 Lyne 也会不断修正。"
}

@Composable
private fun Features() {
    val items = listOf(
        Icons.Filled.DirectionsCar to "前向碰撞与跟车过近预警",
        Icons.Filled.VerifiedUser to "路径上的行人、骑行者与动物",
        Icons.Filled.MyLocation to "车道偏离与限速提醒",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { items.forEach { (ic, t) -> CompactRow(ic, t) } }
}

@Composable
private fun Safety(accepted: Boolean, onAccept: () -> Unit) {
    val p = palette()
    SurfaceCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SafetyDisclaimer.POINTS.forEach { point ->
                Row {
                    Icon(Icons.Filled.CheckCircle, null, tint = p.accent, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(point, color = p.text, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    if (accepted) StatusPill("已接受", p.ok) else LyneButton("我已知晓", onAccept, style = ButtonStyle.TONAL, icon = Icons.Filled.CheckCircle)
}

@Composable
private fun MountTips() {
    val tips = listOf(
        "横屏，后置摄像头朝向路面",
        "固定在挡风玻璃上沿居中，避开雨刷遮挡区",
        "镜头清洁，不被仪表台挡住",
        "插上充电；尽量避开阳光直射：手机过热会变慢",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { tips.forEach { CompactRow(Icons.Filled.CheckCircle, it) } }
}

@Composable
private fun Permissions(
    cameraGranted: Boolean,
    locationGranted: Boolean,
    locationOn: Boolean,
    onRequest: () -> Unit,
    onTurnOnLocation: () -> Unit,
) {
    val p = palette()
    SurfaceCard {
        ListRow("摄像头", "必需：用于观察路面", Icons.Filled.CameraAlt) { OnOff(cameraGranted, required = true) }
        RowDivider()
        ListRow("定位", "建议开启：用 GPS 获取车速", Icons.Filled.LocationOn) { OnOff(locationGranted) }
        if (locationGranted) {
            RowDivider()
            ListRow("定位已开启", "快捷设置里的定位开关", Icons.Filled.MyLocation) { OnOff(locationOn) }
        }
    }
    Spacer(Modifier.height(14.dp))
    when {
        !cameraGranted || !locationGranted -> LyneButton("允许访问", onRequest, style = ButtonStyle.TONAL)
        !locationOn -> LyneButton("开启定位", onTurnOnLocation, style = ButtonStyle.TONAL, icon = Icons.Filled.MyLocation)
        else -> StatusPill("已就绪", p.ok)
    }
    if (cameraGranted && !locationGranted) {
        Text("没有定位也能继续，但预警能力会受限。", color = p.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun OnOff(ok: Boolean, required: Boolean = false) {
    val p = palette()
    StatusPill(if (ok) "已允许" else if (required) "必需" else "关闭", if (ok) p.ok else p.caution)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Vehicles(selected: VehiclePreset?, onPick: (VehiclePreset) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VehiclePreset.entries.forEach { v -> Chip(v.label, selected == v) { onPick(v) } }
    }
}

@Composable
private fun CompactRow(icon: ImageVector, text: String) {
    val p = palette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = p.accent, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = p.text, fontSize = 14.sp)
    }
}
