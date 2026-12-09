package com.lyne.adas.l1.sensors

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.lyne.adas.l1.config.LocationSource
import com.lyne.adas.l1.logging.Log

/**
 * GPS speed for the pipeline, from whichever location source this phone actually has.
 *
 * - Google's fused provider when Play Services is installed and reachable (best battery, keeps the
 *   existing behaviour on GMS phones).
 * - The platform [LocationManager] GPS provider otherwise. Chinese ROMs (Flyme, ColorOS, HyperOS)
 *   ship without GMS; there the fused client is constructed but never delivers a fix, which used to
 *   leave every speed-dependent warning dead on those phones.
 * - A watchdog also enables the platform GPS listener when the fused provider is installed but
 *   silent for [WATCHDOG_MS], because a broken GMS install looks exactly like that.
 *
 * Degrades gracefully: no permission / no fix keeps [speedKph] NaN and speed-dependent warnings fall
 * back or suppress rather than using bad data.
 */
class LocationProvider(private val context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Which source produced (or should produce) fixes; drives the on-screen diagnostic. */
    private enum class Source { NONE, FUSED, FRAMEWORK }

    @Volatile private var source = Source.NONE
    @Volatile private var frameworkActive = false
    @Volatile private var rawSpeedMps: Float = Float.NaN
    @Volatile private var lastFixMs = 0L

    /** Human-readable source name for the satellite panel; empty when there is none. */
    val sourceLabel: String
        get() = when (source) {
            Source.FUSED -> if (frameworkActive) "Play 融合 + 系统 GNSS" else "Play 融合"
            Source.FRAMEWORK -> "系统 GNSS"
            Source.NONE -> ""
        }

    /** Why there is no fix, when the cause is known (permission, no provider, silent GMS). */
    @Volatile var note: String? = null
        private set

    /** GPS speed, or NaN when unknown or stale (>3 s without a fix: tunnels, lost signal). */
    val speedMps: Float
        get() = if (SystemClock.elapsedRealtime() - lastFixMs > 3000L) Float.NaN else rawSpeedMps

    /**
     * Speed estimate that survives GPS outages: fresh GPS speed, else the last good speed
     * dead-reckoned with the IMU (fed by [MotionProvider.speedEstimator]) for up to ~20 s, else NaN.
     */
    val estimator = SpeedEstimator()

    /** Best available speed (m/s): GPS, or a held/dead-reckoned estimate; NaN when unknown. */
    val fusedSpeedMps: Float get() = estimator.speedMps(SystemClock.elapsedRealtime())

    /** True while [fusedSpeedMps] is an estimate held through a GPS outage. */
    val speedEstimated: Boolean get() = estimator.isEstimated(SystemClock.elapsedRealtime())

    /** Longitudinal acceleration from consecutive GPS speeds (m/s^2), NaN if unknown. */
    @Volatile var longAccel: Float = Float.NaN
        private set
    val speedKph: Float get() = if (speedMps.isNaN()) Float.NaN else speedMps * 3.6f
    @Volatile var hasFix: Boolean = false
        private set
    @Volatile private var started = false
    @Volatile var latitude: Double = Double.NaN
        private set
    @Volatile var longitude: Double = Double.NaN
        private set

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            ingest(loc)
        }
    }

    /** Speed + position from the platform GPS provider. */
    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) { ingest(location) }
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    /**
     * Coarse position only. A network fix carries a velocity of 0 on several ROMs, so it must never
     * reach the speed path; it only seeds a position so the trip log starts before the first fix.
     */
    private val networkListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            latitude = location.latitude
            longitude = location.longitude
            hasFix = true
        }
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    /** Fused provider installed but silent (broken GMS install): turn on the platform GPS too. */
    private val watchdog = Runnable {
        if (!started || lastFixMs != 0L || source != Source.FUSED) return@Runnable
        if (startFramework()) {
            note = "融合定位无回调，已启用系统 GNSS"
            Log.w(TAG, "no fused fix within ${WATCHDOG_MS}ms; platform GNSS enabled in parallel")
        }
    }

    private fun ingest(loc: Location) {
        val now = SystemClock.elapsedRealtime()
        val sAcc = if (loc.hasSpeedAccuracy()) loc.speedAccuracyMetersPerSecond else Float.NaN
        val hAcc = if (loc.hasAccuracy()) loc.accuracy else Float.NaN
        if (loc.hasSpeed() && usable(sAcc, hAcc)) {
            val prev = rawSpeedMps; val dt = (now - lastFixMs) / 1000f
            val v = plausible(prev, loc.speed, dt)
            longAccel = if (!prev.isNaN() && dt in 0.2f..3f) (v - prev) / dt else Float.NaN
            rawSpeedMps = v
            lastFixMs = now
            estimator.onGps(now, v)
        }
        latitude = loc.latitude; longitude = loc.longitude
        hasFix = true
    }

    /** Age of the last accepted fix; [Long.MAX_VALUE] when there never was one. */
    fun fixAgeMs(now: Long = SystemClock.elapsedRealtime()): Long =
        if (lastFixMs == 0L) Long.MAX_VALUE else (now - lastFixMs).coerceAtLeast(0L)

    /** Whether speed is available, and if not, why (drives the on-screen hint). */
    fun gpsState(): com.lyne.adas.l1.perf.GpsState {
        if (!hasPermission()) return com.lyne.adas.l1.perf.GpsState.NO_PERMISSION
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val on = try { lm == null || androidx.core.location.LocationManagerCompat.isLocationEnabled(lm) } catch (_: Throwable) { true }
        if (!on) return com.lyne.adas.l1.perf.GpsState.OFF
        val fresh = !fusedSpeedMps.isNaN()
        return if (fresh) com.lyne.adas.l1.perf.GpsState.OK else com.lyne.adas.l1.perf.GpsState.NO_FIX
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** True when Google Play Services is installed and usable on this device. */
    fun hasPlayServices(): Boolean = try {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    } catch (t: Throwable) {
        Log.w(TAG, "Play Services probe failed", t)
        false
    }

    @SuppressLint("MissingPermission")
    fun start(pref: LocationSource = LocationSource.AUTO) {
        if (!hasPermission()) { note = "未授予定位权限"; Log.i(TAG, "location permission absent; speed disabled"); return }
        if (started) return
        note = null
        // AUTO and FUSED both try the fused provider; FRAMEWORK never does (that is the point of the option).
        val fusedAllowed = pref != LocationSource.FRAMEWORK && hasPlayServices()
        if (fusedAllowed && startFused()) {
            started = true
            mainHandler.postDelayed(watchdog, WATCHDOG_MS)
            Log.i(TAG, "location source=${sourceLabel}")
            return
        }
        if (pref == LocationSource.FUSED) note = "本机没有可用的 Google 服务，已回退系统 GNSS"
        if (startFramework()) {
            started = true
            Log.i(TAG, "location source=${sourceLabel}")
            return
        }
        source = Source.NONE
        note = "没有可用的定位来源"
        Log.w(TAG, "no usable location source (Play Services=${hasPlayServices()})")
    }

    @SuppressLint("MissingPermission")
    private fun startFused(): Boolean = try {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        client.requestLocationUpdates(req, callback, context.mainLooper)
        source = Source.FUSED
        true
    } catch (t: Throwable) {
        Log.w(TAG, "fused requestLocationUpdates failed; falling back to platform GNSS", t)
        false
    }

    @SuppressLint("MissingPermission")
    private fun startFramework(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        if (frameworkActive) return true
        val available = try { lm.allProviders } catch (_: Throwable) { emptyList<String>() }
        return try {
            var any = false
            if (available.contains(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gpsListener, Looper.getMainLooper())
                any = true
            }
            if (available.contains(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, networkListener, Looper.getMainLooper())
                any = true
            }
            frameworkActive = any
            if (any && source == Source.NONE) source = Source.FRAMEWORK
            if (!any) Log.w(TAG, "no platform location provider in $available")
            any
        } catch (t: Throwable) {
            Log.w(TAG, "platform requestLocationUpdates failed", t)
            false
        }
    }

    fun stop() {
        mainHandler.removeCallbacks(watchdog)
        try { client.removeLocationUpdates(callback) } catch (_: Throwable) {}
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm != null && frameworkActive) {
            try { lm.removeUpdates(gpsListener) } catch (_: Throwable) {}
            try { lm.removeUpdates(networkListener) } catch (_: Throwable) {}
        }
        frameworkActive = false
        source = Source.NONE
        started = false
        hasFix = false
        estimator.reset()
    }

    companion object {
        private const val TAG = "LocationProvider"
        /** Fused provider silent for this long after start: assume it is broken and use platform GNSS. */
        private const val WATCHDOG_MS = 8_000L
        /** Speed is ignored when the receiver itself says it is this uncertain (weak/indoor GPS). */
        const val MAX_SPEED_ACC_MPS = 2.5f
        const val MAX_H_ACC_M = 35f
        /** A car can't gain speed faster than this; brakes can shed it much faster. */
        const val MAX_ACCEL_MPS2 = 4.5f
        const val MAX_DECEL_MPS2 = 10f

        internal fun usable(speedAccMps: Float, hAccM: Float): Boolean =
            !(speedAccMps > MAX_SPEED_ACC_MPS) && !(hAccM > MAX_H_ACC_M)

        /**
         * Rate-limits a new GPS speed against the previous one. Weak fixes (indoors, urban canyon)
         * produce position jumps that read as sudden 20-30 km/h; real speed changes pass within a
         * second or two.
         */
        internal fun plausible(prev: Float, v: Float, dtS: Float): Float {
            if (prev.isNaN() || dtS !in 0.05f..3f) return v
            return v.coerceIn(prev - MAX_DECEL_MPS2 * dtS, prev + MAX_ACCEL_MPS2 * dtS).coerceAtLeast(0f)
        }
    }
}