package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng

/** A finished city map file on the phone: the area it covers and where its `map.pmtiles` is. */
data class OfflineMap(val id: String, val area: Bbox, val path: String, val updatedAt: Long)

/**
 * Which downloaded city map the simple base map draws from, given where the camera looks (ADR 0005 decision 4).
 * A city file only has the tiles of its area, so:
 * - when the whole view is inside a downloaded city, use that city's file, online or not: no requests to the
 *   Protomaps host, and the same map as with no signal;
 * - with no signal, use a city the view touches (the one under the centre first), since the online map can't draw;
 * - otherwise the online map ([choose] returns null).
 * Where downloads overlap, the most recently updated wins.
 */
object OfflineMapChoice {
    fun choose(maps: List<OfflineMap>, view: Bbox?, center: LatLng, online: Boolean): OfflineMap? {
        val newestFirst = maps.sortedByDescending { it.updatedAt }
        if (view == null) return newestFirst.firstOrNull { center in it.area }
        newestFirst.firstOrNull { view in it.area }?.let { return it }
        if (online) return null
        return newestFirst.firstOrNull { center in it.area } ?: newestFirst.firstOrNull { it.area.intersects(view) }
    }
}
