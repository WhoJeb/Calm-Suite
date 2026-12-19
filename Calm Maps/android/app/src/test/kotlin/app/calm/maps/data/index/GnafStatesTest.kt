package app.calm.maps.data.index

import app.calm.maps.data.index.gnaf.GnafStates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The state a city download's centre is in decides whose G-NAF addresses it carries. */
class GnafStatesTest {
    @Test
    fun eachCapitalIsInItsState() {
        assertEquals("VIC", GnafStates.at(-37.81, 144.96))
        assertEquals("NSW", GnafStates.at(-33.87, 151.21))
        assertEquals("QLD", GnafStates.at(-27.47, 153.03))
        assertEquals("SA", GnafStates.at(-34.93, 138.60))
        assertEquals("WA", GnafStates.at(-31.95, 115.86))
        assertEquals("TAS", GnafStates.at(-42.88, 147.33))
        assertEquals("NT", GnafStates.at(-12.46, 130.84))
        assertEquals("ACT", GnafStates.at(-35.28, 149.13))
    }

    @Test
    fun townsAwayFromTheBorderLandOnTheirSideOfTheMurray() {
        assertEquals("VIC", GnafStates.at(-34.19, 142.16)) // Mildura
        assertEquals("VIC", GnafStates.at(-36.36, 145.40)) // Shepparton
        assertEquals("NSW", GnafStates.at(-35.11, 147.37)) // Wagga Wagga
        assertEquals("NSW", GnafStates.at(-35.53, 144.96)) // Deniliquin
        assertEquals("VIC", GnafStates.at(-37.71, 148.45)) // Orbost
        assertEquals("NSW", GnafStates.at(-37.07, 149.90)) // Eden
        assertEquals("NSW", GnafStates.at(-31.96, 141.45)) // Broken Hill
        assertEquals("QLD", GnafStates.at(-28.03, 153.43)) // Gold Coast
    }

    @Test
    fun placesOutsideAustraliaHaveNoState() {
        assertNull(GnafStates.at(29.56, 106.55)) // Chongqing
        assertNull(GnafStates.at(32.78, -96.80)) // Dallas
        assertNull(GnafStates.at(-36.85, 174.76)) // Auckland
    }
}
