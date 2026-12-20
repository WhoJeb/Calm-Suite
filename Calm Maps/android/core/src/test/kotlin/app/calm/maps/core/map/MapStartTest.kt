package app.calm.maps.core.map

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.GpsFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Where the map opens before there is a fix, and when its view is saved (ADR 0006 amendment 2026-12-20). */
class MapStartTest {
    private val adelaide = LatLng(-34.9285, 138.6007)
    private val glenelg = LatLng(-34.9799, 138.5156)
    private val sydney = LatLng(-33.8688, 151.2093)

    private fun saved(at: LatLng, zoom: Double, atMillis: Long) = SavedView(at, zoom, atMillis)
    private fun fix(at: LatLng, atMillis: Long) = GpsFix(at, atMillis)

    @Test
    fun aFreshInstallWithNothingSavedOpensOnTheWholeOfAustralia() {
        val view = MapStart.choose(saved = null, lastSeen = null)
        assertEquals(MapStart.AUSTRALIA, view)
        // Not Newtown, the mockups' suburb: somewhere in the middle of the country, zoomed right out.
        assertTrue(view.centre.lat in -30.0..-24.0 && view.centre.lng in 130.0..137.0)
        assertTrue(view.zoom < 4.0)
    }

    @Test
    fun theMapOpensWhereItWasLeft() {
        assertEquals(MapStart.View(adelaide, 12.5), MapStart.choose(saved(adelaide, 12.5, 1_000), lastSeen = null))
    }

    @Test
    fun thePhonesLastKnownPositionWinsWhenItIsNewerThanTheSavedView() {
        val view = MapStart.choose(saved(sydney, 11.0, atMillis = 1_000), fix(glenelg, atMillis = 5_000))
        assertEquals(MapStart.View(glenelg, MapStart.FIX_ZOOM), view)
    }

    @Test
    fun aSavedViewNewerThanTheLastKnownPositionWins() {
        val view = MapStart.choose(saved(sydney, 11.0, atMillis = 9_000), fix(glenelg, atMillis = 5_000))
        assertEquals(MapStart.View(sydney, 11.0), view)
    }

    @Test
    fun anOldLastKnownPositionStillBeatsNothingSaved() {
        assertEquals(MapStart.View(glenelg, MapStart.FIX_ZOOM), MapStart.choose(saved = null, lastSeen = fix(glenelg, atMillis = 1)))
    }

    @Test
    fun theFirstSettledViewIsAlwaysSaved() {
        assertTrue(MapStart.shouldSave(last = null, centre = adelaide, zoom = 12.0, nowMillis = 0))
    }

    @Test
    fun aMovedViewIsSavedAtMostEveryFiveSeconds() {
        val last = saved(adelaide, 12.0, atMillis = 10_000)
        assertFalse(MapStart.shouldSave(last, glenelg, 12.0, nowMillis = 10_000 + MapStart.SAVE_EVERY_MILLIS - 1))
        assertTrue(MapStart.shouldSave(last, glenelg, 12.0, nowMillis = 10_000 + MapStart.SAVE_EVERY_MILLIS))
    }

    @Test
    fun goingToTheBackgroundSavesAtOnce() {
        val last = saved(adelaide, 12.0, atMillis = 10_000)
        assertTrue(MapStart.shouldSave(last, glenelg, 12.0, nowMillis = 10_001, now = true))
    }

    @Test
    fun anUnchangedViewIsNotSavedAgain() {
        val last = saved(adelaide, 12.0, atMillis = 10_000)
        assertFalse(MapStart.shouldSave(last, adelaide, 12.0, nowMillis = 60_000))
        assertFalse(MapStart.shouldSave(last, adelaide, 12.0, nowMillis = 60_000, now = true))
        // A zoom on its own is a change.
        assertTrue(MapStart.shouldSave(last, adelaide, 13.0, nowMillis = 60_000))
    }
}
