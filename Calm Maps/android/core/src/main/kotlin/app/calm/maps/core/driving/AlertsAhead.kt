package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.positionsOnRoute
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToLong

/** How far ahead along the route an Alert can show as a chip. */
const val DEFAULT_ALERT_LOOK_AHEAD_METRES: Double = 1_000.0

/** How far to the side of the route an Alert can be and still count as on it. */
const val ALERT_ON_ROUTE_TOLERANCE_METRES: Double = 30.0

/**
 * The chip beside the Speed ring, e.g. "Camera 400 m · 60".
 *
 * @property distanceMetres unrounded distance from the current position, along the route.
 * @property limitKmh the limit shown after the dot, if known.
 */
data class AlertChip(
    val alert: Alert,
    val distanceMetres: Double,
    val limitKmh: Int?,
    val text: String,
)

/**
 * The next Alert ahead on the route, as a chip (ADR 0008 point 1).
 *
 * Only Alerts valid at [now], drawn as a point or road section within [ALERT_ON_ROUTE_TOLERANCE_METRES]
 * of the route, and starting between [progressMetres] and [lookAheadMetres] past it, count.
 * Unmatched street-in-suburb Alerts never do. A camera at a point must also watch the route's direction of travel
 * ([CameraDirection]): one facing the other way, or on the other carriageway, is passed over.
 *
 * @param route the route's full road shape, in driving order.
 * @param progressMetres how far along the route the car is.
 * @param limitAt the route's speed limit at a distance along it, used when the Alert has no limit of its own.
 */
fun nextAlertAhead(
    route: List<LatLng>,
    progressMetres: Double,
    alerts: List<Alert>,
    now: Instant,
    lookAheadMetres: Double = DEFAULT_ALERT_LOOK_AHEAD_METRES,
    limitAt: (alongMetres: Double) -> Int? = { null },
): AlertChip? {
    val horizon = progressMetres + lookAheadMetres
    val (alert, along) = alerts
        .asSequence()
        .filter { it.validity.isValidAt(now) }
        .mapNotNull { alert -> startOnRoute(route, alert)?.let { alert to it } }
        .filter { (_, along) -> along >= progressMetres && along <= horizon }
        .minByOrNull { (_, along) -> along }
        ?: return null

    val distance = along - progressMetres
    val limit = alert.limitKmh ?: limitAt(along)
    val text = buildString {
        append(alert.type.chipLabel).append(' ').append(formatAlertDistance(distance))
        if (limit != null) append(" · ").append(limit)
    }
    return AlertChip(alert, distance, limit, text)
}

/**
 * Where an Alert starts along the route: a point where it lies (and, for a camera, faces the way the route goes), a
 * road section at its nearest on-route point.
 */
private fun startOnRoute(route: List<LatLng>, alert: Alert): Double? = when (val shape = alert.shape) {
    is AlertShape.Point -> sidedProjections(route, shape.at)
        .filter { it.sideMetres <= ALERT_ON_ROUTE_TOLERANCE_METRES }
        .filter { CameraDirection.watchesRoute(alert, it.bearing, it.rightMetres) }
        .minOfOrNull { it.alongMetres }
    is AlertShape.RoadSection -> zoneSpanOnRoute(route, shape)?.start
    is AlertShape.StreetInSuburb -> null
}

/**
 * Alert chip distances: 50 m steps under 1 km ("350 m"), then tenths of a kilometre ("1.2 km").
 */
fun formatAlertDistance(metres: Double): String {
    val stepped = (metres / 50.0).roundToLong() * 50
    return if (stepped < 1_000) "$stepped m" else String.format(Locale.ROOT, "%.1f km", metres / 1_000.0)
}

/**
 * The stretch of the route a road-section Alert covers (e.g. a point-to-point zone), from its first to
 * its last on-route point; null when its ends aren't on the route.
 */
fun zoneSpanOnRoute(route: List<LatLng>, section: AlertShape.RoadSection): ClosedFloatingPointRange<Double>? {
    if (section.points.isEmpty()) return null
    val first = positionsOnRoute(route, section.points.first(), ALERT_ON_ROUTE_TOLERANCE_METRES).minOrNull()
        ?: return null
    val last = positionsOnRoute(route, section.points.last(), ALERT_ON_ROUTE_TOLERANCE_METRES).maxOrNull()
        ?: return null
    return minOf(first, last)..maxOf(first, last)
}
