package com.lyne.adas.l1.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.lyne.adas.l1.logging.Log
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.pow

/**
 * Heading and barometric readout from the phone's own sensors.
 *
 * The heading is the direction the CAMERA looks (the car's direction of travel), not the device's top
 * edge: it comes from the rotation vector by transforming the device -Z axis into the world ENU frame,
 * so it does not change when the tablet is rotated or held in a different landscape orientation.
 *
 * Raw azimuth jitters by a degree or two and wraps at 360, so it is eased along the shortest arc with a
 * time constant — the same frame-rate-independent approach the display smoothers use, which is what makes
 * a compass ribbon glide instead of twitch.
 */
class EnvironmentSensors(private val context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationVector: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val pressureSensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE)

    /** Smoothed heading in degrees [0,360), 0 = north; NaN until the first fix. */
    @Volatile var headingDeg: Float = Float.NaN
        private set
    /** True while the magnetometer reports a usable accuracy. */
    @Volatile var headingValid: Boolean = false
        private set
    /** Barometric pressure (hPa); NaN without a barometer. */
    @Volatile var pressureHpa: Float = Float.NaN
        private set
    /** Pressure altitude against the standard sea-level pressure (m); NaN without a barometer. */
    @Volatile var baroAltitudeM: Float = Float.NaN
        private set

    val hasHeading: Boolean get() = rotationVector != null
    val hasBarometer: Boolean get() = pressureSensor != null

    private val r = FloatArray(9)
    private var lastNs = 0L
    private var pressureEma = Float.NaN

    fun start() {
        val m = sm ?: return
        rotationVector?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        pressureSensor?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        if (rotationVector == null) Log.i(TAG, "no rotation-vector sensor: compass disabled")
        if (pressureSensor == null) Log.i(TAG, "no barometer: altitude/pressure readout disabled")
    }

    fun stop() {
        try { sm?.unregisterListener(this) } catch (_: Throwable) {}
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> onRotationVector(e)
            Sensor.TYPE_PRESSURE -> {
                val p = e.values[0]
                if (p.isNaN() || p < 300f || p > 1100f) return
                // A barometer is noisy at the 0.01 hPa level; a short ease keeps the digits from dancing.
                pressureEma = if (pressureEma.isNaN()) p else pressureEma + 0.15f * (p - pressureEma)
                pressureHpa = pressureEma
                baroAltitudeM = 44330f * (1f - (pressureEma / SEA_LEVEL_HPA).pow(1f / 5.255f))
            }
        }
    }

    private fun onRotationVector(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(r, e.values)
        // R maps device axes to world ENU (x east, y north, z up). The camera looks along device -Z, so
        // the heading of the car is atan2(east, north) of that transformed axis.
        val east = -r[2]
        val north = -r[5]
        if (east == 0f && north == 0f) return
        var az = Math.toDegrees(atan2(east, north).toDouble()).toFloat()
        az %= 360f
        if (az < 0f) az += 360f

        val dtMs = if (lastNs == 0L) 50f else ((e.timestamp - lastNs) / 1e6f).coerceIn(0f, 250f)
        lastNs = e.timestamp
        if (headingDeg.isNaN()) {
            headingDeg = az
            headingValid = true
            return
        }
        val k = 1f - exp(-dtMs / TAU_MS)
        var v = headingDeg + shortestDelta(headingDeg, az) * k
        v %= 360f
        if (v < 0f) v += 360f
        headingDeg = v
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_ROTATION_VECTOR) headingValid = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    }

    private companion object {
        const val TAG = "EnvironmentSensors"
        /** Easing time constant of the heading, in ms. */
        const val TAU_MS = 180f
        /** ICAO standard sea-level pressure; pressure altitude is relative to it. */
        const val SEA_LEVEL_HPA = 1013.25f
    }
}

/** Shortest signed difference a -> b in degrees, result in (-180, 180]. */
fun shortestDelta(a: Float, b: Float): Float {
    var d = (b - a) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
}
