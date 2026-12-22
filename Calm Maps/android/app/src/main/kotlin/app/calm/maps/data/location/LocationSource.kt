package app.calm.maps.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.GpsFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where the phone is: the one app-wide location source. Screens and the navigation service all read it, so GPS runs
 * once however many of them are listening.
 */
interface LocationSource {
    /** Live fixes, about one a second, while anyone collects. Waits quietly while there's no permission. */
    val fixes: Flow<GpsFix>

    /** The newest fix seen, live or last known; null before any. */
    val latest: StateFlow<GpsFix?>

    fun hasPermission(): Boolean

    /** The phone's own last known fix, if it's under [maxAgeMillis] old: instant, for a first guess. */
    fun lastKnown(maxAgeMillis: Long = 2 * 60_000L): GpsFix?

    /**
     * The newest fix the phone has, at any age, with its wall-clock time; null with no permission or none. Only for
     * where the map first opens (ADR 0006 amendment 2026-12-20): never "you" for distances, never a route's start.
     */
    fun lastSeen(): GpsFix?

    /** A recent fix at once, else the first live one within [timeoutMillis]; null with no permission or no fix. */
    suspend fun current(timeoutMillis: Long = 8_000L): GpsFix? {
        lastKnown(maxAgeMillis = 30_000L)?.let { return it }
        if (!hasPermission()) return null
        return withTimeoutOrNull(timeoutMillis) { fixes.first() } ?: lastKnown()
    }
}

/**
 * [LocationSource] over the platform's [LocationManager]: GPS and network, no Play services (ADR 0004). GPS wins:
 * a network fix is dropped while GPS has spoken in the last [GPS_PRIORITY_MILLIS], unless it's sharper.
 */
class PlatformLocationSource(context: Context, scope: CoroutineScope = ProcessScope) : LocationSource {
    private val appContext = context.applicationContext
    private val manager: LocationManager = appContext.getSystemService(LocationManager::class.java)
    private val latestFix = MutableStateFlow<GpsFix?>(null)
    override val latest: StateFlow<GpsFix?> = latestFix.asStateFlow()

    @SuppressLint("MissingPermission")
    override val fixes: Flow<GpsFix> = callbackFlow {
        while (!hasPermission()) delay(PERMISSION_POLL_MILLIS)
        var lastGps: Location? = null
        val listener = LocationListener { location ->
            val isGps = location.provider == LocationManager.GPS_PROVIDER
            if (isGps) {
                lastGps = location
            } else {
                val gps = lastGps
                val gpsFresh = gps != null && location.time - gps.time < GPS_PRIORITY_MILLIS
                if (gpsFresh && (!location.hasAccuracy() || location.accuracy >= gps!!.accuracy)) return@LocationListener
            }
            location.toFix()?.let { trySend(it) }
        }
        val providers = buildList {
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { manager.hasProvider(it) }
        for (provider in providers) {
            runCatching {
                manager.requestLocationUpdates(provider, UPDATE_MILLIS, 0f, appContext.mainExecutor, listener)
            }
        }
        awaitClose { manager.removeUpdates(listener) }
    }
        .onEach { latestFix.value = it }
        .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 3_000, replayExpirationMillis = 0), replay = 1)

    override fun hasPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    @SuppressLint("MissingPermission")
    override fun lastKnown(maxAgeMillis: Long): GpsFix? {
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        val fix = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .filter { manager.hasProvider(it) }
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { now - it.time <= maxAgeMillis }
            .maxByOrNull { it.time }
            ?.toFix()
        if (fix != null && (latestFix.value?.timeMillis ?: 0L) < fix.timeMillis) latestFix.value = fix
        return fix ?: latestFix.value?.takeIf { now - it.timeMillis <= maxAgeMillis }
    }

    @SuppressLint("MissingPermission")
    override fun lastSeen(): GpsFix? {
        if (!hasPermission()) return null
        val platform = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .filter { manager.hasProvider(it) }
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.toFix()
        return listOfNotNull(platform, latestFix.value).maxByOrNull { it.timeMillis }
    }

    private fun granted(permission: String) =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** One fix a second: enough for guidance, and what GPS gives anyway. */
        const val UPDATE_MILLIS = 1_000L
        const val GPS_PRIORITY_MILLIS = 10_000L
        private const val PERMISSION_POLL_MILLIS = 2_000L

        /** Outlives screens; location sharing stops on its own when nobody listens. */
        val ProcessScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        /** The permissions the locate button and navigation ask for. */
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}

/** A platform [Location] as a `:core` fix; null for a nonsense position. */
fun Location.toFix(): GpsFix? {
    val point = LatLng.orNull(latitude, longitude) ?: return null
    val bearingAccurate = !hasBearingAccuracy() || bearingAccuracyDegrees < 45f
    return GpsFix(
        position = point,
        timeMillis = time,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        bearingDegrees = if (hasBearing() && bearingAccurate) bearing.toDouble() else null,
        accuracyMetres = if (hasAccuracy()) accuracy.toDouble() else null,
    )
}
