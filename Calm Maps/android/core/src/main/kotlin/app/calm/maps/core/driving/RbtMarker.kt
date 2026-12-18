package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Duration
import java.time.Instant

/** How long an RBT marker stays on the map before it has faded out. */
val RBT_MARKER_LIFETIME: Duration = Duration.ofHours(4)

/**
 * A one-tap "RBT seen here" mark (GLOSSARY "RBT marker", ADR 0008 point 6): an Alert from you, kept on
 * the phone only, valid from [seenAt] for [lifetime].
 */
fun rbtMarker(id: String, at: LatLng, seenAt: Instant, lifetime: Duration = RBT_MARKER_LIFETIME): Alert = Alert(
    id = id,
    type = AlertType.RBT_MARKER,
    shape = AlertShape.Point(at),
    validity = Validity(from = seenAt, until = seenAt + lifetime),
    source = AlertSource.YOU,
    licence = Licence.YOURS,
    fetchedAt = seenAt,
    label = "RBT seen here",
)

/** True once the marker's lifetime is over; expired markers can be deleted. */
fun isRbtMarkerExpired(marker: Alert, now: Instant): Boolean {
    val until = marker.validity.until ?: return false
    return !now.isBefore(until)
}

/** How visible the marker is: 1.0 when placed, fading evenly to 0.0 at the end of its lifetime. */
fun rbtMarkerOpacity(marker: Alert, now: Instant): Double {
    val from = marker.validity.from ?: marker.fetchedAt
    val until = marker.validity.until ?: return 1.0
    val total = Duration.between(from, until).toMillis().toDouble()
    if (total <= 0.0) return 0.0
    val left = Duration.between(now, until).toMillis().toDouble()
    return (left / total).coerceIn(0.0, 1.0)
}
