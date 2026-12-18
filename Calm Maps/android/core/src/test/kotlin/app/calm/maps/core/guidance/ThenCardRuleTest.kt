package app.calm.maps.core.guidance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ThenCardRuleTest {
    private val walkingPace = 1.5 // m/s
    private val town = 13.9 // m/s, about 50 km/h
    private val motorway = 27.8 // m/s, about 100 km/h

    private fun thenStreets(cards: GuidanceCards) = cards.then?.turns?.map { it.maneuver.streetName }

    @Test
    fun theTurnCardShowsTheCurrentManeuverAndTheDistanceToIt() {
        val route = maneuvers(depart("Flinders Street", 500.0), right("King Street", 400.0), arrive())
        val cards = ThenCardRule.cards(route, currentIndex = 1, distanceToCurrentMetres = 300.0, speedMps = town)
        assertEquals(route[1], cards.turn.maneuver)
        assertEquals(300.0, cards.turn.distanceMetres)
    }

    @Test
    fun noThenCardWhenTheFollowingTurnIsFarOff() {
        val route = maneuvers(right("King Street", 400.0), left("Church Street", 300.0), arrive())
        assertNull(ThenCardRule.cards(route, 0, 300.0, town).then)
    }

    @Test
    fun aTurnWithin150MetresShowsAsTheThenLineEvenWhenStopped() {
        val route = maneuvers(right("King Street", 40.0), left("Church Street", 900.0), arrive())
        val then = ThenCardRule.cards(route, 0, 300.0, speedMps = 0.0).then!!
        assertEquals(listOf("Church Street"), then.turns.map { it.maneuver.streetName })
        assertEquals(40.0, then.turns.single().gapMetres)
    }

    @Test
    fun theTownThresholdIs150MetresInclusive() {
        val at150 = maneuvers(right("King Street", 150.0), left("Church Street", 900.0), arrive())
        val at151 = maneuvers(right("King Street", 151.0), left("Church Street", 900.0), arrive())
        assertEquals(listOf("Church Street"), thenStreets(ThenCardRule.cards(at150, 0, 300.0, walkingPace)))
        assertNull(ThenCardRule.cards(at151, 0, 300.0, walkingPace).then)
    }

    @Test
    fun atSpeedTheThresholdIsTenSecondsAhead() {
        // 240 m is past 150 m but inside 10 s at 100 km/h (278 m).
        val route = maneuvers(right("Exit 12", 240.0), left("Princes Highway", 2000.0), arrive())
        assertEquals(listOf("Princes Highway"), thenStreets(ThenCardRule.cards(route, 0, 800.0, motorway)))
        assertNull(ThenCardRule.cards(route, 0, 800.0, town).then)
        assertEquals(278.0, ThenCardRule.thresholdMetres(motorway), 0.001)
        assertEquals(ThenCardRule.MIN_GAP_METRES, ThenCardRule.thresholdMetres(town))
    }

    @Test
    fun aQuickRunOfTurnsChainsAnAfterThatLine() {
        val route = maneuvers(
            right("King Street", 60.0), left("Church Street", 90.0), right("Lane Street", 500.0), arrive(),
        )
        val then = ThenCardRule.cards(route, 0, 300.0, town).then!!
        assertEquals(listOf("Church Street", "Lane Street"), then.turns.map { it.maneuver.streetName })
        assertEquals(listOf(60.0, 90.0), then.turns.map { it.gapMetres })
    }

    @Test
    fun theAfterThatLineNeedsItsOwnGapWithinTheThreshold() {
        val route = maneuvers(
            right("King Street", 60.0), left("Church Street", 400.0), right("Lane Street", 500.0), arrive(),
        )
        assertEquals(listOf("Church Street"), thenStreets(ThenCardRule.cards(route, 0, 300.0, town)))
    }

    @Test
    fun noMoreThanTwoTurnsAreChained() {
        val route = maneuvers(
            right("A Street", 30.0), left("B Street", 30.0), right("C Street", 30.0), left("D Street", 30.0), arrive(),
        )
        assertEquals(listOf("B Street", "C Street"), thenStreets(ThenCardRule.cards(route, 0, 100.0, town)))
    }

    @Test
    fun aRoadChangingNameIsNotATurnAndItsDistanceAddsToTheGap() {
        val close = maneuvers(right("King Street", 80.0), newName("King Road", 60.0), left("Church Street", 900.0), arrive())
        val far = maneuvers(right("King Street", 80.0), newName("King Road", 100.0), left("Church Street", 900.0), arrive())
        val then = ThenCardRule.cards(close, 0, 300.0, town).then!!
        assertEquals(listOf("Church Street"), then.turns.map { it.maneuver.streetName })
        assertEquals(140.0, then.turns.single().gapMetres)
        assertNull(ThenCardRule.cards(far, 0, 300.0, town).then)
    }

    @Test
    fun arrivingCanBeTheThenLineButEndsTheChain() {
        val route = maneuvers(
            right("King Street", 60.0), arrive("Mum's"), depart("King Street", 20.0), left("Church Street", 500.0), arrive(),
        )
        val then = ThenCardRule.cards(route, 0, 300.0, town).then!!
        assertEquals(listOf("Mum's"), then.turns.map { it.maneuver.stopName })
    }

    @Test
    fun anArrivalGetsNoThenCard() {
        val route = maneuvers(right("King Street", 60.0), arrive("Servo"), depart("King Street", 20.0), left("Church Street", 500.0), arrive())
        assertNull(ThenCardRule.cards(route, 1, 50.0, town).then)
    }

    @Test
    fun theLastManeuverGetsNoThenCard() {
        val route = maneuvers(right("King Street", 60.0), left("Church Street", 0.0))
        assertNull(ThenCardRule.cards(route, 1, 50.0, town).then)
    }

    @Test
    fun aMissingOrNegativeSpeedCountsAsStopped() {
        val route = maneuvers(right("King Street", 150.0), left("Church Street", 900.0), arrive())
        assertEquals(ThenCardRule.MIN_GAP_METRES, ThenCardRule.thresholdMetres(-3.0))
        assertEquals(ThenCardRule.MIN_GAP_METRES, ThenCardRule.thresholdMetres(Double.NaN))
        assertEquals(listOf("Church Street"), thenStreets(ThenCardRule.cards(route, 0, 300.0, Double.NaN)))
    }

    @Test
    fun anIndexOutsideTheRouteIsRejected() {
        val route = maneuvers(right("King Street", 60.0), arrive())
        assertFailsWith<IndexOutOfBoundsException> { ThenCardRule.cards(route, 2, 0.0, town) }
    }
}
