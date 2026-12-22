package app.calm.maps.ui.layers

import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.CalmShape
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.driving.DrivingDataSnapshot
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.MockupSeed
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.places.withPlaces
import app.calm.maps.data.settings.LayerChoices
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.settings.HomeStates
import app.calm.maps.data.settings.LayerSettings
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.data.weather.RadarPlayback
import app.calm.maps.data.weather.RainHere
import app.calm.maps.data.weather.RainNearbyAnswer
import app.calm.maps.data.weather.RainRadar
import app.calm.maps.data.weather.RainViewer
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.PillChip
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.Tag
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.drivermode.DriverModeIcons
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.map.BaseMap
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapLayer
import app.calm.maps.ui.savedlists.color
import app.calm.maps.ui.search.belowStatusBar
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import app.calm.maps.core.speech.EngineChoice
import app.calm.maps.core.speech.VoicePackState
import app.calm.maps.data.speech.VoicePackStore
import app.calm.maps.data.speech.VoiceSettings

/** Sizes and rules of the layers sheet. */
internal object LayersSheet {
    /** Mockup 07's sheet starts 236dp down the 892dp phone. */
    const val HALF_FRACTION = (892f - 236f) / 892f

    /** Layers with a working switch: all of them now rain radar is in (spec "Map views and layers"). */
    val WORKING: Set<MapLayer> = MapLayer.entries.toSet()
}

/**
 * Mockup screen 07 ("07 · Layers"): the base map (Simple or Satellite), the overlays (rain radar with its playback
 * strip; saved pins, shown or hidden one list at a time) and the Driving group, in a scrolling sheet with a fade
 * at the bottom. Every switch is stored ([LayerSettings]) and goes straight to the map. With rain radar on, the
 * "Rain nearby" chip shows at the top when the latest radar frame has rain round the map's centre.
 */
