package app.calm.maps.ui.placecard

import app.calm.maps.data.search.FakeCandidateSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class PlaceCardUiTest {
    /** Wednesday 16 Dec 2026, 10 am in Sydney. */
    private val wednesdayMorning = Instant.parse("2026-12-15T23:00:00Z")
    private val cafe = HoursText.parse("Mo-Fr 07:00-15:00; Sa,Su 08:00-14:00")!!
    private val wednesday = LocalDate.of(2026, 12, 16)

    @Test
    fun mockup03sCardReadsAsDrawn() {
        val ui = PlaceCardUi.of(FakeCandidateSource.MARLOWE_AND_FINCH, FakeCandidateSource.NEWTOWN, wednesdayMorning)
        assertEquals("Cafe · Newtown", ui.eyebrow)
        assertEquals("Marlowe & Finch", ui.title)
        assertEquals("12 Smith St, Newtown NSW 2042", ui.address)
        assertEquals("Open now · closes 3 pm · 1.1 km W", ui.status.joinToString("") { it.text })
        assertEquals("7 am – 3 pm today", ui.hoursToday)
        assertEquals("Weekends 8 am – 2 pm", ui.hoursOther)
        assertEquals("Step-free entry · outdoor seating", ui.access)
        assertEquals("From OpenStreetMap", ui.sourceLine)
    }

    @Test
    fun aBareAddressIsWrittenOutInFull() {
        val address = FakeCandidateSource.SEEDS.first { it.address.locality == "Marrickville" }
        val ui = PlaceCardUi.of(address, null, wednesdayMorning)
        assertEquals("Address · Marrickville", ui.eyebrow)
        assertEquals("12 Smith St", ui.title)
        assertEquals("12 Smith St, Marrickville NSW 2204", ui.address)
        assertEquals(emptyList<Any>(), ui.status)
        assertNull(ui.hoursToday)
    }

    @Test
    fun hoursTodayAndTheOtherDays() {
        assertEquals("7 am – 3 pm today", cafe.today(wednesday))
        assertEquals("Weekends 8 am – 2 pm", cafe.otherDays(wednesday))
        assertEquals("8 am – 2 pm today", cafe.today(wednesday.plusDays(3)))
        assertEquals("Weekdays 7 am – 3 pm", cafe.otherDays(wednesday.plusDays(3)))
        assertEquals(listOf("Mon–Fri 7 am – 3 pm", "Sat–Sun 8 am – 2 pm"), cafe.week())
    }

    @Test
    fun closingAndOpeningTimes() {
        val at = { day: Int, h: Int, m: Int -> LocalDateTime.of(2026, 12, day, h, m) }
        assertEquals("closes 3 pm", cafe.status(at(16, 10, 0)))
        assertEquals("opens 7 am", cafe.status(at(16, 6, 30)))
        assertEquals("opens 8 am tomorrow", cafe.status(at(18, 16, 0)))
        val shut = HoursText.parse("Mo 09:00-17:00; Tu-Su off")!!
        assertEquals("opens Mon 9 am", shut.status(at(16, 10, 0)))
        assertEquals("Closed today", shut.today(wednesday))
        assertEquals("open 24 hours", HoursText.parse("24/7")!!.status(at(16, 3, 0)))
        assertEquals("closes 2 am", HoursText.parse("18:00-02:00")!!.status(at(16, 1, 0)))
    }

    @Test
    fun timesAreWrittenTheShortWay() {
        assertEquals("7 am", HoursText.time(7 * 60))
        assertEquals("7:30 pm", HoursText.time(19 * 60 + 30))
        assertEquals("12 pm", HoursText.time(12 * 60))
        assertEquals("12 am", HoursText.time(24 * 60))
    }

    @Test
    fun hoursOutsideTheSubsetAreNotGuessed() {
        assertNull(HoursText.parse("sunrise-sunset"))
        assertNull(HoursText.parse(null))
    }
}
