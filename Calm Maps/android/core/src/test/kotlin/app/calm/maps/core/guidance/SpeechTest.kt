package app.calm.maps.core.guidance

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTest {
    @Test
    fun shortDistancesAreSaidToTheNearestTenMetres() {
        assertEquals("120 metres", Speech.distance(123.0))
        assertEquals("50 metres", Speech.distance(47.0))
        assertEquals("10 metres", Speech.distance(3.0))
        assertEquals("10 metres", Speech.distance(0.0))
    }

    @Test
    fun from200MetresDistancesAreSaidToTheNearestFifty() {
        assertEquals("200 metres", Speech.distance(196.0))
        assertEquals("300 metres", Speech.distance(312.0))
        assertEquals("350 metres", Speech.distance(330.0))
        assertEquals("950 metres", Speech.distance(960.0))
    }

    @Test
    fun aKilometreAndUpIsSaidInKilometres() {
        assertEquals("1 kilometre", Speech.distance(980.0))
        assertEquals("1 kilometre", Speech.distance(1020.0))
        assertEquals("1.5 kilometres", Speech.distance(1500.0))
        assertEquals("2 kilometres", Speech.distance(1990.0))
        assertEquals("9.9 kilometres", Speech.distance(9940.0))
        assertEquals("12 kilometres", Speech.distance(12_345.0))
    }

    @Test
    fun streetAbbreviationsAreSaidInFull() {
        assertEquals("King Street", Speech.street("King St"))
        assertEquals("Punt Road", Speech.street("Punt Rd"))
        assertEquals("Nepean Highway", Speech.street("Nepean Hwy"))
        assertEquals("The Parade", Speech.street("The Pde"))
        assertEquals("Marine Parade", Speech.street("Marine Pde."))
        assertEquals("Toorak Road West", Speech.street("Toorak Rd W"))
        assertEquals("Monash Freeway", Speech.street("Monash Fwy"))
        assertEquals("Beaconsfield Parade", Speech.street("Beaconsfield Parade"))
    }

    @Test
    fun saintAndMountAreSaidAsSuchAtTheStart() {
        assertEquals("Saint Kilda Road", Speech.street("St Kilda Rd"))
        assertEquals("Mount Alexander Road", Speech.street("Mt Alexander Rd"))
    }

    @Test
    fun wordsThatOnlyLookLikeAbbreviationsAreLeftAlone() {
        assertEquals("Stud Road", Speech.street("Stud Rd"))
        assertEquals("Drummond Street", Speech.street("Drummond St"))
        assertEquals("W Class Lane", Speech.street("W Class Ln"))
    }
}
