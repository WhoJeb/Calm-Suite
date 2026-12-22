package app.calm.maps.ui.routepreview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.TripStart
import app.calm.maps.data.routing.FakeRouteProvider
import app.calm.maps.data.routing.routeChoices
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.runBlocking
import java.time.LocalDateTime

/** Mockup 05's moment: 9:41, three routes to Marlowe & Finch, Avoid motorways on. The map is a flat ground colour. */
@Composable
internal fun MockupRoutePreview(colors: MeridianColors, stops: List<StopRow> = MOCKUP_STOPS, save: SaveState? = null) {
    val departure = LocalDateTime.of(2026, 12, 21, 9, 41)
    val trip = Trip(listOf(Stop(FakeRouteProvider.DESTINATION)), avoid = setOf(Avoid.MOTORWAYS))
    val routes = runBlocking { FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure) }
    MeridianPalette(colors) {
        Box(Modifier.fillMaxSize().background(if (colors.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            RoutePreviewContent(
                stops = stops,
                mode = TravelMode.DRIVING,
                modeMinutes = mapOf(TravelMode.DRIVING to 4, TravelMode.WALKING to 15, TravelMode.CYCLING to 5),
                avoid = trip.avoid,
                choices = routeChoices(routes, departure),
                selected = 0,
                departAt = null,
                loading = false,
                error = null,
                is24h = false,
                sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF)),
                actions = RoutePreviewActions(),
                save = save,
            )
        }
    }
}

private val MOCKUP_STOPS = listOf(StopRow("Your location", here = true), StopRow("Marlowe & Finch, 12 Smith St"))

@Preview(name = "05 Route preview, dark", widthDp = 412, heightDp = 892)
@Composable
private fun RoutePreviewDark() = MockupRoutePreview(MeridianNight)

@Preview(name = "05 Route preview, light", widthDp = 412, heightDp = 892)
@Composable
private fun RoutePreviewLight() = MockupRoutePreview(MeridianDay)

@Preview(name = "05 Route preview, two stops, dark", widthDp = 412, heightDp = 892)
@Composable
private fun RoutePreviewTwoStops() = MockupRoutePreview(
    MeridianNight,
    listOf(
        StopRow("Your location", here = true),
        StopRow("Hollow Oak Books, 201 King St", legLine = "850 m · 3 min"),
        StopRow("Marlowe & Finch, 12 Smith St", legLine = "1.1 km · 4 min"),
    ),
    save = SaveState(),
)

/** Not in the mockups: location refused, so no route yet; Allow and "Choose a start" (ADR 0007 amendment 2026-12-20 (3)). */
@Preview(name = "05 Route preview, location off, dark", widthDp = 412, heightDp = 892)
@Composable
private fun RoutePreviewLocationOff() = MeridianPalette(MeridianNight) {
    val start = TripStart.LOCATION_OFF
    Box(Modifier.fillMaxSize().background(Color(0xFF0F1A27))) {
        RoutePreviewContent(
            stops = listOf(StopRow(start.hereLabel!!, here = true), StopRow("Marlowe & Finch, 12 Smith St")),
            mode = TravelMode.DRIVING,
            modeMinutes = emptyMap(),
            avoid = emptySet(),
            choices = emptyList(),
            selected = 0,
            departAt = null,
            loading = false,
            error = null,
            is24h = false,
            sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF)),
            actions = RoutePreviewActions(),
            startNote = StartNote(start.sheetLabel!!, start.note!!, allow = start.offerAllow, choose = start.offerChoose),
        )
    }
}
