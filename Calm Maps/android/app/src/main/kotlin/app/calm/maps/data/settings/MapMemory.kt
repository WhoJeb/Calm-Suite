package app.calm.maps.data.settings

import android.content.Context
import android.content.SharedPreferences
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.map.MapStart
import app.calm.maps.core.map.SavedView

/**
 * What the app remembers between runs about where it was (ADR 0006 amendment 2026-12-20): the map's last settled
 * view, so a cold start opens there, and whether location has been asked for on first launch.
 */
class MapMemory(private val prefs: SharedPreferences) {
    /** The view saved last; null on a fresh install. */
    fun savedView(): SavedView? {
        if (!prefs.contains(KEY_LAT)) return null
        val centre = LatLng.orNull(prefs.getFloat(KEY_LAT, 0f).toDouble(), prefs.getFloat(KEY_LNG, 0f).toDouble()) ?: return null
        return SavedView(centre, prefs.getFloat(KEY_ZOOM, MapStart.FIX_ZOOM.toFloat()).toDouble(), prefs.getLong(KEY_AT, 0L))
    }

    /** Saves a settled view of [centre] and [zoom] if [MapStart.shouldSave] says so; [now] when going to the background. */
    fun offer(centre: LatLng, zoom: Double, nowMillis: Long = System.currentTimeMillis(), now: Boolean = false) {
        if (!MapStart.shouldSave(savedView(), centre, zoom, nowMillis, now)) return
        prefs.edit()
            .putFloat(KEY_LAT, centre.lat.toFloat())
            .putFloat(KEY_LNG, centre.lng.toFloat())
            .putFloat(KEY_ZOOM, zoom.toFloat())
            .putLong(KEY_AT, nowMillis)
            .apply()
    }

    /** Whether the first-launch location prompt has been shown (whatever the answer). */
    val locationAsked: Boolean get() = prefs.getBoolean(KEY_LOCATION_ASKED, false)

    fun markLocationAsked() = prefs.edit().putBoolean(KEY_LOCATION_ASKED, true).apply()

    companion object {
        @Volatile private var shared: MapMemory? = null

        fun get(context: Context): MapMemory = shared ?: synchronized(this) {
            shared ?: MapMemory(context.applicationContext.getSharedPreferences("calm_maps_map", Context.MODE_PRIVATE))
                .also { shared = it }
        }

        private const val KEY_LAT = "view.lat"
        private const val KEY_LNG = "view.lng"
        private const val KEY_ZOOM = "view.zoom"
        private const val KEY_AT = "view.savedAt"
        private const val KEY_LOCATION_ASKED = "location.askedOnFirstLaunch"
    }
}
