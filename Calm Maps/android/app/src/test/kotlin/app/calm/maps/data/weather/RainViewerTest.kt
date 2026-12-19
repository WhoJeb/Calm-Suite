package app.calm.maps.data.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RainViewerTest {
    /** The shape `weather-maps.json` had on 2026-12-19 (nowcast empty, satellite empty), frames out of order. */
    private val sample = """
        {"version":"2.0","generated":1797680424,"host":"https://tilecache.rainviewer.com",
         "radar":{"past":[{"time":1797673800,"path":"/v2/radar/56ee4f3e28b2"},
                          {"time":1797673200,"path":"/v2/radar/d886ec4da10a"},
                          {"time":1797680400,"path":"/v2/radar/e7d5848c5454"}],
                  "nowcast":[]},
         "satellite":{"infrared":[]}}
    """.trimIndent()

    @Test
    fun `reads the past frames oldest first and the tile host`() {
        val frames = RadarFrames.parse(sample)!!
        assertEquals("https://tilecache.rainviewer.com", frames.host)
        assertEquals(Instant.ofEpochSecond(1797680424), frames.generated)
        assertEquals(listOf(1797673200L, 1797673800L, 1797680400L), frames.past.map { it.time.epochSecond })
        assertEquals("/v2/radar/e7d5848c5454", frames.latest!!.path)
    }

    @Test
    fun `a broken or empty answer gives no frames`() {
        assertNull(RadarFrames.parse("not json"))
        assertNull(RadarFrames.parse("""{"host":"https://tilecache.rainviewer.com","radar":{"past":[]}}"""))
        assertNull(RadarFrames.parse("""{"host":"http://plain.example","radar":{"past":[{"time":1,"path":"/a"}]}}"""))
    }

    @Test
    fun `the map's tiles are smoothed Universal Blue at 512 px, with the zoom left to the map`() {
        val frame = RadarFrame(Instant.ofEpochSecond(1797680400), "/v2/radar/e7d5848c5454")
        assertEquals(
            "https://tilecache.rainviewer.com/v2/radar/e7d5848c5454/512/{z}/{x}/{y}/2/1_0.png",
            RainViewer.tileTemplate("https://tilecache.rainviewer.com", frame),
        )
        assertEquals(
            "https://tilecache.rainviewer.com/v2/radar/e7d5848c5454/256/7/115/78/2/0_0.png",
            RainViewer.tileUrl("https://tilecache.rainviewer.com", frame, 7, 115, 78),
        )
    }

    @Test
    fun `no tile is ever named above zoom 7`() {
        val frame = RadarFrame(Instant.EPOCH, "/v2/radar/x")
        val refused = runCatching { RainViewer.tileUrl("https://h", frame, 8, 0, 0) }
        assertTrue(refused.isFailure)
    }
}
