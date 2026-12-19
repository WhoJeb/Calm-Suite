package app.calm.maps.ui.placecard

import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.parking.ParkedBy
import app.calm.maps.data.parking.ParkedCar
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The car card's line under its title: when the spot was saved, and what saved it. */
class CarCardTextTest {
    private val melbourne = ZoneId.of("Australia/Melbourne")
    private val now = ZonedDateTime.of(2026, 12, 19, 18, 0, 0, 0, melbourne).toInstant()

    private fun car(day: Int, hour: Int, minute: Int, by: ParkedBy = ParkedBy.DRIVE_END) =
        ParkedCar(LatLng(-37.81, 144.96), null, null, ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, melbourne).toInstant(), by)

    @Test
    fun todayYesterdayAndEarlier() {
        assertEquals("Saved 2:40 pm, when you arrived", CarCardText.saved(car(19, 14, 40), now, melbourne, is24h = false))
        assertEquals("Saved yesterday 9:05 am, when you arrived", CarCardText.saved(car(18, 9, 5), now, melbourne, is24h = false))
        assertEquals("Saved Wed 16 Dec, 21:30, when you arrived", CarCardText.saved(car(16, 21, 30), now, melbourne, is24h = true))
    }

    @Test
    fun savedByBluetoothNamesTheCar() {
        assertEquals(
            "Saved 2:40 pm, when the phone left Subaru BT",
            CarCardText.saved(car(19, 14, 40, ParkedBy.BLUETOOTH), now, melbourne, is24h = false, carName = "Subaru BT"),
        )
        assertEquals(
            "Saved 2:40 pm, when the phone left the car",
            CarCardText.saved(car(19, 14, 40, ParkedBy.BLUETOOTH), now, melbourne, is24h = false),
        )
    }
}
