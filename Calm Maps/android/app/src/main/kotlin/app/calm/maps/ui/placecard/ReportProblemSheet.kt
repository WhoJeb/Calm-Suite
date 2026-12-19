package app.calm.maps.ui.placecard

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.place.Place
import app.calm.maps.data.osmnotes.OsmNoteText
import app.calm.maps.data.osmnotes.OsmNotes
import app.calm.maps.data.osmnotes.OsmProblem
import app.calm.maps.data.osmnotes.SendOutcome
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.OutlinedButton
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.launch

/** Where the report sheet is: picking and typing, sending, or done with how it went. */
internal sealed interface ReportStage {
    data object Editing : ReportStage
    data object Sending : ReportStage
    data class Done(val outcome: SendOutcome) : ReportStage
}

/**
 * "Suggest a fix" on a place card (spec "Report a problem to OpenStreetMap"; not in the mockups, drawn from the list
 * picker's parts): what's wrong, a few words, and Send. It posts an anonymous public note to OpenStreetMap at the
 * place ([OsmNotes]), then shows a link to it; with no signal it keeps the note and sends it later.
 */
@Composable
internal fun ReportProblemSheet(place: Place, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val outbox = remember { OsmNotes.get(context) }
    val scope = rememberCoroutineScope()
    var problem by rememberSaveable { mutableStateOf<OsmProblem?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    var stage by remember { mutableStateOf<ReportStage>(ReportStage.Editing) }
    BackHandler(onBack = onDismiss)

    ReportProblemContent(
        title = title,
        problem = problem,
        details = details,
        stage = stage,
        onProblem = { problem = it },
        onDetails = { details = it.take(OsmNoteText.MAX_DETAILS) },
        onSend = send@{
            val chosen = problem ?: return@send
            if (stage != ReportStage.Editing || !OsmNoteText.canSend(chosen, details)) return@send
            stage = ReportStage.Sending
            scope.launch {
                val note = outbox.draft(place.lat, place.lng, OsmNoteText.build(chosen, details, place))
                stage = ReportStage.Done(outbox.send(note))
            }
        },
        onOpenUrl = { url -> context.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
        webFallbackUrl = osmNoteUrl(place),
        onDismiss = onDismiss,
    )
}

/** OpenStreetMap's "add a note" page at the place: the fallback when the API won't take an anonymous note. */
internal fun osmNoteUrl(place: Place) = "https://www.openstreetmap.org/note/new#map=19/${place.lat}/${place.lng}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportProblemContent(
    title: String,
    problem: OsmProblem?,
    details: String,
    stage: ReportStage,
    onProblem: (OsmProblem) -> Unit,
    onDetails: (String) -> Unit,
    onSend: () -> Unit,
    onOpenUrl: (String) -> Unit,
    webFallbackUrl: String,
    onDismiss: () -> Unit,
) {
    val c = M.colors
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    Box(Modifier.fillMaxSize()) {
        // The dimmed map and card behind; a tap there closes the sheet.
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        CalmBottomSheet(sheet) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("SUGGEST A FIX", style = M.type.eyebrow.copy(color = c.accent))
                        Text(title, style = M.type.title.copy(fontSize = 24.sp, lineHeight = 27.sp), maxLines = 2, modifier = Modifier.padding(top = 5.dp))
                    }
                    SheetCloseButton(onDismiss)
                }
                when (stage) {
                    is ReportStage.Done -> DoneContent(stage.outcome, onOpenUrl, webFallbackUrl, onDismiss)
                    else -> {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Text(
                                "WHAT'S WRONG",
                                style = M.type.eyebrow.copy(letterSpacing = 0.14.em),
                                modifier = Modifier.padding(start = 22.dp, top = 18.dp, bottom = 10.dp),
                            )
                            FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (p in OsmProblem.entries) {
                                    Chip(p.label, style = if (p == problem) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onProblem(p) })
                                }
                            }
                            DetailsField(
                                details, onDetails,
                                placeholder = if (problem == OsmProblem.OTHER) "What's wrong?" else "What's right? (optional)",
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp),
                            )
                            Text(
                                "Sent to OpenStreetMap as a public note at this place, without your name. Volunteer " +
                                    "mappers read it and fix the map for everyone. Nothing about you or where you are is sent.",
                                style = bodyText.copy(color = c.ink2),
                                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        val ready = stage == ReportStage.Editing && OsmNoteText.canSend(problem, details)
                        PrimaryButton(
                            if (stage == ReportStage.Sending) "Sending…" else "Send to OpenStreetMap",
                            onSend,
                            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp).alpha(if (ready) 1f else 0.45f),
                            icon = CalmIcons.Check,
                        )
                    }
                }
            }
        }
    }
}

