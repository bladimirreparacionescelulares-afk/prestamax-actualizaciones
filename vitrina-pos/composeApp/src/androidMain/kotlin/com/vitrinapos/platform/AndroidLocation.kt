package com.vitrinapos.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * La ubicación del mensajero con el LocationManager de Android (sin servicios de Google ni llave): GPS y red, una lectura
 * cada 30 segundos o 20 metros mientras está escuchando. Solo con la app abierta.
 */
@Composable
actual fun rememberLocationTracker(): LocationTracker {
    val context = LocalContext.current
    val holder = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r.values.any { it }
        holder[0]?.invoke(ok); holder[0] = null
    }
    val tracker = remember(launcher) { AndroidLocationTracker(context.applicationContext) { cb -> holder[0] = cb
        launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) } }
    DisposableEffect(tracker) { onDispose { tracker.stop() } }
    return tracker
}

private class AndroidLocationTracker(private val context: Context, private val ask: ((Boolean) -> Unit) -> Unit) : LocationTracker {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    @Volatile private var latest: Location? = null
    private var listening = false
    private val listener = LocationListener { loc -> if (latest == null || loc.time >= (latest?.time ?: 0)) latest = loc }

    override val supported: Boolean get() = lm != null

    override fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun request(onResult: (Boolean) -> Unit) { if (granted()) onResult(true) else ask(onResult) }

    @SuppressLint("MissingPermission")
    override fun start() {
        val m = lm ?: return
        if (listening || !granted()) return
        listening = true
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (m.isProviderEnabled(p)) {
                    m.getLastKnownLocation(p)?.let { l -> if (latest == null || l.time > (latest?.time ?: 0)) latest = l }
                    m.requestLocationUpdates(p, 30_000L, 20f, listener, Looper.getMainLooper())
                }
            }
        }
    }

    override fun stop() {
        if (!listening) return
        listening = false
        runCatching { lm?.removeUpdates(listener) }
    }

    override fun last(): Pair<Double, Double>? = latest?.let { it.latitude to it.longitude }
}
