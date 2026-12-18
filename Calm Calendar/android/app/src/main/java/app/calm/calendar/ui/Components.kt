package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = M.colors.hairline) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** Letter-spaced caps label. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = M.colors.ink2) =
    Text(text.uppercase(), style = M.type.eyebrow.copy(color = color), modifier = modifier, maxLines = 1)

@Composable
fun OneLine(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

/** A 48dp touch target around an icon. */
@Composable
fun IconBtn(icon: Ic, description: String, modifier: Modifier = Modifier, tint: Color = M.colors.ink, size: Dp = 24.dp, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, tint, size = size) }
}

/** The peach primary button ("Save", "Done"). */
@Composable
fun PeachButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = M.colors
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) c.accent else c.accent.copy(alpha = 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = M.type.button.copy(color = c.accentInk, fontWeight = FontWeight.Bold)) }
}

/** A quiet outlined button ("More options", "Settings"). */
@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, icon: Ic? = null, enabled: Boolean = true, color: Color = M.colors.ink, onClick: () -> Unit) {
    val c = M.colors
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, c.hairline, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, color, size = 20.dp); Spacer(Modifier.width(10.dp)) }
        Text(text, style = M.type.button.copy(color = if (enabled) color else c.ink2))
    }
}

/** A text action in peach ("Add reminder", "Undo"). */
@Composable
fun TextLink(text: String, modifier: Modifier = Modifier, color: Color = M.colors.accentText, onClick: () -> Unit) {
    Text(
        text, style = M.type.button.copy(color = color),
        modifier = modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

/** A rounded chip with an outline ("Sat 19 Dec · 03:00 – 04:00", "● Personal"). */
@Composable
fun Chip(modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.heightIn(min = 40.dp).clip(shape)
            .background(if (selected) c.accent else c.background, shape)
            .border(1.dp, if (selected) c.accent else c.hairline, shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun Dot(colour: Color, size: Dp = 12.dp, modifier: Modifier = Modifier) =
    Box(modifier.size(size).background(colour, CircleShape))

@Composable
fun MSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, description: String? = null) {
    val c = M.colors
    Switch(
        checked = checked, onCheckedChange = onChange, modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = c.background, checkedTrackColor = c.accent, checkedBorderColor = c.accent,
            uncheckedThumbColor = c.ink2, uncheckedTrackColor = c.background, uncheckedBorderColor = c.hairline,
        ),
    )
}

@Composable
fun RadioDot(selected: Boolean) {
    val c = M.colors
    Box(
        Modifier.size(22.dp).border(2.dp, if (selected) c.accent else c.ink2, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (selected) Box(Modifier.size(11.dp).background(c.accent, CircleShape)) }
}

/** A text field drawn plainly (no underline), with a placeholder. */
@Composable
fun PlainField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = M.type.body,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
) {
    val c = M.colors
    BasicTextField(
        value = value, onValueChange = onChange, textStyle = style, singleLine = singleLine, minLines = minLines,
        cursorBrush = SolidColor(c.accent), keyboardOptions = keyboard, keyboardActions = actions, modifier = modifier,
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = c.ink2))
                inner()
            }
        },
    )
}

/** Meridian's boxed field ("Add location", "Add notes"): a raised rounded box with an icon. */
@Composable
fun BoxField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    icon: Ic,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    val c = M.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        Icon(icon, c.ink2)
        Spacer(Modifier.width(16.dp))
        PlainField(value, onChange, placeholder, Modifier.weight(1f), singleLine = singleLine, minLines = minLines, keyboard = keyboard)
    }
}

/** An event row with its calendar's colour bar (agenda, day lists, search). */
@Composable
fun BarRow(title: String, subtitle: String, colour: Color, modifier: Modifier = Modifier, faded: Boolean = false, onClick: () -> Unit) {
    val c = M.colors
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 18.dp, end = 20.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(44.dp).clip(RoundedCornerShape(2.dp)).background(if (faded) colour.copy(alpha = 0.55f) else colour))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            OneLine(title, M.type.rowTitle.copy(color = if (faded) c.ink2 else c.ink))
            if (subtitle.isNotEmpty()) OneLine(subtitle, M.type.small.copy(fontSize = 15.sp))
        }
    }
}

/** A settings-style row: title with an optional value line under it, and an optional trailing part. */
@Composable
fun SettingRow(
    title: String,
    value: String? = null,
    modifier: Modifier = Modifier,
    icon: Ic? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = M.colors
    Row(
        modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, c.ink); Spacer(Modifier.width(18.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = M.type.body.copy(fontSize = 17.sp))
            if (!value.isNullOrEmpty()) Text(value, style = M.type.small.copy(fontSize = 15.sp), modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
    }
}

/** A dialog on Meridian's raised surface. */
@Composable
fun MDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    buttons: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    scroll: Boolean = true,
    content: @Composable () -> Unit,
) {
    val c = M.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 28.dp).widthIn(max = 420.dp).fillMaxWidth()
                .clip(RoundedCornerShape(26.dp)).background(c.surface).padding(vertical = 20.dp),
        ) {
            if (title != null) Text(title, style = M.type.sheet.copy(fontSize = 21.sp), modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
            Column(
                Modifier.weight(1f, fill = false).let { if (scroll) it.verticalScroll(rememberScrollState()) else it },
            ) { content() }
            if (buttons != null) Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) { buttons() }
        }
    }
}

/** A list of choices with a radio dot; picking one closes the dialog. */
@Composable
fun <T> ChoiceDialog(title: String, options: List<T>, selected: T?, label: (T) -> String, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    MDialog(onDismiss, title, buttons = { TextLink("Cancel", color = M.colors.ink, onClick = onDismiss) }) {
        for (o in options) {
            Row(
                Modifier.fillMaxWidth().clickable { onPick(o) }.padding(horizontal = 24.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioDot(o == selected)
                Spacer(Modifier.width(18.dp))
                Text(label(o), style = M.type.body)
            }
        }
    }
}

/** "This event / This and following / All events" for a repeating event. */
@Composable
fun ScopeDialog(delete: Boolean, allowThis: Boolean = true, onDismiss: () -> Unit, onPick: (app.calm.calendar.core.Scope) -> Unit) {
    val c = M.colors
    MDialog(
        onDismiss, if (delete) "Delete recurring event" else "Change recurring event",
        buttons = { TextLink("Cancel", color = c.ink, onClick = onDismiss) },
    ) {
        val options = buildList {
            if (allowThis) add(app.calm.calendar.core.Scope.THIS to "This event")
            add(app.calm.calendar.core.Scope.FOLLOWING to "This and following events")
            add(app.calm.calendar.core.Scope.ALL to "All events")
        }
        if (!allowThis) Text(
            "A new repeat applies to this and following events, or to all of them.",
            style = M.type.small, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
        )
        for ((s, label) in options) Row(
            Modifier.fillMaxWidth().clickable { onPick(s) }.padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Text(label, style = M.type.body.copy(color = if (delete && s == app.calm.calendar.core.Scope.ALL) c.danger else c.ink)) }
    }
}

/** A top bar for full-screen pages: back or close, a title, an optional action on the right. */
@Composable
fun TopBar(title: String, onBack: () -> Unit, close: Boolean = false, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 6.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(if (close) Ic.CLOSE else Ic.BACK, if (close) "Close" else "Back", onClick = onBack)
        Spacer(Modifier.width(12.dp))
        Text(title, style = M.type.screen, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) action()
    }
}

val NoPadding = PaddingValues(0.dp)
