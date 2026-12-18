package app.calm.maps.core.trip

import java.time.LocalDateTime

/** A point on the map, in degrees (WGS 84). */
data class LatLng(val lat: Double, val lng: Double)

/**
 * One place in a [Trip], in order (GLOSSARY "Stop").
 *
 * Holds just what routing and guidance need. When the shared Place record lands in `:core`,
 * a stop should point at it rather than copy its fields.
 */
data class Stop(val position: LatLng, val name: String? = null)

enum class TravelMode { DRIVING, WALKING, CYCLING }

/** What the router should avoid where it can (a preference, not a ban; ADR 0007 decision 10). */
enum class Avoid { TOLLS, MOTORWAYS, FERRIES }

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

    private fun checkIndex(index: Int) {
        if (index !in stops.indices) throw IndexOutOfBoundsException("No stop $index in a trip of ${stops.size} stops")
    }
}
