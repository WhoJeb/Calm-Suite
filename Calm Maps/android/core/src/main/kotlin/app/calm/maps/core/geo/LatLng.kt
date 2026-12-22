package app.calm.maps.core.geo

/**
 * A point on the map in WGS 84 degrees: the one coordinate type in `:core`. Latitude is within ±90 and
 * longitude within ±180; anything else throws. Readers of untrusted text use [orNull].
 */
data class LatLng(val lat: Double, val lng: Double) {
    init {
        require(lat in -90.0..90.0) { "latitude out of range: $lat" }
        require(lng in -180.0..180.0) { "longitude out of range: $lng" }
    }

    companion object {
        /** The point, or null when either value is out of range (or not a number). */
        fun orNull(lat: Double, lng: Double): LatLng? =
            if (lat in -90.0..90.0 && lng in -180.0..180.0) LatLng(lat, lng) else null
    }
}
