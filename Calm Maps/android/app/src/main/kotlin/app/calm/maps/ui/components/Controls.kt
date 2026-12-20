package app.calm.maps.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M

/*
 * The control styles from `Calm Maps/design/mockups.html` (`.btn-sq`, `.btn-round`, `.pillchip`, `.chip`,
 * `.btn-primary`, `.btn-out`, `.toggle`, `.tile`, `.tag`). Sizes and colours are the mockups'; screens compose these
 * rather than restyling Material components.
 */

/** `--shadow`: the floating controls' drop shadow, in the palette's shadow colour ([app.calm.maps.ui.theme.MeridianColors.shadow]). */
fun Modifier.floatShadow(shape: Shape, color: Color, elevation: Dp = 14.dp): Modifier =
    shadow(elevation, shape, ambientColor = color, spotColor = color)

/** `.btn-sq` (52dp, 17dp corners) or, with [fab], `.btn-sq.fab` (60dp, 20dp corners): the layers and locate buttons. */
@Composable
fun SquareButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fab: Boolean = false,
    tint: Color = M.colors.ink,
) {
    val c = M.colors
    val size = if (fab) 60.dp else 52.dp
    val shape = RoundedCornerShape(if (fab) 20.dp else 17.dp)
    Box(
        modifier.size(size).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .clip(shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(if (fab) 26.dp else 22.dp))
    }
}

/** `.btn-round`: a 44dp circle (profile, close, back). */
@Composable
fun RoundButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    Box(
        modifier.size(44.dp).floatShadow(CircleShape, c.shadow).background(c.surface, CircleShape).border(1.dp, c.hairline, CircleShape)
            .clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = c.ink, modifier = Modifier.size(18.dp))
    }
}

/**
 * `.pillchip`: a floating 36dp pill over the map (Home / Work / Coffee / Fuel, the suburb chip). [sub] is the muted
 * part after the label ("12 min").
 */
@Composable
fun PillChip(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = M.colors.ink2,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    /** A long-press (Home and Work's chips open the place card); [onLongClickLabel] says so to screen readers. */
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val c = M.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.height(36.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).clip(shape)
            .then(
                when {
                    onLongClick != null -> Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel)
                    onClick != null -> Modifier.clickable(onClick = onClick)
                    else -> Modifier
                },
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = iconTint, modifier = Modifier.size(18.dp))
        Text(label, style = M.type.chip, maxLines = 1)
        if (sub != null) Text(sub, style = M.type.chip.copy(color = c.ink2, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

/** How a [Chip] is filled: outlined, `.chip.soft` (surface2) or `.chip.on` (peach, selected). */
enum class ChipStyle { OUTLINED, SOFT, ON }

/** `.chip`: a 34dp chip inside sheets (Avoid tolls, travel modes, filters). */
@Composable
fun Chip(
    label: String,
    modifier: Modifier = Modifier,
    style: ChipStyle = ChipStyle.OUTLINED,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    val (fill, edge, ink) = when (style) {
        ChipStyle.OUTLINED -> Triple(Color.Transparent, c.hairline, c.ink)
        ChipStyle.SOFT -> Triple(c.surface2, c.hairline, c.ink)
        ChipStyle.ON -> Triple(c.accent, c.accent, c.accentInk)
    }
    Row(
        modifier.height(34.dp).background(fill, shape).border(1.dp, edge, shape).clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(15.dp))
        Text(label, style = M.type.chip.copy(fontSize = 13.sp, color = ink), maxLines = 1)
    }
}

/** `.btn-primary`: the one big peach action (Directions, Start), 52dp tall. */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    content: @Composable RowScope.() -> Unit = {},
) {
    val c = M.colors
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier.fillMaxWidth().height(52.dp).background(c.accent, shape).clip(shape).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = c.accentInk, modifier = Modifier.size(22.dp))
        Text(label, style = M.type.button)
        content()
    }
}

/** `.btn-out`: an outlined 44dp button with a peach icon (Save, Share, Call, Web). Faded, and not tappable, when not [enabled]. */
@Composable
fun OutlinedButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    val c = M.colors
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.alpha(if (enabled) 1f else 0.4f).height(44.dp).border(1.dp, c.hairline, shape).clip(shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(label, style = M.type.chip, maxLines = 1)
    }
}

/** `.toggle`: a plain 46×28dp on/off switch (peach when on). */
@Composable
fun Toggle(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = M.colors
    val track = RoundedCornerShape(14.dp)
    Box(
        modifier.size(width = 46.dp, height = 28.dp).background(if (on) c.accent else c.hairline, track).clip(track)
            .clickable(enabled = enabled) { onChange(!on) },
    ) {
        Box(
            Modifier.offset(x = if (on) 21.dp else 3.dp, y = 3.dp).size(22.dp)
                .background(if (on) c.background else c.ink2, CircleShape),
        )
    }
}

/** `.tile`: a 42dp rounded square holding an icon (list rows, layer rows). */
@Composable
fun Tile(icon: ImageVector, modifier: Modifier = Modifier, fill: Color = M.colors.surface2, tint: Color = M.colors.ink) {
    val shape = RoundedCornerShape(13.dp)
    Box(modifier.size(42.dp).background(fill, shape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** `.tag`: a small letter-spaced caps label ("Later", "Unverified"). */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, fill: Color = M.colors.surface2, ink: Color = M.colors.ink2) {
    Box(modifier.height(20.dp).background(fill, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            text.uppercase(),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 10.5.sp, letterSpacing = 0.1.em, color = ink),
        )
    }
}
