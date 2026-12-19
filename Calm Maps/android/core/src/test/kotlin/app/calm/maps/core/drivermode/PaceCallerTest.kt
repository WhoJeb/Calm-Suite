package app.calm.maps.core.drivermode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** When each call is said: a set time ahead, never late, never twice (ADR 0009 decision 3). */
class PaceCallerTest {
    private fun corner(start: Double, turn: Turn = Turn.LEFT, radius: Double = 45.0) =
        Corner(start, 40.0, start + 20.0, turn, radius, 60.0)

    private val scale = GradeScale.ONE_TO_SIX

    /** Drives [progress] at [speed] and returns what was said, at which progress. */
    private fun drive(caller: PaceCaller, progress: List<Double>, speed: Double): List<Pair<Double, String>> {
        var state = CallerState.START
        return progress.mapNotNull { p ->
            val step = caller.update(state, p, speed)
            state = step.state
            step.said.takeIf { it.isNotEmpty() }?.let { p to caller.spoken(it, scale) }
        }
    }

    private fun every(from: Double, to: Double, by: Double) = generateSequence(from) { it + by }.takeWhile { it <= to }.toList()

    @Test
    fun `a call comes four seconds ahead, so sooner when faster`() {
        val caller = PaceCaller(PaceNotes.build(listOf(corner(1_000.0)), 5_000.0, closed = false), 5_000.0, closed = false)
        // 25 m/s: due 100 m before the corner.
        assertEquals(listOf(900.0 to "3 left in 100"), drive(caller, every(0.0, 1_100.0, 10.0), 25.0))
        // 50 m/s (180 km/h): due 200 m before.
        assertEquals(listOf(800.0 to "3 left in 200"), drive(caller, every(0.0, 1_100.0, 10.0), 50.0))
    }

    @Test
    fun `at walking pace a call still comes 40 m before the corner`() {
        val caller = PaceCaller(PaceNotes.build(listOf(corner(1_000.0)), 5_000.0, closed = false), 5_000.0, closed = false)
        assertEquals(listOf(960.0 to "3 left"), drive(caller, every(900.0, 1_000.0, 2.0), 3.0))
    }

    @Test
    fun `a corner already reached is never called late, and nothing is said twice`() {
        val caller = PaceCaller(PaceNotes.build(listOf(corner(500.0), corner(1_000.0, Turn.RIGHT)), 5_000.0, closed = false), 5_000.0, closed = false)
        // GPS jumps from 300 m to 510 m: the first corner was missed, so it is skipped, not said late.
        val said = drive(caller, listOf(300.0, 510.0, 520.0, 905.0, 910.0, 950.0, 990.0), 25.0)
        assertEquals(listOf(905.0 to "3 right"), said)
    }

    @Test
    fun `a call due within two seconds of another is said in the same breath, two at most`() {
        val notes = PaceNotes.build(listOf(corner(1_000.0), corner(1_130.0, Turn.RIGHT), corner(1_400.0), corner(1_800.0)), 5_000.0, closed = false)
        assertEquals(4 + 1, notes.size) // four separate calls plus the finish
        val caller = PaceCaller(notes, 5_000.0, closed = false)
        // At 70 m/s calls are due 280 m ahead and merge 140 m further: 1 130 joins 1 000; 1 400 and 1 800 go alone.
        val said = drive(caller, every(700.0, 1_700.0, 10.0), 70.0)
        assertEquals(listOf(720.0 to "3 left in 300, and 3 right", 1_120.0 to "3 left in 300", 1_520.0 to "3 left in 300"), said)
    }

    @Test
    fun `on a circuit every corner is called again each lap`() {
        val caller = PaceCaller(PaceNotes.build(listOf(corner(500.0)), 2_000.0, closed = true), 2_000.0, closed = true)
        val said = drive(caller, every(0.0, 4_600.0, 20.0), 25.0)
        assertEquals(listOf(400.0, 2_400.0, 4_400.0), said.map { it.first })
    }

    @Test
    fun `the screen's next two calls, with how far each is`() {
        val caller = PaceCaller(PaceNotes.build(listOf(corner(500.0), corner(1_500.0, Turn.RIGHT)), 2_000.0, closed = true), 2_000.0, closed = true)
        val ahead = caller.ahead(1_600.0)
        assertEquals(listOf("3 left", "3 right"), ahead.map { PaceNotes.text(it.note, scale) })
        assertEquals(listOf(900.0, 1_900.0), ahead.map { it.distanceMetres })
        // A point-to-point course runs out: the finish is the last thing ahead.
        val p2p = PaceCaller(PaceNotes.build(listOf(corner(500.0)), 2_000.0, closed = false), 2_000.0, closed = false)
        assertEquals(listOf("finish"), p2p.ahead(600.0).map { PaceNotes.text(it.note, scale) })
        assertTrue(p2p.ahead(2_100.0).isEmpty())
    }
}
