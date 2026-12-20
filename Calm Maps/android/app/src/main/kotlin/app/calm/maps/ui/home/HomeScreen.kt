package app.calm.maps.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.calm.maps.core.place.Place
import app.calm.maps.data.index.HomeAddressState
import app.calm.maps.data.index.HomeAddresses
import app.calm.maps.ui.map.MapLayer
import app.calm.maps.ui.map.MapSources
import app.calm.maps.ui.map.BaseMap
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.MockupSeed
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.places.nearbyLocality
import app.calm.maps.data.places.withPlaces
import app.calm.maps.data.parking.Parking
import app.calm.maps.data.parking.ParkingRules
import app.calm.maps.ui.routepreview.RoutePreviewIcons
import app.calm.maps.data.settings.LayerSettings
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.BottomScrim
import app.calm.maps.ui.components.PillChip
import app.calm.maps.ui.components.RoundButton
import app.calm.maps.ui.components.SearchBar
import app.calm.maps.ui.components.SquareButton
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.layers.ApplyLayerChoices
import app.calm.maps.ui.layers.DrivingAlertCardHost
import app.calm.maps.ui.layers.rememberMarkRbtAction
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.savedlists.SavedPinTaps
import app.calm.maps.ui.savedlists.color
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette

/** A one-tap chip's place and its typical drive time in minutes (null until routing exists). */
data class Shortcut(val place: Place?, val minutes: Int? = null)

/**
 * Mockup screen 01 ("01 · Home"; 09 in the light palette): the shared map full screen behind soft scrims; the
 * suburb chip top-left and the profile button top-right; layers and locate on the right; Home / Work / Coffee /
 * Fuel chips (then the saved lists) above the search bar at the bottom, where the thumb is.
 *
 * Home is the first screen, so it also puts the stored layer choices and saved lists' pins on the map; tapping a
 * saved pin opens its place card. Until Home and Work are set, their chips say "Set Home" and "Set Work" and open
 * search, where a place's Save sets them.
 */
@Composable
fun HomeScreen(navigator: Navigator) {
    val map = LocalMapController.current
    val context = LocalContext.current
    val repository = LocalAppContainer.current.savedPlaces
    val settings = remember { LayerSettings.get(context) }
    LaunchedEffect(Unit) { map.setInsets(MapInsets.NONE) }
    ApplyLayerChoices(map, settings, repository)

    val home by repository.home.collectAsState(initial = null)
    val work by repository.work.collectAsState(initial = null)
    val lists by repository.lists.collectAsState(initial = emptyList())
    val places by repository.places.collectAsState(initial = emptyList())
    val camera by map.camera.collectAsState()
    val suburb = remember(places, camera.target) { nearbyLocality(places, camera.target) }
    val locate = rememberLocateAction(map, M.colors.teal)
    SavedPinTaps { navigator.open(Screen.PlaceCard(it)) }
    val addresses = remember { HomeAddresses.get(context) }
    val tipPending by addresses.tipPending.collectAsState()
    val addressStatus by addresses.status.collectAsState()
    val addressState by addresses.state.collectAsState()
    // Remember where I parked: a chip while a spot is saved, with how far it is from the phone's last known position.
    val parking = remember { Parking.get(context) }
    val car by parking.repository.car.collectAsState(initial = null)
    val here by LocalAppContainer.current.location.latest.collectAsState()

    HomeContent(
        suburb = suburb,
        // TODO(weather): the temperature after the suburb ("· 22°") once a weather source exists.
        temperature = null,
        // TODO(routing): typical drive times on the Home and Work chips (ADR 0004: typical, never live traffic).
        home = Shortcut(home),
        work = Shortcut(work),
        lists = remember(lists, places) { withPlaces(lists, places) },
        onPlace = { navigator.open(Screen.PlaceCard(it)) },
        onQuery = { navigator.open(Screen.Search(it)) },
        onSearch = { navigator.open(Screen.Search()) },
        onVoice = { navigator.open(Screen.Search(voice = true)) },
        onSavedLists = { navigator.open(Screen.SavedLists) },
        onLayers = { navigator.open(Screen.Layers) },
        onLocate = locate,
        // Until a profile and settings screen exists (not in the mockups), the profile button opens offline maps.
        onProfile = { navigator.open(Screen.Downloads) },
        onMarkRbt = rememberMarkRbtAction(map),
        // Once, until tapped or dismissed: the home state's addresses are a big download the user chooses (ADR 0005).
        // No tip while no home state is known: nothing is assumed (ADR 0005 amendment 2026-12-20 (2)).
        addressesTip = addressesTip(addressState)
            .takeIf { tipPending && addressStatus.state == HomeAddressState.NONE && !addressStatus.onPhone },
        onAddressesTip = {
            addresses.tipDone()
            navigator.open(Screen.Downloads)
        },
        onDismissAddressesTip = addresses::tipDone,
        parkedCar = car?.let { ParkingRules.chipText(it.point, here?.position) },
        onParkedCar = { car?.let { navigator.open(Screen.PlaceCard(it.asPlace())) } },
        bearing = camera.bearing,
        onNorthUp = { map.moveCamera(camera.copy(bearing = 0.0, tilt = 0.0)) },
    )
    // A tapped camera or RBT marker's card, over Home.
    DrivingAlertCardHost(map)
}

