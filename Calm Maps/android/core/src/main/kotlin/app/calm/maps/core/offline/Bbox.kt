package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng

/**
 * A box on the map in WGS 84 degrees: [west] to [east] longitude, [south] to [north] latitude. A city download's
 * area is one of these for now (ADR 0005 allows a drawn polygon later). Boxes across the antimeridian aren't
 * supported: west must be less than east.
 */
data class Bbox(val west: Double, val south: Double, val east: Double, val north: Double) {
    init {
        require(west in -180.0..180.0 && east in -180.0..180.0) { "longitude out of range: $west..$east" }
        require(south in -90.0..90.0 && north in -90.0..90.0) { "latitude out of range: $south..$north" }
        require(west < east && south < north) { "empty box: $west,$south,$east,$north" }
    }

    val center: LatLng get() = LatLng((south + north) / 2, (west + east) / 2)

    operator fun contains(point: LatLng): Boolean = point.lng in west..east && point.lat in south..north

    operator fun contains(other: Bbox): Boolean =
        other.west >= west && other.east <= east && other.south >= south && other.north <= north

    fun intersects(other: Bbox): Boolean =
        other.west < east && other.east > west && other.south < north && other.north > south

    companion object {
        /**
         * A box of about [radiusMetres] each way round [center] (degrees of longitude shrink toward the poles),
         * clipped to the map's edges.
         */
        fun around(center: LatLng, radiusMetres: Double): Bbox {
            val dLat = radiusMetres / METRES_PER_DEGREE
            val cos = kotlin.math.cos(Math.toRadians(center.lat)).coerceAtLeast(0.01)
            val dLng = dLat / cos
            return Bbox(
                west = (center.lng - dLng).coerceAtLeast(-180.0), south = (center.lat - dLat).coerceAtLeast(-85.0),
                east = (center.lng + dLng).coerceAtMost(180.0), north = (center.lat + dLat).coerceAtMost(85.0),
            )
        }

        private const val METRES_PER_DEGREE = 111_320.0
    }
}
