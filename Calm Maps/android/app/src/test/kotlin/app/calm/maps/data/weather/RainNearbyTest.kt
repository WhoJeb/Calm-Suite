package app.calm.maps.data.weather

import app.calm.maps.core.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class RainNearbyTest {
    private val flindersSt = LatLng(-37.818271, 144.967062)

    /** A tile with every pixel [argb], except those in [wet] which are [wetArgb]. */
    private class FakeTile(private val argb: Int, private val wet: Set<Pair<Int, Int>> = emptySet(), private val wetArgb: Int = 0) : TilePixels {
        override val width = 256
        override val height = 256
        override fun argb(x: Int, y: Int) = if ((x to y) in wet) wetArgb else argb
    }

    @Test
    fun `Melbourne's 5 km circle is one zoom-7 tile and about 80 pixels`() {
        val area = RainNearby.area(flindersSt)
        assertEquals(1, area.size)
        assertEquals(115 to 78, area.single().x to area.single().y)
        // A zoom-7 pixel is about 0.97 km across at Melbourne's latitude: pi * (5 / 0.97)^2 is about 83.
        val n = area.single().pixels.size
        assertTrue("$n pixels", n in (PI * 4.5 * 4.5).toInt()..(PI * 5.8 * 5.8).toInt())
    }

    @Test
    fun `a circle over a tile edge reads both tiles`() {
        // Longitude -180 + 360 * 115 / 128 is the left edge of tile column 115.
        val edge = LatLng(-37.8, -180.0 + 360.0 * 115 / 128)
        assertEquals(setOf(114, 115), RainNearby.area(edge).map { it.x }.toSet())
    }

    @Test
    fun `opaque pixels are rain, Universal Blue's translucent drizzle steps aren't`() {
        // From RainViewer's colour table: 14 dBZ is #ded097be (translucent), 15 dBZ is #88ddeeff (opaque).
        assertTrue(RainNearby.isRain(0xFF88DDEE.toInt()))
        assertTrue(!RainNearby.isRain(0xBEDED097.toInt()))
        assertTrue(!RainNearby.isRain(0))
    }

    @Test
    fun `rain needs a few wet pixels inside the circle`() {
        val area = RainNearby.area(flindersSt)
        val inside = area.single().pixels
        val light = 0xFF88DDEE.toInt()
        assertEquals(RainHere.DRY, RainNearby.check(area) { _, _ -> FakeTile(0) })
        assertEquals(RainHere.DRY, RainNearby.check(area) { _, _ -> FakeTile(0x96CEC087.toInt()) })
        assertEquals(RainHere.DRY, RainNearby.check(area) { _, _ -> FakeTile(0, inside.take(2).toSet(), light) })
        assertEquals(RainHere.RAIN, RainNearby.check(area) { _, _ -> FakeTile(0, inside.take(3).toSet(), light) })
    }

    @Test
    fun `rain far outside the circle doesn't count`() {
        val area = RainNearby.area(flindersSt)
        val inside = area.single().pixels.toSet()
        val outside = (0 until 256).flatMap { x -> (0 until 256).map { y -> x to y } }.filter { it !in inside }.toSet()
        assertEquals(RainHere.DRY, RainNearby.check(area) { _, _ -> FakeTile(0, outside, 0xFF0077AA.toInt()) })
    }

    @Test
    fun `a tile that couldn't be read leaves it unknown`() {
        assertEquals(RainHere.UNKNOWN, RainNearby.check(RainNearby.area(flindersSt)) { _, _ -> null })
    }
}