/** Home's one-time addresses tip for the home state [stateCode] (`SA`), or null while no home state is known. */
fun addressesTip(stateCode: String?): String? =
    stateCode?.let { "Get ${HomeAddresses.nameOf(it)}'s addresses for exact address search" }

/** Everything Home draws over the map, positioned as in the 412×892 mockup and moved clear of the system bars. */
@Composable
fun HomeContent(
    suburb: String?,
    temperature: String?,
    home: Shortcut,
    work: Shortcut,
    lists: List<ListWithPlaces>,
    onPlace: (Place) -> Unit,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onSavedLists: () -> Unit,
    onLayers: () -> Unit,
    onLocate: () -> Unit,
    onProfile: () -> Unit,
    onMarkRbt: () -> Unit = {},
    addressesTip: String? = null,
    onAddressesTip: () -> Unit = {},
    onDismissAddressesTip: () -> Unit = {},
    parkedCar: String? = null,
    onParkedCar: () -> Unit = {},
    bearing: Double = 0.0,
    onNorthUp: () -> Unit = {},
    /** The search bar's mic: opens Search listening. */
    onVoice: () -> Unit = {},
) {
    val c = M.colors
    // The mockup's floats sit 52dp from the top (12dp under its 40dp status bar) and the search bar 38dp from the
    // bottom (above the gesture bar); a taller status or navigation bar pushes them in.
    val top = max(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp, 52.dp)
    val bottom = max(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 14.dp, 38.dp)

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        BottomScrim(Modifier.align(Alignment.BottomCenter), height = 240.dp + (bottom - 38.dp))

        // Top-left: which suburb you're in. Top-right: profile and settings.
        if (suburb != null) {
            PillChip(
                suburb, Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = top),
                icon = CalmIcons.Sun, iconTint = if (c.dark) c.teal else SUN_DAY, sub = temperature?.let { "· $it" },
            )
        }
        RoundButton(CalmIcons.User, "Profile and settings", onProfile, Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = top))

        // A one-time tip under the top row (not in the mockups): the floats' card look, peach pin, a close cross.
        if (addressesTip != null) {
            Tip(
                addressesTip, onAddressesTip, onDismissAddressesTip,
                Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, top = top + 52.dp),
            )
        }

        // Right: layers, then locate (190dp up in the mockup: 152dp above the search bar's foot). Not in the mockup:
        // "RBT here" above them, one tap to mark a breath test at your location or the map's centre (ADR 0008 point 6).
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom + 152.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isRotated(bearing)) CompassButton(bearing, onNorthUp)
            SquareButton(MoreIcons.Flag, "Mark RBT here", onClick = onMarkRbt, tint = ListColours.Violet)
            SquareButton(CalmIcons.Layers, "Layers", onClick = onLayers)
            SquareButton(CalmIcons.Locate, "Show my location", onClick = onLocate, fab = true, tint = c.teal)
        }
        // The map data's credit (the sources require it; not in the mockup): just above the chips, on the right.
        val creditChoices = if (LocalInspectionMode.current) null
        else LayerSettings.get(LocalContext.current).choices.collectAsState().value
        Text(
            MapSources.attribution(
                creditChoices?.baseMap ?: BaseMap.SIMPLE,
                rainRadar = creditChoices?.isOn(MapLayer.RAIN_RADAR) == true,
            ),
            style = M.type.fine,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom + 72.dp + 36.dp + 4.dp),
        )

        // One-tap chips, 14dp above the search bar; they run off the right edge and scroll.
        QuickChips(
            home, work, lists, onPlace, onQuery, onSavedLists, onSearch, parkedCar, onParkedCar,
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = bottom + 72.dp - CHIP_SHADOW_ROOM),
        )
        SearchBar(
            onClick = onSearch,
            onSavedLists = onSavedLists,
            onVoice = onVoice,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = bottom),
        )
    }
}