@Composable
fun LayersScreen(navigator: Navigator) {
    val map = LocalMapController.current
    val context = LocalContext.current
    val settings = remember { LayerSettings.get(context) }
    val themeSettings = remember { app.calm.maps.data.settings.ThemeSettings.get(context) }
    val theme by themeSettings.choices.collectAsState()
    val repository = remember { SavedPlacesRepository.get() }
    val scope = rememberCoroutineScope()
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
    var visible by remember { mutableStateOf(0.dp) }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE) } }

    ApplyLayerChoices(map, settings, repository)
    val choices by settings.choices.collectAsState()
    val lists by repository.lists.collectAsState(initial = emptyList())
    val places by repository.places.collectAsState(initial = emptyList())
    val withPlaces = remember(lists, places) { withPlaces(lists, places) }
    val driving = remember { DrivingData.get(context) }
    val drivingData by driving.cameras.data.collectAsState(initial = DrivingDataSnapshot.EMPTY)
    val homeStates = remember { HomeStates.get(context) }
    val homeState by homeStates.current.collectAsState()
    // "Driving data" opens inside the sheet; back returns to the layers.
    var showDrivingData by remember { mutableStateOf(false) }
    BackHandler(enabled = showDrivingData) { showDrivingData = false }
    // "Voice" opens inside the sheet too (ADR 0010 decision 11).
    var showVoice by remember { mutableStateOf(false) }
    BackHandler(enabled = showVoice) { showVoice = false }
    val voiceSettings = remember { VoiceSettings.get(context) }
    val voicePacks = remember { VoicePackStore.get(context) }
    val voiceLevel by voiceSettings.level.collectAsState()
    val voiceChoice by voiceSettings.preferenceChoice.collectAsState()
    val voiceBroken by voiceSettings.calmBrokenOnVersion.collectAsState()
    val voicePack by voiceSettings.pack.collectAsState()
    val voiceStates by voicePacks.states.collectAsState()
    val voiceLine = run {
        val ready = voiceStates[voicePack.id] == VoicePackState.Ready
        val facts = voiceFacts(voiceChoice, voiceBroken, ready)
        voiceSummary(facts.preference, ready, EngineChoice.calmFellBack(facts), voiceLevel)
    }

    // Rain radar: the row's line, the playback strip and the "Rain nearby" chip.
    val radar = remember { RainRadar.get(context) }
    val radarState by radar.state.collectAsState()
    val playback by radar.playback.collectAsState()
    val rainOn = choices.isOn(MapLayer.RAIN_RADAR)
    val now by produceState(Instant.now()) { while (true) { delay(CLOCK_TICK_MS); value = Instant.now() } }
    val zone = remember { ZoneId.systemDefault() }
    val strip = RadarText.strip(rainOn, radarState, playback, now, zone)
    val frameCount = radarState.frames?.past?.size ?: 0
    LaunchedEffect(playback.playing, frameCount) {
        if (!playback.playing || frameCount < 2) return@LaunchedEffect
        while (true) {
            val at = radar.playback.value.index ?: (frameCount - 1)
            delay(if (at == frameCount - 1) PLAYBACK_HOLD_MS else PLAYBACK_FRAME_MS)
            radar.playback.update { it.copy(index = if (at >= frameCount - 1) 0 else at + 1) }
        }
    }
    // Leaving the sheet stops playback, so the map elsewhere shows the latest frame.
    DisposableEffect(Unit) { onDispose { radar.playback.value = RadarPlayback() } }
    val camera by map.camera.collectAsState()
    var nearby by remember { mutableStateOf<RainNearbyAnswer?>(null) }
    LaunchedEffect(rainOn, radarState.frames?.latest, camera.target) {
        nearby = if (rainOn) radar.rainNear(camera.target) else null
    }
    val rainChip = nearby?.takeIf { rainOn && it.here == RainHere.RAIN && Duration.between(it.frame.time, now) <= RadarText.NEARBY_FRESH }

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        rainChip?.let { answer ->
            PillChip(
                "Rain nearby", icon = MoreIcons.Rain, iconTint = ListColours.Blue,
                sub = "\u00B7 " + RadarText.clock(answer.frame.time, zone),
                modifier = Modifier.belowStatusBar(12.dp).padding(start = 16.dp),
            )
        }
        CalmBottomSheet(
            sheet,
            halfFraction = LayersSheet.HALF_FRACTION,
            onVisibleHeight = { visible = it; map.setInsets(MapInsets(bottom = it.value)) },
        ) {
            if (showVoice) {
                VoicePage(visibleHeight = visible, onBack = { showVoice = false })
            } else if (showDrivingData) {
                DrivingDataContent(
                    snapshot = drivingData,
                    visibleHeight = visible,
                    onBack = { showDrivingData = false },
                    onStateEnabled = driving::setStateEnabled,
                    onUpdateNow = driving.cameras::refreshLater,
                    mobileSiteAlerts = driving.settings.mobileSiteAlerts.collectAsState().value,
                    onMobileSiteAlerts = driving.settings::setMobileSiteAlerts,
                    hotspotWindow = driving.settings.hotspotWindow.collectAsState().value,
                    onHotspotWindow = driving.settings::setHotspotWindow,
                    showAllApproved = driving.settings.showAllApprovedSites.collectAsState().value,
                    onShowAllApproved = driving.settings::setShowAllApprovedSites,
                    cameraChime = driving.settings.cameraChime.collectAsState().value,
                    onCameraChime = driving.settings::setCameraChime,
                    spokenCameraAlerts = driving.settings.spokenCameraAlerts.collectAsState().value,
                    onSpokenCameraAlerts = driving.settings::setSpokenCameraAlerts,
                    homeState = homeState,
                    onChooseHomeState = homeStates::choose,
                )
            } else {
                LayersSheetContent(
                    choices = choices,
                    lists = withPlaces,
                    visibleHeight = visible,
                    onClose = { navigator.back() },
                    onBaseMap = { settings.setBaseMap(it); map.setBaseMap(it) },
                    onLayer = { layer, on ->
                        settings.setLayer(layer, on)
                        map.setLayerVisible(layer, on)
                        if (layer == MapLayer.RAIN_RADAR && !on) radar.playback.value = RadarPlayback()
                    },
                    onSavedPins = { settings.setSavedPins(it) },
                    onPinStyle = { settings.setPinStyle(it) },
                    onListShown = { id, shown -> scope.launch { repository.setShownOnMap(id, shown) } },
                    driving = drivingData,
                    homeState = homeState?.state,
                    onDrivingData = { showDrivingData = true },
                    onOfflineMaps = { navigator.open(Screen.Downloads) },
                    onDriverMode = { navigator.open(Screen.DriverMode) },
                    voiceLine = voiceLine,
                    onVoice = { showVoice = true },
                    radar = strip,
                    onPlayPause = {
                        radar.playback.update { p ->
                            // Play from the oldest frame when at the latest; pause where it is.
                            if (p.playing) p.copy(playing = false)
                            else p.copy(playing = true, index = p.index?.takeIf { it < frameCount - 1 } ?: 0)
                        }
                    },
                    onSeek = { index -> radar.playback.value = RadarPlayback(index = index.takeIf { it < frameCount - 1 }) },
                    onRadarCredit = { context.launchUrl(RainViewer.SITE_URL) },
                    theme = theme,
                    onLook = themeSettings::setLook,
                    onColourway = themeSettings::setColourway,
                    onGlow = themeSettings::setGlow,
                    onChaseCam = themeSettings::setChaseCam,
                )
            }
        }
    }
}

