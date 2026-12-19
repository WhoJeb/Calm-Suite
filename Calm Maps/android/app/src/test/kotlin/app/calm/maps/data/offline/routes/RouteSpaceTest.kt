package app.calm.maps.data.offline.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSpaceTest {
    private val mb = 1_000_000L

    @Test
    fun `Melbourne's estimate matches the spike`() {
        val e = RouteSpace.estimate(91 * mb)
        // 91 MB of extract → about 200 MB of route files (the spike: 195 MB).
        assertEquals(200.2, e.outputBytes / 1e6, 0.1)
        // The extract, three times the output for Valhalla's working files, and the margin.
        assertEquals(91 * mb + 3 * e.outputBytes + RouteSpace.MARGIN, e.neededBytes)
        assertTrue(e.neededBytes in 850 * mb..950 * mb)
    }

    @Test
    fun `Melbourne fits on the Pixel's 3,9 GB`() {
        assertTrue(RouteSpace.check("Melbourne", 91 * mb, 3_900 * mb) is RouteSpace.Check.Fits)
    }

    @Test
    fun `a big extract doesn't, and the message says how much is needed and free`() {
        val check = RouteSpace.check("Sydney", 1_000 * mb, 3_900 * mb)
        check as RouteSpace.Check.TooBig
        assertEquals(
            "Not enough space to build Sydney's route files. They need about 7.8 GB free while they're built " +
                "(about 2.2 GB once done), and the phone has 3.9 GB free. Free up some space, then update Sydney to try again.",
            check.message,
        )
    }

    @Test
    fun `what the build already has on disk counts toward the need`() {
        val need = RouteSpace.estimate(91 * mb).neededBytes
        // The extract is already downloaded: 91 MB less free, but it's part of the need.
        assertTrue(RouteSpace.check("Melbourne", 91 * mb, need - 91 * mb, alreadyHere = 91 * mb) is RouteSpace.Check.Fits)
        assertTrue(RouteSpace.check("Melbourne", 91 * mb, need - 91 * mb - 1) is RouteSpace.Check.TooBig)
    }

    @Test
    fun `an unknown size still keeps the margin`() {
        assertTrue(RouteSpace.check("X", 0, RouteSpace.MARGIN - 1) is RouteSpace.Check.TooBig)
        assertTrue(RouteSpace.check("X", 0, RouteSpace.MARGIN) is RouteSpace.Check.Fits)
    }

    @Test
    fun `sizes read like the phone's storage settings`() {
        assertEquals("0.9 GB", RouteSpace.gb(870 * mb))
        assertEquals("12.0 GB", RouteSpace.gb(12_000 * mb))
    }
}
