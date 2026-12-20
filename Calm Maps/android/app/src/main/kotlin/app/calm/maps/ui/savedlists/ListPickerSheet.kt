package app.calm.maps.ui.savedlists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.MockupSeed
import app.calm.maps.data.places.withPlaces
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.OutlinedButton
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.placecard.SheetCloseButton
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette

/**
 * The list picker: Save on a place card or a dropped pin opens it over the map (not in the mockups; drawn from
 * mockup 08's parts). The place's name and note at the top, then Home, Work and every list with a tick, then
 * "New list" which opens a small form right there (name, one of the five colours, an icon). Done saves.
 */
@Composable
fun ListPickerSheet(
    title: String,
    lists: List<ListWithPlaces>,
    state: ListPickerState,
    onState: (ListPickerState) -> Unit,
    onCreateList: (NewListDraft) -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
    focusLabel: Boolean = false,
    /** Under Home and Work: "Replaces 12 Smith St" when another place has it ([roleLine]). */
    homeLine: String = ROLE_LINE,
    workLine: String = ROLE_LINE,
) {
    val c = M.colors
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    Box(Modifier.fillMaxSize()) {
        // The dimmed map behind; a tap on it closes the picker without saving.
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        CalmBottomSheet(sheet) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("SAVE TO", style = M.type.eyebrow.copy(color = c.accent))
                        Text(title, style = M.type.title.copy(fontSize = 24.sp, lineHeight = 27.sp), maxLines = 2, modifier = Modifier.padding(top = 5.dp))
                    }
                    SheetCloseButton(onDismiss)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    val labelFocus = remember { FocusRequester() }
                    LaunchedEffect(focusLabel) { if (focusLabel) labelFocus.requestFocus() }
                    Field(state.label, { onState(state.copy(label = it)) }, "Name it (Mum's, Side gate parking)", CalmIcons.Edit,
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).focusRequester(labelFocus))
                    Field(state.note, { onState(state.copy(note = it)) }, "Add a note", CalmIcons.Note,
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), singleLine = false)

                    Text("LISTS", style = M.type.eyebrow.copy(letterSpacing = 0.14.em), modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp))
                    PickRow(CalmIcons.Home, c.accent.copy(alpha = 0.16f), c.accentIcon, "Home", homeLine, state.home) {
                        onState(state.toggleHome())
                    }
                    PickRow(CalmIcons.Brief, ListColours.Green.copy(alpha = 0.18f), ListColours.Green, "Work", workLine, state.work) {
                        onState(state.toggleWork())
                    }
                    for (item in lists) {
                        PickRow(item.list.icon.vector, item.list.colour.color, Color.White, item.list.name, countLine(item, open = false), item.list.id in state.lists) {
                            onState(state.toggle(item.list.id))
                        }
                    }
                    val draft = state.draft
                    if (draft == null) {
                        NewListRow { onState(state.startNewList(lists.map { it.list })) }
                    } else {
                        NewListForm(draft, onDraft = { onState(state.editDraft(it)) }, onCreate = { onCreateList(draft) }, onCancel = { onState(state.cancelNewList()) })
                    }
                    Spacer(Modifier.height(12.dp))
                }
                PrimaryButton("Done", onDone, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp), icon = CalmIcons.Check)
            }
        }
    }
}

/** A list (or Home, Work) with its tile, name, count line, and a round tick on the right. */
@Composable
private fun PickRow(icon: ImageVector, fill: Color, tint: Color, name: String, line: String, on: Boolean, onClick: () -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(42.dp).background(fill, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = rowTitle.copy(color = c.ink), maxLines = 1)
            Text(line, style = rowLine.copy(color = c.ink2), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        }
        Tick(on)
    }
}