/** Home, Work, Coffee, Fuel (ADR 0004 decision 6), then one chip per saved list. */
@Composable
private fun QuickChips(
    home: Shortcut,
    work: Shortcut,
    lists: List<ListWithPlaces>,
    onPlace: (Place) -> Unit,
    onQuery: (String) -> Unit,
    onSavedLists: () -> Unit,
    onSetShortcut: () -> Unit,
    parkedCar: String?,
    onParkedCar: () -> Unit,
    modifier: Modifier,
) {
    val c = M.colors
    Row(
        // Vertical room so the chips' shadows aren't cut off by the scrolling row.
        modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, top = CHIP_SHADOW_ROOM, bottom = CHIP_SHADOW_ROOM),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The parked car first, while a spot is saved (not in the mockups: the `.pillchip` with the car icon).
        // "Car · 350 m" reads as the suburb pill does: the name, then the muted "· 350 m".
        if (parkedCar != null) {
            PillChip(
                parkedCar.substringBefore(" "), icon = RoutePreviewIcons.Car, iconTint = c.accentIcon,
                sub = parkedCar.substringAfter(" ", "").ifEmpty { null }, onClick = onParkedCar,
            )
        }
        PillChip(
            if (home.place != null) "Home" else "Set Home", icon = CalmIcons.Home, iconTint = c.accentIcon,
            sub = home.minutes?.takeIf { home.place != null }?.let { "$it min" },
            onClick = { home.place?.let(onPlace) ?: onSetShortcut() },
        )
        PillChip(
            if (work.place != null) "Work" else "Set Work", icon = CalmIcons.Brief, iconTint = ListColours.Green,
            sub = work.minutes?.takeIf { work.place != null }?.let { "$it min" },
            onClick = { work.place?.let(onPlace) ?: onSetShortcut() },
        )
        PillChip("Coffee", icon = CalmIcons.Cup, iconTint = c.ink2, onClick = { onQuery("Coffee") })
        PillChip("Fuel", icon = CalmIcons.Fuel, iconTint = c.ink2, onClick = { onQuery("Fuel") })
        for ((list, _) in lists) {
            ListPillChip(list.name, list.colour.color, onClick = onSavedLists)
        }
        Spacer(Modifier.width(6.dp))
    }
}

/** A dismissible tip card: tap it to act on it, or the cross to dismiss it. */
@Composable
private fun Tip(text: String, onClick: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).clip(shape)
            .clickable(onClick = onClick).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(CalmIcons.Pin, null, tint = c.accentIcon, modifier = Modifier.size(20.dp))
        Text(text, style = M.type.chip, modifier = Modifier.weight(1f))
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            Icon(CalmIcons.Close, "Dismiss tip", tint = c.ink2, modifier = Modifier.size(16.dp))
        }
    }
}

/** `.pillchip` for a saved list: its colour dot (`.dot`, 10dp) where the other chips have an icon. */
@Composable
private fun ListPillChip(name: String, colour: Color, onClick: () -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.height(36.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).clip(shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(10.dp).background(colour, CircleShape))
        Text(name, style = M.type.chip, maxLines = 1)
    }
}

/** The light palette's sun (`#C77D2E` in mockup 09); dark uses teal. */
private val SUN_DAY = Color(0xFFC77D2E)
private val CHIP_SHADOW_ROOM: Dp = 12.dp

@Composable
private fun HomePreview(c: MeridianColors) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            val home = MockupSeed.places.first { it.label == SavedPlacesRepository.HOME_LABEL }
            val work = MockupSeed.places.first { it.label == SavedPlacesRepository.WORK_LABEL }
            HomeContent(
                suburb = "Newtown", temperature = "22°",
                home = Shortcut(home, 12), work = Shortcut(work, 25),
                lists = withPlaces(MockupSeed.lists, MockupSeed.places),
                onPlace = {}, onQuery = {}, onSearch = {}, onSavedLists = {}, onLayers = {}, onLocate = {}, onProfile = {},
                parkedCar = "Car \u00B7 350 m".takeIf { c.dark },
            )
        }
    }
}

@Preview(name = "01 Home, dark", widthDp = 412, heightDp = 892)
@Composable
private fun HomeDarkPreview() = HomePreview(MeridianNight)

@Preview(name = "09 Home, light", widthDp = 412, heightDp = 892)
@Composable
private fun HomeLightPreview() = HomePreview(MeridianDay)
