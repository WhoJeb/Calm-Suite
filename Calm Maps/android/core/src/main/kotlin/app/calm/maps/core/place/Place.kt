package app.calm.maps.core.place

import app.calm.maps.core.search.Normalise
import java.time.Instant
import java.util.UUID

/** Where a [Place] record came from (ADR 0006 decision 1). Photon answers are OSM objects, so they get [OSM]. */
enum class PlaceSource { USER, OSM, GNAF, OVERTURE, FOURSQUARE, STADIA, GOOGLE_LINK }

/** A WGS 84 point. */
data class LatLon(val lat: Double, val lon: Double)

/**
 * A street address split into its parts (ADR 0006 decision 1).
 *
 * [street] is the display form with the abbreviated type (`Smith St`, `St Kilda Rd`); [locality] is the
 * suburb, town or city; [state] is the short code in Australia (`NSW`, `VIC`); [country] is ISO 3166-1 alpha-2.
 * [houseNumber] keeps ranges as typed (`12-14`). [level] is kept for display only, never to find the spot.
 */
data class Address(
    val unit: String? = null,
    val unitType: String? = null,
    val level: String? = null,
    val houseNumber: String? = null,
    val street: String? = null,
    val locality: String? = null,
    val state: String? = null,
    val postcode: String? = null,
    val country: String = "AU",
) {
    /** The normalised `unit|number|street|locality|postcode|country`, used to remove duplicates and find address fixes. */
    val addressKey: String
        get() = listOf(
            unit?.let(Normalise::text).orEmpty(),
            houseNumber?.let(Normalise::text)?.replace(" ", "").orEmpty(),
            street?.let(Normalise::street).orEmpty(),
            locality?.let(Normalise::text).orEmpty(),
            postcode?.trim().orEmpty(),
            country.lowercase(),
        ).joinToString("|")

    val isEmpty: Boolean
        get() = houseNumber == null && street == null && locality == null && state == null && postcode == null
}

/**
 * The one record for any spot the app knows: a dropped pin, a search result, a recent, Home and Work, the
 * parking spot, a trip stop (GLOSSARY "Place", ADR 0006 decision 1). [id] and the timestamps are set only
 * once the place is stored; a result that is only shown has none.
 *
 * [attributes] holds the index's place attributes (`toilets=yes`) that category modifiers filter on.
 */
data class Place(
    val lat: Double,
    val lon: Double,
    val address: Address = Address(),
    val name: String? = null,
    val category: String? = null,
    val source: PlaceSource,
    val sourceId: String? = null,
    val id: UUID? = null,
    val label: String? = null,
    val note: String? = null,
    val lists: Set<String> = emptySet(),
    val icon: String? = null,
    val correctedByUser: Boolean = false,
    val lastUsed: Instant? = null,
    val useCount: Int = 0,
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
    val brand: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
) {
    val point: LatLon get() = LatLon(lat, lon)

    val addressKey: String get() = address.addressKey

    /** In the own-places layer for its own sake: saved in a list, labelled, noted, or an address fix. */
    val isOwn: Boolean
        get() = lists.isNotEmpty() || label != null || note != null || correctedByUser

    /** A place (named or categorised), as opposed to a bare address. Places get a third result line. */
    val isNamedPlace: Boolean
        get() = name != null || category != null
}
