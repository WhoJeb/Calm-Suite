package app.calm.maps.core.guidance

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.ManeuverModifier.LEFT
import app.calm.maps.core.trip.ManeuverModifier.RIGHT
import app.calm.maps.core.trip.ManeuverModifier.STRAIGHT
import app.calm.maps.core.trip.ManeuverModifier.UTURN
import app.calm.maps.core.trip.ManeuverType
import kotlin.test.Test
import kotlin.test.assertEquals

/** ADR 0007 decision 6: with a Then turn showing, the lanes that also suit that turn are the ones lit. */
class LaneAdviceTest {
    private val town = 13.9

    private fun lane(vararg dirs: app.calm.maps.core.trip.ManeuverModifier, valid: Boolean) = Lane(dirs.toSet(), valid)

    /** Left to right: left only, straight, straight, straight-or-right, right only. Turning right uses the last two. */
    private val rightTurnLanes = listOf(
        lane(LEFT, valid = false), lane(STRAIGHT, valid = false), lane(STRAIGHT, valid = false),
        lane(STRAIGHT, RIGHT, valid = true), lane(RIGHT, valid = true),
    )

    private fun cards(lanes: List<Lane>, vararg after: Step, current: Step = right("King St", 40.0)): GuidanceCards {
        val list = maneuvers(current, *after, arrive())
        val withLanes = listOf(list[0].copy(lanes = lanes)) + list.drop(1)
        return ThenCardRule.cards(withLanes, 0, 250.0, town)
    }

    private fun valid(lanes: List<Lane>) = lanes.map { it.valid }

    @Test
    fun withNoThenCardTheLanesAreAsTheRouteGives() {
        val c = cards(rightTurnLanes, right("Church St", 900.0), current = right("King St", 900.0))
        assertEquals(null, c.then)
        assertEquals(rightTurnLanes, LaneAdvice.lanes(c))
    }

    @Test
    fun aLeftStraightAfterPrefersTheLeftmostOfTheRightTurnLanes() {
        val c = cards(rightTurnLanes, left("Church St", 900.0))
        assertEquals(listOf(false, false, false, true, false), valid(LaneAdvice.lanes(c)))
    }

    @Test
    fun aRightStraightAfterPrefersTheRightmost() {
        val c = cards(rightTurnLanes, right("Church St", 900.0))
        assertEquals(listOf(false, false, false, false, true), valid(LaneAdvice.lanes(c)))
    }

    @Test
    fun aUTurnAfterCountsAsRight() {
        val uTurn = Step(ManeuverType.TURN, UTURN, "King St", 900.0)
        assertEquals(listOf(false, false, false, false, true), valid(LaneAdvice.lanes(cards(rightTurnLanes, uTurn))))
    }

    @Test
    fun withFourGoodLanesHalfAreKeptOnTheSideOfTheNextTurn() {
        val wide = List(4) { lane(LEFT, valid = true) }
        val c = cards(wide, right("Church St", 900.0), current = left("Hoddle St", 40.0))
        assertEquals(listOf(false, false, true, true), valid(LaneAdvice.lanes(c)))
    }

    @Test
    fun threeGoodLanesKeepTheOutermostOne() {
        val three = List(3) { lane(LEFT, valid = true) }
        val c = cards(three, right("Church St", 900.0), current = left("King St", 40.0))
        assertEquals(listOf(false, false, true), valid(LaneAdvice.lanes(c)))
    }

    @Test
    fun aStraightOrUnknownNextTurnChangesNothing() {
        val straight = Step(ManeuverType.FORK, null, "M1", 900.0)
        assertEquals(rightTurnLanes, LaneAdvice.lanes(cards(rightTurnLanes, straight)))
    }

    @Test
    fun aSingleGoodLaneIsLeftAlone() {
        val one = listOf(lane(LEFT, valid = false), lane(RIGHT, valid = true))
        assertEquals(one, LaneAdvice.lanes(cards(one, left("Church St", 900.0))))
    }

    @Test
    fun aHookTurnNextMeansKeepLeft() {
        val corner = LatLng(-37.8181, 144.9650)
        val hooks = HookTurnList(listOf(HookTurnSite(corner, setOf("Flinders Street", "Elizabeth Street"))))
        val hook = right("Elizabeth St", 900.0, at = corner)
        val c = cards(rightTurnLanes, hook)
        assertEquals(listOf(false, false, false, false, true), valid(LaneAdvice.lanes(c)))
        assertEquals(listOf(false, false, false, true, false), valid(LaneAdvice.lanes(c, hooks)))
        assertEquals(LaneAdvice.lanes(c, hooks), GuidanceText(hooks).lanes(c))
    }

    @Test
    fun theTurnsOwnArrowStaysOnTheLaneKept() {
        val withActive = listOf(Lane(setOf(STRAIGHT, RIGHT), valid = true, active = RIGHT), Lane(setOf(RIGHT), valid = true, active = RIGHT))
        val advised = LaneAdvice.lanes(cards(withActive, left("Church St", 900.0)))
        assertEquals(Lane(setOf(STRAIGHT, RIGHT), valid = true, active = RIGHT), advised[0])
        assertEquals(false, advised[1].valid)
    }
}
