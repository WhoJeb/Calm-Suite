package app.calm.maps.ui.drivermode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.CourseSource
import app.calm.maps.core.drivermode.DriverFrame
import app.calm.maps.core.drivermode.GradeScale
import app.calm.maps.core.drivermode.ShownCall
import app.calm.maps.core.geo.LatLng
import app.calm.maps.drivermode.DriverModeText
import app.calm.maps.drivermode.RouteOption
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.OutlinedButton
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.PillChip
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.ui.layers.voiceButtonDescription

/** Mockup 10: the course picker sheet over the map, with the scale choice at the top. */
@Composable
internal fun PickerContent(
    scale: GradeScale,
    nearby: NearbyTracks,
    saved: List<Course>,
    onScale: (GradeScale) -> Unit,
    onCourse: (Course, Double) -> Unit,
    onSaved: (Course) -> Unit,
    onRecord: () -> Unit,
    onClose: () -> Unit,
    yourRoute: RouteOption? = null,
    onYourRoute: (RouteOption) -> Unit = {},
    /** Location isn't allowed: the system prompt (or the app's settings). */
    onAllowLocation: () -> Unit = {},
) {
    val c = M.colors
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        PillChip(
            "Driver mode", Modifier.statusBarsPadding().padding(start = 16.dp, top = 12.dp),
            icon = DriverModeIcons.Wheel, iconTint = c.accentIcon, sub = "\u00B7 tracks within 50 km",
        )
        CalmBottomSheet(sheet, halfFraction = PICKER_HALF_FRACTION) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                SheetHeader("Driver mode", "Pick a course", DriverModeIcons.Close, "Close", onClose)
                Row(
                    Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("CALLS", style = M.type.eyebrow.copy(letterSpacing = 0.14.em), modifier = Modifier.padding(end = 4.dp))
                    for (option in GradeScale.entries) {
                        Chip(option.label, style = if (option == scale) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onScale(option) })
                    }
                    Text("1 is tightest", style = M.type.small.copy(fontSize = 12.sp), modifier = Modifier.padding(start = 4.dp))
                }

                // Pace notes alongside navigation, on the road (ADR 0009 amendment; mockup 13).
                if (yourRoute != null) {
                    SectionLabel("On the road")
                    CourseRow(
                        DriverModeIcons.Route, c.teal.copy(alpha = 0.18f), c.teal, yourRoute.title,
                        if (yourRoute.driving) "Pace notes alongside navigation \u00B7 driving now" else "Starts navigation with pace notes on",
                    ) { onYourRoute(yourRoute) }
                }

                SectionLabel("Tracks near you")
                when (nearby) {
                    NearbyTracks.NoPermission -> {
                        Note(DriverModeText.ALLOW_LOCATION)
                        OutlinedButton(
                            "Allow", onAllowLocation, Modifier.padding(start = 22.dp, top = 6.dp, bottom = 4.dp), icon = CalmIcons.Locate,
                        )
                    }
                    NearbyTracks.FindingYou -> Note(DriverModeText.FINDING_YOU)
                    NearbyTracks.Looking -> Note("Looking for tracks in OpenStreetMap\u2026")
                    is NearbyTracks.Unavailable -> Note(nearby.message)
                    is NearbyTracks.Found -> if (nearby.tracks.isEmpty()) Note("No mapped tracks within 50 km. Record a sighting lap instead.")
                    else nearby.tracks.forEach { (course, away) ->
                        CourseRow(DriverModeIcons.Flag, c.accent.copy(alpha = 0.16f), c.accentIcon, course.name,
                            DriverModeText.courseLine(course, away)) { onCourse(course, away) }
                    }
                }

                SectionLabel("Your courses")
                saved.forEach { course ->
                    val isLap = course.source == CourseSource.SIGHTING_LAP
                    CourseRow(
                        if (isLap) DriverModeIcons.Route else DriverModeIcons.Flag,
                        if (isLap) ListColours.Violet.copy(alpha = 0.18f) else c.accent.copy(alpha = 0.16f),
                        if (isLap) ListColours.Violet else c.accentIcon,
                        course.name, DriverModeText.courseLine(course, null),
                    ) { onSaved(course) }
                }
                CourseRow(DriverModeIcons.Plus, c.surface2, c.accentIcon, "Record a sighting lap",
                    "Drive it slowly once; calls are built from it", dashed = true, onClick = onRecord)
                Spacer(Modifier.height(24.dp + navBottom))
            }
        }
    }
}

