package app.calm.maps.ui.droppedpin

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.data.search.NearestAddress
import app.calm.maps.data.search.PlaceSearch

/** What mockup 04's card says about a dropped pin. */
internal data class DroppedPinUi(
    /** `Near 14 Church St`. */
    val title: String,
    /** `Newtown NSW 2042 · 1.1 km E`. */
    val subtitle: String,
    /** `−33.8978, 151.1801`. */
    val coordinates: String,
    /** What tapping the coordinates copies. */
    val clipText: String,
) {
    companion object {
        /** Closer than this, the pin is on the address itself and loses the "Near". */
        const val ON_ADDRESS_METRES = 10.0

        /**
         * The card for a pin at [pin]. [nearest] is the reverse lookup's answer (null: nothing within
         * [PlaceSearch.NEAR_RADIUS_METRES]); [from] is where the distance is measured from.
         */
        fun of(pin: LatLng, nearest: NearestAddress?, from: LatLng?): DroppedPinUi {
            val street = nearest?.let { ResultLineFormatter.streetLine(it.place.address) }
            val title = when {
                street == null -> "No address nearby"
                nearest.metres < ON_ADDRESS_METRES -> street
                else -> "Near $street"
            }
            val subtitle = listOfNotNull(
                nearest?.let { localityLine(it.place) },
                from?.let { ResultLineFormatter.distanceAndDirection(it, pin) },
            ).joinToString(" \u00B7 ")
            return DroppedPinUi(title, subtitle, PlaceSearch.coordinateText(pin), PlaceSearch.coordinateClipText(pin))
        }

        /** `Newtown NSW 2042`, in `:core`'s format: the address with its street taken off. */
        private fun localityLine(place: Place): String? {
            val suburbOnly = Place(place.point, place.address.copy(unit = null, unitType = null, level = null, houseNumber = null, street = null), source = place.source)
            return ResultLineFormatter.format(suburbOnly, from = null, now = null).line2Text.ifEmpty { null }
        }

        /** The place a trip or a share goes to: the pin itself, with the address when it stands on one (within 30 m). */
        fun placeFor(pin: LatLng, nearest: NearestAddress?): Place = Place(
            point = pin,
            address = nearest?.takeIf { it.metres <= PlaceSearch.AT_ADDRESS_METRES }?.place?.address ?: Address(),
            source = PlaceSource.USER,
        )
    }
}