/** The sheet's contents below the handle, sized to the part of the sheet on screen so the fade sits at its foot. */
@Composable
fun LayersSheetContent(
    choices: LayerChoices,
    lists: List<ListWithPlaces>,
    visibleHeight: Dp,
    onClose: () -> Unit,
    onBaseMap: (BaseMap) -> Unit,
    onLayer: (MapLayer, Boolean) -> Unit,
    onSavedPins: (Boolean) -> Unit,
    onPinStyle: (app.calm.maps.ui.map.MultiListStyle) -> Unit = {},
    onListShown: (String, Boolean) -> Unit,
    driving: DrivingDataSnapshot = DrivingDataSnapshot.EMPTY,
    /** Listed first in the Driving data row's summary. */
    homeState: AuState? = null,
    onDrivingData: () -> Unit = {},
    onOfflineMaps: () -> Unit = {},
    onDriverMode: () -> Unit = {},
    /** The Voice row's line: who speaks and the voice level. */
    voiceLine: String = "Phone\u2019s voice \u00B7 All",
    onVoice: () -> Unit = {},
    radar: RadarStrip = RadarStrip.OFF,
    onPlayPause: () -> Unit = {},
    onSeek: (Int) -> Unit = {},
    onRadarCredit: () -> Unit = {},
    theme: app.calm.maps.data.settings.ThemeChoices? = null,
    onLook: (app.calm.maps.data.settings.AppLook) -> Unit = {},
    onColourway: (app.calm.maps.data.settings.Colourway) -> Unit = {},
    onGlow: (Boolean) -> Unit = {},
    onChaseCam: (Boolean) -> Unit = {},
) {
    val c = M.colors
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxWidth().height((visibleHeight - HANDLE_HEIGHT).coerceAtLeast(0.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // Header: eyebrow, title, close.
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column {
                    Text("MAP", style = M.type.eyebrow)
                    Text("Layers", style = M.type.title.copy(fontSize = 26.sp, lineHeight = 29.sp), modifier = Modifier.padding(top = 3.dp))
                }
                Box(
                    Modifier.padding(top = 4.dp).size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MoreIcons.Close, "Close", tint = c.ink, modifier = Modifier.size(18.dp))
                }
            }

            // Not in mockup 07: the app's look (ADR 0011).
            theme?.let { LookSection(it, onLook, onColourway, onGlow, onChaseCam) }

            SectionLabel("Base map", top = 12.dp)
            Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                BaseMapThumb("Simple", choices.baseMap == BaseMap.SIMPLE, { onBaseMap(BaseMap.SIMPLE) }) { SimpleMapArt(c) }
                BaseMapThumb("Satellite", choices.baseMap == BaseMap.SATELLITE, { onBaseMap(BaseMap.SATELLITE) }) { SatelliteArt() }
            }

            SectionLabel("Overlays", top = 12.dp)
            LayerRow(
                icon = MoreIcons.Rain, tileFill = ListColours.Blue.copy(alpha = 0.18f), tileTint = ListColours.Blue,
                title = "Rain radar", subtitle = radar.subtitle, vertical = 7.dp,
            ) {
                Toggle(on = choices.isOn(MapLayer.RAIN_RADAR), onChange = { onLayer(MapLayer.RAIN_RADAR, it) })
            }
            RadarPlaybackStrip(radar, onPlayPause, onSeek)
            if (choices.isOn(MapLayer.RAIN_RADAR)) RadarCredit(onRadarCredit)
            LayerRow(
                icon = MoreIcons.Pin, tileFill = ListColours.Rose.copy(alpha = 0.16f), tileTint = ListColours.Rose,
                title = "Saved pins", subtitle = "Show by list", top = 7.dp, bottom = 6.dp,
            ) {
                Toggle(on = choices.savedPins, onChange = onSavedPins)
            }
            ListChips(lists, onListShown)
            if (choices.savedPins) PinStyleChoice(choices.pinStyle, onPinStyle)

            SectionLabel("Driving", top = 12.dp)
            DrivingRow(MapLayer.SPEED_CAMERAS, MoreIcons.Camera, c.accent.copy(alpha = 0.16f), c.accentIcon,
                "Speed cameras", "Fixed and red-light cameras", choices, onLayer)
            DrivingRow(MapLayer.MOBILE_CAMERA_HOTSPOTS, MoreIcons.Hotspot, ListColours.Terracotta.copy(alpha = 0.18f), ListColours.Terracotta,
                "Mobile camera hotspots", hotspotCountLine(
                    driving.shownSiteCount, driving.needDownloadCount, driving.usedShownCount, driving.zoomedInOnlyCount, driving.hotspotWindow,
                ) ?: "Roads where mobile cameras often park", choices, onLayer)
            DrivingRow(MapLayer.ROAD_HAZARDS, MoreIcons.Hazard, c.surface2, c.ink2,
                "Road hazards", "Roadworks, closures, crashes", choices, onLayer)
            DrivingRow(MapLayer.RBT_MARKERS, MoreIcons.Flag, ListColours.Violet.copy(alpha = 0.18f), ListColours.Violet,
                "My RBT markers", "Spots you've marked yourself", choices, onLayer)
            // Not in mockup 07: which states' camera lists are downloaded, and how fresh they are.
            LayerRow(
                icon = CalmIcons.Note, tileFill = c.surface2, tileTint = c.ink2,
                title = "Driving data", subtitle = drivingDataSummary(driving, ZoneId.systemDefault(), homeState),
                modifier = Modifier.clickable(onClick = onDrivingData),
            ) {
                Icon(CalmIcons.Chevron, "Open driving data", tint = c.ink2, modifier = Modifier.size(20.dp))
            }
            // Not in mockup 07: Driver mode, for closed courses (ADR 0009 decision 7).
            LayerRow(
                icon = DriverModeIcons.Wheel, tileFill = c.accent.copy(alpha = 0.16f), tileTint = c.accentIcon,
                title = "Driver mode", subtitle = "Pace notes on closed courses",
                modifier = Modifier.clickable(onClick = onDriverMode),
            ) {
                Icon(CalmIcons.Chevron, "Open Driver mode", tint = c.ink2, modifier = Modifier.size(20.dp))
            }
            // Not in mockup 07: the voice, its download and how much it says (ADR 0010 decision 11).
            LayerRow(
                icon = app.calm.maps.ui.navigation.NavigationIcons.Volume, tileFill = c.surface2, tileTint = c.ink2,
                title = "Voice", subtitle = voiceLine,
                modifier = Modifier.clickable(onClick = onVoice),
            ) {
                Icon(CalmIcons.Chevron, "Open voice settings", tint = c.ink2, modifier = Modifier.size(20.dp))
            }

            // Not in mockup 07: the spec's "More weather (later)" row, under the drawn rows so they stay where drawn.
            SectionLabel("Weather", top = 12.dp)
            LayerRow(
                icon = MoreIcons.Cloud, tileFill = c.surface2, tileTint = c.ink2,
                title = "More weather", subtitle = "Wind, temperature, cloud", vertical = 6.dp,
                modifier = Modifier.alpha(DISABLED_ALPHA),
            ) {
                Tag("Later", fill = c.accent.copy(alpha = 0.16f), ink = c.accentIcon)
            }
            // Not in mockup 07: city downloads, under the drawn rows.
            LayerRow(
                icon = CalmIcons.Map, tileFill = ListColours.Green.copy(alpha = 0.18f), tileTint = ListColours.Green,
                title = "Offline maps", subtitle = "Cities kept on the phone", top = 12.dp,
                modifier = Modifier.clickable(onClick = onOfflineMaps),
            ) {
                Icon(CalmIcons.Chevron, "Open offline maps", tint = c.ink2, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(FADE_HEIGHT + navBottom))
        }
        // `linear-gradient(transparent, var(--surface) 80%)`: there's more below.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(FADE_HEIGHT)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.8f to c.surface)),
        )
    }
}

