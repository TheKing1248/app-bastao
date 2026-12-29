package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock

/**
 * O GPS do celular, sem os serviços do Google e sem internet. Só fica ligado entre [start] e [stop], com a tela
 * dos pontos à vista: gasta bateria.
 */
class Gps(private val context: Context, private val onChange: () -> Unit) : LocationListener {

    enum class State { MISSING, NO_PERMISSION, OFF, ON }

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private var listening = false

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
        manager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0f, this, Looper.getMainLooper())
    }

    fun stop() {
        if (listening) manager?.removeUpdates(this)
        listening = false
        fixes.clear()
    }

    override fun onLocationChanged(location: Location) {
        // Uma posição sem a precisão não diz se serve.
        if (!location.hasAccuracy() || location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
        fixes.addLast(Fix(location.latitude, location.longitude, location.accuracy, location.elapsedRealtimeNanos / 1_000_000))
        while (now() - fixes.first().at > FixRules.GIVE_UP + FixRules.MAX_AGE) if (fixes.size > 1) fixes.removeFirst() else break
        onChange()
    }

    override fun onProviderEnabled(provider: String) = onChange()
    override fun onProviderDisabled(provider: String) = onChange()

    /** Até o Android 9, o sistema chama este método, e o aplicativo fecharia sem ele. */
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    companion object {
        private const val LOST = 10_000L // milésimos
        fun now() = SystemClock.elapsedRealtime()
    }
}
