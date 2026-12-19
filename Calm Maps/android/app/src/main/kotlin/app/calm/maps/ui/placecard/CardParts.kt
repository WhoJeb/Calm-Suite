package app.calm.maps.ui.placecard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.search.ScreenIcons
import app.calm.maps.ui.theme.M

/*
 * Small controls screens 03 and 04 share that `ui/components/Controls.kt` draws slightly differently. Each says
 * what differs; TODO(merge): fold them into Controls.kt as parameters (icon size, height, side padding).
 */

/**
 * `.btn-round` with `--shadow` and the 22dp back arrow (mockups 03 and 04). Controls' `RoundButton` draws its
 * icon at 18dp, which is right for the profile button but not for back.
 */
@Composable
internal fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    Box(
        modifier.size(44.dp).floatShadow(CircleShape, c.shadow).background(c.surface, CircleShape).border(1.dp, c.hairline, CircleShape)
            .clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(ScreenIcons.Back, "Back", tint = c.ink, modifier = Modifier.size(22.dp))
    }
}

/** The 36dp close button in a sheet's top-right corner: surface2, no border, no shadow, 18dp cross. */
@Composable
internal fun SheetCloseButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    Box(
        modifier.size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(ScreenIcons.Close, "Close", tint = c.ink, modifier = Modifier.size(18.dp))
    }
}

/**
 * `.btn-out` for a row of equal buttons: Controls' `OutlinedButton` pads 12dp a side, which leaves "Share" no room
 * in mockup 03's four-across grid; the CSS has no side padding. [height] 48 with a 24dp corner is mockup 04's.
 */
@Composable
internal fun OutlinedAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 44.dp) {
    val c = M.colors
    val shape = RoundedCornerShape(height / 2)
    Row(
        modifier.height(height).border(1.dp, c.hairline, shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(label, style = M.type.chip, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Mockup 04's smaller `.btn-primary` (48dp, 18dp icon) beside two outlined buttons; Controls' `PrimaryButton` is
 * fixed at 52dp with a 22dp icon and fills the width.
 */
@Composable
internal fun SmallPrimaryAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier.height(48.dp).background(c.accent, shape).clip(shape).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = c.accentInk, modifier = Modifier.size(18.dp))
        Text(label, style = M.type.button, maxLines = 1)
    }
}
