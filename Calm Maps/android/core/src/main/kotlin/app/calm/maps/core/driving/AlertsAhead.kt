package app.calm.maps.core.driving

import app.calm.maps.core.geo.Geo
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
 * Unmatched street-in-suburb Alerts never do; a matched one counts where the route joins its street. A camera at a point must also watch the route's direction of travel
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
    is AlertShape.RoadSection ->
        if (alert.type in STREET_SITE_TYPES) streetSiteStartOnRoute(route, shape) else zoneSpanOnRoute(route, shape)?.start
    is AlertShape.StreetInSuburb -> null
}

/** Kinds whose road sections are whole streets matched from a list (ADR 0008 point 3), not zones with set ends. */
private val STREET_SITE_TYPES = setOf(AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE)

/** How far apart a matched street is sampled to see where the route runs along it. */
private const val STREET_SAMPLE_METRES = 20.0

/** How long the route must run along a matched street for it to count: crossing it at a corner doesn't. */
const val STREET_SITE_MIN_OVERLAP_METRES = 60.0

/**
 * Where the route joins a matched street site: the first stretch of at least [STREET_SITE_MIN_OVERLAP_METRES] where
 * the street lies along the route, from its start. A street is drawn whole within its suburb, so the route may join
 * it part way, leave it before its end, or only cross it; a zone's both-ends rule ([zoneSpanOnRoute]) would miss the
 * first two.
 */
private fun streetSiteStartOnRoute(route: List<LatLng>, section: AlertShape.RoadSection): Double? {
    val along = sampleLine(section.points, STREET_SAMPLE_METRES)
        .flatMap { positionsOnRoute(route, it, ALERT_ON_ROUTE_TOLERANCE_METRES) }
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

/** [points] with extra points put in so none are more than [stepMetres] apart. */
private fun sampleLine(points: List<LatLng>, stepMetres: Double): List<LatLng> {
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

/** Mobile camera kinds: approved sites, published schedules (SA, WA) and trailer sites. */
val MOBILE_CAMERA_TYPES: Set<AlertType> = setOf(AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE)

/**
 * The alerts a drive looks ahead through. With [mobileSiteAlerts] off (the user's switch in Driving data), mobile
 * camera sites still draw on the map but never raise the "Camera 400 m" chip; fixed cameras and RBT markers do.
 * A site with usage data that wasn't used in the hotspot window (drawn faint by "Show all approved sites") never alerts.
 */
fun alertsForDrive(alerts: List<Alert>, mobileSiteAlerts: Boolean): List<Alert> =
    if (mobileSiteAlerts) alerts.filterNot { it.hotspot?.days == 0 } else alerts.filterNot { it.type in MOBILE_CAMERA_TYPES }
