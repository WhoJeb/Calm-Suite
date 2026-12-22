package app.calm.maps.ui.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import app.calm.maps.core.geo.LatLng
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.UserLocation
import kotlinx.coroutines.launch

/**
 * The locate button's action: asks for location permission the first time, then moves the camera to the phone.
 * It uses the app's one location source; the "you are here" dot itself is drawn by the app shell from that
 * same source. A recent fix moves the map at once; a fresh fix follows.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun rememberLocateAction(map: MapController, dot: Color): () -> Unit {
    val location = LocalAppContainer.current.location
    val scope = rememberCoroutineScope()

    fun show(point: LatLng, heading: Double?) {
        map.setUserLocation(UserLocation(point, heading))
        map.moveTo(point, LOCATE_ZOOM)
    }

    fun locate() {
        location.lastKnown()?.let { show(it.position, it.bearingDegrees) }
        scope.launch { location.current()?.let { show(it.position, it.bearingDegrees) } }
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
