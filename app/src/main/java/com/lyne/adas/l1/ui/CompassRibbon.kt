package com.lyne.adas.l1.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyne.adas.l1.sensors.shortestDelta
import kotlin.math.abs
import kotlin.math.roundToInt

/** Visible window of the compass scale, in degrees. */
private const val SPAN_DEG = 90f
private const val TICK_DEG = 5f

/** Eight-point cardinal name for a heading. */
private fun cardinal(deg: Float): String {
    val d = ((deg % 360f) + 360f) % 360f
    return when (((d + 22.5f) / 45f).toInt() % 8) {
        0 -> "北"
        1 -> "东北"
        2 -> "东"
        3 -> "东南"
        4 -> "南"
        5 -> "西南"
        6 -> "西"
        else -> "西北"
    }
}

/**
 * Horizontal compass scale: the car's heading sits under a fixed needle and the scale slides past it,
 * which reads at a glance and does not need the driver to parse a rotating dial.
 *
 * The heading is unwrapped across the 360/0 seam before animating, so crossing north slides the scale
 * one way instead of spinning it all the way round; the sensor layer already eased the raw azimuth.
 */
@Composable
fun CompassRibbon(headingDeg: Float, modifier: Modifier = Modifier) {
    val p = palette()
    val measurer = rememberTextMeasurer()
    val has = !headingDeg.isNaN()
    var unwrapped by remember { mutableFloatStateOf(if (has) headingDeg else 0f) }
    LaunchedEffect(headingDeg) {
        if (!headingDeg.isNaN()) unwrapped += shortestDelta(unwrapped, headingDeg)
    }
    val shown by animateFloatAsState(
        targetValue = unwrapped,
        animationSpec = tween(240, easing = LinearEasing),
        label = "heading",
    )
    Column(
        modifier.background(Color.Black.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.width(300.dp).height(34.dp)) {
            drawRibbon(shown, measurer, p.textDim, p.accent, has)
        }
        Text(
            if (has) "${(((shown % 360f) + 360f) % 360f).roundToInt()}° ${cardinal(shown)}" else "指南针不可用",
            color = if (has) p.accent else p.textDim,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun DrawScope.drawRibbon(
    heading: Float,
    measurer: TextMeasurer,
    tick: Color,
    needle: Color,
    has: Boolean,
) {
    val pxPerDeg = size.width / SPAN_DEG
    val cx = size.width / 2f
    // Ticks grow up from this line; the fixed needle sits just below it.
    val baseY = size.height - 12.dp.toPx()
    if (!has) {
        drawLine(tick.copy(alpha = 0.25f), Offset(0f, baseY), Offset(size.width, baseY), 1f)
        return
    }
    val half = SPAN_DEG / 2f
    var d = -half
    while (d <= half + 0.01f) {
        val norm = ((((heading + d) % 360f) + 360f) % 360f)
        val x = cx + d * pxPerDeg
        val edge = (1f - (abs(d) / half) * (abs(d) / half)).coerceIn(0f, 1f)
        val deg = norm.roundToInt()
        val cardinalTick = deg % 45 == 0
        if (deg % 30 == 0) {
            drawLine(tick.copy(alpha = 0.85f * edge), Offset(x, baseY), Offset(x, baseY - 13.dp.toPx()), 1.5.dp.toPx())
            val label = if (cardinalTick) cardinal(norm) else deg.toString()
            val t = measurer.measure(
                label,
                TextStyle(
                    color = if (cardinalTick) needle.copy(alpha = 0.95f * edge) else tick.copy(alpha = 0.9f * edge),
                    fontSize = 10.sp,
                    fontWeight = if (cardinalTick) FontWeight.Bold else FontWeight.Normal,
                ),
            )
            drawText(t, topLeft = Offset(x - t.size.width / 2f, baseY - 15.dp.toPx() - t.size.height))
        } else {
            drawLine(tick.copy(alpha = 0.45f * edge), Offset(x, baseY), Offset(x, baseY - 6.dp.toPx()), 1.dp.toPx())
        }
        d += TICK_DEG
    }
    val tri = Path().apply {
        moveTo(cx, baseY + 1.dp.toPx())
        lineTo(cx - 6.dp.toPx(), baseY + 10.dp.toPx())
        lineTo(cx + 6.dp.toPx(), baseY + 10.dp.toPx())
        close()
    }
    drawPath(tri, needle)
}

/** Altitude / pressure / slope chips under the compass. Nothing is drawn for a sensor we do not have. */
@Composable
fun EnvReadout(
    altitudeM: Float,
    pressureHpa: Float,
    slopeDeg: Float,
    showEnvironment: Boolean,
    showSlope: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = palette()
    val parts = ArrayList<String>(3)
    if (showEnvironment && !altitudeM.isNaN()) parts += "海拔 %.0f m".format(altitudeM)
    if (showEnvironment && !pressureHpa.isNaN()) parts += "气压 %.1f hPa".format(pressureHpa)
    if (showSlope && !slopeDeg.isNaN()) parts += "坡度 %+.1f°".format(slopeDeg)
    if (parts.isEmpty()) return
    Row(
        modifier.background(Color.Black.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        parts.forEach { Text(it, color = p.textDim, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
    }
}
