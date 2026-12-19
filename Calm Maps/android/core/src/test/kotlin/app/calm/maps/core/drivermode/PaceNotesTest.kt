package app.calm.maps.core.drivermode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Corners grouped into calls and worded with the fixed short words (ADR 0009 decision 2). */
class PaceNotesTest {
    private fun corner(start: Double, turn: Turn, radius: Double, length: Double = 40.0, angle: Double = 60.0,
                       tightens: Boolean = false, opens: Boolean = false, dontCut: Boolean = false) =
        Corner(start, length, start + length / 2, turn, radius, angle, tightens, opens, dontCut)

    private val six = GradeScale.ONE_TO_SIX
    private val ten = GradeScale.ONE_TO_TEN

    private fun texts(corners: List<Corner>, scale: GradeScale = six, length: Double = 5_000.0, closed: Boolean = false) =
        PaceNotes.build(corners, length, closed).map { PaceNotes.text(it, scale) }

    @Test
    fun `a lone corner is its number and direction`() {
        assertEquals(listOf("6 right", "finish"), texts(listOf(corner(300.0, Turn.RIGHT, 200.0))))
        assertEquals(listOf("3 left", "finish"), texts(listOf(corner(300.0, Turn.LEFT, 45.0))))
    }

    @Test
    fun `the scale changes the numbers, not the notes`() {
        assertEquals(listOf("10 left", "finish"), texts(listOf(corner(300.0, Turn.LEFT, 300.0)), ten))
        assertEquals(listOf("5 left", "finish"), texts(listOf(corner(300.0, Turn.LEFT, 45.0)), ten))
    }

    @Test
    fun `long, tightens, opens and don't cut, in that order`() {
        assertEquals("long 8 right, don't cut", texts(listOf(corner(300.0, Turn.RIGHT, 150.0, angle = 110.0, dontCut = true)), ten)[0])
        assertEquals("4 left tightens", texts(listOf(corner(300.0, Turn.LEFT, 70.0, tightens = true)))[0])
        assertEquals("long 2 right opens", texts(listOf(corner(300.0, Turn.RIGHT, 25.0, angle = 150.0, opens = true)))[0])
    }

    @Test
    fun `close corners chain with into, nearby ones with and, far ones are new calls`() {
        val corners = listOf(
            corner(300.0, Turn.RIGHT, 70.0), // ends 340
            corner(360.0, Turn.LEFT, 45.0), // 20 m on: into; ends 400
            corner(460.0, Turn.RIGHT, 25.0), // 60 m on: and; ends 500
            corner(700.0, Turn.LEFT, 120.0), // 200 m on: a new call
        )
        assertEquals(listOf("4 right into 3 left and 2 right", "5 left", "finish"), texts(corners))
    }

    @Test
    fun `a call holds three corners at most`() {
        val corners = (0 until 5).map { corner(300.0 + it * 60.0, if (it % 2 == 0) Turn.LEFT else Turn.RIGHT, 45.0) }
        assertEquals(listOf("3 left into 3 right into 3 left", "3 right into 3 left", "finish"), texts(corners))
    }

    @Test
    fun `a circuit has no finish, and a corner just before the line chains into the first one after it`() {
        val corners = listOf(
            corner(20.0, Turn.LEFT, 45.0), // the first corner of the lap...
            corner(1_000.0, Turn.RIGHT, 70.0),
            corner(1_950.0, Turn.RIGHT, 25.0), // ...follows this one 30 m after the line (length 2000)
        )
        val notes = PaceNotes.build(corners, 2_000.0, closed = true)
        assertEquals(listOf("4 right", "2 right into 3 left"), notes.map { PaceNotes.text(it, six) })
        assertEquals(1_950.0, notes[1].startMetres)
    }

    @Test
    fun `spoken calls add the distance to the first corner, rounded`() {
        val note = PaceNotes.build(listOf(corner(300.0, Turn.LEFT, 300.0)), 5_000.0, false).first()
        assertEquals("10 left in 200", PaceNotes.spoken(note, ten, 212.0))
        assertEquals("10 left", PaceNotes.spoken(note, ten, 80.0))
        val chained = PaceNotes.build(listOf(corner(300.0, Turn.RIGHT, 70.0), corner(360.0, Turn.LEFT, 25.0, dontCut = true)), 5_000.0, false).first()
        assertEquals("4 right in 150 into 2 left, don't cut", PaceNotes.spoken(chained, six, 160.0))
    }

    @Test
    fun `distances round to 50 up to 250 m and to 100 beyond, and aren't said under 100 m`() {
        assertNull(PaceNotes.roundedDistance(99.0))
        assertEquals(listOf(100, 150, 200, 250, 300, 400, 1_200), listOf(101.0, 140.0, 224.0, 249.0, 270.0, 420.0, 1_180.0).map { PaceNotes.roundedDistance(it) })
    }
}
