package app.calm.maps.core.guidance

import app.calm.maps.core.trip.LatLng
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HookTurnTest {
    private val corner = LatLng(-37.8179, 144.9647)
    private val sites = HookTurnList(listOf(HookTurnSite(corner, setOf("Flinders Street", "Elizabeth Street"))))
    private val text = GuidanceText(sites)
    private val town = 13.9

    /** About 11 m north-ish of the corner: the same intersection as far as GPS and OSM are concerned. */
    private val nearCorner = LatLng(-37.8178, 144.9647)

    /** About 220 m away: the next intersection along. */
    private val nextBlock = LatLng(-37.8159, 144.9640)

    @Test
    fun aRightTurnAtAListedIntersectionIsAHookTurn() {
        val turn = maneuvers(right("Elizabeth St", 900.0, at = nearCorner), arrive()).first()
        assertTrue(sites.isHookTurn(turn))
        assertEquals("Hook turn: keep left, turn right when the lights change", text.cardText(turn))
    }

    @Test
    fun theVoiceSaysHowToDoTheHookTurn() {
        val route = maneuvers(right("Elizabeth St", 900.0, at = corner), arrive())
        assertEquals(
            "In 200 metres, hook turn right onto Elizabeth Street: keep left, and turn right when the lights change.",
            text.spokenLine(ThenCardRule.cards(route, 0, 200.0, town)),
        )
    }

    @Test
    fun aHookTurnCanBeTheThenLine() {
        val route = maneuvers(left("Flinders St", 100.0), right("Elizabeth St", 900.0, at = corner), arrive())
        assertEquals(
            "In 300 metres, turn left onto Flinders Street, then in 100 metres, hook turn right onto Elizabeth Street: " +
                "keep left, and turn right when the lights change.",
            text.spokenLine(ThenCardRule.cards(route, 0, 300.0, town)),
        )
    }

    @Test
    fun aSharpRightCountsButASlightRightDoesNot() {
        val sharp = maneuvers(Step(ManeuverType.TURN, ManeuverModifier.SHARP_RIGHT, "Elizabeth St", at = corner)).single()
        val slight = maneuvers(Step(ManeuverType.TURN, ManeuverModifier.SLIGHT_RIGHT, "Elizabeth St", at = corner)).single()
        assertTrue(sites.isHookTurn(sharp))
        assertFalse(sites.isHookTurn(slight))
    }

    @Test
    fun aLeftTurnAtTheSameCornerIsJustALeftTurn() {
        val turn = maneuvers(Step(ManeuverType.TURN, ManeuverModifier.LEFT, "Elizabeth St", at = corner)).single()
        assertFalse(sites.isHookTurn(turn))
        assertEquals("Turn left onto Elizabeth St", text.cardText(turn))
    }

    @Test
    fun aRightTurnAtAnotherIntersectionIsAnOrdinaryTurn() {
        val turn = maneuvers(right("Elizabeth St", 0.0, at = nextBlock)).single()
        assertFalse(sites.isHookTurn(turn))
        assertEquals("Turn right onto Elizabeth St", text.cardText(turn))
    }

    @Test
    fun aRightTurnOntoAStreetNotInTheListIsAnOrdinaryTurn() {
        val turn = maneuvers(right("Degraves St", 0.0, at = corner)).single()
        assertFalse(sites.isHookTurn(turn))
    }

    @Test
    fun aRightTurnWithNoStreetNameAtAListedCornerIsStillAHookTurn() {
        assertTrue(sites.isHookTurn(maneuvers(right(null, 0.0, at = corner)).single()))
    }

    @Test
    fun theSeedListCoversFlindersAndElizabeth() {
        val turn = maneuvers(right("Elizabeth Street", 0.0, at = corner)).single()
        assertTrue(HookTurnList.MELBOURNE_CBD_SEEDS.isHookTurn(turn))
        assertFalse(HookTurnList.NONE.isHookTurn(turn))
    }
}
