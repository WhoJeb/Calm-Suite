package app.calm.maps.core.guidance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThenCardStateTest {
    private val town = 13.9 // m/s, about 50 km/h
    private val motorway = 27.8 // m/s, about 100 km/h

    private fun streets(step: ThenCardStep) = step.cards.then?.turns?.map { it.maneuver.streetName }

    @Test
    fun aThenCardStaysWhenSpeedDropsBeforeTheManeuverIsPassed() {
        val route = maneuvers(right("Exit 12", 240.0), left("Princes Highway", 2000.0), arrive())
        val fast = ThenCardState.START.update(route, 0, 800.0, motorway)
        assertEquals(listOf("Princes Highway"), streets(fast))

        val slowed = fast.state.update(route, 0, 300.0, town)
        assertEquals(listOf("Princes Highway"), streets(slowed))
        assertEquals(300.0, slowed.cards.turn.distanceMetres)

        val stopped = slowed.state.update(route, 0, 120.0, 0.0)
        assertEquals(listOf("Princes Highway"), streets(stopped))
    }

    @Test
    fun aThenCardCanAppearLaterWhenSpeedRises() {
        val route = maneuvers(right("Exit 12", 240.0), left("Princes Highway", 2000.0), arrive())
        val slow = ThenCardState.START.update(route, 0, 900.0, town)
        assertNull(slow.cards.then)
        val fast = slow.state.update(route, 0, 800.0, motorway)
        assertEquals(listOf("Princes Highway"), streets(fast))
    }

    @Test
    fun aStickyCardCanGainItsAfterThatLineButNeverLosesIt() {
        val route = maneuvers(right("A Street", 60.0), left("B Street", 200.0), right("C Street", 900.0), arrive())
        val slow = ThenCardState.START.update(route, 0, 400.0, town)
        assertEquals(listOf("B Street"), streets(slow))
        val fast = slow.state.update(route, 0, 350.0, motorway)
        assertEquals(listOf("B Street", "C Street"), streets(fast))
        val slowAgain = fast.state.update(route, 0, 300.0, town)
        assertEquals(listOf("B Street", "C Street"), streets(slowAgain))
    }

    @Test
    fun passingTheManeuverLetsGoOfItsThenCard() {
        val route = maneuvers(
            right("Exit 12", 240.0), left("Princes Highway", 240.0), right("Station Street", 2000.0), arrive(),
        )
        val fast = ThenCardState.START.update(route, 0, 800.0, motorway)
        assertEquals(listOf("Princes Highway", "Station Street"), streets(fast))

        // Turned onto the exit and slowed to town speed: the next pair is now judged afresh.
        val next = fast.state.update(route, 1, 200.0, town)
        assertEquals(route[1], next.cards.turn.maneuver)
        assertNull(next.cards.then)
    }

    @Test
    fun aRerouteDropsTheStickyCardEvenAtTheSameIndex() {
        val first = maneuvers(right("King Street", 60.0), left("Church Street", 900.0), arrive())
        val rerouted = maneuvers(right("Queen Street", 400.0), left("Bourke Street", 900.0), arrive())
        val before = ThenCardState.START.update(first, 0, 200.0, town)
        assertEquals(listOf("Church Street"), streets(before))
        assertNull(before.state.update(rerouted, 0, 200.0, town).cards.then)
    }
}
