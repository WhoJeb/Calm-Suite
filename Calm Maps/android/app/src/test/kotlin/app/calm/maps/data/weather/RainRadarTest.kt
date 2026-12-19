package app.calm.maps.data.weather

import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class RainRadarTest {
    private class MovableClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }

    private val frames = """
        {"version":"2.0","generated":1797680424,"host":"https://tilecache.rainviewer.com",
         "radar":{"past":[{"time":1797679800,"path":"/v2/radar/aaa"},{"time":1797680400,"path":"/v2/radar/bbb"}],"nowcast":[]}}
    """.trimIndent()

    private val clock = MovableClock(Instant.ofEpochSecond(1797680500))
    private val asked = mutableListOf<String>()
    private var offline = false
    private val http = RadarHttp { url ->
        asked += url
        if (offline) throw IOException("no signal")
        if (url == RainViewer.FRAMES_URL) frames.toByteArray() else byteArrayOf(1)
    }
    private val dryTile = object : TilePixels {
        override val width = 256
        override val height = 256
        override fun argb(x: Int, y: Int) = 0
    }
    private val radar = RainRadar(http, { dryTile }, clock)

    @Test
    fun `nothing is fetched until asked`() {
        RainRadar(http, { dryTile }, clock)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `the frame list is fetched at most every 10 minutes`() = runTest {
        assertTrue(radar.refreshIfDue())
        assertFalse(radar.refreshIfDue())
        clock.now += Duration.ofMinutes(9)
        assertFalse(radar.refreshIfDue())
        clock.now += Duration.ofMinutes(1)
        assertTrue(radar.refreshIfDue())
        assertEquals(2, asked.count { it == RainViewer.FRAMES_URL })
        assertEquals("/v2/radar/bbb", radar.state.value.frames!!.latest!!.path)
    }

    @Test
    fun `with no signal it keeps the frames it had and tries again sooner`() = runTest {
        radar.refreshIfDue()
        offline = true
        clock.now += Duration.ofMinutes(10)
        assertTrue(radar.refreshIfDue())
        assertTrue(radar.state.value.failed)
        assertNotNull(radar.state.value.frames)
        assertEquals(RainRadar.RETRY.toMillis(), radar.millisUntilDue())
    }

    @Test
    fun `rain nearby reads the latest frame's raw zoom-7 tile once`() = runTest {
        radar.refreshIfDue()
        val melbourne = LatLng(-37.818271, 144.967062)
        val answer = radar.rainNear(melbourne)!!
        assertEquals(RainHere.DRY, answer.here)
        assertEquals("/v2/radar/bbb", answer.frame.path)
        radar.rainNear(melbourne)
        val tiles = asked.filter { it != RainViewer.FRAMES_URL }
        assertEquals(listOf("https://tilecache.rainviewer.com/v2/radar/bbb/256/7/115/78/2/0_0.png"), tiles)
    }

    @Test
    fun `a new frame list resets a frame index it no longer has`() = runTest {
        radar.refreshIfDue()
        radar.playback.value = RadarPlayback(index = 5, playing = true)
        clock.now += Duration.ofMinutes(10)
        radar.refreshIfDue()
        assertEquals(RadarPlayback(index = null, playing = true), radar.playback.value)
    }
}