/** `.label`: 11sp bold caps, 0.14em apart, muted. */
@Composable
private fun SectionLabel(text: String, top: Dp) {
    Text(
        text.uppercase(),
        style = M.type.eyebrow.copy(letterSpacing = 0.14.em),
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = top),
    )
}

/** `.thumb`: a 66dp picture of the base map, peach-edged with a tick when chosen, and its name. */
@Composable
private fun RowScope.BaseMapThumb(name: String, selected: Boolean, onClick: () -> Unit, art: @Composable () -> Unit) {
    val c = M.colors
    val shape = CalmShape(18.dp)
    Column(Modifier.weight(1f).clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().height(66.dp)
                .drawBehind {
                    // `box-shadow: 0 0 0 3px rgba(255,185,159,.18)` round the chosen one.
                    if (selected) {
                        val ring = 3.dp.toPx()
                        drawRoundRect(
                            c.accent.copy(alpha = 0.18f), topLeft = Offset(-ring, -ring),
                            size = Size(size.width + 2 * ring, size.height + 2 * ring), cornerRadius = CornerRadius(18.dp.toPx() + ring),
                        )
                    }
                }
                .clip(shape)
                .border(2.dp, if (selected) c.accent else c.hairline, shape),
        ) {
            art()
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(24.dp).background(c.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MoreIcons.CheckBold, null, tint = c.accentInk, modifier = Modifier.size(15.dp))
                }
            }
        }
        Text(name, style = rowTitle.copy(fontSize = 14.sp, color = c.ink), modifier = Modifier.padding(top = 6.dp))
    }
}

