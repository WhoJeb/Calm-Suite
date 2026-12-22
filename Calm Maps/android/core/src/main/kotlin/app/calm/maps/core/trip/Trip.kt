package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import java.time.LocalDateTime

/**
 * One place in a [Trip], in order (GLOSSARY "Stop").
 *
 * [position] is where the router goes: usually [place]'s own point, but a stop can be a bare spot with no
 * record (a point tapped while planning). [place] is the search result, pin or saved place the stop came
 * from, so the arrival line and the stop list can name it.
 */
data class Stop(
    val position: LatLng,
    val place: Place? = null,
    /**
     * "Your location": the phone's position when the trip is routed, not a fixed spot. While planning, the start is
     * a stop like any other, so it can be dragged and reversed; [position] is the last fix (or the map centre).
     */
    val isHere: Boolean = false,
) {
    /** A stop at [place]'s own point. */
    constructor(place: Place) : this(place.point, place)

    /** What to call the stop: the user's label ("Mum's"), else the place's name; null for a bare address or spot. */
    val name: String? get() = place?.label ?: place?.name

    companion object {
        /** "Your location", last known at [position]. */
        fun here(position: LatLng) = Stop(position, isHere = true)
    }
}

enum class TravelMode { DRIVING, WALKING, CYCLING }

/**
 * What the router should avoid where it can (a preference, not a ban; ADR 0007 decision 10). [RIGHT_TURNS] is right turns
 * across traffic and U-turns ([CrossingTurns]).
 */
enum class Avoid { TOLLS, MOTORWAYS, FERRIES, RIGHT_TURNS }

/**
 * An ordered list of stops to travel through (GLOSSARY "Trip"). The trip starts where you are;
 * the last stop is the destination. Even one destination is a trip of one stop.
 *
 * Every edit is a pure function returning a new trip; the caller re-requests the route.
 */
data class Trip(
    val stops: List<Stop>,
    val mode: TravelMode = TravelMode.DRIVING,
    val avoid: Set<Avoid> = emptySet(),
    /** When to leave, in the first stop's local time. Null means "now". */
    val departure: LocalDateTime? = null,
    val name: String? = null,
) {
    val destination: Stop? get() = stops.lastOrNull()

    /** Adds [stop] at [at] (default: the end, making it the new destination). */
    fun add(stop: Stop, at: Int = stops.size): Trip {
        if (at !in 0..stops.size) throw IndexOutOfBoundsException("No place $at in a trip of ${stops.size} stops")
        return copy(stops = stops.toMutableList().apply { add(at, stop) })
    }

    fun remove(index: Int): Trip {
        checkIndex(index)
        return copy(stops = stops.toMutableList().apply { removeAt(index) })
    }

    /** Moves the stop at [from] so it ends up at [to], as a drag in the stop list does. */
    fun move(from: Int, to: Int): Trip {
        checkIndex(from)
        checkIndex(to)
        val moved = stops.toMutableList()
        moved.add(to, moved.removeAt(from))
        return copy(stops = moved)
    }

    fun reverse(): Trip = copy(stops = stops.reversed())

    /** "+ Stop": [stop] goes in just before the destination, or becomes it when there is only the start (or nothing). */
    fun addStop(stop: Stop): Trip = add(stop, at = if (stops.size >= 2) stops.size - 1 else stops.size)

    companion object {
        /** A saved list as a trip: one stop per place, in the list's order (no "best order", ADR 0007 decision 3). */
        fun fromPlaces(places: List<Place>, name: String? = null): Trip = Trip(places.map(::Stop), name = name)
    }

    private fun checkIndex(index: Int) {
        if (index !in stops.indices) throw IndexOutOfBoundsException("No stop $index in a trip of ${stops.size} stops")
    }
}
