package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi

/**
 * O GPS do celular, sem os serviços do Google e sem internet. Só fica ligado entre [start] e [stop], com a tela
 * dos pontos à vista: gasta bateria.
 */
class Gps(private val context: Context, private val onChange: () -> Unit) : LocationListener {

    enum class State { MISSING, NO_PERMISSION, OFF, ON }

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private var listening = false

    /** Os satélites; nulo se o aparelho ainda não disse, ou no Android 6, que não diz por este caminho. */
    var sky: Sky? = null
        private set

    /** As últimas posições, a mais nova no fim. */
    val fixes = ArrayDeque<Fix>()

    val state: State
        get() = when {
            manager == null || LocationManager.GPS_PROVIDER !in manager.allProviders -> State.MISSING
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> State.NO_PERMISSION
            !manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> State.OFF
            else -> State.ON
        }

    /** A posição de agora, ou nulo se o sinal sumiu. */
    val current: Fix? get() = fixes.lastOrNull()?.takeIf { now() - it.at < LOST }

    @SuppressLint("MissingPermission") // conferida em state
    fun start() {
        if (listening || state == State.MISSING || state == State.NO_PERMISSION) return
        listening = true
        if (Build.VERSION.SDK_INT >= 24) SatelliteWatch.start(this)
        manager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0f, this, Looper.getMainLooper())
    }

    fun stop() {
        if (listening) manager?.removeUpdates(this)
        if (listening && Build.VERSION.SDK_INT >= 24) SatelliteWatch.stop(this)
        sky = null
        listening = false
        fixes.clear()
    }

    override fun onLocationChanged(location: Location) {
        // Uma posição sem a precisão não diz se serve.
        if (!location.hasAccuracy() || location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
        fixes.addLast(Fix(location.latitude, location.longitude, location.accuracy, location.elapsedRealtimeNanos / 1_000_000,
            if (location.hasAltitude()) location.altitude else null))
        while (now() - fixes.first().at > FixRules.GIVE_UP + FixRules.MAX_AGE) if (fixes.size > 1) fixes.removeFirst() else break
        onChange()
    }

    override fun onProviderEnabled(provider: String) = onChange()
    override fun onProviderDisabled(provider: String) = onChange()

    /** Até o Android 9, o sistema chama este método, e o aplicativo fecharia sem ele. */
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    /** O estado dos satélites existe desde o Android 7: fica à parte, para o Android 6 nem tentar carregar. */
    @RequiresApi(24)
    private object SatelliteWatch {
        private val callbacks = java.util.WeakHashMap<Gps, GnssStatus.Callback>()

        @SuppressLint("MissingPermission") // conferida em state
        fun start(gps: Gps) {
            val callback = object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    gps.sky = Sky((0 until status.satelliteCount).filter { status.getCn0DbHz(it) > 0f || status.usedInFix(it) }
                        .map { Satellite(systemName(status.getConstellationType(it)), status.getCn0DbHz(it), status.usedInFix(it)) })
                    gps.onChange()
                }
            }
            callbacks[gps] = callback
            @Suppress("DEPRECATION") // o que recebe um Executor só existe desde o Android 11
            gps.manager?.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        }

        fun stop(gps: Gps) {
            callbacks.remove(gps)?.let { gps.manager?.unregisterGnssStatusCallback(it) }
        }

        private fun systemName(type: Int) = when (type) {
            GnssStatus.CONSTELLATION_GPS -> "GPS"
            GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
            GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
            GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
            else -> "Outros"
        }
    }

    companion object {
        private const val LOST = 10_000L // milésimos
        fun now() = SystemClock.elapsedRealtime()
    }
}