/** A 24dp round tick: peach with a dark check when on, a hairline ring when off. */
@Composable
private fun Tick(on: Boolean) {
    val c = M.colors
    if (on) {
        Box(Modifier.size(24.dp).background(c.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(CalmIcons.Check, "In this list", tint = c.accentInk, modifier = Modifier.size(16.dp))
        }
    } else {
        Box(Modifier.size(24.dp).border(1.5.dp, c.hairline, CircleShape))
    }
}

/** "+ New list", peach, as on mockup 08's chip. */
@Composable
private fun NewListRow(onClick: () -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(42.dp).border(1.dp, c.accentIcon, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(CalmIcons.Plus, null, tint = c.accentIcon, modifier = Modifier.size(22.dp))
        }
        Text("New list", style = rowTitle.copy(color = c.accentIcon))
    }
}

/**
 * The new list's name, colour (the five list colours) and icon, on a raised panel like mockup 08's open list.
 * [onCreate] makes it; the picker then ticks the place into it. The same form edits a list ([createLabel] "Save").
 * The button is faded until the list has a name.
 */
@Composable
fun NewListForm(
    draft: NewListDraft,
    onDraft: (NewListDraft) -> Unit,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    createLabel: String = "Make list",
    createIcon: ImageVector = CalmIcons.Plus,
    focusName: Boolean = true,
) {
    val c = M.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focusName) focus.requestFocus() }
    Column(
        Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().background(c.surface2, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(42.dp).background(draft.colour.color, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(draft.icon.vector, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Field(draft.name, { onDraft(draft.copy(name = it)) }, "List name", null, Modifier.weight(1f).focusRequester(focus), fill = c.surface)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (colour in ListColour.entries) {
                val on = colour == draft.colour
                Box(
                    Modifier.size(32.dp).then(if (on) Modifier.border(2.dp, c.ink, CircleShape) else Modifier).padding(4.dp)
                        .background(colour.color, CircleShape).clip(CircleShape).clickable { onDraft(draft.copy(colour = colour)) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (icon in NewListDraft.PICKABLE_ICONS) {
                val on = icon == draft.icon
                val shape = RoundedCornerShape(11.dp)
                Box(
                    Modifier.size(38.dp).background(if (on) draft.colour.color else c.surface, shape)
                        .border(1.dp, if (on) draft.colour.color else c.hairline, shape).clip(shape).clickable { onDraft(draft.copy(icon = icon)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon.vector, null, tint = if (on) Color.White else c.ink2, modifier = Modifier.size(20.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton("Cancel", onCancel, Modifier.weight(1f))
            OutlinedButton(
                createLabel, { if (draft.canCreate) onCreate() }, Modifier.weight(1f),
                icon = createIcon, enabled = draft.canCreate,
            )
        }
    }
}

/** A text box in the sheet: surface2, 14dp corners, optional muted icon, placeholder in ink2. */
@Composable
private fun Field(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    fill: Color = M.colors.surface2,
) {
    val c = M.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).background(fill, shape).border(1.dp, c.hairline, shape).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = c.ink2, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 4,
                textStyle = fieldText.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            if (value.isEmpty()) Text(placeholder, style = fieldText.copy(color = c.ink2), maxLines = 1)
        }
    }
}

private val rowTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = (-0.01).em)
private val rowLine = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 15.sp)
private val fieldText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)

@Composable
private fun ListPickerPreview(c: MeridianColors, newList: Boolean) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            val lists = withPlaces(MockupSeed.lists, MockupSeed.places)
            ListPickerSheet(
                title = "Marlowe & Finch",
                lists = lists,
                state = ListPickerState(
                    note = "Miso caramel cookie. Go before 10, it sells out.",
                    lists = setOf(MockupSeed.WANT_TO_GO),
                    draft = if (newList) NewListDraft("Coffee to try", ListColour.TERRACOTTA, ListIcon.CUP) else null,
                ),
                onState = {}, onCreateList = {}, onDone = {}, onDismiss = {},
            )
        }
    }
}

@Preview(name = "Save to a list, dark", widthDp = 412, heightDp = 892)
@Composable
private fun ListPickerDarkPreview() = ListPickerPreview(MeridianNight, newList = false)

@Preview(name = "Save to a new list, light", widthDp = 412, heightDp = 892)
@Composable
private fun ListPickerLightPreview() = ListPickerPreview(MeridianDay, newList = true)
