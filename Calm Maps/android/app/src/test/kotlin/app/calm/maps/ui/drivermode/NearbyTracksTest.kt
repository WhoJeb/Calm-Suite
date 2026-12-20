package app.calm.maps.ui.drivermode

import app.calm.maps.drivermode.DriverModeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Tracks near you with no fix: say why, and offer Allow only when location really is off (ADR 0009 amendment 2026-12-20 (2)). */
class NearbyTracksTest {
    @Test
    fun withNoPermissionThePickerOffersAllow() {
        assertEquals(NearbyTracks.NoPermission, NearbyTracks.whileLocating(allowed = false))
        assertEquals("Allow location to find tracks near you.", DriverModeText.ALLOW_LOCATION)
    }

    @Test
    fun withLocationAllowedButNoFixItSaysItIsStillFindingYou() {
        assertEquals(NearbyTracks.FindingYou, NearbyTracks.whileLocating(allowed = true))
        assertEquals("Finding where you are\u2026", DriverModeText.FINDING_YOU)
        assertFalse("allow" in DriverModeText.FINDING_YOU.lowercase())
    }
}
