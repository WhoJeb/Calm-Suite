package app.calm.maps.data.search

import androidx.compose.runtime.staticCompositionLocalOf
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng

/**
 * Where the phone is, as far as search needs it: the last fix, or null when unknown (no permission, no fix yet).
 * A small seam so search doesn't depend on how location is got; the app's location code (`data/location/`) provides
 * the real one through [LocalLocationProvider].
 */
fun interface LocationProvider {
    fun lastKnown(): LatLng?

    companion object {
        /** Location unknown: distances are measured from the map centre. */
        val NONE = LocationProvider { null }
    }
}

/** The location the screens measure from. Defaults to [LocationProvider.NONE] until the app shell provides one. */
val LocalLocationProvider = staticCompositionLocalOf { LocationProvider.NONE }

/** Where search measures from and searches around (ADR 0006 decisions 5 and 6). */
data class SearchPoints(
    /** Where distances and directions are measured from: the user, else the map centre. */
    val origin: LatLng,
    /** True when [origin] is the map centre ("Distances from map centre"). */
    val fromMapCentre: Boolean,
    /** The point results are ranked and biased around. */
    val searchPoint: LatLng,
) {
    companion object {
        /** The user's location counts as on the visible map when the map centre is this close to it. */
        const val ON_MAP_METRES = 2_000.0

        /**
         * Distances from the user when known, else the map centre. The search point is the user while the map is still
         * around them, else (once the map has been moved away) the map centre.
         */
        fun of(location: LatLng?, mapCentre: LatLng): SearchPoints = when {
            location == null -> SearchPoints(mapCentre, fromMapCentre = true, searchPoint = mapCentre)
            Geo.distanceMetres(location, mapCentre) <= ON_MAP_METRES -> SearchPoints(location, fromMapCentre = false, searchPoint = location)
            else -> SearchPoints(location, fromMapCentre = false, searchPoint = mapCentre)
        }
    }
}
