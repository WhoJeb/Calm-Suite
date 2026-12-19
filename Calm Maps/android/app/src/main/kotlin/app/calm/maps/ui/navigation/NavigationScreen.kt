package app.calm.maps.ui.navigation

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.SpeedRingState
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.data.routing.ChosenRoute
import app.calm.maps.data.routing.LocalRouteProvider
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.formatMinutes
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.RouteLine
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Mockup screen 06 ("06 · Navigating", the key screen). No sheet: the Turn card (with lanes) and the joined Then card
 * on top; the speed ring with its camera chip bottom-left; mute and search bottom-right; the strip with arrival time,
 * minutes left and kilometres to go at the bottom, between End and the route overview.
 *
 * DEMO DRIVE: until Ferrostar, GPS and the navigation foreground service exist (ADR 0004 decisions 3 and 5), the
 * screen drives a pretend car along the route ([DemoDrive]) and draws what it reports. The route is the one picked on
 * the route preview, or a fresh one from the [LocalRouteProvider].
 *
 * TODO(map): heading-up and tilt need bearing and tilt on MapController (`moveTo` has neither); a location puck too,
 * so for now the car is a teal pin.
 */
@Composable
fun NavigationScreen(state: Screen.Navigation, navigator: Navigator) {
    val map = LocalMapController.current
    val provider = LocalRouteProvider.current
    val container = LocalAppContainer.current
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val text = remember { GuidanceText(container.hookTurns) }

    var route by remember { mutableStateOf(ChosenRoute.forTrip(state.trip)) }
    var error by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf<NavFrame?>(null) }
    var muted by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf(true) }
    var topInset by remember { mutableFloatStateOf(200f) }
    var bottomInset by remember { mutableFloatStateOf(118f) }

    LaunchedEffect(state.trip) {
        if (route != null) return@LaunchedEffect
        try {
            route = provider.routes(map.camera.value.target, state.trip, state.trip.departure ?: LocalDateTime.now(container.clock), choices = false)
                .firstOrNull() ?: throw RoutingException("No route found")
        } catch (e: RoutingException) {
            error = e.message
        }
    }

    // DEMO DRIVE: step the pretend car twice a second.
    LaunchedEffect(route) {
        val r = route ?: return@LaunchedEffect
        map.setRoutes(listOf(RouteLine("navigating", r.geometry, selected = true)))
        val drive = DemoDrive(r, LocalDateTime.now(container.clock))
        frame = drive.frame()
        while (true) {
            delay(TICK_MS)
            val next = drive.step(TICK_MS / 1000.0)
            frame = next
            if (next.arrived) break
        }
    }

    val c = M.colors
    LaunchedEffect(frame?.position, following) {
        val f = frame ?: return@LaunchedEffect
        map.setPins(DEMO_CAR_PINS, listOf(MapPin("car", f.position, c.teal)))
        if (following) map.moveTo(f.position, zoom = FOLLOW_ZOOM)
    }
    LaunchedEffect(following, route) {
        if (!following) route?.let { map.fitBounds(it.geometry) }
    }
    LaunchedEffect(topInset, bottomInset) { map.setInsets(MapInsets(top = topInset, bottom = bottomInset)) }
    DisposableEffect(Unit) {
        onDispose {
            map.setInsets(MapInsets.NONE)
            map.setRoutes(emptyList())
            map.setPins(DEMO_CAR_PINS, emptyList())
        }
    }

    NavigationContent(
        frame = frame,
        text = text,
        error = error,
        muted = muted,
        following = following,
        is24h = is24h,
        actions = NavigationActions(
            onEnd = { navigator.home() },
            onMute = { muted = !muted }, // TODO(voice): the service's voice part.
            onSearch = { navigator.open(Screen.Search()) },
            onOverview = { following = !following },
        ),
        onTopHeight = { topInset = it },
        onBottomHeight = { bottomInset = it },
    )
}

private const val TICK_MS = 500L
private const val FOLLOW_ZOOM = 17.0
private const val DEMO_CAR_PINS = "demo-drive"

/** What the navigation screen's buttons do. */
internal data class NavigationActions(
    val onEnd: () -> Unit = {},
    val onMute: () -> Unit = {},
    val onSearch: () -> Unit = {},
    val onOverview: () -> Unit = {},
)

