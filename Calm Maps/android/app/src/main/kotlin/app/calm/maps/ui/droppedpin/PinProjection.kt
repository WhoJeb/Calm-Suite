package app.calm.maps.ui.droppedpin

import app.calm.maps.core.geo.LatLng
import app.calm.maps.ui.map.CameraState
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Where a point sits on screen relative to the map's centre, and back, from [CameraState] alone, so the dropped
 * pin's drag handle and hint can follow the pin without touching MapLibre. MapLibre draws 512dp tiles, so at zoom
 * `z` the world is `512·2^z` dp around; at city scale the map is flat enough for a local linear projection.
 * Tilt is ignored (screens 02–04 never tilt the map).
 *
 * TODO(merge): a `MapController.toScreen` / `fromScreen` pair would be exact; this is the stand-in.
 */
internal object PinProjection {
    private const val EQUATOR_METRES = 40_075_016.686
    private const val METRES_PER_DEGREE = EQUATOR_METRES / 360.0

    fun metresPerDp(lat: Double, zoom: Double): Double = EQUATOR_METRES * cos(Math.toRadians(lat)) / (512.0 * 2.0.pow(zoom))

    /** [point]'s offset in dp (x right, y down) from the camera's target, which MapLibre keeps at the padded centre. */
    fun offsetOf(point: LatLng, camera: CameraState): Pair<Float, Float> {
        val lat = camera.target.lat
        val mpd = metresPerDp(lat, camera.zoom)
        val east = (point.lng - camera.target.lng) * METRES_PER_DEGREE * cos(Math.toRadians(lat))
        val north = (point.lat - camera.target.lat) * METRES_PER_DEGREE
        val b = Math.toRadians(camera.bearing)
        val right = east * cos(b) - north * sin(b)
        val up = east * sin(b) + north * cos(b)
        return (right / mpd).toFloat() to (-up / mpd).toFloat()
    }

    /** The point at offset ([dx], [dy]) dp from the camera's target; null off the earth. */
    fun pointAt(dx: Float, dy: Float, camera: CameraState): LatLng? {
        val lat = camera.target.lat
        val mpd = metresPerDp(lat, camera.zoom)
        val right = dx * mpd
        val up = -dy * mpd
        val b = Math.toRadians(camera.bearing)
        val east = right * cos(b) + up * sin(b)
        val north = -right * sin(b) + up * cos(b)
        return LatLng.orNull(
            camera.target.lat + north / METRES_PER_DEGREE,
            camera.target.lng + east / (METRES_PER_DEGREE * cos(Math.toRadians(lat))),
        )
    }
}
