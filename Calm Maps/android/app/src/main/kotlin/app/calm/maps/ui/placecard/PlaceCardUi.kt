package app.calm.maps.ui.placecard

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.OpeningHours
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Emphasis
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.Segment
import app.calm.maps.core.search.TimeZones
import java.time.Instant

/** Everything mockup 03's card says about one place. */
internal data class PlaceCardUi(
    /** `Cafe · Newtown`. */
    val eyebrow: String,
    /** `Marlowe & Finch`. */
    val title: String,
    /** The full address, always written out: `12 Smith St, Newtown NSW 2042`. */
    val address: String?,
    /** `Open now` (teal) `· closes 3 pm · 1.1 km W`. */
    val status: List<Segment>,
    /** Typical drive time for the Directions button (`4 min`); null until routing exists. */
    val driveTime: String?,
    val hoursToday: String?,
    val hoursOther: String?,
    val hoursWeek: List<String>,
    /** `Step-free entry · outdoor seating`. */
    val access: String?,
    /** `From OpenStreetMap`. */
    val sourceLine: String,
    val canSuggestFix: Boolean,
    val phone: String?,
    val website: String?,
) {
    companion object {
        private const val DOT = " \u00B7 "

        /**
         * The card for [place]. [from] is where the distance is measured from (the user, else the map centre);
         * [now] decides open-now and the hours, in the place's own time zone.
         */
        fun of(place: Place, from: LatLng?, now: Instant, driveTime: String? = null): PlaceCardUi {
            val local = now.atZone(TimeZones.forPlace(place)).toLocalDateTime()
            val hours = HoursText.parse(place.openingHours)
            val open = place.openingHours?.let { OpeningHours.isOpen(it, local) }
            val status = listOfNotNull(
                open?.let { if (it) Segment("Open now", Emphasis.OPEN_NOW) else Segment("Closed") },
                hours?.status(local)?.takeIf { open != null }?.let { Segment(it) },
                from?.let { Segment(ResultLineFormatter.distanceAndDirection(it, place.point)) },
            ).flatMapIndexed { i, s -> if (i == 0) listOf(s) else listOf(Segment(DOT), s) }

            val kind = place.category?.let { Categories.displayName(it) } ?: if (place.isNamedPlace) "Place" else "Address"
            return PlaceCardUi(
                eyebrow = listOfNotNull(kind, place.address.locality).joinToString(DOT),
                title = place.label ?: place.name ?: ResultLineFormatter.streetLine(place.address) ?: place.address.locality ?: "Place",
                address = fullAddress(place),
                status = status,
                driveTime = driveTime,
                hoursToday = hours?.today(local.toLocalDate()),
                hoursOther = hours?.otherDays(local.toLocalDate()),
                hoursWeek = hours?.week().orEmpty(),
                access = access(place.attributes),
                sourceLine = sourceLine(place.source),
                canSuggestFix = place.source != PlaceSource.USER,
                phone = place.phone,
                website = place.website,
            )
        }

        /**
         * The whole address on one line, in `:core`'s format. `ResultLineFormatter` leaves the street off line 2 when
         * line 1 already shows it, so it is asked about the place under a stand-in name.
         * TODO(core): a `ResultLineFormatter.fullAddress(Address)` would make this direct.
         */
        fun fullAddress(place: Place): String? {
            if (place.address.isEmpty) return null
            val named = place.copy(label = null, name = "\u0000", category = null, openingHours = null)
            return ResultLineFormatter.format(named, from = null, now = null).line2Text.ifEmpty { null }
        }

        /** OSM's accessibility and seating tags, in words. */
        private fun access(attributes: Map<String, String>): String? {
            val parts = listOfNotNull(
                when (attributes["wheelchair"]) {
                    "yes" -> "step-free entry"
                    "limited" -> "partly step-free"
                    else -> null
                },
                "outdoor seating".takeIf { attributes["outdoor_seating"] == "yes" },
                "toilets".takeIf { attributes["toilets"] == "yes" },
            )
            return parts.joinToString(DOT).replaceFirstChar { it.uppercase() }.ifEmpty { null }
        }

        private fun sourceLine(source: PlaceSource): String = when (source) {
            PlaceSource.OSM -> "From OpenStreetMap"
            PlaceSource.GNAF -> "From G-NAF"
            PlaceSource.OVERTURE -> "From Overture Maps"
            PlaceSource.FOURSQUARE -> "From Foursquare"
            PlaceSource.STADIA -> "From Stadia Maps"
            PlaceSource.GOOGLE_LINK -> "From a Google Maps link"
            PlaceSource.USER -> "Your own place"
        }
    }
}