/** `.lrow`: tile, title and muted line, and a switch (or tag) at the end. */
@Composable
private fun LayerRow(
    icon: ImageVector,
    tileFill: Color,
    tileTint: Color,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    vertical: Dp = 6.dp,
    top: Dp = vertical,
    bottom: Dp = vertical,
    end: @Composable () -> Unit,
) {
    val c = M.colors
    Row(
        modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = top, bottom = bottom),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tile(icon, fill = tileFill, tint = tileTint)
        Column(Modifier.weight(1f)) {
            Text(title, style = rowTitle.copy(color = c.ink))
            Text(subtitle, style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
        }
        end()
    }
}

@Composable
private fun DrivingRow(
    layer: MapLayer,
    icon: ImageVector,
    tileFill: Color,
    tileTint: Color,
    title: String,
    subtitle: String,
    choices: LayerChoices,
    onLayer: (MapLayer, Boolean) -> Unit,
) {
    LayerRow(icon, tileFill, tileTint, title, subtitle) {
        Toggle(on = choices.isOn(layer), onChange = { onLayer(layer, it) })
    }
}

/**
 * The radar's playback strip (mockup 07): play or pause through the past 2 hours, the track with its knob at the
 * drawn frame (tap or drag it to pick one), and the frame's time. Faded and still while there's nothing to play.
 */