/** Mockup 11: the start sheet. Start stays faded and does nothing until the closed-course box is ticked. */
@Composable
internal fun ConfirmContent(
    start: DriverStart,
    calls: Int?,
    ticked: Boolean,
    onTick: (Boolean) -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    val c = M.colors
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF))
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val title: String
    val detail: String
    when (start) {
        is DriverStart.Drive -> {
            title = start.course.name
            val from = if (start.course.source == CourseSource.OSM) "OpenStreetMap" else "sighting lap"
            val kind = DriverModeText.courseLine(start.course, null).substringBefore(" \u00B7 ")
            detail = listOfNotNull(kind, calls?.let { "$it calls" }, from).joinToString(" \u00B7 ")
        }
        DriverStart.Record -> {
            title = "Record a sighting lap"
            detail = "Drive the course slowly once. It closes by itself back at the start; Finish ends a point-to-point course."
        }
    }
    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        CalmBottomSheet(sheet, halfFraction = CONFIRM_HALF_FRACTION) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                SheetHeader("Driver mode \u00B7 closed courses only", title, DriverModeIcons.Back, "Back", onBack, detail)
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp).fillMaxWidth()
                        .background(c.surface2, shape).border(1.dp, c.hairline, shape).clip(shape)
                        .clickable { onTick(!ticked) }.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val box = RoundedCornerShape(8.dp)
                    Box(
                        Modifier.size(26.dp).background(if (ticked) c.accent else Color.Transparent, box)
                            .border(2.dp, if (ticked) c.accent else c.ink2, box),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ticked) Icon(DriverModeIcons.CheckBold, null, tint = c.accentInk, modifier = Modifier.size(15.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("I'm on a closed course", style = rowTitle(c.ink))
                        Text(
                            "A track day, motorkhana or khanacross. Not a public road. Asked every time.",
                            style = M.type.small.copy(fontSize = 13.sp, lineHeight = 19.sp),
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
                Row(
                    Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(DriverModeIcons.Info, null, tint = c.teal, modifier = Modifier.padding(top = 1.dp).size(18.dp))
                    Text(
                        "Calls come about 4 seconds ahead, sooner as you speed up. The screen stays on, and calls carry on with it off.",
                        style = M.type.small.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    )
                }
                PrimaryButton(
                    if (start is DriverStart.Record) "Start recording" else "Start",
                    onClick = onStart,
                    icon = DriverModeIcons.Play,
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 18.dp).alpha(if (ticked) 1f else DISABLED_ALPHA),
                )
                Spacer(Modifier.height(24.dp + navBottom))
            }
        }
    }
}

/** Mockup 12: the next two calls on top, the lap chip and mute above the bottom strip of speed, lap time and best. */
@Composable
internal fun DriverCallsContent(
    courseName: String,
    frame: DriverFrame?,
    nowMillis: Long,
    voiceLevel: VoiceLevel,
    onMute: () -> Unit,
    onEnd: () -> Unit,
) {
    val c = M.colors
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(300.dp).background(
                Brush.verticalGradient(0f to c.background, 0.4f to c.background.copy(alpha = 0.85f), 1f to Color.Transparent),
            ),
        )
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp)) {
            val next = frame?.next.orEmpty()
            when {
                frame == null || !frame.located -> MessageCard("Waiting for GPS")
                frame.finished -> MessageCard("Finished")
                next.isEmpty() -> MessageCard("No corners to call")
                else -> {
                    CallCard(next[0])
                    next.getOrNull(1)?.let { ThenCall(it, Modifier.padding(top = 5.dp)) }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 16.dp), verticalAlignment = Alignment.Bottom) {
                val chip = when {
                    frame == null || !frame.located -> null
                    !frame.onCourse -> "Off the course"
                    else -> DriverModeText.lap(frame)
                }
                Box(Modifier.weight(1f).padding(end = 12.dp)) {
                    if (chip != null) SmallPill(DriverModeIcons.Flag, chip, "\u00B7 $courseName", Modifier)
                }
                val shape = RoundedCornerShape(16.dp)
                Box(
                    Modifier.size(50.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
                        .clip(shape).clickable(onClick = onMute),
                    contentAlignment = Alignment.Center,
                ) {
                    val icon = when (voiceLevel) {
                        VoiceLevel.ALL -> DriverModeIcons.Volume
                        VoiceLevel.IMPORTANT -> DriverModeIcons.VolumeLow
                        VoiceLevel.OFF -> DriverModeIcons.Muted
                    }
                    Icon(icon, voiceButtonDescription(voiceLevel), tint = c.ink, modifier = Modifier.size(22.dp))
                }
            }
            BottomBar(onEnd, "End Driver mode") {
                Stat(frame?.let { DriverModeText.kmh(it.speedMps) } ?: "\u2013", "km/h", c.teal, Modifier.weight(1f))
                Stat(
                    frame?.lapTimeShown(nowMillis) ?: "\u2013",
                    frame?.let { DriverModeText.lap(it) } ?: "Lap",
                    c.ink, Modifier.weight(1f),
                )
                Stat(frame?.bestLapMillis?.let(DriverModeText::lapTime) ?: "\u2013", "Best", c.ink, Modifier.weight(1f))
            }
        }
    }
}

