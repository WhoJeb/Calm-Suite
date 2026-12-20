package app.calm.maps.data.parking

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.trip.TravelMode

/**
 * How a drive ended, as far as parking cares: whether it [arrived], the [lastFix] GPS gave, where it was going, how
 * (only driving parks a car), whether it was the pretend [demo] car, and where [home] is (the Home saved place, if set).
 */
data class DriveEnd(
    val arrived: Boolean,
    val lastFix: LatLng?,
    val destination: LatLng?,
    val mode: TravelMode,
    val demo: Boolean,
    val home: LatLng? = null,
)

/**
 * The optional "Save parking when the phone leaves my car's Bluetooth" setting: off until the user turns it on and
 * picks their car's paired device ([deviceAddress], shown as [deviceName]).
 */
data class BluetoothParking(
    val enabled: Boolean = false,
    val deviceAddress: String? = null,
    val deviceName: String? = null,
)

/**
 * Spec "Remember where I parked": the car's spot is saved when a drive ends normally (arrival, or End close to the
 * destination) or, if the user turned it on, when the phone leaves the car's Bluetooth. There is one spot; the next
 * drive that starts away from it lets it go. Never at Home, though: the car at home needs no reminder (ADR 0007
 * amendment 2026-12-20). Nothing here tracks location in the background.
 */
object ParkingRules {
    /** Ending a drive this close to the destination counts as getting there. */
    const val SAVE_WITHIN_METRES = 200.0

    /** A drive starting further than this from the car means the car has moved: the spot is let go. */
    const val CLEAR_BEYOND_METRES = 100.0

    /** A spot this close to Home is home, not a place to remember: nothing is saved. */
    const val HOME_METRES = 150.0

    /** Where to save the car as [end] happens, or null when this ending doesn't park it. */
    fun spotAtEnd(end: DriveEnd): LatLng? {
        if (end.mode != TravelMode.DRIVING || end.demo) return null
        val fix = end.lastFix ?: return null
        if (atHome(fix, end.home)) return null
        if (end.arrived) return fix
        val destination = end.destination ?: return null
        return fix.takeIf { Geo.distanceMetres(it, destination) <= SAVE_WITHIN_METRES }
    }

    /** Where to save the car when the phone leaves its Bluetooth at [fix], or null at [home]. */
    fun spotOnDisconnect(fix: LatLng, home: LatLng?): LatLng? = fix.takeUnless { atHome(it, home) }

    private fun atHome(spot: LatLng, home: LatLng?): Boolean =
        home != null && Geo.distanceMetres(spot, home) <= HOME_METRES

    /** Whether a drive starting at [start] lets go of the car's [spot]. An unknown start leaves it be. */
    fun clearsAtStart(spot: LatLng?, start: LatLng?, mode: TravelMode, demo: Boolean): Boolean {
        if (spot == null || start == null || mode != TravelMode.DRIVING || demo) return false
        return Geo.distanceMetres(spot, start) > CLEAR_BEYOND_METRES
    }

    /** Whether the Bluetooth device [disconnected] (its address) leaving should save the car's spot. */
    fun savesOnDisconnect(setting: BluetoothParking, disconnected: String): Boolean {
        val car = setting.deviceAddress ?: return false
        return setting.enabled && car.equals(disconnected, ignoreCase = true)
    }

    /** Home's chip: `Car · 350 m` from [from], or just `Car` while the phone's position is unknown. */
    fun chipText(spot: LatLng, from: LatLng?): String =
        if (from == null) "Car" else "Car \u00B7 " + ResultLineFormatter.distance(Geo.distanceMetres(from, spot))
}
