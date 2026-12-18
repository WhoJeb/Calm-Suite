package app.calm.maps.core.links

/** A WGS 84 position. Latitude is within ±90 and longitude within ±180. */
data class GeoPoint(val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0) { "latitude out of range: $lat" }
        require(lon in -180.0..180.0) { "longitude out of range: $lon" }
    }
}

/** What a link or a piece of shared text points at (ADR 0006 decision 9). */
sealed interface LinkTarget {
    /** A spot on the map, with the name the link gave it and the zoom it asked for, when known. */
    data class Coordinate(val point: GeoPoint, val label: String? = null, val zoom: Double? = null) : LinkTarget

    /** Text to run through the normal search. */
    data class Query(val text: String) : LinkTarget

    /**
     * A short link that only says where it goes once followed (one request, no cookies, without
     * loading the page). The app follows [url] and parses where it lands; with no signal it keeps
     * the link and opens it when back online.
     */
    data class NeedsExpanding(val url: String) : LinkTarget
}
