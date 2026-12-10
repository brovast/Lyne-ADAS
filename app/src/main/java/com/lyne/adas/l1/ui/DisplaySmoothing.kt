package com.lyne.adas.l1.ui

import com.lyne.adas.l1.inference.LaneLines
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Frame-rate independent exponential smoothing: `k = 1 - exp(-dt / tau)`.
 *
 * A fixed per-frame alpha is a filter whose time constant scales with the frame interval, so the same
 * constant that looked calm at 30 fps does almost nothing at 60 fps. Every display smoother here is
 * expressed in milliseconds instead, which is why the S (狂暴) tier can run uncapped without the HUD
 * turning into flicker.
 *
 * [tauMs] <= 0 disables smoothing (the value snaps to the target). Pure Kotlin: JVM-testable.
 */
class TemporalEma(var tauMs: Float) {
    /** Smoothed value; NaN until the first update. */
    var value = Float.NaN
        private set
    private var lastNs = 0L

    /** Feed a target sample, stamped with the same clock as [nowNs] of the other smoothers. */
    fun update(target: Float, nowNs: Long): Float {
        val dtMs = if (lastNs == 0L) 16f else ((nowNs - lastNs) / 1e6f).coerceIn(0f, 200f)
        lastNs = nowNs
        if (target.isNaN()) return value
        if (tauMs <= 0f || value.isNaN()) { value = target; return value }
        value += (target - value) * (1f - exp(-dtMs / tauMs))
        return value
    }

    fun reset() { value = Float.NaN; lastNs = 0L }
}

/**
 * Slow, quantized filter for the corridor's far end.
 *
 * The green shape is sampled on rows derived from [topY], and the top of the road comes from the IMU
 * horizon and the lead vehicle's box bottom — both of which move a little every frame. A top that
 * drifts one pixel per frame re-samples every row of the shape, so the smoother would be averaging
 * different heights of the road and the shape visibly breathes. Filtering AND quantizing the top makes
 * the row grid hold still, which is what lets the per-row smoothing below mean anything.
 */
class TopYFilter(tauMs: Float = 400f, private val step: Float = 0.02f) {
    private val ema = TemporalEma(tauMs)
    var tauMs: Float
        get() = ema.tauMs
        set(v) { ema.tauMs = v }

    /** Filtered and snapped to a [step] grid; NaN passes through (no corridor). */
    fun update(target: Float, nowNs: Long): Float {
        if (target.isNaN()) return Float.NaN
        val v = ema.update(target, nowNs)
        return if (v.isNaN() || step <= 0f) v else (v / step).roundToInt() * step
    }

    fun reset() = ema.reset()
}

/**
 * Display-side smoother for the painted lane lines.
 *
 * [LaneLineCore] already tracks each side, but its constants are per-frame: at the S tier's camera rate
 * the same alpha reacts twice as fast, and a measurement that fails the tracking gate snaps the line to
 * its new position. This smoother sits purely on the display path — the fusion stage reads the raw
 * [LaneLines] — and adds:
 *  - a time-constant ease on every row, so the drawn line glides regardless of the detector's rate;
 *  - rows that drop out for a frame keep their last position instead of breaking the stroke;
 *  - a hysteresis on confidence (enter 0.40 / exit 0.30) with a timed fade, so a line at the threshold
 *    does not blink on and off;
 *  - [`holdMs`] of grace before the whole line starts to fade out.
 */
class LaneLineSmoother(
    var tauMs: Float = 110f,
    private val holdMs: Long = 450L,
    private val enterConf: Float = 0.40f,
    private val exitConf: Float = 0.30f,
) {
    /** 0..1 fade-in/out of the drawn lines. */
    var alpha = 0f
        private set

    private var left = FloatArray(0)
    private var right = FloatArray(0)
    private var rows = FloatArray(0)
    private var confEma = Float.NaN
    private var showing = false
    private var synthLeft = false
    private var synthRight = false
    private var lastNs = 0L
    private var lastSeenNs = 0L

    /** @return the lines to draw (positions already eased), or null when nothing should be drawn. */
    fun update(lines: LaneLines?, nowNs: Long): LaneLines? {
        val dtMs = if (lastNs == 0L) 16f else ((nowNs - lastNs) / 1e6f).coerceIn(0f, 200f)
        lastNs = nowNs
        if (lines == null) return fade(nowNs, dtMs)

        // A blank frame (LaneLines.NONE) is "no data", not a confident zero: folding it into the
        // confidence filter would add a few hundred ms of re-acquisition lag after every dip, so it
        // goes down the hold-then-fade path instead.
        if (lines.confidence <= 0f) return fade(nowNs, dtMs)
        if (confEma.isNaN()) confEma = lines.confidence
        else confEma += (lines.confidence - confEma) * ease(dtMs, 120f)
        // Hysteresis on the smoothed confidence: enter high, leave low, so the 0.40 boundary cannot flicker.
        if (!showing && confEma >= enterConf) showing = true
        else if (showing && confEma < exitConf) showing = false
        if (!showing) return fade(nowNs, dtMs)

        lastSeenNs = nowNs
        synthLeft = lines.leftSynthetic; synthRight = lines.rightSynthetic
        if (rows.size != lines.rows.size) {
            rows = lines.rows.copyOf()
            left = lines.leftX.copyOf()
            right = lines.rightX.copyOf()
        } else {
            easeInto(left, lines.leftX, dtMs)
            easeInto(right, lines.rightX, dtMs)
        }
        alpha += (1f - alpha) * ease(dtMs, 120f)
        if (alpha < 0.02f) return null
        return LaneLines(
            rows.copyOf(), left.copyOf(), right.copyOf(),
            lines.leftConf, lines.rightConf, confEma.coerceIn(0f, 1f), lines.offset,
            lines.leftM, lines.rightM, lines.widthM, lines.curvature, synthLeft, synthRight,
        )
    }

    /** Hold the last drawn shape for [holdMs] before fading, so a one-frame dropout is invisible. */
    private fun fade(nowNs: Long, dtMs: Float): LaneLines? {
        if (alpha <= 0f || left.isEmpty()) return null
        if (nowNs - lastSeenNs > holdMs * 1_000_000L) alpha += (0f - alpha) * ease(dtMs, 200f)
        if (alpha < 0.02f) return null
        return LaneLines(
            rows.copyOf(), left.copyOf(), right.copyOf(),
            0f, 0f, 0f, Float.NaN,
            Float.NaN, Float.NaN, Float.NaN, 0f, synthLeft, synthRight,
        )
    }

    /** Ease toward [target]; a row that appears or drops out snaps instead of smearing. */
    private fun easeInto(dst: FloatArray, target: FloatArray, dtMs: Float) {
        if (tauMs <= 0f) { target.copyInto(dst, 0, 0, minOf(dst.size, target.size)); return }
        val k = ease(dtMs, tauMs)
        for (i in dst.indices) {
            val t = target.getOrNull(i) ?: Float.NaN
            if (t.isNaN()) continue // hold the last known position of this row
            dst[i] = if (dst[i].isNaN()) t else dst[i] + (t - dst[i]) * k
        }
    }

    private fun ease(dtMs: Float, tau: Float): Float = if (tau <= 0f) 1f else 1f - exp(-dtMs / tau)

    fun reset() {
        left = FloatArray(0); right = FloatArray(0); rows = FloatArray(0)
        confEma = Float.NaN; showing = false; alpha = 0f; lastNs = 0L; lastSeenNs = 0L
    }
}
