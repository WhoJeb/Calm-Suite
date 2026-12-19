package app.calm.maps.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.calm.maps.core.geo.LatLng
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapPin
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Where the phone is, from the platform's [LocationManager] (no Play services, no new dependency). Fused when the
 * phone has it, else GPS (with fine permission) or network.
 */
internal class DeviceLocation(context: Context) {
    private val appContext = context.applicationContext
    private val manager: LocationManager = appContext.getSystemService(LocationManager::class.java)

    fun hasFine(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermission(): Boolean = hasFine() || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** The freshest last-known fix, if it is under [maxAgeMs] old: instant, for a first camera move. */
    @SuppressLint("MissingPermission")
    fun recent(maxAgeMs: Long = 2 * 60_000L): LatLng? {
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        return providers().mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { now - it.time <= maxAgeMs }
            .maxByOrNull { it.time }
            ?.toLatLng()
    }

    /** A fresh fix, or null when there is no permission, no provider on, or none within [timeoutMs]. */
    @SuppressLint("MissingPermission")
    suspend fun current(timeoutMs: Long = 10_000L): LatLng? {
        if (!hasPermission()) return null
        val provider = providers().firstOrNull() ?: return null
        val fix: Location? = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, appContext.mainExecutor) { location -> cont.resume(location) }
            }
        }
        return fix?.toLatLng()
    }

    private fun providers(): List<String> = buildList {
        add(LocationManager.FUSED_PROVIDER)
        if (hasFine()) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { manager.hasProvider(it) && manager.isProviderEnabled(it) }

    private fun granted(permission: String) =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun Location.toLatLng(): LatLng? = LatLng.orNull(latitude, longitude)
}

/** The "you are here" dot's pin group. TODO(map): a real location puck in MapController (teal dot, halo, heading cone). */
internal const val LOCATION_PIN_GROUP = "location"

/**
 * The locate button's action: asks for location permission the first time, then moves the camera to the phone
 * and marks it with a teal dot. A last-known fix moves the map at once; the fresh fix follows.
 */
@Composable
internal fun rememberLocateAction(map: MapController, dot: Color): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val location = remember(context) { DeviceLocation(context) }

    fun show(point: LatLng, zoom: Double?) {
        map.setPins(LOCATION_PIN_GROUP, listOf(MapPin("me", point, dot)))
        map.moveTo(point, zoom)
    }

    fun locate() {
        location.recent()?.let { show(it, LOCATE_ZOOM) }
        scope.launch { location.current()?.let { show(it, LOCATE_ZOOM) } }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) locate()
    }
    return {
        if (location.hasPermission()) locate()
        else launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
}

private const val LOCATE_ZOOM = 16.0
