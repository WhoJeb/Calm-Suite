package app.calm.maps.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Emphasis
import app.calm.maps.core.search.Segment
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors

/** `.res .t1`: 15.5sp bold, tight. */
@Composable
internal fun resultTitleStyle() = TextStyle(
    fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 19.sp,
    letterSpacing = (-0.01).em, color = M.colors.ink,
)

/** `.res .t2`: 13sp muted. */
@Composable
internal fun resultLineStyle() = TextStyle(
    fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 16.sp, color = M.colors.ink2,
)

/**
 * `.res` from mockup 02: a 42dp tile, the result lines, and the ↖ arrow that copies the result into the box.
 * Every word comes from `ResultLineFormatter`; this only draws it.
 */
@Composable
internal fun ResultRow(row: SearchRow, onOpen: () -> Unit, onFill: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    val look = tileLook(row.place, row.result.nearestListed != null, c)
    Row(
        modifier.fillMaxWidth().clickable(enabled = !row.hint, onClick = onOpen).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tile(look.icon, fill = look.fill, tint = look.tint)
        Column(Modifier.weight(1f)) {
            Text(row.lines.line1, style = resultTitleStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            SegmentLine(row.lines.line2, resultLineStyle(), Modifier.padding(top = 2.dp))
            if (row.lines.line3.isNotEmpty()) SegmentLine(row.lines.line3, resultLineStyle(), Modifier.padding(top = 2.dp))
        }
        // 18dp like the mockup; Compose widens the touch target to the minimum on its own.
        if (!row.hint) Icon(
            CalmIcons.FillQuery, contentDescription = "Copy into search", tint = c.ink2,
            modifier = Modifier.size(18.dp).clickable(interactionSource = null, indication = ripple(bounded = false, radius = 20.dp), onClick = onFill),
        )
    }
}

/**
 * One result line. The segments `:core` marks as cuttable (the address) come first and take an ellipsis when the
 * row is too narrow; the rest (distance and direction) always shows (ADR 0006 decision 6).
 */
@Composable
internal fun SegmentLine(segments: List<Segment>, style: TextStyle, modifier: Modifier = Modifier) {
    if (segments.isEmpty()) return
    val c = M.colors
    val cut = segments.takeWhile { it.canTruncate }
    val keep = segments.drop(cut.size)
    Row(modifier) {
        if (cut.isNotEmpty()) {
            Text(
                annotated(cut, c), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (keep.isNotEmpty()) Text(annotated(keep, c), style = style, maxLines = 1, softWrap = false)
    }
}

/** Bold parts in ink at 600 (`.t2 b`), open-now in teal at 600, the rest in the line's own colour. */
internal fun annotated(segments: List<Segment>, c: MeridianColors): AnnotatedString = buildAnnotatedString {
    for (s in segments) when (s.emphasis) {
        Emphasis.NONE -> append(s.text)
        Emphasis.BOLD -> withStyle(SpanStyle(color = c.ink, fontWeight = FontWeight.SemiBold)) { append(s.text) }
        Emphasis.OPEN_NOW -> withStyle(SpanStyle(color = c.teal, fontWeight = FontWeight.SemiBold)) { append(s.text) }
    }
}

internal data class TileLook(val icon: ImageVector, val fill: Color, val tint: Color)

/**
 * The row's tile: addresses get the plain pin tile; places get their category's icon on an 18% wash of a list
 * colour (mockup 02's cafe: terracotta cup on `rgba(207,106,80,.18)`). The mockup only draws the cafe; the other
 * groups' colours are picked from the same swatches.
 */
internal fun tileLook(place: Place, closestHouse: Boolean, c: MeridianColors): TileLook {
    val plain = TileLook(CalmIcons.Pin, c.surface2, c.ink)
    if (closestHouse || !place.isNamedPlace) return when (place.label) {
        SavedPlacesRepository.HOME_LABEL -> plain.copy(icon = CalmIcons.Home)
        SavedPlacesRepository.WORK_LABEL -> plain.copy(icon = CalmIcons.Brief)
        else -> plain
    }
    val (icon, colour) = when (place.category?.let { Categories[it]?.group }) {
        "eat_drink" -> CalmIcons.Cup to ListColours.Terracotta
        "transport" -> CalmIcons.Fuel to ListColours.Blue
        "shop" -> CalmIcons.Basket to ListColours.Violet
        "health" -> CalmIcons.Plus to ListColours.Rose
        "leisure", "stay" -> CalmIcons.Star to ListColours.Green
        else -> return plain
    }
    return TileLook(icon, colour.copy(alpha = 0.18f), colour)
}
