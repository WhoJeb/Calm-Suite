package app.calm.maps.data.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** What the radar layer knows: the last frames fetched, when, and whether the last try failed. */
data class RadarState(
    val frames: RadarFrames? = null,
    /** The last successful fetch of the frame list. */
    val fetchedAt: Instant? = null,
    /** The last try, successful or not. */
    val triedAt: Instant? = null,
    val failed: Boolean = false,
)

/** The playback strip: [index] into the frames (null: the latest), and whether it's animating. */
data class RadarPlayback(val index: Int? = null, val playing: Boolean = false)

/** [here] is what [frame] (the latest) shows round the point asked about. */
data class RainNearbyAnswer(val frame: RadarFrame, val here: RainHere)

/** How the phone reaches RainViewer. Throws [IOException] when it can't. */
fun interface RadarHttp {
    suspend fun get(url: String): ByteArray
}

/**
 * The rain radar layer's data (spec "Map views and layers"): RainViewer's frame list, fetched only when asked and at
 * most every [REFRESH] (RainViewer makes a frame every 10 minutes), plus the "Rain nearby" check. Nothing here runs
 * on its own: [app.calm.maps.ui.layers.ApplyRainRadar] calls [refreshIfDue] while the layer is on and the app is on
 * screen, so with the layer off nothing is fetched.
 */
class RainRadar(
    private val http: RadarHttp,
    private val decode: (ByteArray) -> TilePixels?,
    private val clock: Clock,
) {
    private val stateFlow = MutableStateFlow(RadarState())
    val state: StateFlow<RadarState> = stateFlow.asStateFlow()

    /** Shared by the map and the layers sheet, so both draw the same frame. */
    val playback = MutableStateFlow(RadarPlayback())

    private val refreshing = Mutex()
    private val tileCache = object : LinkedHashMap<String, TilePixels?>(TILE_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TilePixels?>?) = size > TILE_CACHE
    }
    private val tilesLock = Mutex()

    /** When the next fetch is due: [REFRESH] after a good one, [RETRY] after a failed one; now if never tried. */
    fun nextDue(): Instant {
        val s = stateFlow.value
        val tried = s.triedAt ?: return Instant.EPOCH
        return tried + if (s.failed) RETRY else REFRESH
    }

    fun millisUntilDue(): Long = Duration.between(clock.instant(), nextDue()).toMillis().coerceAtLeast(0)

    /**
     * Fetches the frame list if it's due. Safe to call from several places at once: one fetch, the rest wait for
     * it. A failure keeps the frames already held. Returns whether it fetched.
     */
    suspend fun refreshIfDue(): Boolean = refreshing.withLock {
        val now = clock.instant()
        if (now < nextDue()) return@withLock false
        val frames = try {
            RadarFrames.parse(http.get(RainViewer.FRAMES_URL).decodeToString())
        } catch (_: IOException) {
            null
        }
        stateFlow.update { s ->
            if (frames == null) s.copy(triedAt = now, failed = true)
            else RadarState(frames = frames, fetchedAt = now, triedAt = now, failed = false)
        }
        // A frame index from the old list means nothing in the new one: back to the latest.
        if (frames != null) playback.update { it.copy(index = it.index?.takeIf { i -> i < frames.past.size }) }
        true
    }

    /**
     * What the latest frame shows within [RainNearby.RADIUS_METRES] of [at], or null with no frames. Tiles are kept
     * per frame, so moving the map about asks RainViewer for at most a tile or two more.
     */
    suspend fun rainNear(at: LatLng): RainNearbyAnswer? {
        val frames = stateFlow.value.frames ?: return null
        val frame = frames.latest ?: return null
        val area = RainNearby.area(at)
        val tiles = area.associate { t -> (t.x to t.y) to tile(frames.host, frame, t.x, t.y) }
        return RainNearbyAnswer(frame, RainNearby.check(area) { x, y -> tiles[x to y] })
    }

    private suspend fun tile(host: String, frame: RadarFrame, x: Int, y: Int): TilePixels? {
        val url = RainViewer.tileUrl(host, frame, RainViewer.MAX_ZOOM, x, y)
        tilesLock.withLock { if (tileCache.containsKey(url)) return tileCache[url] }
        val pixels = try {
            decode(http.get(url))
        } catch (_: IOException) {
            return null // not cached: try again next time
        }
        tilesLock.withLock { tileCache[url] = pixels }
        return pixels
    }

    companion object {
        val REFRESH: Duration = Duration.ofMinutes(10)
        val RETRY: Duration = Duration.ofMinutes(2)
        private const val TILE_CACHE = 16

        @Volatile private var shared: RainRadar? = null

        fun get(context: Context): RainRadar = shared ?: synchronized(this) {
            shared ?: RainRadar(UrlRadarHttp(), ::decodePng, Clock.systemDefaultZone()).also { shared = it }
        }

        /** A PNG tile as pixels, by the platform's decoder; null if it isn't one. */
        fun decodePng(bytes: ByteArray): TilePixels? {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            return BitmapPixels(bitmap)
        }
    }
}

private class BitmapPixels(private val bitmap: Bitmap) : TilePixels {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
    override fun argb(x: Int, y: Int): Int = bitmap.getPixel(x, y)
}

/** [RadarHttp] over HttpURLConnection: HTTPS only, short timeouts, a size cap, a plain User-Agent, no cookies. */
class UrlRadarHttp(private val maxBytes: Int = 2 * 1024 * 1024) : RadarHttp {
    override suspend fun get(url: String): ByteArray = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) throw IOException("RainViewer is fetched over HTTPS only: $url")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("RainViewer answered $code")
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) throw IOException("RainViewer answer too large")
                    out.write(buffer, 0, n)
                }
            }
            out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val USER_AGENT = "CalmMaps/0.1 (personal maps app; Android)"
    }
}
