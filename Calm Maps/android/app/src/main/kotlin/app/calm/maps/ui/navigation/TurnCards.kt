package app.calm.maps.ui.navigation

import androidx.compose.foundation.background
import app.calm.maps.ui.theme.CalmShape
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.guidance.GuidanceCards
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.guidance.ThenCardRule
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M

/** The turn card's ink: the mockup's `#0B1420` on peach, in both Meridian palettes; Nitro's dark ink on its orange. */
private val TurnInk: Color @Composable get() = if (M.colors.nitro) M.colors.accentInk else Color(0xFF0B1420)

/**
 * `.turn-then`: dark navy with a peach outline, in both Meridian palettes (the mockup fixes these colours); in Nitro,
 * carbon with the colourway's outline.
 */
private val ThenGround: Color @Composable get() = if (M.colors.nitro) Color(0xFF0E1017) else Color(0xFF16263A)
private val ThenEdge: Color @Composable get() = if (M.colors.nitro) M.colors.accent.copy(alpha = 0.85f) else Color(0xFFFFB99F).copy(alpha = 0.55f)
private val ThenPeach: Color @Composable get() = if (M.colors.nitro) M.colors.accent else Color(0xFFFFB99F)
private val ThenInk: Color @Composable get() = if (M.colors.nitro) M.colors.ink else Color(0xFFF3F0EC)
private val ThenDistance = Color(0xFFC9CED6)
private val AfterGround: Color @Composable get() = if (M.colors.nitro) M.colors.surface.copy(alpha = 0.92f) else Color(0xFF16263A).copy(alpha = 0.92f)
private val AfterInk: Color @Composable get() = if (M.colors.nitro) M.colors.ink2 else Color(0xFF8B96A4)

/**
 * `.turn`: the solid peach Turn card with its lanes, the joined dark Then card under it, and the slim "and then" line,
 * all from `:core`'s [GuidanceCards] (ADR 0007 decisions 6–7). Words come from [GuidanceText], distances from
 * `:core`'s formatter; nothing here decides what to show.
 */
@Composable
fun TurnCards(cards: GuidanceCards, text: GuidanceText, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        // Lanes placed for a chained Then turn (ADR 0007 decision 6), from `:core` like everything else here.
        TurnCard(cards.turn.maneuver, cards.turn.distanceMetres, text, text.lanes(cards))
        cards.then?.turns?.firstOrNull()?.let { then ->
            ThenCard(then.maneuver, then.gapMetres, text, Modifier.padding(top = 5.dp))
        }
        cards.then?.turns?.getOrNull(1)?.let { after ->
            AfterLine(after.maneuver, after.gapMetres, text, Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp))
        }
    }
}

/** `.turn-main`: arrow and distance on the left, "TURN RIGHT ONTO" over the street in 34sp on the right, lanes under. */
@Composable
private fun TurnCard(maneuver: Maneuver, distanceMetres: Double, text: GuidanceText, lanes: List<Lane>) {
    val c = M.colors
    val shape = CalmShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    val words = cardWords(maneuver, text)
    Column(
        Modifier.fillMaxWidth()
            .shadow(28.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
            .background(c.accent, shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = if (lanes.isEmpty()) 16.dp else 0.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(NavigationIcons.arrow(maneuver, 2.8f), null, tint = TurnInk, modifier = Modifier.size(62.dp))
                Text(
                    navDistance(distanceMetres),
                    style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.02).em, color = TurnInk),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                if (words.lead.isNotEmpty()) {
                    Text(
                        words.lead.uppercase(),
                        style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.12.em, color = TurnInk.copy(alpha = 0.62f)),
                    )
                }
                Text(
                    words.main,
                    style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 34.7.sp, letterSpacing = (-0.035).em, color = TurnInk),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (lanes.isNotEmpty()) Lanes(lanes, Modifier.padding(top = 14.dp))
    }
}

