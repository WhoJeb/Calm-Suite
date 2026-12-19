package app.calm.maps.data.offline.routes

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.launch
import app.calm.maps.BuildConfig
import app.calm.maps.core.offline.Bbox

/**
 * Debug builds only: builds Melbourne's route files on the phone without downloading Melbourne's map, through the
 * real job (Wi-Fi and charging, the `:routebuild` process, the notification). Registered only in the debug manifest
 * (`src/debug/AndroidManifest.xml`), so release builds have no way in. Start it with
 *
 * ```
 * adb shell am broadcast -n app.calm.maps/.data.offline.routes.DebugRouteBuild -a app.calm.maps.DEBUG_BUILD_ROUTES
 * ```
 *
 * Add `--ez now true` to drop the charging and Wi-Fi conditions for the test (it still needs a connection).
 *
 * `--es route "lat,lon;lat,lon;2026-12-21T08:00"` instead asks the app's router (phone first, then online) for that
 * trip at that local time and logs the answer under `RouteFiles`: whether it came from the phone, time, distance.
 */
class DebugRouteBuild : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG || intent.action != ACTION) return
        intent.getStringExtra("route")?.let { debugRoute(context, it); return }
        val now = intent.getBooleanExtra("now", false)
        RouteFiles.get(context).enqueue(CITY_ID, "Melbourne", MELBOURNE, anyConditions = now)
        val message = if (now) "Building Melbourne's routes now" else "Melbourne's routes will build on Wi-Fi while charging"
        Log.i("RouteFiles", message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun debugRoute(context: Context, spec: String) {
        val parts = spec.split(';')
        fun point(t: String) = t.split(',').let { app.calm.maps.core.geo.LatLng(it[0].trim().toDouble(), it[1].trim().toDouble()) }
        val start = point(parts[0])
        val end = point(parts[1])
        val departure = parts.getOrNull(2)?.let(java.time.LocalDateTime::parse) ?: java.time.LocalDateTime.now()
        val routing = (context.applicationContext as app.calm.maps.CalmMapsApplication).container.routing
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            val t0 = System.currentTimeMillis()
            try {
                val trip = app.calm.maps.core.trip.Trip(stops = listOf(app.calm.maps.core.trip.Stop(end)), departure = departure)
                val routes = routing.routes(start, trip, departure, choices = false)
                for (r in routes) {
                    Log.i(
                        "RouteFiles",
                        "Debug route at $departure: ${if (routing.isOffline(r)) "PHONE" else "ONLINE"} " +
                            "%.1f s, %.0f m, %d manoeuvres, answered in %d ms".format(
                                r.durationSeconds, r.distanceMetres, r.maneuvers.size, System.currentTimeMillis() - t0,
                            ),
                    )
                }
            } catch (e: Exception) {
                Log.w("RouteFiles", "Debug route failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "app.calm.maps.DEBUG_BUILD_ROUTES"
        const val CITY_ID = "melbourne"

        /** The Melbourne preset's area (CityLookup), which BBBike's Melbourne extract covers. */
        val MELBOURNE = Bbox(west = 144.50, south = -38.20, east = 145.50, north = -37.50)
    }
}
