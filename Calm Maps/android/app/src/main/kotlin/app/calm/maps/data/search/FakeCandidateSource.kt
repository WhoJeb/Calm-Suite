package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ClosestHouse
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos

/**
 * A small in-memory stand-in for the search layers until the real index exists. It hands every seed to
 * `:core` (which gates and ranks them) and adds closest-house rows the way the on-phone index will
 * (ADR 0006 decision 7), so typed numbers that aren't listed still behave.
 *
 * Seeded with mockup 02's places: Marlowe & Finch and the "12 Smith St"s at their mockup distances from Newtown
 * (14 matches in all, as the mockup's "Show all 14 results" says), plus a few Newtown addresses around mockup
 * 04's dropped pin ("Near 14 Church St"). All of it is made up apart from suburb names and postcodes.
 */
class FakeCandidateSource(
    private val seeds: List<Place> = SEEDS,
    private val search: Search = Search(),
) : CandidateSource {
    private val demoQueryShown = AtomicBoolean(false)

    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> {
        val all = seeds.map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }
        if (query.houseNumber == null) return all
        // The street lookup the real index does through `street_fts`: addresses whose street and suburb match
        // the words, whatever their number; ClosestHouse then places the typed number on each street.
        val streetQuery = query.copy(houseNumber = null, unit = null, unitType = null)
        val onStreet = search.rank(streetQuery, all.filter { !it.place.isNamedPlace }, searchPoint, Instant.EPOCH)
            .map { it.place }
        val closest = ClosestHouse.find(query, onStreet).filter { it.inexact }.map { it.toCandidate(SearchLayer.ON_PHONE_INDEX) }
        return all + closest
    }

    override suspend fun near(point: LatLng, radiusMetres: Double): List<Place> =
        seeds.filter { !it.address.isEmpty && Geo.distanceMetres(point, it.point) <= radiusMetres }

    /**
     * The mockup's query, once per process, so the first visit to Search looks like mockup 02. Goes away with the
     * fake; a real source has no demo text.
     */
    fun takeDemoQuery(): String? = if (demoQueryShown.compareAndSet(false, true)) DEMO_QUERY else null

    companion object {
        const val DEMO_QUERY = "12 smith st"

        /** The one fake the app uses (so the demo query shows once, not once per screen). */
        val shared: FakeCandidateSource by lazy { FakeCandidateSource() }

        /** Where the mockups' "you" stands (King St, Newtown), the same spot the map opens on. */
        val NEWTOWN = LatLng(-33.8978, 151.1794)

        /** Mockup 04's dropped pin (−33.8978, 151.1801). */
        val DROPPED_PIN = LatLng(-33.8978, 151.1801)

        /** A point [north] metres north and [east] metres east of [from] (flat earth; fine for a few km). */
        fun offset(from: LatLng, north: Double, east: Double): LatLng = LatLng(
            from.lat + north / 111_320.0,
            from.lng + east / (111_320.0 * cos(Math.toRadians(from.lat))),
        )

        private fun address(number: String, street: String, locality: String, postcode: String, at: LatLng) = Place(
            point = at,
            address = Address(houseNumber = number, street = street, locality = locality, state = "NSW", postcode = postcode),
            source = PlaceSource.GNAF,
            sourceId = "FAKE_${number}_${street}_$locality".replace(' ', '_'),
        )

        /** Distance [km] towards compass [bearing] (degrees) from Newtown. */
        private fun from(km: Double, bearing: Double): LatLng {
            val r = Math.toRadians(bearing)
            return offset(NEWTOWN, km * 1000 * cos(r), km * 1000 * kotlin.math.sin(r))
        }

        val MARLOWE_AND_FINCH = Place(
            point = offset(NEWTOWN, 0.0, -1100.0),
            address = Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
            name = "Marlowe & Finch",
            category = "cafe",
            source = PlaceSource.OSM,
            sourceId = "node/fake-1",
            // 02 5550 xxxx is set aside for fiction.
            phone = "+61 2 5550 0142",
            website = "https://marloweandfinch.example",
            openingHours = "Mo-Fr 07:00-15:00; Sa,Su 08:00-14:00",
            attributes = mapOf("wheelchair" to "yes", "outdoor_seating" to "yes"),
        )

        val SEEDS: List<Place> = listOf(
            MARLOWE_AND_FINCH,
            // Mockup 02's four visible addresses, then nine further away (14 results with the cafe).
            address("12", "Smith St", "Marrickville", "2204", from(2.3, 225.0)),
            address("12", "Smith St", "Surry Hills", "2010", from(3.4, 45.0)),
            address("12", "Smith St", "Summer Hill", "2130", from(4.1, 270.0)),
            address("12", "Smith St", "Balmain", "2041", from(4.98, 0.0)),
            address("12", "Smith St", "Rozelle", "2039", from(5.8, 350.0)),
            address("12", "Smith St", "Kensington", "2033", from(6.6, 135.0)),
            address("12", "Smith St", "Drummoyne", "2047", from(7.2, 310.0)),
            address("12", "Smith St", "Rockdale", "2216", from(9.1, 185.0)),
            address("12", "Smith St", "Burwood", "2134", from(9.8, 268.0)),
            address("12", "Smith St", "Mosman", "2088", from(10.5, 40.0)),
            address("12", "Smith St", "Ryde", "2112", from(13.4, 318.0)),
            address("12", "Smith St", "Manly", "2095", from(17.0, 45.0)),
            address("12", "Smith St", "Parramatta", "2150", from(20.0, 280.0)),
            // Around mockup 04's pin.
            address("14", "Church St", "Newtown", "2042", offset(DROPPED_PIN, -12.0, 6.0)),
            address("10", "Church St", "Newtown", "2042", offset(DROPPED_PIN, 30.0, -14.0)),
            address("12", "Church St", "Newtown", "2042", offset(DROPPED_PIN, 22.0, -9.0)),
            address("16", "Church St", "Newtown", "2042", offset(DROPPED_PIN, -26.0, 12.0)),
            address("18", "Church St", "Newtown", "2042", offset(DROPPED_PIN, -44.0, 20.0)),
            address("230", "King St", "Newtown", "2042", offset(NEWTOWN, 20.0, -10.0)),
            address("232", "King St", "Newtown", "2042", offset(NEWTOWN, 5.0, -2.0)),
            // A few places for the Australian vocabulary ("servo", "chemist").
            Place(
                point = offset(NEWTOWN, -350.0, 220.0),
                address = Address(houseNumber = "301", street = "King St", locality = "Newtown", state = "NSW", postcode = "2042"),
                name = "King St Service Station", category = "fuel", source = PlaceSource.OSM, sourceId = "node/fake-2",
                openingHours = "24/7", attributes = mapOf("toilets" to "yes"),
            ),
            Place(
                point = offset(NEWTOWN, 120.0, -60.0),
                address = Address(houseNumber = "215", street = "King St", locality = "Newtown", state = "NSW", postcode = "2042"),
                name = "Newtown Corner Pharmacy", category = "pharmacy", source = PlaceSource.OSM, sourceId = "node/fake-3",
                openingHours = "Mo-Sa 08:00-21:00; Su 09:00-18:00",
            ),
        )
    }
}
