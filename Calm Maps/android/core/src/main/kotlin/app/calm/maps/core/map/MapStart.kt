package app.calm.maps.core.map

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.GpsFix
import kotlin.math.abs

/** The map's view as it was left: its centre and zoom, and when (wall-clock milliseconds) it was saved. */
data class SavedView(val centre: LatLng, val zoom: Double, val savedAtMillis: Long)

/**
 * Where the map opens on a cold start, before there is a fix, and when its view is saved (ADR 0006 amendment
 * 2026-12-20). The map's centre is the search point until a fix comes, so this is also where search looks first.
 */
object MapStart {
    /** A view of the map: centre and zoom. */
    data class View(val centre: LatLng, val zoom: Double)

    /** A fresh install with nothing saved and no last known position: the whole country, north up, on a phone. */
    val AUSTRALIA = View(LatLng(-27.5, 133.8), 2.8)

    /** Opening on the phone's last known position, as the first fix of a run does. */
    const val FIX_ZOOM = 14.0

    /** A settled view is saved at most this often; going to the background saves at once. */
    const val SAVE_EVERY_MILLIS = 5_000L

    /** Views closer than this, at the same zoom, are the same view. */
    private const val SAME_METRES = 1.0
    private const val SAME_ZOOM = 0.01

    /**
     * The view to open on: the phone's last known position at [FIX_ZOOM] if it is newer than the [saved] view (at any
     * age: it's only a first view, never "you"), else the saved view, else [AUSTRALIA]. [lastSeen]'s time is wall-clock
     * milliseconds, as the platform gives it.
     */
    fun choose(saved: SavedView?, lastSeen: GpsFix?): View = when {
        lastSeen != null && (saved == null || lastSeen.timeMillis > saved.savedAtMillis) -> View(lastSeen.position, FIX_ZOOM)
        saved != null -> View(saved.centre, saved.zoom)
        else -> AUSTRALIA
    }

    /**
     * Whether a settled view of [centre] and [zoom] should be saved over [last] at [nowMillis]: when it has changed,
     * and either [SAVE_EVERY_MILLIS] have passed or the app is going to the background ([now]).
     */
    fun shouldSave(last: SavedView?, centre: LatLng, zoom: Double, nowMillis: Long, now: Boolean = false): Boolean {
        if (last == null) return true
        val same = abs(last.zoom - zoom) < SAME_ZOOM && Geo.distanceMetres(last.centre, centre) < SAME_METRES
        if (same) return false
        return now || nowMillis - last.savedAtMillis >= SAVE_EVERY_MILLIS
    }
}
