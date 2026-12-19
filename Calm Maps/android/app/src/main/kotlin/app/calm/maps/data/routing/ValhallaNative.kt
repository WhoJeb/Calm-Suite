package app.calm.maps.data.routing

import android.util.Log

/**
 * Calm Maps' one native library, `libcalmvalhalla.so` (arm64-v8a only): Valhalla 3.9.3's route-file builder and its
 * router, from one pinned version, so route files built on the phone are always read by the version that wrote them
 * (ADR 0005 decision 6). Built by `Calm Maps/android/native/valhalla/build.sh`; the C++ side is
 * `native/valhalla/jni/calm_valhalla_jni.cc`.
 *
 * Everything is JSON strings in and out. Builder calls answer `{"ok":true,...}` or `{"error":"..."}`; router calls
 * answer Valhalla's own response, or an error shaped like the online service's (`{"error_code":442,"error":"..."}`),
 * so [ValhallaJson] reads offline and online answers alike.
 *
 * The builder runs only in the `:routebuild` process (data/offline/routes), never in the app's own.
 */
object ValhallaNative {
    /** The Valhalla version route files must have been built with (ADR 0005 decision 1's manifest `builder`). */
    const val VALHALLA_VERSION = "3.9.3"

    private const val TAG = "ValhallaNative"

    /** False where the library can't load: JVM tests, or a phone that isn't arm64. Offline routing is then off. */
    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("calmvalhalla")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "No offline routing: ${e.message}")
            false
        }
    }

    /** The library's Valhalla version ("3.9.3"). */
    external fun version(): String

    /** Valhalla's tile build, stages [from] to [to] (valhalla_build_tiles' `-s`/`-e` names), over [inputs] (OSM PBFs). */
    external fun buildTiles(config: String, inputs: Array<String>, from: String, to: String): String

    /**
     * Writes time-of-week speed profiles into the tiles in the config's `mjolnir.tile_dir`:
     * `{"profiles":{"motorway":[2016 factors],"arterial":[...],"local":[...],"cbd":[...]},"cbd":[[w,s,e,n],...]}`.
     */
    external fun applySpeedProfiles(config: String, profiles: String): String

    /** Opens a router over the config's `mjolnir.tile_extract`. 0 when it can't be opened. */
    external fun open(config: String): Long

    /** `route` or `trace_attributes` on an open router: the request JSON in, Valhalla's answer out. */
    external fun call(handle: Long, action: String, request: String): String

    external fun close(handle: Long)
}
