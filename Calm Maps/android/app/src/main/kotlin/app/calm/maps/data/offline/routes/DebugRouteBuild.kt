package app.calm.maps.data.offline.routes

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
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
 */
class DebugRouteBuild : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG || intent.action != ACTION) return
        val now = intent.getBooleanExtra("now", false)
        RouteFiles.get(context).enqueue(CITY_ID, "Melbourne", MELBOURNE, anyConditions = now)
        val message = if (now) "Building Melbourne's routes now" else "Melbourne's routes will build on Wi-Fi while charging"
        Log.i("RouteFiles", message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION = "app.calm.maps.DEBUG_BUILD_ROUTES"
        const val CITY_ID = "melbourne"

        /** The Melbourne preset's area (CityLookup), which BBBike's Melbourne extract covers. */
        val MELBOURNE = Bbox(west = 144.50, south = -38.20, east = 145.50, north = -37.50)
    }
}
