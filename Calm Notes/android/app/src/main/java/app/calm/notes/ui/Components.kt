package app.calm.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calm.notes.data.Snapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Small Meridian building blocks shared by the screens: hairlines, the
 * letter-spaced eyebrow over a 900 title, outlined pill chips, swatch-filled
 * status pills, peach for the primary action and the active tab, and bottom
 * sheets with a grab handle.
 */

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = Calm.colors.hairline) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/** Letter-spaced caps label ("SAT 19 DEC", "WORK · CALM NOTES"). */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = Calm.colors.ink2, style: TextStyle = Calm.type.eyebrow) =
    Text(text.uppercase(), style = style, color = color, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A section's eyebrow in a list (RECENT, DATABASES, PAGES), with an optional count. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Eyebrow(text, style = Calm.type.label, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Calm.type.monoSmall, color = Calm.colors.ink2)
    }
}

/** A 48dp touch target around an icon. */
@Composable
fun IconBtn(icon: Ic, description: String, modifier: Modifier = Modifier, tint: Color = Calm.colors.ink, size: Dp = 24.dp, filled: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, if (enabled) tint else tint.copy(alpha = 0.35f), size = size, filled = filled) }
}

/** A tappable glyph, sized for a thumb (48dp). */
@Composable
fun IconText(glyph: String, label: String, modifier: Modifier = Modifier, style: TextStyle = Calm.type.ui, color: Color = Calm.colors.ink2, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(glyph, style = style, color = if (enabled) color else color.copy(alpha = 0.35f)) }
}

/** The sync state as a dot and a few words: teal "14:02" when synced, peach while syncing. Tap to sync now. */
@Composable
fun SyncIndicator(snap: Snapshot, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Calm.colors
    val (dot, text) = when {
        !snap.paired -> c.ink3 to "Local only"
        snap.syncing -> c.accent to "Syncing…"
        snap.status == "Server not reachable" -> c.ink3 to (if (snap.outboxCount > 0) "Offline · ${snap.outboxCount} waiting" else "Offline")
        snap.lastSync != null -> c.now to "Synced ${shortTime(snap.lastSync)}"
        else -> c.ink3 to "Not synced"
    }
    Row(
        modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Sync now", onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(text, style = Calm.type.monoSmall, color = c.ink2)
    }
}

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
fun shortTime(iso: String): String = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).format(HHMM) }.getOrDefault("")

/**
 * The top row of a pushed screen: a back chevron on the left (`back` is what it
 * goes back to, read out to TalkBack), actions on the right.
 */
@Composable
fun TopBar(back: String?, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconBtn(Ic.BACK, "Back" + (back?.let { " to $it" } ?: ""), onClick = onBack)
        Spacer(Modifier.weight(1f))
        actions()
    }
}

/** A screen's heading: the eyebrow over the big 900 title, actions on the right. */
@Composable
fun ScreenHeader(eyebrow: String?, title: String, modifier: Modifier = Modifier, titleStyle: TextStyle = Calm.type.display, actions: @Composable RowScope.() -> Unit = {}) {
    val c = Calm.colors
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            if (eyebrow != null) Eyebrow(eyebrow)
            Text(title.ifEmpty { "Untitled" }, style = titleStyle, color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

/** A filled pill (a status, a coloured option): swatch fill, dark ink. */
@Composable
fun Pill(text: String, fill: Color, modifier: Modifier = Modifier, ink: Color = inkOn(fill), height: Dp = 26.dp) {
    Box(modifier.height(height).clip(RoundedCornerShape(7.dp)).background(fill).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Calm.type.pill, color = ink, maxLines = 1)
    }
}

/**
 * An outlined pill chip ("Due Tue 22 Dec", "■ Calm Notes", "+ Property"): an
 * optional small swatch square or icon before the text. `selected` tints it
 * the way the active view is tinted.
 */
@Composable
fun OutlineChip(
    text: String,
    modifier: Modifier = Modifier,
    swatch: Color? = null,
    icon: Ic? = null,
    selected: Boolean = false,
    muted: Boolean = false,
    height: Dp = 30.dp,
    onClick: (() -> Unit)? = null,
) {
    val c = Calm.colors
    val shape = RoundedCornerShape(50)
    Row(
        modifier.height(height).clip(shape)
            .background(if (selected) c.segmentActive else Color.Transparent, shape)
            .border(1.dp, if (selected) c.segmentActive else c.hairline, shape)
            .let { if (onClick != null) it.clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected } else it }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (swatch != null) Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(swatch))
        if (icon != null) Icon(icon, if (muted) c.ink2 else c.ink, size = 15.dp)
        Text(text, style = Calm.type.chip, color = when { selected -> c.accentText; muted -> c.ink2; else -> c.ink }, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** The 36dp rounded tile with a small coloured square, at the start of a list row. */
@Composable
fun SquareTile(colour: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Calm.colors.surface), contentAlignment = Alignment.Center) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(colour))
    }
}

