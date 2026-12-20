package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which start a planned trip uses before there's a fix, and what the route preview says (ADR 0007 amendment 2026-12-20 (2)). */
class TripStartTest {
    private fun place(lat: Double, lng: Double, label: String) = Place(LatLng(lat, lng), label = label, source = PlaceSource.USER)

    private val mums = Stop(place(-34.92, 138.60, "Mum's"))
    private val work = Stop(place(-34.98, 138.51, "Work"))
    // Before a fix, "Your location" stands wherever the map was: here, right on Mum's.
    private val here = Stop.here(mums.position)
    private val plan = Trip(listOf(here, mums))

    @Test
    fun withAFixTheTripStartsFromYourLocation() {
        val start = TripStart.of(plan, Whereabouts.KNOWN)
        assertEquals(TripStart.HERE, start)
        assertTrue(start.canRoute)
        assertEquals("Your location", start.hereLabel)
        assertNull(start.note)
        assertEquals(RoutedPlan(here.position, Trip(listOf(mums))), plan.routedFrom(start))
    }

    @Test
    fun withLocationAllowedButNoFixYetNothingIsRouted() {
        val start = TripStart.of(plan, Whereabouts.WAITING)
        assertEquals(TripStart.WAITING, start)
        assertFalse(start.canRoute)
        assertNull(plan.routedFrom(start), "never from the map's centre")
        assertEquals("Waiting for your location", start.hereLabel)
        assertFalse(start.offerAllow)
        assertTrue(start.offerChoose)
    }

    @Test
    fun withLocationRefusedTheRowSaysSoAndOffersAllowAndChooseAStart() {
        val start = TripStart.of(plan, Whereabouts.LOCATION_OFF)
        assertEquals(TripStart.LOCATION_OFF, start)
        assertFalse(start.canRoute)
        assertNull(plan.routedFrom(start))
        assertEquals("Location is off", start.hereLabel)
        assertTrue(start.offerAllow)
        assertTrue(start.offerChoose)
        assertTrue(start.note!!.isNotBlank())
    }

    @Test
    fun noWordingEverBlamesTheMapCentreOrGps() {
        for (start in TripStart.entries) {
            val words = listOfNotNull(start.hereLabel, start.note, start.sheetLabel).joinToString(" ").lowercase()
            assertFalse("map centre" in words || "gps" in words, "$start says \"$words\"")
        }
    }

    @Test
    fun aReversedPlanWaitsToo() {
        // "Your location" as the destination is just as unknown.
        assertNull(plan.reverse().routedFrom(TripStart.of(plan.reverse(), Whereabouts.WAITING)))
    }

    @Test
    fun aChosenStartRoutesWhateverLocationIsDoing() {
        val chosen = plan.withStart(work)
        assertEquals(listOf(work, mums), chosen.stops)
        for (where in Whereabouts.entries) {
            val start = TripStart.of(chosen, where)
            assertEquals(TripStart.CHOSEN, start)
            assertEquals(RoutedPlan(work.position, Trip(listOf(mums))), chosen.routedFrom(start))
        }
    }

    @Test
    fun aChosenStartTakesYourLocationsPlaceWhereverItIs() {
        val reversed = plan.reverse()
        assertEquals(listOf(mums, work), reversed.withStart(work).stops)
        // A plan with no "Your location" gets the chosen place as its new first stop.
        assertEquals(listOf(work, mums), Trip(listOf(mums)).withStart(work).stops)
    }

    @Test
    fun aSharpFixIsUsedAtOnceAndEndsTheWait() {
        val step = StartFix.next(fix(accuracy = 12.0), current = null, waitedMillis = 0)
        assertEquals(StartFix.Step(use = true, done = true), step)
    }

    @Test
    fun aRoughFixIsUsedOnlyAfterWaitingTenSeconds() {
        val rough = fix(accuracy = 900.0)
        assertEquals(StartFix.Step(use = false, done = false), StartFix.next(rough, null, waitedMillis = StartFix.PATIENCE_MILLIS - 1))
        assertEquals(StartFix.Step(use = true, done = false), StartFix.next(rough, null, waitedMillis = StartFix.PATIENCE_MILLIS))
    }

    @Test
    fun aFixWithNoAccuracyCountsAsSharp() {
        assertEquals(StartFix.Step(use = true, done = true), StartFix.next(fix(accuracy = null), null, waitedMillis = 0))
    }

    @Test
    fun afterARoughStartASharpFixMovesItOnceIfItLandsThirtyMetresAway() {
        val rough = fix(accuracy = 900.0)
        assertEquals(StartFix.Step(use = false, done = false), StartFix.next(fix(accuracy = 600.0, north = 500.0), rough, 20_000))
        assertEquals(StartFix.Step(use = true, done = true), StartFix.next(fix(accuracy = 10.0, north = 40.0), rough, 20_000))
        assertEquals(StartFix.Step(use = false, done = true), StartFix.next(fix(accuracy = 10.0, north = 10.0), rough, 20_000))
    }

    @Test
    fun aPlanWithAChosenStartSaysWhereItStarts() {
        assertEquals(work.position, plan.withStart(work).chosenStart)
        assertNull(plan.chosenStart, "\"Your location\" isn't a chosen start")
        assertNull(plan.reverse().chosenStart)
    }

    @Test
    fun aDriveThatRoutesItselfStartsFromAChosenStartFirst() {
        val fixAt = LatLng(-34.90, 138.62)
        assertEquals(DriveStart.From(work.position), DriveStart.of(chosen = work.position, fix = fixAt, allowed = true))
        assertEquals(DriveStart.From(work.position), DriveStart.of(chosen = work.position, fix = null, allowed = false))
    }

    @Test
    fun aDriveThatRoutesItselfStartsFromAFixAndOtherwiseWaitsNeverTheMapCentre() {
        val fixAt = LatLng(-34.90, 138.62)
        assertEquals(DriveStart.From(fixAt), DriveStart.of(chosen = null, fix = fixAt, allowed = true))
        val waiting = DriveStart.of(chosen = null, fix = null, allowed = true)
        assertEquals(DriveStart.Wait(TripStart.WAITING), waiting)
        assertEquals("Waiting for your location", (waiting as DriveStart.Wait).message)
        val off = DriveStart.of(chosen = null, fix = null, allowed = false)
        assertEquals(DriveStart.Wait(TripStart.LOCATION_OFF), off)
        assertEquals("Location is off", (off as DriveStart.Wait).message)
    }

    private val origin = LatLng(-34.92, 138.60)

    /** A fix [north] metres north of [origin]. */
    private fun fix(accuracy: Double?, north: Double = 0.0) =
        GpsFix(LatLng(origin.lat + north / 111_195.0, origin.lng), timeMillis = 0, accuracyMetres = accuracy)
}