/** Recording a sighting lap: a quiet card on top, and End, how far so far, and Finish at the bottom. */
@Composable
internal fun RecordingContent(travelledMetres: Double, waitingForGps: Boolean, onEnd: () -> Unit, onFinish: () -> Unit) {
    val c = M.colors
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp)) {
            val shape = RoundedCornerShape(26.dp)
            Column(
                Modifier.fillMaxWidth().shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
                    .background(c.surface, shape).border(1.dp, c.hairline, shape).padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Text("SIGHTING LAP", style = M.type.eyebrow.copy(color = c.accentIcon))
                Text(if (waitingForGps) "Waiting for GPS" else "Recording", style = M.type.title.copy(fontSize = 30.sp), modifier = Modifier.padding(top = 3.dp))
                Text(
                    "Drive the course slowly. It closes by itself when you're back at the start; Finish ends a point-to-point course.",
                    style = M.type.small.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            BottomBar(onEnd, "Stop without saving") {
                Stat(DriverModeText.distance(travelledMetres), "Recorded", c.teal, Modifier.weight(1f))
                Box(
                    Modifier.height(48.dp).background(c.accent, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onFinish).padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Finish", style = M.type.button)
                }
            }
        }
    }
}

/** `.call-main`: the distance on the left; the first corner big, the chained ones under it. */
@Composable
private fun CallCard(call: ShownCall) {
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    val (lead, chain) = DriverModeText.callParts(call.text)
    Row(
        Modifier.fillMaxWidth()
            .shadow(28.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
            .background(M.colors.accent, shape).padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.width(74.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                DriverModeText.distance(call.distanceMetres),
                style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, lineHeight = 25.sp, letterSpacing = (-0.02).em, color = CallInk),
                textAlign = TextAlign.Center, maxLines = 1,
            )
            Text(
                "TO GO",
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, letterSpacing = 0.14.em, color = CallInk.copy(alpha = 0.62f)),
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                lead,
                style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = if (lead.length > 12) 34.sp else 50.sp, lineHeight = 52.sp, letterSpacing = (-0.04).em, color = CallInk),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (chain != null) {
                Text(
                    chain,
                    style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, lineHeight = 25.sp, letterSpacing = (-0.02).em, color = CallInk.copy(alpha = 0.78f)),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** `.turn-then` for the call after: "THEN" over the call, its distance on the right. */
@Composable
private fun ThenCall(call: ShownCall, modifier: Modifier) {
    val shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
    Row(
        modifier.fillMaxWidth()
            .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
            .background(ThenGround, shape).border(1.5.dp, ThenEdge, shape)
            .padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("THEN", style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.16.em, color = ThenPeach))
            Text(
                call.text,
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, lineHeight = 22.sp, letterSpacing = (-0.015).em, color = ThenInk),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(DriverModeText.distance(call.distanceMetres), style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ThenDistance), maxLines = 1)
    }
}

/** The peach card's place when there's no call to show. */
@Composable
private fun MessageCard(message: String) {
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    Box(Modifier.fillMaxWidth().background(M.colors.accent, shape).padding(horizontal = 18.dp, vertical = 22.dp)) {
        Text(message, style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-0.02).em, color = CallInk))
    }
}

/** `.navbar`: the round End button, then the stats or actions. */
@Composable
private fun BottomBar(onEnd: () -> Unit, endLabel: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Row(
        Modifier.fillMaxWidth().background(c.surface, shape).border(1.dp, c.hairline, shape)
            .navigationBarsPadding().height(100.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(48.dp).border(1.dp, c.hairline, CircleShape).clip(CircleShape).clickable(onClick = onEnd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(DriverModeIcons.Close, endLabel, tint = c.ink, modifier = Modifier.size(22.dp))
        }
        content()
    }
}

/** `.navbar .stat`: a 24sp heavy value over an 11sp letter-spaced key. */
@Composable
private fun Stat(value: String, key: String, colour: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, lineHeight = 29.sp, letterSpacing = (-0.03).em, color = colour), maxLines = 1)
        Text(
            key.uppercase(),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.14.em, color = M.colors.ink2),
            modifier = Modifier.padding(top = 1.dp), maxLines = 1,
        )
    }
}

