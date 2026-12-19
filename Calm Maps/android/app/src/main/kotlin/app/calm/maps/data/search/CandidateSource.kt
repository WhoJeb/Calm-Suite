package app.calm.maps.data.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery

/**
 * Where search gets its candidates: the seam between the screens and the search layers (ADR 0006 decision 2).
 * The layers only find candidates; `:core`'s `Search.rank` gates, merges and orders them.
 *
 * Today: [OwnPlacesSource] (Room) and [PhotonCandidateSource] (online); [FakeCandidateSource] for previews and
 * tests. The on-phone index (city downloads' `search.sqlite`, the home state's `gnaf.sqlite`) joins as another
 * local source, through [CandidateSources.of].
 */
interface CandidateSource {
    /** Places that might match [query] near [searchPoint]. May over-return. */
    suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate>

    /** Addresses (and places with an address) within [radiusMetres] of [point], for the reverse lookup. */
    suspend fun near(point: LatLng, radiusMetres: Double): List<Place>
}

/** An online layer couldn't answer (no signal, a timeout, an error page). Search carries on with what's local. */
class OnlineUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

object CandidateSources {
    /** Several local layers asked as one, in order (own places first; the on-phone index slots in after them). */
    fun of(vararg layers: CandidateSource): CandidateSource = object : CandidateSource {
        override suspend fun find(query: ParsedQuery, searchPoint: LatLng) = layers.flatMap { it.find(query, searchPoint) }
        override suspend fun near(point: LatLng, radiusMetres: Double) = layers.flatMap { it.near(point, radiusMetres) }
    }
}