/** How it went: a link to the note, the note kept for later, or OpenStreetMap's refusal with the website instead. */
@Composable
private fun DoneContent(outcome: SendOutcome, onOpenUrl: (String) -> Unit, webFallbackUrl: String, onDismiss: () -> Unit) {
    val c = M.colors
    val (icon, tint, heading, line) = when (outcome) {
        is SendOutcome.Sent -> Quad(CalmIcons.Check, c.teal, "Thanks, note sent", "Mappers can see it now. It shows on the map at openstreetmap.org until someone fixes it.")
        SendOutcome.Queued -> Quad(CalmIcons.Clock, ListColours.Blue, "Saved for later", "There's no signal right now. Calm Maps will send it to OpenStreetMap when you're back online.")
        is SendOutcome.Refused -> Quad(CalmIcons.Edit, c.accentIcon, "OpenStreetMap didn't take it", outcome.reason + ". You can add the note on its website instead.")
    }
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(42.dp).background(tint.copy(alpha = 0.18f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Text(heading, style = headingText.copy(color = c.ink))
        }
        Text(line, style = bodyText.copy(color = c.ink2), modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (outcome) {
                is SendOutcome.Sent -> OutlinedButton("View the note", { onOpenUrl(outcome.url) }, Modifier.weight(1f), icon = CalmIcons.Globe)
                is SendOutcome.Refused -> OutlinedButton("Open OpenStreetMap", { onOpenUrl(webFallbackUrl) }, Modifier.weight(1f), icon = CalmIcons.Globe)
                SendOutcome.Queued -> Unit
            }
        }
        PrimaryButton("Done", onDismiss, Modifier.padding(top = 12.dp, bottom = 14.dp))
    }
}

private data class Quad(val icon: ImageVector, val tint: Color, val heading: String, val line: String)

/** A text box like the list picker's: surface2, 14dp corners, placeholder in ink2, up to 5 lines. */
@Composable
private fun DetailsField(value: String, onValue: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 92.dp).background(c.surface2, shape).border(1.dp, c.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(CalmIcons.Note, null, tint = c.ink2, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onValue,
                maxLines = 5,
                textStyle = fieldText.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            if (value.isEmpty()) Text(placeholder, style = fieldText.copy(color = c.ink2), maxLines = 1)
        }
    }
}

private val fieldText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
private val bodyText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp)
private val headingText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 21.sp)

@Composable
private fun ReportPreview(c: MeridianColors, stage: ReportStage) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            ReportProblemContent(
                title = "Marlowe & Finch", problem = OsmProblem.WRONG_HOURS, details = "Opens at 7 on weekdays now",
                stage = stage, onProblem = {}, onDetails = {}, onSend = {}, onOpenUrl = {}, webFallbackUrl = "", onDismiss = {},
            )
        }
    }
}

@Preview(name = "Suggest a fix, dark", widthDp = 412, heightDp = 892)
@Composable
private fun ReportDarkPreview() = ReportPreview(MeridianNight, ReportStage.Editing)

@Preview(name = "Suggest a fix, sent, light", widthDp = 412, heightDp = 892)
@Composable
private fun ReportSentLightPreview() = ReportPreview(MeridianDay, ReportStage.Done(SendOutcome.Sent("https://www.openstreetmap.org/note/1")))