@Composable
private fun RadarPlaybackStrip(strip: RadarStrip, onPlayPause: () -> Unit, onSeek: (Int) -> Unit) {
    val c = M.colors
    val active = strip.canPlay
    val ink = if (active) ListColours.Blue else c.ink2
    Row(
        Modifier.padding(start = 22.dp + 56.dp, end = 22.dp, bottom = 4.dp).fillMaxWidth()
            .alpha(if (active) 1f else DISABLED_ALPHA)
            .background(c.surface2, CalmShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(24.dp).background(if (active) ListColours.Blue.copy(alpha = 0.18f) else c.hairline, CircleShape).clip(CircleShape)
                .then(if (active) Modifier.clickable(onClick = onPlayPause) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (strip.playing) PauseIcon else MoreIcons.Play, if (strip.playing) "Pause rain radar" else "Play rain radar",
                tint = ink, modifier = Modifier.size(12.dp))
        }
        val last = strip.frames.lastIndex
        fun frameAt(x: Float, width: Int) = if (last < 1 || width <= 0) last else (x / width * last).roundToInt().coerceIn(0, last)
        Box(
            Modifier.weight(1f).height(22.dp)
                .then(
                    if (active) Modifier
                        .pointerInput(last) { detectTapGestures { onSeek(frameAt(it.x, size.width)) } }
                        .pointerInput(last) { detectHorizontalDragGestures { change, _ -> onSeek(frameAt(change.position.x, size.width)) } }
                    else Modifier,
                ),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val y = 10.dp.toPx()
                val h = 3.dp.toPx()
                val r = CornerRadius(2.dp.toPx())
                val head = if (active) strip.playhead else PLAYHEAD
                drawRoundRect(c.hairline, topLeft = Offset(0f, y), size = Size(size.width, h), cornerRadius = r)
                drawRoundRect(ink, topLeft = Offset(0f, y), size = Size(size.width * head, h), cornerRadius = r)
                // 15dp knob with a 3dp surface2 ring, centred on the playhead.
                val cx = size.width * head
                val cy = 4.dp.toPx() + 7.5.dp.toPx()
                drawCircle(c.surface2, radius = 7.5.dp.toPx(), center = Offset(cx, cy))
                drawCircle(ink, radius = 4.5.dp.toPx(), center = Offset(cx, cy))
            }
        }
        Text(
            strip.timeLabel ?: "2 h",
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, color = c.ink2),
            maxLines = 1,
        )
    }
}

/** RainViewer's free API asks for this credit, with a link to its site. */
@Composable
private fun RadarCredit(onClick: () -> Unit) {
    Text(
        RainViewer.CREDIT,
        style = M.type.fine.copy(color = M.colors.ink2),
        modifier = Modifier.padding(start = 22.dp + 56.dp, end = 22.dp, bottom = 2.dp).clickable(onClick = onClick).padding(vertical = 4.dp),
    )
}

