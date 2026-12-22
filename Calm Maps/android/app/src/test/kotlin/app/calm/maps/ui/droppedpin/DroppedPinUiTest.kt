package app.calm.maps.ui.droppedpin

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.FakeCandidateSource
import app.calm.maps.data.search.NearestAddress
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.ui.map.CameraState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DroppedPinUiTest {
    private val pin = FakeCandidateSource.DROPPED_PIN
    private val you = FakeCandidateSource.offset(pin, 0.0, -1100.0)
    private val engine = PlaceSearch(Search(), FakeCandidateSource())

    @Test
    fun mockup04sCardReadsAsDrawn() = runTest {
        val ui = DroppedPinUi.of(pin, engine.nearestAddress(pin), you)
        assertEquals("Near 14 Church St", ui.title)
        assertEquals("Newtown NSW 2042 · 1.1 km E", ui.subtitle)
        assertEquals("\u221233.8978, 151.1801", ui.coordinates)
    }

    @Test
    fun onTheAddressItselfThereIsNoNear() {
        val at = FakeCandidateSource.SEEDS.first { it.address.street == "Church St" && it.address.houseNumber == "14" }
        assertEquals("14 Church St", DroppedPinUi.of(at.point, NearestAddress(at, 2.0), null).title)
    }

    @Test
    fun withNothingNearbyTheCardSaysSo() {
        val ui = DroppedPinUi.of(pin, null, you)
        assertEquals("No address nearby", ui.title)
        assertEquals("1.1 km E", ui.subtitle)
    }

    @Test
    fun aTripGoesToThePinWithTheAddressOnlyWhenItStandsOnIt() = runTest {
        val near = engine.nearestAddress(pin)!!
        assertEquals("Church St", DroppedPinUi.placeFor(pin, near).address.street)
        assertEquals(pin, DroppedPinUi.placeFor(pin, near).point)
        assertTrue(DroppedPinUi.placeFor(pin, near.copy(metres = 80.0)).address.isEmpty)
    }

    @Test
    fun projectionRoundTripsAtAnyBearing() {
        for (bearing in listOf(0.0, 37.0, 180.0, 300.0)) {
            val camera = CameraState(FakeCandidateSource.NEWTOWN, zoom = 16.0, bearing = bearing)
            val (dx, dy) = PinProjection.offsetOf(pin, camera)
            val back = PinProjection.pointAt(dx, dy, camera)!!
            assertTrue("bearing $bearing", Geo.distanceMetres(pin, back) < 0.5)
        }
    }

    @Test
    fun aPointEastOfTheCentreIsToTheRightWhenNorthIsUp() {
        val camera = CameraState(FakeCandidateSource.NEWTOWN, zoom = 16.0)
        val (dx, dy) = PinProjection.offsetOf(FakeCandidateSource.offset(FakeCandidateSource.NEWTOWN, 0.0, 100.0), camera)
        // About 0.99 m per dp at zoom 16 in Sydney (512dp tiles), so 100 m is about 101 dp.
        assertTrue("$dx", dx in 96f..106f)
        assertTrue(kotlin.math.abs(dy) < 0.5f)
    }
}
