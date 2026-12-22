package app.calm.maps.core.trip

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import java.time.Duration
import java.time.Instant

/** What a Home or Work chip does about its drive time. */
sealed interface DriveTimeLookup {
    /** Ask the router: nothing usable is kept. */
    data object Ask : DriveTimeLookup

    /** Already asked: [minutes] is the answer, or null when the route failed. */
    data class Known(val minutes: Int?) : DriveTimeLookup

    /** You're almost there: no time is shown and nothing is asked. */
    data object TooClose : DriveTimeLookup
}

/**
 * The drive times on Home's Home and Work chips (ADR 0007 amendment 2026-12-20 (2)): one route request per chip, kept
 * for [maxAge] or until the phone is more than [movedMetres] from where it was asked, so opening Home again and again
 * costs nothing. A failure is kept the same way. Within [tooCloseMetres] of the place there is no time.
 *
 * Thread-safe; the app keeps one for the whole run.
 */
class DriveTimeCache(
    private val maxAge: Duration = Duration.ofMinutes(10),
    private val movedMetres: Double = 500.0,
    private val tooCloseMetres: Double = 300.0,
) {
    private class Entry(val start: LatLng, val minutes: Int?, val at: Instant)

    private val entries = HashMap<LatLng, Entry>()

    @Synchronized
    fun lookup(place: LatLng, start: LatLng, now: Instant): DriveTimeLookup {
        if (Geo.distanceMetres(place, start) <= tooCloseMetres) return DriveTimeLookup.TooClose
        val entry = entries[place] ?: return DriveTimeLookup.Ask
        val fresh = Duration.between(entry.at, now) < maxAge && Geo.distanceMetres(entry.start, start) <= movedMetres
        return if (fresh) DriveTimeLookup.Known(entry.minutes) else DriveTimeLookup.Ask
    }

    @Synchronized
    fun store(place: LatLng, start: LatLng, minutes: Int?, now: Instant) {
        entries[place] = Entry(start, minutes, now)
    }

    /**
     * Where the chips ask from, given the start used so far and the latest fix: it stays put until the phone has moved
     * more than [movedMetres], so a new fix every second doesn't start a new request every second. Losing the fix keeps
     * the old start.
     */
    fun startFor(previous: LatLng?, current: LatLng?): LatLng? = when {
        current == null -> previous
        previous == null -> current
        Geo.distanceMetres(previous, current) > movedMetres -> current
        else -> previous
    }
}