/** One chip per saved list: tap to show or hide it; hidden ones are faint and dashed. Fades out at the right. */
@Composable
private fun ListChips(lists: List<ListWithPlaces>, onListShown: (String, Boolean) -> Unit) {
    val c = M.colors
    Row(
        Modifier.padding(start = 22.dp + 56.dp).fillMaxWidth()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                drawRect(Brush.horizontalGradient(0.8f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        for ((list, _) in lists) {
            val shape = CalmShape(17.dp)
            val hidden = !list.shownOnMap
            Row(
                Modifier.height(30.dp).alpha(if (hidden) 0.45f else 1f)
                    .then(
                        if (hidden) Modifier.drawBehind {
                            drawRoundRect(
                                c.hairline, cornerRadius = CornerRadius(size.height / 2),
                                topLeft = Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
                                size = Size(size.width - 1.dp.toPx(), size.height - 1.dp.toPx()),
                                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
                            )
                        } else Modifier.border(1.dp, c.hairline, shape),
                    )
                    .clip(shape).clickable { onListShown(list.id, hidden) }.padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(10.dp).background(list.colour.color, CircleShape))
                Text(list.name, style = M.type.chip.copy(fontSize = 12.5.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.width(22.dp))
    }
}

/**
 * How a place in several shown lists looks: "Split" (one pin in all their colours) or "Dots" (the first list's
 * colour, a dot for each other list). A small two-way choice under the list chips.
 */
@Composable
private fun PinStyleChoice(style: app.calm.maps.ui.map.MultiListStyle, onStyle: (app.calm.maps.ui.map.MultiListStyle) -> Unit) {
    val c = M.colors
    Row(
        Modifier.padding(start = 22.dp + 56.dp, end = 22.dp, top = 9.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text("In several lists", style = M.type.chip.copy(fontSize = 12.5.sp, color = c.ink2), modifier = Modifier.weight(1f))
        for (option in app.calm.maps.ui.map.MultiListStyle.entries) {
            val on = option == style
            val shape = CalmShape(15.dp)
            Row(
                Modifier.height(28.dp).clip(shape)
                    .then(if (on) Modifier.background(c.accent, shape) else Modifier.border(1.dp, c.hairline, shape))
                    .clickable { onStyle(option) }.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PinStyleArt(option, if (on) c.accentInk else c.ink)
                Text(
                    if (option == app.calm.maps.ui.map.MultiListStyle.SPLIT) "Split" else "Dots",
                    style = M.type.chip.copy(fontSize = 12.5.sp, color = if (on) c.accentInk else c.ink), maxLines = 1,
                )
            }
        }
    }
}

/** A tiny circle showing the look: halves in two list colours, or one colour with a dot. */
@Composable
private fun PinStyleArt(style: app.calm.maps.ui.map.MultiListStyle, edge: Color) {
    Canvas(Modifier.size(12.dp)) {
        val r = size.minDimension / 2
        if (style == app.calm.maps.ui.map.MultiListStyle.SPLIT) {
            drawArc(ListColours.Rose, 90f, 180f, true)
            drawArc(ListColours.Blue, 270f, 180f, true)
        } else {
            drawCircle(ListColours.Rose, r * 0.8f, center = Offset(r * 0.85f, r * 1.1f))
            drawCircle(ListColours.Blue, r * 0.38f, center = Offset(r * 1.6f, r * 0.4f))
        }
        drawCircle(edge.copy(alpha = 0.35f), r, style = Stroke(1.dp.toPx()))
    }
}

/** A small drawing of the simple base map: blocks on a street grid turned -24°, two main roads (mockup 07). */
@Composable
private fun SimpleMapArt(c: MeridianColors) {
    val (street, block, main) = if (c.dark) Triple(Color(0xFF1B2A3B), Color(0xFF0F1A27), Color(0xFF2B3E54))
    else Triple(Color(0xFFFBF8F2), Color(0xFFE7E0D2), Color(0xFFFFFFFF))
    val park = if (c.dark) Color(0xFF10291F) else Color(0xFFCDDABF)
    Canvas(Modifier.fillMaxSize()) {
        drawRect(street)
        val s = size.width / 180f
        rotate(-24f, pivot = center) {
            val bw = 24f * s
            val bh = 19f * s
            val gap = 3f * s
            var i = -8
            while (i < 14) {
                var j = -8
                while (j < 12) {
                    val x = center.x + i * (bw + gap) - bw * 3
                    val y = center.y + j * (bh + gap) - bh * 2
                    drawRect(if (i == 2 && j == -1) park else block, topLeft = Offset(x, y), size = Size(bw, bh))
                    j++
                }
                i++
            }
            // Two main roads crossing.
            val w = 4.5f * s
            val mx = center.x + 1 * (bw + gap) - bw * 3 - gap / 2
            drawLine(main, Offset(mx, -size.height), Offset(mx, size.height * 2), strokeWidth = w)
            val my = center.y + 1 * (bh + gap) - bh * 2 - gap / 2
            drawLine(main, Offset(-size.width, my), Offset(size.width * 2, my), strokeWidth = w)
        }
    }
}

/** The mockup's fake aerial photo (`satellite()` in mockups.html): roofs, trees, grey roads and a river. */
@Composable
private fun SatelliteArt() {
    Canvas(Modifier.fillMaxSize()) {
        // `preserveAspectRatio="xMidYMid slice"` over a 180×104 picture.
        val k = maxOf(size.width / 180f, size.height / 104f)
        clipRect {
            translate((size.width - 180f * k) / 2f, (size.height - 104f * k) / 2f) {
                scale(k, k, pivot = Offset.Zero) { drawSatellite() }
            }
        }
    }
}

private fun DrawScope.drawSatellite() {
    drawRect(Color(0xFF3F4636), size = Size(180f, 104f))
    val roofs = listOf(0xFF6E6A5E, 0xFF86786A, 0xFF5B5A50, 0xFF9A8B78, 0xFF4F5747, 0xFF7C7466, 0xFFA39686).map(::Color)
    rotate(-24f, pivot = Offset(90f, 52f)) {
        for (i in -6 until 16) for (j in -6 until 14) {
            val x = i * 22f
            val y = j * 14f
            val h = mockupHash(i + 40, j + 40)
            if (h % 9 == 0) {
                drawRect(Color(0xFF2F4A2C), Offset(x, y), Size(20f, 12f))
                drawCircle(Color(0xFF3B5C33), 5f, Offset(x + 6f, y + 5f))
                drawCircle(Color(0xFF355230), 4f, Offset(x + 14f, y + 8f))
                continue
            }
            for (k in 0 until 3) {
                drawRect(roofs[(h + k) % roofs.size], Offset(x + 1f + k * 6.5f, y + 1f), Size(5.6f, 8f + (h + k) % 3))
            }
            if (h % 4 == 0) drawCircle(Color(0xFF3E5A35), 3.2f, Offset(x + 17f, y + 11f))
        }
        val road = Color(0xFF8D8A82)
        for (i in -6 until 16) drawRect(road.copy(alpha = 0.55f), Offset(i * 22f - 2f, -200f), Size(2f, 500f))
        for (j in -6 until 14) drawRect(road.copy(alpha = 0.45f), Offset(-200f, j * 14f - 2f), Size(600f, 2f))
        drawRect(Color(0xFFA9A69C), Offset(64f, -200f), Size(5f, 500f))
    }
    val river = Path().apply {
        moveTo(-10f, 92f)
        quadraticTo(60f, 78f, 120f, 96f)
        quadraticTo(180f, 114f, 200f, 90f)
    }
    drawPath(river, Color(0xFF2C4B55), style = Stroke(16f))
    // The mockup's grain (an feTurbulence filter), as fixed speckles.
    for (n in 0 until 900) {
        val h1 = mockupHash(n, 7)
        val h2 = mockupHash(n, 13)
        val h3 = mockupHash(n, 29)
        drawRect(Color(0xFF807A6B).copy(alpha = 0.06f + h3 / 97f * 0.22f), Offset(h1 / 97f * 180f + (n % 3), h2 / 97f * 104f), Size(1.2f, 1.2f))
    }
}

/** `hash()` from mockups.html, kept exact (JS int32 XOR, then a double multiply) so the picture matches. */
internal fun mockupHash(a: Int, b: Int): Int {
    var h = (a * 73856093) xor (b * 19349663)
    h = h xor (h ushr 13)
    return (abs(h.toDouble() * 1274126177.0) % 97.0).toInt()
}

private val rowTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 19.sp)
private val rowSub = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 15.sp)

private val HANDLE_HEIGHT = 15.dp
private val FADE_HEIGHT = 70.dp
private const val DISABLED_ALPHA = 0.5f
/** Where mockup 07 draws the knob while there's nothing to play. */
private const val PLAYHEAD = 0.58f
private const val CLOCK_TICK_MS = 30_000L

private fun android.content.Context.launchUrl(url: String) {
    try {
        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        // No browser on the phone; nothing to do.
    }
}

@Composable
private fun LayersPreview(c: MeridianColors) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            TopScrim(Modifier.align(Alignment.TopCenter))
            val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
            CalmBottomSheet(sheet, halfFraction = LayersSheet.HALF_FRACTION) {
                LayersSheetContent(
                    choices = LayerChoices(),
                    lists = withPlaces(MockupSeed.lists, MockupSeed.places),
                    visibleHeight = 656.dp,
                    onClose = {}, onBaseMap = {}, onLayer = { _, _ -> }, onSavedPins = {}, onListShown = { _, _ -> },
                )
            }
        }
    }
}

@Preview(name = "07 Layers, dark", widthDp = 412, heightDp = 892)
@Composable
private fun LayersDarkPreview() = LayersPreview(MeridianNight)

@Preview(name = "07 Layers, light", widthDp = 412, heightDp = 892)
@Composable
private fun LayersLightPreview() = LayersPreview(MeridianDay)
