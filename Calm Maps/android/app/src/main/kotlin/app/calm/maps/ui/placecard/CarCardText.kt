package app.calm.maps.ui.placecard

import app.calm.maps.data.parking.ParkedBy
import app.calm.maps.data.parking.ParkedCar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The car card's words (spec "Remember where I parked"). */
object CarCardText {
    private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val time12 = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val time24 = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** `Saved 2:40 pm, when you arrived`; `Saved yesterday 9:05 am, …`; `Saved Wed 16 Dec, 21:30, …`. */
    fun saved(car: ParkedCar, now: Instant, zone: ZoneId, is24h: Boolean, carName: String? = null): String {
        val at = car.savedAt.atZone(zone)
        val today = now.atZone(zone).toLocalDate()
        val time = (if (is24h) time24 else time12).format(at).replace("AM", "am").replace("PM", "pm")
        val day = when (at.toLocalDate()) {
            today -> time
            today.minusDays(1) -> "yesterday $time"
            else -> "${dayFormat.format(at)}, $time"
        }
        val how = when (car.savedBy) {
            ParkedBy.DRIVE_END -> "when you arrived"
            ParkedBy.BLUETOOTH -> "when the phone left ${carName ?: "the car"}"
        }
        return "Saved $day, $how"
    }
}
