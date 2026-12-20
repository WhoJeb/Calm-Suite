package app.calm.maps.core.place

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.Normalise
import java.time.Instant
import java.util.UUID

/** Where a [Place] record came from (ADR 0006 decision 1). Photon answers are OSM objects, so they get [OSM]. */
enum class PlaceSource { USER, OSM, GNAF, OVERTURE, FOURSQUARE, STADIA, GOOGLE_LINK }

/**
 * A street address split into its parts (ADR 0006 decision 1).
 *
 * [street] is the display form with the abbreviated type (`Smith St`, `St Kilda Rd`); [locality] is the
 * suburb, town or city; [state] is the short code in Australia (`NSW`, `VIC`) and free text elsewhere (`TX`,
 * `Chongqing`), so it stays a string; [auState] reads it as an [AuState]. [country] is ISO 3166-1 alpha-2.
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

    /** [state] as an Australian state, for an Australian address with a known state code; else null. */
    val auState: AuState?
        get() = if (country.equals("AU", ignoreCase = true)) AuState.fromCode(state) else null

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
    val point: LatLng,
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
    /**
     * Kept as a saved place though nothing else keeps it: it was taken out of its last list, or its list was
     * deleted (ADR 0006 amendment 2026-12-20).
     */
    val kept: Boolean = false,
) {
    val lat: Double get() = point.lat
    val lng: Double get() = point.lng

    val addressKey: String get() = address.addressKey

    /** In the own-places layer for its own sake: saved in a list, labelled, noted, an address fix, or [kept]. */
    val isOwn: Boolean
        get() = lists.isNotEmpty() || label != null || note != null || correctedByUser || kept

    /** A place (named or categorised), as opposed to a bare address. Places get a third result line. */
    val isNamedPlace: Boolean
        get() = name != null || category != null
}
