package app.calm.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import app.calm.notes.data.Snapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Small building blocks shared by the screens, drawn the Switchboard way:
 * hairlines instead of shadows, Geist Mono for numbers and marks, inverted ink
 * for "selected", and the signal orange only for what is live.
 */

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = Calm.colors.hairline) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/** UPPERCASE section label (tree: FAVOURITES, PAGES, DATABASES). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) {
        Text(text.uppercase(), style = Calm.type.label, color = Calm.colors.ink2, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Calm.type.monoSmall, color = Calm.colors.ink2)
    }
}

/** A tappable text/glyph, sized for a thumb (48dp). */
@Composable
fun IconText(glyph: String, label: String, modifier: Modifier = Modifier, style: TextStyle = Calm.type.ui, color: Color = Calm.colors.ink2, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(glyph, style = style, color = if (enabled) color else color.copy(alpha = 0.35f)) }
}

/** "● 14:02" / "syncing…" / "offline · 3 waiting" / "local only" — the quiet sync line of the mockup. */
@Composable
fun SyncIndicator(snap: Snapshot, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Calm.colors
    val (dot, text) = when {
        !snap.paired -> c.ink3 to "local only"
        snap.syncing -> c.accent to "syncing…" // a sync in flight is "live": signal orange
        snap.status == "Server not reachable" -> c.ink3 to (if (snap.outboxCount > 0) "offline · ${snap.outboxCount} waiting" else "offline")
        snap.lastSync != null -> c.ink2 to shortTime(snap.lastSync)
        else -> c.ink3 to "not synced"
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Sync now", onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(text, style = Calm.type.mono, color = c.ink2)
    }
}

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
fun shortTime(iso: String): String = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).format(HHMM) }.getOrDefault("")

/** The top bar of the phone mockup: "‹ Calm Notes" on the left, actions on the right. */
@Composable
fun TopBar(back: String?, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null && onBack != null) {
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Back", onClick = onBack).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("‹", style = Calm.type.ui, color = Calm.colors.ink2)
                Spacer(Modifier.width(6.dp))
                Text(back, style = Calm.type.ui, color = Calm.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            }
        } else if (back != null) {
            Text(back, style = Calm.type.ui.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Calm.colors.ink, modifier = Modifier.padding(start = 16.dp))
        }
        Spacer(Modifier.weight(1f))
        actions()
    }
}

/** A property value chip: tinted wash, mono text, an optional glyph (● ■ ▲ ◆ ○ □). */
@Composable
fun Chip(text: String, wash: Color, glyph: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.height(26.dp).clip(RoundedCornerShape(6.dp)).background(wash).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (glyph != null) Text(glyph, style = Calm.type.chip.copy(fontSize = Calm.type.monoSmall.fontSize), color = Calm.colors.ink)
        if (text.isNotEmpty()) Text(text, style = Calm.type.chip, color = Calm.colors.ink, maxLines = 1)
    }
}

/** A plain text field in the Switchboard style (hairline box, Geist). */
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    minHeight: Dp = 44.dp,
) {
    val c = Calm.colors
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = singleLine,
        textStyle = Calm.type.ui.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
        keyboardOptions = keyboard, keyboardActions = actions,
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight).clip(RoundedCornerShape(8.dp)).background(c.surface)
            .border(1.dp, c.hairline, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 11.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = Calm.type.ui, color = c.ink3)
                inner()
            }
        },
    )
}

/** A full-width text action ("Pair this phone"). Strong = inverted ink. */
@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Calm.colors
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
            .background(if (strong) (if (enabled) c.ink else c.ink3) else Color.Transparent)
            .border(1.dp, if (strong) Color.Transparent else c.hairline, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Calm.type.ui, color = if (strong) c.surface else if (enabled) c.ink else c.ink3) }
}

/** One line of a list: leading glyph, title, trailing mono text. */
@Composable
fun ListLine(
    glyph: String?,
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    indent: Dp = 0.dp,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = Calm.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) c.ink else Color.Transparent).clickable(onClick = onClick).padding(start = 12.dp + indent, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        if (glyph != null) Text(glyph, style = Calm.type.mono, color = if (selected) c.surface else c.ink2, modifier = Modifier.width(24.dp))
        Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (selected) c.surface else if (title.isEmpty()) c.ink3 else c.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Calm.type.mono, color = if (selected) c.surface else c.ink2)
    }
}
