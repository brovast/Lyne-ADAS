package com.lyne.adas.l1.sensors

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import com.lyne.adas.l1.config.ConstellationFilter
import com.lyne.adas.l1.config.ConstellationPref
import com.lyne.adas.l1.logging.Log

/**
 * Platform GNSS satellite monitor ([GnssStatus]). This is the only place the app learns how many
 * satellites the receiver can actually see, which is what separates "the phone is searching" from
 * "the phone has a fix but reports no speed".
 *
 * Talks to [LocationManager] directly and never to Google Play Services, so it also works on ROMs
 * that ship no GMS (Flyme / ColorOS / HyperOS China builds) where the fused provider delivers
 * nothing at all.
 */
class GnssMonitor(private val context: Context) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val handler = Handler(Looper.getMainLooper())

    private var registered = false
    @Volatile private var running = false
    @Volatile private var ttffMs = -1L
    /** Immutable per-satellite sample published by the receiver callback (~1 Hz). */
    @Volatile private var sats: List<Sat> = emptyList()

    private data class Sat(val type: Int, val used: Boolean, val cn0: Float)

    private val callback = object : GnssStatus.Callback() {
        override fun onStarted() { running = true }

        override fun onStopped() {
            running = false
            sats = emptyList()
        }

        override fun onFirstFix(ttffMillis: Int) { ttffMs = ttffMillis.toLong() }

        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val out = ArrayList<Sat>(status.satelliteCount)
            for (i in 0 until status.satelliteCount) {
                out += Sat(status.getConstellationType(i), status.usedInFix(i), status.getCn0DbHz(i))
            }
            sats = out
            running = true
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val m = manager ?: return
        if (registered) return
        try {
            m.registerGnssStatusCallback(callback, handler)
            registered = true
        } catch (t: Throwable) {
            Log.w(TAG, "registerGnssStatusCallback failed", t)
        }
    }

    fun stop() {
        val m = manager ?: return
        if (!registered) return
        try { m.unregisterGnssStatusCallback(callback) } catch (_: Throwable) {}
        registered = false
        running = false
        sats = emptyList()
    }

    /** True while the platform receiver reports its GNSS engine as running. */
    val receiverRunning: Boolean get() = running

    /**
     * Build the HUD snapshot. Called at 1 Hz from the pipeline thread while the receiver callback
     * publishes an immutable list, so no lock is needed.
     */
    fun snapshot(
        source: String,
        fixAgeMs: Long,
        note: String? = null,
        pref: ConstellationPref = ConstellationPref.ALL,
    ): GnssSnapshot {
        // The constellation preference filters reporting and scoring, never the receiver itself:
        // Android exposes no switch for that (it is a vendor/HAL setting).
        val all = sats.filter { ConstellationFilter.allows(pref, it.type) }
        var used = 0
        // Signal is measured over every satellite in view, not only the ones used in the fix: while
        // the receiver is still searching, C/N0 is the only evidence the antenna sees the sky at all.
        var best = Float.NaN
        var sum = 0f
        var n = 0
        val byType = LinkedHashMap<Int, MutableList<Sat>>()
        for (s in all) {
            byType.getOrPut(s.type) { ArrayList(4) } += s
            if (s.used) used++
            if (s.cn0.isFinite() && s.cn0 > 0f) {
                if (best.isNaN() || s.cn0 > best) best = s.cn0
                sum += s.cn0; n++
            }
        }
        val constellations = byType.entries
            .sortedWith(compareByDescending<Map.Entry<Int, MutableList<Sat>>> { it.value.size }.thenBy { it.key })
            .map { (type, list) ->
                val usedCn0 = list.filter { it.cn0.isFinite() && it.cn0 > 0f }.map { it.cn0 }
                GnssConstellation(
                    GnssQuality.constellationName(type),
                    list.size,
                    list.count { it.used },
                    usedCn0.maxOrNull() ?: Float.NaN,
                )
            }
        return GnssSnapshot(
            source = source,
            health = GnssQuality.health(source.isNotEmpty(), used, fixAgeMs),
            satsInView = all.size,
            satsUsed = used,
            constellations = constellations,
            bestCn0 = best,
            meanCn0 = if (n == 0) Float.NaN else sum / n,
            fixAgeMs = fixAgeMs,
            ttffMs = ttffMs,
            note = note,
        )
    }

    companion object {
        private const val TAG = "GnssMonitor"
    }
}