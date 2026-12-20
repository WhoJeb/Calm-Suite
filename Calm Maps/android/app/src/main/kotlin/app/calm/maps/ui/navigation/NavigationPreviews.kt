package app.calm.maps.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.SchoolZone
import app.calm.maps.core.driving.SchoolZoneStatus
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.driving.speedRing
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.guidance.GuidanceCards
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.guidance.ThenCard
import app.calm.maps.core.guidance.ThenTurn
import app.calm.maps.core.guidance.TurnCard
import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.service.NavFrame
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import java.time.Instant
import java.time.LocalDateTime

private val SPOT = LatLng(-33.8986, 151.1790)

private fun turn(modifier: ManeuverModifier, street: String, along: Double, lanes: List<Lane> = emptyList()) =
    Maneuver(ManeuverType.TURN, modifier, street, 100.0, along, SPOT, lanes)

/** Mockup 06's moment: right onto King St in 300 m, then left onto Church St (90 m), then right onto Simmons St (250 m). */
internal fun mockupFrame(speedKmh: Double = 52.0, limit: Int? = 60, schoolZone: SchoolZone? = null) = NavFrame(
    cards = GuidanceCards(
        turn = TurnCard(
            turn(
                ManeuverModifier.RIGHT, "King St", 300.0,
                lanes = listOf(
                    Lane(setOf(ManeuverModifier.LEFT), valid = false),
                    Lane(setOf(ManeuverModifier.STRAIGHT), valid = false),
                    Lane(setOf(ManeuverModifier.STRAIGHT), valid = false),
                    Lane(setOf(ManeuverModifier.RIGHT), valid = true, active = ManeuverModifier.RIGHT),
                ),
            ),
            300.0,
        ),
        then = ThenCard(
            listOf(
                ThenTurn(turn(ManeuverModifier.LEFT, "Church St", 390.0), 90.0),
                ThenTurn(turn(ManeuverModifier.RIGHT, "Simmons St", 640.0), 250.0),
            ),
        ),
    ),
    ring = speedRing(speedKmh, limit, schoolZone),
    alert = AlertChip(
        alert = Alert("camera", AlertType.FIXED, AlertShape.Point(SPOT), Validity.ALWAYS, AlertSource.NSW, Licence.CC_BY, Instant.EPOCH),
        distanceMetres = 400.0,
        limitKmh = 60,
        text = "Camera 400 m · 60",
    ),
    arrival = LocalDateTime.of(2026, 12, 21, 9, 50),
    minutesLeft = 9,
    distanceLeft = "2.4 km",
    position = SPOT,
    bearing = 90.0,
    arrived = false,
)

@Composable
internal fun MockupNavigation(colors: MeridianColors, frame: NavFrame = mockupFrame()) = MeridianPalette(colors) {
    Box(Modifier.fillMaxSize().background(if (colors.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
        NavigationContent(
            frame = frame,
            text = GuidanceText(),
            error = null,
            voiceLevel = app.calm.maps.core.speech.VoiceLevel.ALL,
            following = true,
            is24h = false,
            actions = NavigationActions(),
        )
    }
}

@Preview(name = "06 Navigation, dark", widthDp = 412, heightDp = 892)
@Composable
private fun NavigationDark() = MockupNavigation(MeridianNight)

@Preview(name = "06 Navigation, light", widthDp = 412, heightDp = 892)
@Composable
private fun NavigationLight() = MockupNavigation(MeridianDay)

@Preview(name = "06 Navigation, school zone unsure, dark", widthDp = 412, heightDp = 892)
@Composable
private fun NavigationCheckSigns() = MockupNavigation(MeridianNight, mockupFrame(schoolZone = SchoolZone(40, SchoolZoneStatus.UNSURE)))

/** The mockup's caption pair ("52 in a 60", "64 in a 60") plus the states it doesn't draw. */
@Composable
internal fun RingStates(colors: MeridianColors) = MeridianPalette(colors) {
    Row(
        Modifier.background(if (colors.dark) Color(0xFF0B1420) else Color(0xFFEFE9DF)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SpeedRingWithSpeed(speedRing(52.0, 60))
        SpeedRingWithSpeed(speedRing(64.0, 60))
        SpeedRingWithSpeed(speedRing(38.0, 60, SchoolZone(40, SchoolZoneStatus.ACTIVE)))
        SpeedRingWithSpeed(speedRing(46.0, 60, SchoolZone(40, SchoolZoneStatus.ACTIVE)))
        SpeedRingWithSpeed(speedRing(30.0, null))
    }
}

@Preview(name = "Speed ring states, dark")
@Composable
private fun RingStatesDark() = RingStates(MeridianNight)

@Preview(name = "Speed ring states, light")
@Composable
private fun RingStatesLight() = RingStates(MeridianDay)