/** `.pillchip` at 34dp with a peach icon. */
@Composable
private fun SmallPill(icon: ImageVector, label: String, sub: String?, modifier: Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    Row(
        modifier.height(34.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, null, tint = c.accentIcon, modifier = Modifier.size(18.dp))
        Text(label, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink), maxLines = 1)
        if (sub != null) Text(sub, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = c.ink2), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetHeader(eyebrow: String, title: String, icon: ImageVector, iconLabel: String, onIcon: () -> Unit, detail: String? = null) {
    val c = M.colors
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(eyebrow.uppercase(), style = M.type.eyebrow)
            Text(title, style = M.type.title.copy(fontSize = 26.sp, lineHeight = 29.sp), modifier = Modifier.padding(top = 3.dp))
            if (detail != null) Text(detail, style = M.type.small.copy(fontSize = 13.5.sp), modifier = Modifier.padding(top = 4.dp))
        }
        Box(
            Modifier.padding(top = 4.dp, start = 8.dp).size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onIcon),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, iconLabel, tint = c.ink, modifier = Modifier.size(18.dp))
        }
    }
}

/** `.label`: 11sp bold caps, 0.14em apart, muted. */
@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), style = M.type.eyebrow.copy(letterSpacing = 0.14.em), modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, style = M.type.small.copy(fontSize = 13.sp), modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 4.dp))
}

/** `.lrow`: tile, title and muted line, and a chevron. */
@Composable
private fun CourseRow(icon: ImageVector, tileFill: Color, tileTint: Color, title: String, subtitle: String, dashed: Boolean = false, onClick: () -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tile(icon, if (dashed) Modifier.border(1.5.dp, c.hairline, RoundedCornerShape(13.dp)) else Modifier, fill = tileFill, tint = tileTint)
        Column(Modifier.weight(1f)) {
            Text(title, style = rowTitle(c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 16.sp, color = c.ink2), modifier = Modifier.padding(top = 2.dp))
        }
        Icon(DriverModeIcons.Chevron, null, tint = c.ink2, modifier = Modifier.size(20.dp))
    }
}

private fun rowTitle(colour: Color) = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 20.sp, color = colour)

/** The lap time so far, to a tenth; "–" on the out lap. */
private fun DriverFrame.lapTimeShown(nowMillis: Long): String =
    lapStartMillis?.let { DriverModeText.lapTime((nowMillis - it).coerceAtLeast(0)) } ?: "\u2013"

private const val DISABLED_ALPHA = 0.4f
/** Mockup 10's sheet top at 388 of 892. */
private const val PICKER_HALF_FRACTION = 0.565f
/** Mockup 11's sheet top at 404 of 892. */
private const val CONFIRM_HALF_FRACTION = 0.547f

private val CallInk = Color(0xFF0B1420)
private val ThenGround = Color(0xFF16263A)
private val ThenEdge = Color(0xFFFFB99F).copy(alpha = 0.55f)
private val ThenPeach = Color(0xFFFFB99F)
private val ThenInk = Color(0xFFF3F0EC)
private val ThenDistance = Color(0xFFC9CED6)

private val previewCourse = Course(
    "osm-25927060", "Sandown Motor Circuit",
    listOf(LatLng(-37.9477921, 145.1644201), LatLng(-37.9503894, 145.1696361), LatLng(-37.9476084, 145.1645151)),
    closed = true, source = CourseSource.OSM,
)

@Preview(name = "10 Driver mode, pick a course", widthDp = 412, heightDp = 892)
@Composable
private fun PickerPreview() = MeridianPalette(MeridianNight) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0F1A27))) {
        PickerContent(
            GradeScale.ONE_TO_SIX,
            NearbyTracks.Found(listOf(previewCourse to 13_000.0)),
            listOf(previewCourse.copy(id = "lap-1", name = "Recorded course, 14 Dec", source = CourseSource.SIGHTING_LAP)),
            {}, { _, _ -> }, {}, {}, {},
        )
    }
}

@Preview(name = "11 Driver mode, start", widthDp = 412, heightDp = 892)
@Composable
private fun ConfirmPreview() = MeridianPalette(MeridianNight) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0F1A27))) {
        ConfirmContent(DriverStart.Drive(previewCourse, 13_000.0), calls = 10, ticked = true, onTick = {}, onStart = {}, onBack = {})
    }
}

@Preview(name = "12 Driver mode, the calls", widthDp = 412, heightDp = 892)
@Composable
private fun CallsPreview() = MeridianPalette(MeridianNight) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0F1A27))) {
        DriverCallsContent(
            courseName = "Sandown Motor Circuit",
            frame = DriverFrame(
                next = listOf(ShownCall("4 left into 3 right into 3 left", 130.0), ShownCall("1 left", 430.0)),
                onCourse = true, located = true, speedMps = 39.4, lap = 3, lapStartMillis = 0, lastLapMillis = 101_200,
                bestLapMillis = 100_800, finished = false, timeMillis = 72_400,
            ),
            nowMillis = 72_400, voiceLevel = VoiceLevel.ALL, onMute = {}, onEnd = {},
        )
    }
}
