package app.calm.maps.ui.layers

import app.calm.maps.data.weather.RadarFrame
import app.calm.maps.data.weather.RadarFrames
import app.calm.maps.data.weather.RadarPlayback
import app.calm.maps.data.weather.RadarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RainRadarLayerTest {
    private val melbourne = ZoneId.of("Australia/Melbourne")

    /** 1:30 pm to 2:10 pm in Melbourne (AEDT, UTC+11) on 19 Dec 2026, every 10 minutes. */
    private val times = (0..4).map { Instant.parse("2026-12-19T02:30:00Z").plusSeconds(600L * it) }
    private val frames = RadarFrames("https://tilecache.rainviewer.com", times.last(), times.mapIndexed { i, t -> RadarFrame(t, "/v2/radar/f$i") })
    private val state = RadarState(frames = frames, fetchedAt = times.last(), triedAt = times.last())

    @Test
    fun `the map shows the latest frame, loading the others only for playback`() {
        val rest = radarImages(frames, RadarPlayback())!!
        assertEquals(4, rest.shown)
        assertFalse(rest.keepAll)
        assertEquals(7, rest.maxZoom)
        assertEquals(512, rest.tileSize)
        assertEquals("https://tilecache.rainviewer.com/v2/radar/f4/512/{z}/{x}/{y}/2/1_0.png", rest.tileUrls[4])

        val playing = radarImages(frames, RadarPlayback(index = 1, playing = true))!!
        assertEquals(1, playing.shown)
        assertTrue(playing.keepAll)
        assertTrue(radarImages(frames, RadarPlayback(index = 2))!!.keepAll)
        assertNull(radarImages(null, RadarPlayback()))
    }

    @Test
    fun `frame times read like the mockup`() {
        assertEquals("2:10 pm", RadarText.clock(times.last(), melbourne))
        assertEquals("12:05 am", RadarText.clock(Instant.parse("2026-12-18T13:05:00Z"), melbourne))
        assertEquals("11:00 am", RadarText.clock(Instant.parse("2026-12-19T00:00:00Z"), melbourne))
    }

    @Test
    fun `how old the radar is`() {
        val t = times.last()
        assertEquals("just now", RadarText.ago(t, t.plusSeconds(30)))
        assertEquals("4 min ago", RadarText.ago(t, t.plusSeconds(4 * 60 + 20)))
        assertEquals("2 h ago", RadarText.ago(t, t.plusSeconds(2 * 3600)))
        assertEquals("1 h 5 min ago", RadarText.ago(t, t.plusSeconds(65 * 60)))
    }

    @Test
    fun `the row and strip, off, loading, unreachable and playing`() {
        val now = times.last().plusSeconds(4 * 60)
        assertEquals(RadarStrip.OFF, RadarText.strip(false, state, RadarPlayback(), now, melbourne))
        assertEquals("RainViewer · loading", RadarText.strip(true, RadarState(), RadarPlayback(), now, melbourne).subtitle)
        assertEquals("RainViewer · can't reach it", RadarText.strip(true, RadarState(failed = true), RadarPlayback(), now, melbourne).subtitle)

        val latest = RadarText.strip(true, state, RadarPlayback(), now, melbourne)
        assertEquals("RainViewer · 4 min ago", latest.subtitle)
        assertEquals("2:10 pm", latest.timeLabel)
        assertEquals(1f, latest.playhead)
        assertTrue(latest.canPlay)

        val early = RadarText.strip(true, state, RadarPlayback(index = 1, playing = true), now, melbourne)
        assertEquals("1:40 pm", early.timeLabel)
        assertEquals(0.25f, early.playhead)
        assertTrue(early.playing)
    }
}
