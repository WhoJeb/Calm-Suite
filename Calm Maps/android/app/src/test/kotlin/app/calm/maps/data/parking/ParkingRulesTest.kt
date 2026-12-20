package app.calm.maps.data.parking

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec "Remember where I parked": when the car's spot is saved, and when it's let go. */
class ParkingRulesTest {
    private val destination = LatLng(-37.8000, 144.9700)

    /** [metres] north of the destination (one degree of latitude is about 111.2 km). */
    private fun north(metres: Double) = LatLng(destination.lat + metres / 111_195.0, destination.lng)

    private fun end(
        arrived: Boolean = false,
        lastFix: LatLng? = north(20.0),
        mode: TravelMode = TravelMode.DRIVING,
        demo: Boolean = false,
        home: LatLng? = null,
    ) = ParkingRules.spotAtEnd(DriveEnd(arrived, lastFix, destination, mode, demo, home))

    @Test
    fun arrivingSavesTheCarAtTheLastFix() {
        assertEquals(north(20.0), end(arrived = true))
        // Arrived counts even if the last fix drifted further off.
        assertEquals(north(450.0), end(arrived = true, lastFix = north(450.0)))
    }

    @Test
    fun endingCloseToTheDestinationSavesIt() {
        assertEquals(north(190.0), end(lastFix = north(190.0)))
    }

    @Test
    fun endingFarFromTheDestinationDoesNot() {
        assertNull(end(lastFix = north(250.0)))
    }

    @Test
    fun walksRidesDemosAndDrivesWithNoFixSaveNothing() {
        assertNull(end(arrived = true, mode = TravelMode.WALKING))
        assertNull(end(arrived = true, mode = TravelMode.CYCLING))
        assertNull(end(arrived = true, demo = true))
        assertNull(end(arrived = true, lastFix = null))
    }

    @Test
    fun theNextDriveClearsTheSpotOnlyWhenItStartsAwayFromTheCar() {
        val car = destination
        assertTrue(ParkingRules.clearsAtStart(car, north(150.0), TravelMode.DRIVING, demo = false))
        assertFalse(ParkingRules.clearsAtStart(car, north(60.0), TravelMode.DRIVING, demo = false))
    }

    @Test
    fun walksDemosAndUnknownStartsLeaveTheSpot() {
        val car = destination
        assertFalse(ParkingRules.clearsAtStart(car, north(500.0), TravelMode.WALKING, demo = false))
        assertFalse(ParkingRules.clearsAtStart(car, north(500.0), TravelMode.DRIVING, demo = true))
        assertFalse(ParkingRules.clearsAtStart(car, null, TravelMode.DRIVING, demo = false))
        assertFalse(ParkingRules.clearsAtStart(null, north(500.0), TravelMode.DRIVING, demo = false))
    }

    @Test
    fun leavingTheCarsBluetoothSavesOnlyWhenTurnedOnAndItIsTheCar() {
        val forester = "00:11:22:AA:BB:CC"
        val on = BluetoothParking(enabled = true, deviceAddress = forester, deviceName = "Subaru BT")
        assertTrue(ParkingRules.savesOnDisconnect(on, "00:11:22:aa:bb:cc"))
        assertFalse(ParkingRules.savesOnDisconnect(on, "99:88:77:66:55:44"))
        assertFalse(ParkingRules.savesOnDisconnect(on.copy(enabled = false), forester))
        assertFalse(ParkingRules.savesOnDisconnect(on.copy(deviceAddress = null), forester))
    }

    @Test
    fun aDriveHomeDoesNotParkTheCar() {
        // Home is the destination: arriving, or ending just short of it, saves nothing.
        assertNull(end(arrived = true, lastFix = north(10.0), home = destination))
        assertNull(end(lastFix = north(140.0), home = destination))
        // Home a street away from where the drive ended still counts as home.
        assertNull(end(arrived = true, lastFix = north(20.0), home = north(160.0)))
    }

    @Test
    fun parkingAwayFromHomeIsSavedAsBefore() {
        assertEquals(north(20.0), end(arrived = true, lastFix = north(20.0), home = north(200.0)))
        assertEquals(north(20.0), end(arrived = true, lastFix = north(20.0), home = null))
    }

    @Test
    fun leavingTheCarsBluetoothAtHomeSavesNothing() {
        val home = destination
        assertNull(ParkingRules.spotOnDisconnect(north(30.0), home))
        assertNull(ParkingRules.spotOnDisconnect(north(149.0), home))
        assertEquals(north(160.0), ParkingRules.spotOnDisconnect(north(160.0), home))
        assertEquals(north(30.0), ParkingRules.spotOnDisconnect(north(30.0), home = null))
    }

    @Test
    fun theHomeChipSaysHowFarTheCarIs() {
        assertEquals("Car \u00B7 350 m", ParkingRules.chipText(destination, north(350.0)))
        assertEquals("Car \u00B7 1.2 km", ParkingRules.chipText(destination, north(1_200.0)))
        assertEquals("Car", ParkingRules.chipText(destination, null))
    }
}
