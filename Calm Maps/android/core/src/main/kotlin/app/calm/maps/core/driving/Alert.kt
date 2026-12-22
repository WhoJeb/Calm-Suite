package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import java.time.Instant

/**
 * Every kind of Alert (ADR 0008 point 1). Weather types are added later without changing the other fields.
 *
 * @property chipLabel the word the alert chip starts with, as in "Camera 400 m · 60".
 */
enum class AlertType(val chipLabel: String) {
    // Cameras
    FIXED("Camera"),
    RED_LIGHT("Red-light camera"),
    RED_LIGHT_SPEED("Camera"),
    POINT_TO_POINT_ZONE("Point-to-point"),
    MOBILE_APPROVED_SITE("Camera"),

    /** On a published list for a given day or week (SA, WA). */
    MOBILE_SCHEDULED("Camera"),
    TRAILER_SITE("Camera"),
    PHONE_DETECTION_CAMERA("Phone camera"),

    // Hazards
    CRASH("Crash"),
    ROADWORKS("Roadworks"),
    FLOOD("Flood"),
    FIRE("Fire"),
    CLOSURE("Road closed"),

    // The user's own
    RBT_MARKER("RBT"),
}

/** Where an Alert is. */
sealed interface AlertShape {
    data class Point(val at: LatLng) : AlertShape

    /** A stretch of road, e.g. a point-to-point zone or a matched street, in driving order. */
    data class RoadSection(val points: List<LatLng>) : AlertShape

    /**
     * A street and the suburb(s) it was published with, not yet matched to road sections.
     * Never drawn and never alerted on directly (ADR 0008 point 3). [suburbs] may be empty when the
     * list gives none (some ACT rows name only a postcode).
     */
    data class StreetInSuburb(val street: String, val suburbs: List<String>) : AlertShape
}

/**
 * When an Alert applies; either end open when null. [until] is exclusive.
 * An Alert outside its validity is not drawn and never chimes.
 */
data class Validity(val from: Instant? = null, val until: Instant? = null) {
    fun isValidAt(now: Instant): Boolean =
        (from == null || !now.isBefore(from)) && (until == null || now.isBefore(until))

    companion object {
        /** Fixed cameras and approved-site lists: valid until the list itself changes. */
        val ALWAYS = Validity()
    }
}

/** Which reader (or OpenStreetMap, or the user) produced an Alert. */
enum class AlertSource(val state: AuState?) {
    NSW(AuState.NSW),
    VIC(AuState.VIC),
    QLD(AuState.QLD),
    SA(AuState.SA),
    WA(AuState.WA),
    TAS(AuState.TAS),
    ACT(AuState.ACT),
    NT(AuState.NT),
    OPEN_STREET_MAP(null),
    YOU(null),
}

/** The licence an Alert's data was published under, as named on the attribution screen. */
data class Licence(val name: String) {
    companion object {
        val CC_BY_4_0 = Licence("CC BY 4.0")

        /** NSW's datasets say "Creative Commons Attribution" without a version. */
        val CC_BY = Licence("CC BY")
        val OPEN_STREET_MAP = Licence("© OpenStreetMap contributors")

        /** OpenStreetMap's own data, read directly (SA's fixed cameras): credited as "© OpenStreetMap contributors". */
        val ODBL = Licence("ODbL")
        val PERSONAL_USE = Licence("no open licence, personal use")

        /** The user's own RBT markers. */
        val YOURS = Licence("your own, kept on this phone")
    }
}

/**
 * One warning about something on the road (GLOSSARY "Alert", ADR 0008 point 1). Everything after
 * the readers works on Alerts only.
 *
 * @property label the published description, e.g. "Hume Highway, between Murrell Street and Queen Street".
 * @property schoolZone the source flags it as a school-zone camera or site.
 * @property limitKmh a limit the source gives for this spot; usually null, and the route's limit is used.
 * @property travelBearing the direction of travel a camera watches, degrees clockwise from north, when the source says
 *   so in data rather than words (an OpenStreetMap enforcement relation's `from` towards its `to`); null otherwise, and
 *   [CameraDirection] reads the label instead.
 * @property hotspot for a mobile camera site in a state that publishes where cameras were used (SA): how often it was
 *   used in the user's hotspot window, and so how it is shaded. Null where there is no usage data (approved-only lists,
 *   and every other kind).
 */
data class Alert(
    val id: String,
    val type: AlertType,
    val shape: AlertShape,
    val validity: Validity,
    val source: AlertSource,
    val licence: Licence,
    val fetchedAt: Instant,
    val label: String = "",
    val schoolZone: Boolean = false,
    val limitKmh: Int? = null,
    val travelBearing: Double? = null,
    val hotspot: HotspotUse? = null,
)
