package app.calm.maps.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals

/** Lines as the voice should read them (ADR 0010 decision 8), and how a line is cut into clauses (decision 3). */
class SpeechTextTest {

    private fun said(line: String) = SpeechText.normalise(line)

    @Test
    fun `units are said in full`() {
        assertEquals("In 300 metres, turn left.", said("In 300 m, turn left."))
        assertEquals("In 300 metres, turn left.", said("In 300m, turn left."))
        assertEquals("1 metre to go", said("1 m to go"))
        assertEquals("1.5 kilometres ahead", said("1.5 km ahead"))
        assertEquals("1 kilometre ahead", said("1 km ahead"))
        assertEquals("School zone, 40 kilometres an hour", said("School zone, 40 km/h"))
        assertEquals("Limit in kilometres an hour", said("Limit in km/h"))
        assertEquals("A 10 percent grade", said("A 10% grade"))
    }

    @Test
    fun `words that only look like units are left alone`() {
        assertEquals("Take the M1, then 5 minutes", said("Take the M1, then 5 minutes"))
        assertEquals("Turn onto Mmm Street", said("Turn onto Mmm Street"))
    }

    @Test
    fun `road types after a name are spelled out`() {
        assertEquals("Turn left onto Brighton Road.", said("Turn left onto Brighton Rd."))
        assertEquals("Turn left onto Brighton Road, then right", said("Turn left onto Brighton Rd, then right"))
        assertEquals("Keep on Princes Highway", said("Keep on Princes Hwy"))
        assertEquals("You've reached Coles, 12 King Street.", said("You've reached Coles, 12 King St."))
        assertEquals("Arrive at Smith Street North", said("Arrive at Smith St North"))
    }

    @Test
    fun `Saint and Mount before a name, Street after one`() {
        assertEquals("Turn right onto Saint Kilda Road", said("Turn right onto St Kilda Rd"))
        assertEquals("Head for Mount Barker", said("Head for Mt Barker"))
        assertEquals("Turn onto Elizabeth Street", said("Turn onto Elizabeth St"))
    }

    @Test
    fun `an abbreviation that starts a name is not a road type`() {
        assertEquals("Turn onto La Trobe Street", said("Turn onto La Trobe St"))
        assertEquals("Visit Dr Smith", said("Visit Dr Smith"))
    }

    @Test
    fun `already spelled-out lines are unchanged`() {
        val line = "In 300 metres, turn left onto Brighton Road, then immediately turn right onto King Street."
        assertEquals(line, said(line))
    }

    @Test
    fun `ordinals are words`() {
        assertEquals("At the roundabout, take the second exit", said("At the roundabout, take the 2nd exit"))
        assertEquals("take the first exit", said("take the 1st exit"))
        assertEquals("the third, eleventh and twentieth", said("the 3rd, 11th and 20th"))
        assertEquals("the 21st", said("the 21st"), "past 20 the voice manages on its own")
    }

    @Test
    fun `ampersands, emoji and spacing`() {
        assertEquals("Fish and Chips", said("Fish & Chips"))
        assertEquals("Mum's place", said("Mum's \uD83C\uDFE0 place"))
        assertEquals("Lap closed.", said("  Lap   closed. "))
    }

    @Test
    fun `lines are cut at commas, colons and full stops`() {
        assertEquals(
            listOf("In 300 metres,", "turn left onto Brighton Road."),
            SpeechText.clauses("In 300 metres, turn left onto Brighton Road."),
        )
        assertEquals(
            listOf("hook turn right onto King Street:", "keep left,", "and turn right when the lights change."),
            SpeechText.clauses("hook turn right onto King Street: keep left, and turn right when the lights change."),
        )
        assertEquals(listOf("You've reached Servo.", "Next, Mum's."), SpeechText.clauses("You've reached Servo. Next, Mum's."))
    }

    @Test
    fun `one-word pieces stay with their neighbours, decimals stay whole`() {
        assertEquals(listOf("Left 3 long,", "into right 4."), SpeechText.clauses("Left 3 long, into right 4."))
        assertEquals(listOf("Recording.", "Drive the course slowly."), SpeechText.clauses("Recording. Drive the course slowly."))
        assertEquals(listOf("In 1.5 kilometres,", "keep right."), SpeechText.clauses("In 1.5 kilometres, keep right."))
        assertEquals(listOf("Camera ahead, 60."), SpeechText.clauses("Camera ahead, 60."))
        assertEquals(listOf("Lap closed."), SpeechText.clauses("Lap closed."))
        assertEquals(emptyList(), SpeechText.clauses("   "))
    }
}
