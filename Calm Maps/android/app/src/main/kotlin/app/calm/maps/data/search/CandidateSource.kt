package app.calm.maps.data.search

import androidx.compose.runtime.staticCompositionLocalOf
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery

/**
 * Where search gets its candidates: the seam between the screens and the search layers (ADR 0006 decision 2).
 * The layers only find candidates; `:core`'s `Search.rank` gates, merges and orders them.
 *
 * Today the only implementation is [FakeCandidateSource]. The real ones (own places from Room, the on-phone
 * index files, Photon/Stadia online) plug in here, probably as one source that asks each layer in turn.
 */
interface CandidateSource {
    /** Places that might match [query] near [searchPoint], from every layer that applies. May over-return. */
    suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate>

    /** Addresses (and places with an address) within [radiusMetres] of [point], for the reverse lookup. */
    suspend fun near(point: LatLng, radiusMetres: Double): List<Place>
}

/**
 * The candidate source the screens use. Defaults to the shared fake until `AppContainer` holds a real one;
 * the app shell can then provide it here (or screens can take it from the container).
 */
val LocalCandidateSource = staticCompositionLocalOf<CandidateSource> { FakeCandidateSource.shared }