/** Mockup 06 drawn from one [NavFrame]; null while the route is still coming. */
@Composable
internal fun NavigationContent(
    frame: NavFrame?,
    text: GuidanceText,
    error: String?,
    muted: Boolean,
    following: Boolean,
    is24h: Boolean,
    actions: NavigationActions,
    onTopHeight: (Float) -> Unit = {},
    onBottomHeight: (Float) -> Unit = {},
) {
    val c = M.colors
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        // `.scrim-top` at 200: ground, 85% at 30%, gone by the bottom.
        Box(
            Modifier.fillMaxWidth().height(200.dp).background(
                Brush.verticalGradient(0f to c.background, 0.3f to c.background.copy(alpha = 0.85f), 1f to Color.Transparent),
            ),
        )

        // `.turn` at top 46, left and right 12.
        Box(
            Modifier.fillMaxWidth().onSizeChanged { onTopHeight(with(density) { it.height.toDp().value }) }
                .statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp),
        ) {
            when {
                frame != null -> TurnCards(frame.cards, text)
                else -> WaitingCard(error ?: "Finding the route")
            }
        }

        val navbarShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp), verticalAlignment = Alignment.Bottom) {
                // Speed ring and alert chips (`.float` left 14, bottom 134).
                if (frame != null) {
                    Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SpeedRingWithSpeed(frame.ring)
                        Column(Modifier.padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (frame.ring.state == SpeedRingState.SCHOOL_ZONE_CHECK_SIGNS) {
                                AlertPill(NavigationIcons.Hazard, "School zone", "· check signs")
                            }
                            frame.alert?.let { AlertChipPill(it) }
                        }
                    }
                }
                Box(Modifier.weight(1f))
                // Mute and search (`.float` right 14, bottom 136).
                Column(Modifier.padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FloatSquare(if (muted) NavigationIcons.Muted else NavigationIcons.Volume, if (muted) "Unmute" else "Mute", actions.onMute)
                    FloatSquare(NavigationIcons.Search, "Search along the way", actions.onSearch)
                }
            }

            // `.navbar`: End, three stats, route overview.
            Row(
                Modifier.fillMaxWidth()
                    .onSizeChanged { onBottomHeight(with(density) { it.height.toDp().value }) }
                    .background(c.surface, navbarShape).border(1.dp, c.hairline, navbarShape)
                    .navigationBarsPadding().height(100.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(48.dp).border(1.dp, c.hairline, CircleShape).clip(CircleShape).clickable(onClick = actions.onEnd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NavigationIcons.Close, "End navigation", tint = c.ink, modifier = Modifier.size(22.dp))
                }
                val time = remember(is24h) { DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm") }
                Stat(frame?.arrival?.format(time) ?: "–", "Arrive", c.teal, Modifier.weight(1f))
                Stat(frame?.let { formatMinutes(it.minutesLeft) } ?: "–", "Left", c.ink, Modifier.weight(1f))
                Stat(frame?.distanceLeft ?: "–", "To go", c.ink, Modifier.weight(1f))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(if (following) c.surface2 else c.accent).clickable(onClick = actions.onOverview),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NavigationIcons.Route, if (following) "Show the whole route" else "Follow the car", tint = if (following) c.ink else c.accentInk, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** `.navbar .stat`: a 24sp heavy value over an 11sp letter-spaced key. */
@Composable
private fun Stat(value: String, key: String, colour: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, lineHeight = 29.sp, letterSpacing = (-0.03).em, color = colour),
            maxLines = 1,
        )
        Text(
            key.uppercase(),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.14.em, color = M.colors.ink2),
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

/** `.btn-sq` at 50dp with 16dp corners. */
@Composable
private fun FloatSquare(icon: ImageVector, description: String, onClick: () -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.size(50.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = c.ink, modifier = Modifier.size(22.dp))
    }
}

/** The alert chip beside the ring: "Camera 400 m" then the limit, muted ("· 60"), from `:core`'s [AlertChip.text]. */
@Composable
private fun AlertChipPill(chip: AlertChip) {
    val icon = when (chip.alert.type) {
        AlertType.CRASH, AlertType.ROADWORKS, AlertType.FLOOD, AlertType.FIRE, AlertType.CLOSURE, AlertType.RBT_MARKER -> NavigationIcons.Hazard
        else -> NavigationIcons.Camera
    }
    val split = chip.text.indexOf(" · ")
    if (split < 0) AlertPill(icon, chip.text, null) else AlertPill(icon, chip.text.substring(0, split), chip.text.substring(split + 1))
}

/** `.pillchip` at 34dp, 13sp, 12dp sides, with an 18dp peach icon. */
@Composable
private fun AlertPill(icon: ImageVector, label: String, sub: String?) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    Row(
        Modifier.height(34.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, null, tint = c.accentIcon, modifier = Modifier.size(18.dp))
        Text(
            buildAnnotatedString {
                append(label)
                if (sub != null) {
                    append(" ")
                    withStyle(SpanStyle(color = c.ink2, fontWeight = FontWeight.Medium)) { append(sub.trim()) }
                }
            },
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink),
            maxLines = 1,
        )
    }
}

/** The turn card's place while the route loads (or failed): peach, with the message in the lead style. */
@Composable
private fun WaitingCard(message: String) {
    val c = M.colors
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    Box(Modifier.fillMaxWidth().background(c.accent, shape).padding(horizontal = 18.dp, vertical = 22.dp)) {
        Text(
            message,
            style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-0.02).em, color = Color(0xFF0B1420)),
        )
    }
}
