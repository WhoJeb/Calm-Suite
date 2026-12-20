package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.trip.DriveTimeCache
import app.calm.maps.core.trip.DriveTimeLookup
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.LocalDateTime

/**
 * The typical drive time on Home's Home and Work chips (ADR 0007 amendment 2026-12-20 (2)): one route request per
 * chip through the app's [router] (on the phone in a route area, else online), kept by `:core`'s [DriveTimeCache] so
 * opening Home again doesn't ask again. Never live traffic.
 */
class DriveTimes(
    private val router: RouteProvider,
    private val clock: Clock,
    private val cache: DriveTimeCache = DriveTimeCache(),
) {
    /** Where to ask from: the last start until the phone has moved far ([DriveTimeCache.startFor]). */
    fun startFor(previous: LatLng?, current: LatLng?): LatLng? = cache.startFor(previous, current)

    /** Minutes to drive from [start] to [place], or null: too close, or no route (no signal, no road). */
    suspend fun minutes(place: Place, start: LatLng): Int? =
        when (val kept = cache.lookup(place.point, start, clock.instant())) {
            DriveTimeLookup.TooClose -> null
            is DriveTimeLookup.Known -> kept.minutes
            DriveTimeLookup.Ask -> ask(place, start).also { cache.store(place.point, start, it, clock.instant()) }
        }

    private suspend fun ask(place: Place, start: LatLng): Int? = try {
        router.routes(start, Trip(listOf(Stop(place))), LocalDateTime.now(clock), choices = false)
            .firstOrNull()?.let { wholeMinutes(it.durationSeconds) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
