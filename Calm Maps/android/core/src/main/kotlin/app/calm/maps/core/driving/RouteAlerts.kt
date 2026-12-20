package app.calm.maps.core.driving

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.RouteIndex
import java.time.Instant

/**
 * The Alerts on one route and where each starts along it, worked out once per route and alert list, so each fix only
 * looks ahead from the car (ADR 0008 amendment 2026-12-20 (5)).
 *
 * Working out where every street site, zone and camera lies on a long route is the costly part: thousands of SA street
 * sites, each many points, against thousands of route segments. Doing it on every fix, on the main thread, froze the
 * app as a drive started. Here it is done once: Alerts whose shapes don't come near the route are passed over first
 * ([RouteIndex.touches]), and the rest are found through the route's grid of segments ([RouteIndex]); [next] is then a
 * search through a sorted list. The answers are [nextAlertAhead]'s, alert for alert and metre for metre.
 *
 * Build it off the main thread; [next] is cheap enough for every fix.
 *
 * @param route the route's full road shape, in driving order.
 */
class RouteAlerts(val route: List<LatLng>, alerts: List<Alert>) {
    private val index = RouteIndex(route, ALERT_ON_ROUTE_TOLERANCE_METRES)

    /** Each Alert on the route with where it starts, nearest the route's start first (ties keep the list's order). */
    private val onRoute: List<Pair<Alert, Double>> = alerts
        .mapNotNull { alert -> startOnRoute(alert)?.let { alert to it } }
        .sortedBy { it.second }

    private val starts = DoubleArray(onRoute.size) { onRoute[it].second }

    /** How many Alerts lie on the route, whatever their validity. */
    val size: Int get() = onRoute.size

    /**
     * The next Alert ahead, as a chip: as [nextAlertAhead] with this route and list.
     *
     * @param progressMetres how far along the route the car is.
     * @param limitAt the route's speed limit at a distance along it, used when the Alert has no limit of its own.
     */
    fun next(
        progressMetres: Double,
        now: Instant,
        lookAheadMetres: Double = DEFAULT_ALERT_LOOK_AHEAD_METRES,
        limitAt: (alongMetres: Double) -> Int? = { null },
    ): AlertChip? {
        val horizon = progressMetres + lookAheadMetres
        var i = firstAtOrAfter(progressMetres)
        while (i < onRoute.size && starts[i] <= horizon) {
            val (alert, along) = onRoute[i]
            if (alert.validity.isValidAt(now)) return chip(alert, along, progressMetres, limitAt)
            i++
        }
        return null
    }

    /** The first index whose start is at or past [metres]. */
    private fun firstAtOrAfter(metres: Double): Int {
        var lo = 0
        var hi = starts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] < metres) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * Where an Alert starts along the route: a point where it lies (and, for a camera, faces the way the route goes), a
     * road section at its nearest on-route point.
     */
    private fun startOnRoute(alert: Alert): Double? = when (val shape = alert.shape) {
        is AlertShape.Point -> if (!nearRoute(listOf(shape.at))) null else index.besideOf(shape.at)
            .filter { CameraDirection.watchesRoute(alert, it.bearing, it.rightMetres) }
            .minOfOrNull { it.alongMetres }
        is AlertShape.RoadSection -> when {
            !nearRoute(shape.points) -> null
            alert.type in STREET_SITE_TYPES -> streetSiteStart(shape)
            else -> zoneSpanOnRoute(index, shape)?.start
        }
        is AlertShape.StreetInSuburb -> null
    }

    /** Whether any of [points]' bounding box comes within the tolerance of the route. */
    private fun nearRoute(points: List<LatLng>): Boolean {
        if (points.isEmpty()) return false
        var south = Double.MAX_VALUE
        var north = -Double.MAX_VALUE
        var west = Double.MAX_VALUE
        var east = -Double.MAX_VALUE
        for (p in points) {
            if (p.lat < south) south = p.lat
            if (p.lat > north) north = p.lat
            if (p.lng < west) west = p.lng
            if (p.lng > east) east = p.lng
        }
        return index.touches(south, west, north, east)
    }

    /**
     * Where the route joins a matched street site: the first stretch of at least [STREET_SITE_MIN_OVERLAP_METRES] where
     * the street lies along the route, from its start. A street is drawn whole within its suburb, so the route may join
     * it part way, leave it before its end, or only cross it; a zone's both-ends rule ([zoneSpanOnRoute]) would miss
     * the first two.
     */
    private fun streetSiteStart(section: AlertShape.RoadSection): Double? {
        val along = sampleLine(section.points, STREET_SAMPLE_METRES)
            .flatMap { index.positionsOf(it) }
            .sorted()
        if (along.isEmpty()) return null
        var runStart = along.first()
        var previous = runStart
        for (a in along.drop(1) + Double.MAX_VALUE) {
            if (a - previous > 2 * STREET_SAMPLE_METRES) {
                if (previous - runStart >= STREET_SITE_MIN_OVERLAP_METRES) return runStart
                runStart = a
            }
            previous = a
        }
        return null
    }

    internal companion object {
        /** Kinds whose road sections are whole streets matched from a list (ADR 0008 point 3), not zones with set ends. */
        val STREET_SITE_TYPES = setOf(AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE)

        /** How far apart a matched street is sampled to see where the route runs along it. */
        const val STREET_SAMPLE_METRES = 20.0

        /** [points] with extra points put in so none are more than [stepMetres] apart. */
        fun sampleLine(points: List<LatLng>, stepMetres: Double): List<LatLng> {
            if (points.size < 2) return points
            val out = ArrayList<LatLng>()
            for (i in 0 until points.size - 1) {
                val a = points[i]
                val b = points[i + 1]
                val steps = maxOf(1, kotlin.math.ceil(Geo.distanceMetres(a, b) / stepMetres).toInt())
                for (k in 0 until steps) {
                    val t = k.toDouble() / steps
                    out += LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
                }
            }
            out += points.last()
            return out
        }

        fun chip(alert: Alert, along: Double, progressMetres: Double, limitAt: (Double) -> Int?): AlertChip {
            val distance = along - progressMetres
            val limit = alert.limitKmh ?: limitAt(along)
            val text = buildString {
                append(alert.type.chipLabel).append(' ').append(formatAlertDistance(distance))
                if (limit != null) append(" · ").append(limit)
            }
            return AlertChip(alert, distance, limit, text)
        }
    }
}

/** [zoneSpanOnRoute] through a route's [index]. */
internal fun zoneSpanOnRoute(index: RouteIndex, section: AlertShape.RoadSection): ClosedFloatingPointRange<Double>? {
    if (section.points.isEmpty()) return null
    val first = index.positionsOf(section.points.first(), ALERT_ON_ROUTE_TOLERANCE_METRES).minOrNull() ?: return null
    val last = index.positionsOf(section.points.last(), ALERT_ON_ROUTE_TOLERANCE_METRES).maxOrNull() ?: return null
    return minOf(first, last)..maxOf(first, last)
}
