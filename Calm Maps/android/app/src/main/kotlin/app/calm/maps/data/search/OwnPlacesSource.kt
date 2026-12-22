package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.SearchLayer

/**
 * The own-places layer (ADR 0006 decision 2.1): every stored place, saved or recent. There are a few thousand at
 * most, so they are all handed to `:core`, which matches and ranks them in memory; no full-text index.
 */
class OwnPlacesSource(private val stored: suspend () -> List<Place>) : CandidateSource {
    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> =
        stored().map { Candidate(it, SearchLayer.OWN_PLACES) }

    override suspend fun near(point: LatLng, radiusMetres: Double): List<Place> =
        stored().filter { !it.address.isEmpty && Geo.distanceMetres(point, it.point) <= radiusMetres }
}
