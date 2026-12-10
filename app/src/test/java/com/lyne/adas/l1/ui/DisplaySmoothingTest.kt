package com.lyne.adas.l1.ui

import com.lyne.adas.l1.inference.LaneLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.math.abs

/**
 * The display smoothers are pure Kotlin so the frame-rate question can be a unit test rather than a
 * drive: the S (狂暴) tier runs the pipeline uncapped, and the whole point of these constants is that
 * the drawn overlay looks the same at 8, 30 and 60 fps.
 */
class DisplaySmoothingTest {

    private val rows = FloatArray(12) { 0.35f + it * 0.05f }

    private fun lines(left: FloatArray, conf: Float = 0.9f) =
        LaneLines(rows.copyOf(), left.copyOf(), left.copyOf(), conf, conf, conf, 0f, -1.75f, 1.75f, 3.5f, 0f)

    /** Run a single step from 0.5 to 0.6 and return the drawn x of the near row after ~1 s. */
    private fun stepAt(dtMs: Long, steps: Int): Float {
        val s = LaneLineSmoother(tauMs = 110f)
        var t = 1_000_000_000L
        s.update(lines(FloatArray(12) { 0.5f }), t)
        t += dtMs * 1_000_000L
        var drawn = s.update(lines(FloatArray(12) { 0.5f }), t)
        repeat(steps) {
            t += dtMs * 1_000_000L
            drawn = s.update(lines(FloatArray(12) { 0.6f }), t)
        }
        return drawn!!.leftX[0]
    }

    @Test
    fun sameWallClockInputLooksTheSameAt30And60Fps() {
        // 30 frames of 33 ms and 58 frames of 17 ms cover the same second of a real step input.
        val at30 = stepAt(33, 30)
        val at60 = stepAt(17, 58)
        assertEquals(0.6f.toDouble(), at30.toDouble(), 0.02)
        assertEquals(at30.toDouble(), at60.toDouble(), 0.02)
    }

    @Test
    fun confidenceAtTheThresholdDoesNotBlink() {
        val s = LaneLineSmoother(tauMs = 110f, enterConf = 0.40f, exitConf = 0.30f)
        var t = 1_000_000_000L
        val x = FloatArray(12) { 0.5f }
        var drawn = 0
        repeat(40) { i ->
            // Solid for the first few frames, then wobble astride the old hard threshold.
            val conf = if (i < 5) 0.55f else if (i % 2 == 0) 0.39f else 0.41f
            if (s.update(lines(x, conf), t) != null) drawn++
            t += 33_000_000L
        }
        // Once up, a line hovering at 0.40 must stay drawn instead of strobing.
        assertEquals(40, drawn)
    }

    @Test
    fun aDroppedRowKeepsItsLastPosition() {
        val s = LaneLineSmoother(tauMs = 110f)
        var t = 1_000_000_000L
        s.update(lines(FloatArray(12) { 0.5f }), t)
        val holed = FloatArray(12) { 0.5f }.also { it[3] = Float.NaN }
        t += 33_000_000L
        val drawn = s.update(lines(holed), t)!!
        // The stroke stays connected across a one-frame dropout instead of breaking at that row.
        assertEquals(0.5f.toDouble(), drawn.leftX[3].toDouble(), 1e-5)
    }

    @Test
    fun zeroTauDrawsTheMeasurementDirectly() {
        val s = LaneLineSmoother(tauMs = 0f)
        var t = 1_000_000_000L
        s.update(lines(FloatArray(12) { 0.5f }), t)
        t += 33_000_000L
        val drawn = s.update(lines(FloatArray(12) { 0.61f }), t)
        assertNotNull(drawn)
        assertEquals(0.61f.toDouble(), drawn!!.leftX[0].toDouble(), 1e-4)
    }

    @Test
    fun corridorTopIsFilteredAndQuantizedSoTheRowGridHoldsStill() {
        val f = TopYFilter(tauMs = 400f, step = 0.02f)
        var t = 1_000_000_000L
        f.update(0.40f, t)
        val tops = mutableListOf(f.update(0.40f, t))
        repeat(10) { i ->
            t += 33_000_000L
            // The raw top swings 0.08 every single frame (lead box / horizon noise).
            tops += f.update(if (i % 2 == 0) 0.44f else 0.36f, t)
        }
        val jumped = tops.zipWithNext().count { (a, b) -> abs(b - a) > 0.0201f }
        assertEquals(0, jumped)
    }

    @Test
    fun temporalEmaIsFrameRateIndependent() {
        val a = TemporalEma(100f).also { e ->
            var t = 1_000_000_000L
            e.update(0f, t)
            repeat(30) { t += 33_000_000L; e.update(1f, t) }
        }
        val b = TemporalEma(100f).also { e ->
            var t = 1_000_000_000L
            e.update(0f, t)
            repeat(60) { t += 17_000_000L; e.update(1f, t) }
        }
        assertEquals(a.value.toDouble(), b.value.toDouble(), 0.02)
    }
}