/** A text field: a raised rounded box with a hairline edge, peach caret. */
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    minHeight: Dp = 46.dp,
) {
    val c = Calm.colors
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = singleLine,
        textStyle = Calm.type.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
        keyboardOptions = keyboard, keyboardActions = actions,
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight).clip(RoundedCornerShape(12.dp)).background(c.surface)
            .border(1.dp, c.hairline, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = Calm.type.body, color = c.ink2)
                inner()
            }
        },
    )
}

/** A button ("Pair this phone"). Strong = the peach primary; otherwise outlined. */
@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Calm.colors
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (strong) (if (enabled) c.accent else c.accent.copy(alpha = 0.4f)) else Color.Transparent)
            .border(1.dp, if (strong) Color.Transparent else c.hairline, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Calm.type.ui.copy(fontWeight = if (strong) FontWeight.Bold else FontWeight.SemiBold),
            color = if (strong) c.accentInk else if (enabled) c.ink else c.ink3)
    }
}

/**
 * One line of a list (home, Trash, capture targets): the colour tile, a
 * semibold title with an optional muted line under it, a muted note on the right.
 */
@Composable
fun ListLine(
    colour: Color?,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    selected: Boolean = false,
    divider: Boolean = true,
    onClick: () -> Unit,
) {
    val c = Calm.colors
    Column(modifier.fillMaxWidth().background(if (selected) c.segmentActive else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (colour != null) { SquareTile(colour); Spacer(Modifier.width(14.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Calm.type.small, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
            }
            if (trailing != null) Text(trailing, style = Calm.type.mono, color = c.ink2, modifier = Modifier.padding(start = 10.dp))
        }
        if (divider) Hairline(color = c.hairline2)
    }
}

/** The peach rounded-square "+" in the bottom right. */
@Composable
fun Fab(description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Calm.colors
    Box(
        modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(c.accent).clickable(onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(Ic.PLUS, c.accentInk, size = 24.dp) }
}

@Composable
fun SheetHandle() {
    Box(Modifier.padding(top = 12.dp, bottom = 10.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Calm.colors.ink2.copy(alpha = 0.6f)))
}

/** One choice in a bottom sheet. */
data class SheetItem(val label: String, val danger: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

/** A bottom sheet of choices (with a grab handle and an eyebrow title). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String?, items: List<SheetItem>, onDismiss: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null) {
    val c = Calm.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.surface, dragHandle = { SheetHandle() }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            if (title != null) Eyebrow(title, style = Calm.type.label, modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 6.dp))
            content?.invoke(this)
            for (it in items) {
                Text(
                    it.label, style = Calm.type.body.copy(fontWeight = FontWeight.Medium),
                    color = when { !it.enabled -> c.ink3; it.danger -> c.danger; else -> c.ink },
                    modifier = Modifier.fillMaxWidth().clickable(enabled = it.enabled) { onDismiss(); it.onClick() }.heightIn(min = 52.dp)
                        .padding(horizontal = 24.dp, vertical = 15.dp),
                )
            }
        }
    }
}
