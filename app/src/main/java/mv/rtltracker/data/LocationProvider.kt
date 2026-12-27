package mv.rtltracker.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import mv.rtltracker.core.GeoPoint2
import kotlin.coroutines.resume

/** One fix per request. The app never subscribes to continuous location updates. */
class LocationProvider(private val context: Context) {
    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasPermission() = granted(Manifest.permission.ACCESS_COARSE_LOCATION) ||
        granted(Manifest.permission.ACCESS_FINE_LOCATION)

    @SuppressLint("MissingPermission")
    suspend fun current(): GeoPoint2? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 31) "fused" else null,
            LocationManager.NETWORK_PROVIDER,
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) LocationManager.GPS_PROVIDER else null,
        ).firstOrNull { it in manager.allProviders && manager.isProviderEnabled(it) } ?: return null
        return suspendCancellableCoroutine { continuation ->
            val signal = android.os.CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            LocationManagerCompat.getCurrentLocation(
                manager, provider, signal, ContextCompat.getMainExecutor(context),
            ) { location ->
                if (continuation.isActive) {
                    continuation.resume(location?.let { GeoPoint2(it.latitude, it.longitude) })
                }
            }
        }
    }
}