/** `.lanes`: a tinted band across the card's foot, one 48dp cell per lane with dashed dividers; unusable lanes at 28%. */
@Composable
private fun Lanes(lanes: List<Lane>, modifier: Modifier) {
    val ink = TurnInk
    // margin: 14px -18px 0 — the band runs to the card's edges.
    Row(
        modifier.bleed(18.dp).background(TurnInk.copy(alpha = 0.10f))
            .padding(top = 8.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        lanes.forEachIndexed { i, lane ->
            val last = i == lanes.lastIndex
            Box(
                Modifier.width(48.dp).height(22.dp).drawBehind {
                    if (!last) {
                        val x = size.width - 1.dp.toPx()
                        drawLine(
                            ink.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, size.height),
                            strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())),
                        )
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                val direction = lane.active ?: lane.directions.firstOrNull()
                Icon(
                    NavigationIcons.lane(direction, if (lane.valid) 2.8f else 2.6f),
                    null,
                    tint = TurnInk,
                    modifier = Modifier.size(22.dp).alpha(if (lane.valid) 1f else 0.28f),
                )
            }
        }
    }
}

/** `.turn-then`: the peach arrow tile, "THEN, RIGHT AFTER" over "Left onto Church St", the gap on the right. */
@Composable
private fun ThenCard(maneuver: Maneuver, gapMetres: Double, text: GuidanceText, modifier: Modifier) {
    val shape = CalmShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
    Row(
        modifier.fillMaxWidth()
            .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
            .background(ThenGround, shape).border(1.5.dp, ThenEdge, shape)
            .padding(start = 14.dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).background(ThenPeach, CalmShape(11.dp)), contentAlignment = Alignment.Center) {
            Icon(NavigationIcons.arrow(maneuver, 2.8f), null, tint = TurnInk, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                if (gapMetres <= ThenCardRule.MIN_GAP_METRES) "THEN, RIGHT AFTER" else "THEN",
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.16.em, color = ThenPeach),
            )
            Text(
                shortWords(maneuver, text),
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, lineHeight = 22.sp, letterSpacing = (-0.015).em, color = ThenInk),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            navDistance(gapMetres),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ThenDistance),
            maxLines = 1,
        )
    }
}

/** `.turn-after`: "and then right onto Simmons St · 250 m", only for a quick run of turns. */
@Composable
private fun AfterLine(maneuver: Maneuver, gapMetres: Double, text: GuidanceText, modifier: Modifier) {
    val shape = CalmShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    Row(
        modifier.fillMaxWidth().background(AfterGround, shape).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(NavigationIcons.arrow(maneuver, 2f), null, tint = AfterInk, modifier = Modifier.size(15.dp))
        Text(
            "and then " + shortWords(maneuver, text).replaceFirstChar { it.lowercaseChar() } + " · " + navDistance(gapMetres),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = AfterInk),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Distances on the cards: `:core`'s result-line steps ("90 m", "2.4 km"), except that nothing left reads "0 m"
 * (the result-line formatter never says under 10 m).
 */
internal fun navDistance(metres: Double): String = if (metres < 5.0) "0 m" else ResultLineFormatter.distance(metres)

/** Chrome draws a 2px dashed border in 6px dashes. */
private val DASH = 6.dp

/** Fills the parent's width plus [each] on both sides, as `margin: 0 -18px` does. */
private fun Modifier.bleed(each: Dp): Modifier = layout { measurable, constraints ->
    val extra = (each * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-each.roundToPx(), 0) }
}

/** The Turn card's two lines: the small lead ("Turn right onto") and the big main line ("King St"). */
internal data class CardWords(val lead: String, val main: String)

/**
 * Splits [GuidanceText.cardText] into the card's two lines: the street (or stop) goes big, the words before it small.
 * A hook turn keeps its whole instruction as the lead.
 */
internal fun cardWords(maneuver: Maneuver, text: GuidanceText): CardWords {
    val words = text.cardText(maneuver)
    if (words == GuidanceText.HOOK_TURN_CARD) return CardWords(words, maneuver.streetName ?: "Hook turn")
    if (maneuver.type == ManeuverType.ARRIVE) {
        return maneuver.stopName?.let { CardWords("Arrive at", it) } ?: CardWords("Arrive at", "Destination")
    }
    val street = maneuver.streetName
    if (street != null && words.endsWith(street)) return CardWords(words.removeSuffix(street).trim(), street)
    return CardWords("", words)
}

/** The Then card's line: "Turn left onto Church St" → "Left onto Church St". */
internal fun shortWords(maneuver: Maneuver, text: GuidanceText): String {
    val words = text.cardText(maneuver)
    return if (words.startsWith("Turn ")) words.removePrefix("Turn ").replaceFirstChar { it.uppercaseChar() } else words
}
