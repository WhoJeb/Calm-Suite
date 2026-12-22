package app.calm.maps.core.guidance

import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import kotlin.test.Test
import kotlin.test.assertEquals

class GuidanceTextTest {
    private val text = GuidanceText()
    private val town = 13.9

    private fun line(route: List<Maneuver>, index: Int = 0, distance: Double = 300.0) =
        text.spokenLine(ThenCardRule.cards(route, index, distance, town))

    private fun one(step: Step) = maneuvers(step).single()

    @Test
    fun aTurnWithAThenCloseBehindIsOneSpokenLine() {
        val route = maneuvers(right("King St", 40.0), left("Church St", 900.0), arrive())
        assertEquals(
            "In 300 metres, turn right onto King Street, then immediately turn left onto Church Street.",
            line(route),
        )
    }

    @Test
    fun aTurnWithNoThenCardIsSaidAlone() {
        val route = maneuvers(right("King St", 800.0), left("Church St", 900.0), arrive())
        assertEquals("In 300 metres, turn right onto King Street.", line(route))
    }

    @Test
    fun aThenTurnFurtherOffSaysItsDistance() {
        val route = maneuvers(right("King St", 120.0), left("Church St", 900.0), arrive())
        assertEquals(
            "In 1.5 kilometres, turn right onto King Street, then in 120 metres, turn left onto Church Street.",
            line(route, distance = 1500.0),
        )
    }

    @Test
    fun aQuickRunSaysBothChainedTurns() {
        val route = maneuvers(right("Flinders St", 30.0), left("Elizabeth St", 90.0), right("Little Collins St", 900.0), arrive())
        assertEquals(
            "In 200 metres, turn right onto Flinders Street, then immediately turn left onto Elizabeth Street, " +
                "then in 90 metres, turn right onto Little Collins Street.",
            line(route, distance = 200.0),
        )
    }

    @Test
    fun aTurnWithNoStreetNameJustSaysTheTurn() {
        val route = maneuvers(right(null, 800.0), arrive())
        assertEquals("In 300 metres, turn right.", line(route))
    }

    @Test
    fun arrivingIsSaidWithTheStopsName() {
        val route = maneuvers(right("King St", 60.0), arrive("Mum's"))
        assertEquals("In 300 metres, turn right onto King Street, then in 60 metres, arrive at Mum's.", line(route))
        assertEquals("In 60 metres, arrive at Mum's.", line(route, index = 1, distance = 60.0))
        assertEquals("In 60 metres, arrive at your destination.", line(maneuvers(right("King St", 60.0), arrive()), 1, 60.0))
    }

    @Test
    fun cardTextKeepsTheStreetAsTheMapNamesIt() {
        assertEquals("Turn right onto King St", text.cardText(one(right("King St", 0.0))))
        assertEquals("Turn left", text.cardText(one(left(null, 0.0))))
        assertEquals("Arrive at Mum's", text.cardText(one(arrive("Mum's"))))
    }

    @Test
    fun eachKindOfManeuverHasItsOwnWords() {
        fun card(type: ManeuverType, modifier: ManeuverModifier? = null, street: String? = null, exit: Int? = null) =
            text.cardText(one(Step(type, modifier, street, exit = exit)))

        assertEquals("Start on Flinders St", card(ManeuverType.DEPART, street = "Flinders St"))
        assertEquals("Bear left onto Punt Rd", card(ManeuverType.TURN, ManeuverModifier.SLIGHT_LEFT, "Punt Rd"))
        assertEquals("Turn sharp right", card(ManeuverType.TURN, ManeuverModifier.SHARP_RIGHT))
        assertEquals("Make a U-turn", card(ManeuverType.TURN, ManeuverModifier.UTURN))
        assertEquals("Continue onto Swanston St", card(ManeuverType.NEW_NAME, ManeuverModifier.STRAIGHT, "Swanston St"))
        assertEquals("Continue onto Swanston St", card(ManeuverType.CONTINUE, ManeuverModifier.STRAIGHT, "Swanston St"))
        assertEquals("Keep right onto Monash Fwy", card(ManeuverType.FORK, ManeuverModifier.SLIGHT_RIGHT, "Monash Fwy"))
        assertEquals("Merge left onto Monash Fwy", card(ManeuverType.MERGE, ManeuverModifier.SLIGHT_LEFT, "Monash Fwy"))
        assertEquals("Take the ramp onto CityLink", card(ManeuverType.ON_RAMP, ManeuverModifier.SLIGHT_LEFT, "CityLink"))
        assertEquals("Take exit 12 onto Warrigal Rd", card(ManeuverType.OFF_RAMP, ManeuverModifier.SLIGHT_LEFT, "Warrigal Rd", exit = 12))
        assertEquals("Take the exit", card(ManeuverType.OFF_RAMP, ManeuverModifier.SLIGHT_LEFT))
        assertEquals("At the end of the road, turn left", card(ManeuverType.END_OF_ROAD, ManeuverModifier.LEFT))
        assertEquals("At the roundabout, take the 2nd exit onto High St", card(ManeuverType.ROUNDABOUT, street = "High St", exit = 2))
        assertEquals("At the roundabout, take the 3rd exit", card(ManeuverType.ROUNDABOUT, exit = 3))
        assertEquals("Exit the roundabout onto High St", card(ManeuverType.EXIT_ROUNDABOUT, street = "High St"))
        assertEquals("Take the ferry", card(ManeuverType.FERRY))
    }
}
