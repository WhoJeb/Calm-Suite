package app.calm.maps.ui.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.calm.maps.data.weather.RadarFrame
import app.calm.maps.data.weather.RadarFrames
import app.calm.maps.data.weather.RadarPlayback
import app.calm.maps.data.weather.RadarState
import app.calm.maps.data.weather.RainRadar
import app.calm.maps.data.weather.RainViewer
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.RadarImages
import app.calm.maps.ui.theme.CalmIcons
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Keeps the map's rain radar in step (spec "Map views and layers"): while the layer is [on] and the app is on screen
 * it fetches RainViewer's frame list every 10 minutes; with the layer off it fetches nothing and the radar's tiles
 * leave the map. The frame drawn is the playback strip's ([RainRadar.playback]), else the latest.
 */
@Composable
fun ApplyRainRadar(map: MapController, on: Boolean) {
    val context = LocalContext.current
    val radar = remember { RainRadar.get(context) }
    val state by radar.state.collectAsState()
    val playback by radar.playback.collectAsState()
    val lifecycle = LocalLifecycleOwner.current

    LaunchedEffect(on, lifecycle) {
        if (!on) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                radar.refreshIfDue()
                delay(radar.millisUntilDue().coerceAtLeast(MIN_WAIT_MS))
            }
        }
    }
    LaunchedEffect(map, on, state.frames, playback) {
        map.setRadar(if (on) radarImages(state.frames, playback) else null)
    }
}

private const val MIN_WAIT_MS = 1_000L

/** The map's radar for [frames] and the strip's [playback]: every frame kept loaded while playing or scrubbed. */
fun radarImages(frames: RadarFrames?, playback: RadarPlayback): RadarImages? {
    val past = frames?.past?.takeIf { it.isNotEmpty() } ?: return null
    val shown = playback.index?.coerceIn(past.indices) ?: past.lastIndex
    return RadarImages(
        tileUrls = past.map { RainViewer.tileTemplate(frames.host, it) },
        shown = shown,
        maxZoom = RainViewer.MAX_ZOOM,
        tileSize = RainViewer.MAP_TILE_SIZE,
        keepAll = playback.playing || playback.index != null,
    )
}

/** What the Rain radar row and its playback strip show (mockup 07). */
data class RadarStrip(
    /** `RainViewer · 4 min ago`. */
    val subtitle: String,
    /** The frames' times, oldest first; empty when there's nothing to play. */
    val frames: List<Instant> = emptyList(),
    /** The frame drawn. */
    val index: Int = 0,
    val playing: Boolean = false,
    /** `2:10 pm`: the drawn frame's time; null with no frames. */
    val timeLabel: String? = null,
) {
    val canPlay: Boolean get() = frames.size > 1

    /** How far along the strip the drawn frame is, 0 to 1. */
    val playhead: Float get() = if (frames.size > 1) index.toFloat() / frames.lastIndex else 1f

    companion object {
        val OFF = RadarStrip(subtitle = "RainViewer · rain over the last 2 hours")
    }
}

/** Words and numbers for the radar row, from the layer's state. Pure, for tests. */
object RadarText {
    /** A frame's local clock time as the mockups write it: `2:10 pm`, `11:00 am`. */
    fun clock(time: Instant, zone: ZoneId): String {
        val t = time.atZone(zone).toLocalTime()
        val h12 = if (t.hour % 12 == 0) 12 else t.hour % 12
        return "$h12:${t.minute.toString().padStart(2, '0')} ${if (t.hour < 12) "am" else "pm"}"
    }

    /** `just now`, `4 min ago`, `1 h 20 min ago`. */
    fun ago(time: Instant, now: Instant): String {
        val minutes = Duration.between(time, now).toMinutes().coerceAtLeast(0)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes % 60 == 0L -> "${minutes / 60} h ago"
            else -> "${minutes / 60} h ${minutes % 60} min ago"
        }
    }

    fun strip(on: Boolean, state: RadarState, playback: RadarPlayback, now: Instant, zone: ZoneId): RadarStrip {
        if (!on) return RadarStrip.OFF
        val past = state.frames?.past.orEmpty()
        if (past.isEmpty()) {
            val line = if (state.failed) "RainViewer · can't reach it" else "RainViewer · loading"
            return RadarStrip(subtitle = line)
        }
        val index = playback.index?.coerceIn(past.indices) ?: past.lastIndex
        return RadarStrip(
            subtitle = "RainViewer · " + ago(past.last().time, now),
            frames = past.map(RadarFrame::time),
            index = index,
            playing = playback.playing,
            timeLabel = clock(past[index].time, zone),
        )
    }

    /** How old the latest frame may be for "Rain nearby" to still speak of now. */
    val NEARBY_FRESH: Duration = Duration.ofMinutes(30)
}

/** Pause, drawn like the mockup's filled play icon. */
internal val PauseIcon = CalmIcons.filled("M7,5.5 h3.6 v13 H7 Z M13.4,5.5 H17 v13 h-3.6 Z")

/** One step of playback, and how long the latest frame is held before looping (so "now" can be seen). */
internal const val PLAYBACK_FRAME_MS = 500L
internal const val PLAYBACK_HOLD_MS = 1_500L
