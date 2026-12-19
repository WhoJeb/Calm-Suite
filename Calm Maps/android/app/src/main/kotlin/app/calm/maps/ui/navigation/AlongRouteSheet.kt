package app.calm.maps.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.trip.AlongRouteLines
import app.calm.maps.core.trip.AlongRoutePlace
import app.calm.maps.data.alongroute.AlongRouteOutcome
import app.calm.maps.data.search.OnlineStatus
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.SheetHandle
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M

/** One quick chip of search along the route: the word it searches for (through the Australian vocabulary). */
internal data class AlongRouteChip(val label: String, val query: String, val icon: ImageVector)

internal val ALONG_ROUTE_CHIPS: List<AlongRouteChip> = listOf(
    AlongRouteChip("Servo", "servo", CalmIcons.Fuel),
    AlongRouteChip("Toilets", "toilets", NavigationIcons.Toilets),
    AlongRouteChip("Coffee", "coffee", CalmIcons.Cup),
    AlongRouteChip("Food", "food", NavigationIcons.Food),
)

/** What the along-the-route sheet shows. */
internal data class AlongRouteUi(
    val text: String = "",
    val searching: Boolean = false,
    val outcome: AlongRouteOutcome? = null,
    /** The place being added as a stop, while the new route comes. */
    val adding: Place? = null,
    val error: String? = null,
)

/** The quiet line under the results: what's happening, or why there's nothing; null when the list says it all. */
internal fun alongRouteStatus(ui: AlongRouteUi): String? {
    ui.error?.let { return it }
    ui.adding?.let { return "Adding ${AlongRouteLines.title(it)} as a stop…" }
    val outcome = ui.outcome
    if (ui.text.isBlank()) return "Pick one, or type what you need"
    if (outcome == null || outcome.text != ui.text.trim()) return if (ui.searching) "Looking along the route…" else null
    return when {
        outcome.results.isEmpty() && ui.searching -> "Looking along the route…"
        outcome.results.isEmpty() && outcome.online == OnlineStatus.UNAVAILABLE -> "Nothing downloaded ahead, and no signal to look online"
        outcome.results.isEmpty() -> "Nothing near the road ahead"
        outcome.online == OnlineStatus.UNAVAILABLE -> "No signal: downloaded places only"
        else -> null
    }
}

/**
 * The compact sheet the navigation screen's search button opens: quick chips (Servo, Toilets, Coffee, Food), a box to
 * type in, and what's along the road ahead, each "Shell Coburg · 2.1 km ahead · +3 min". Tapping one adds it as a stop
 * on the way. Built from mockup parts (`.sheet`, `.chip`, `.searchbar`, `.res`); the mockups don't draw this sheet.
 */
@Composable
internal fun AlongRouteSheet(
    ui: AlongRouteUi,
    onText: (String) -> Unit,
    onChip: (AlongRouteChip) -> Unit,
    onPick: (AlongRoutePlace) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = M.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    Column(
        modifier.fillMaxWidth()
            .shadow(28.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
            .background(c.surface, shape).border(1.dp, c.hairline, shape)
            .navigationBarsPadding().imePadding()
            .padding(bottom = 12.dp),
    ) {
        SheetHandle(Modifier.align(Alignment.CenterHorizontally))
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("ALONG THE ROUTE", style = M.type.eyebrow, modifier = Modifier.weight(1f))
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(CalmIcons.Close, "Close", tint = c.ink2, modifier = Modifier.size(20.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (chip in ALONG_ROUTE_CHIPS) {
                val on = ui.text.trim().equals(chip.query, ignoreCase = true)
                Chip(chip.label, style = if (on) ChipStyle.ON else ChipStyle.OUTLINED, icon = chip.icon, onClick = {
                    keyboard?.hide()
                    onChip(chip)
                })
            }
        }
        AlongRouteBox(ui.text, onText, onSearch = { keyboard?.hide() }, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp))

        val results = ui.outcome?.takeIf { it.text == ui.text.trim() }?.results.orEmpty()
        if (results.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(top = 6.dp)) {
                items(results, key = { "${it.place.point.lat},${it.place.point.lng},${it.place.name}" }) { result ->
                    AlongRouteRow(result, enabled = ui.adding == null, onClick = { onPick(result) })
                }
            }
        }
        alongRouteStatus(ui)?.let {
            Text(it, style = M.type.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
        }
    }
}

/** `.searchbar` inside a sheet (as on mockup 02): a 52dp pill on the ground colour, peach edge, search icon. */
@Composable
private fun AlongRouteBox(text: String, onText: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier.fillMaxWidth().height(52.dp).background(c.background, shape).border(1.dp, c.accent, shape).padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(CalmIcons.Search, null, tint = c.accentIcon, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = text,
                onValueChange = onText,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth(),
            )
            if (text.isEmpty()) Text("Servo, toilets, a brand…", style = M.type.search, maxLines = 1)
        }
        if (text.isNotEmpty()) {
            Box(Modifier.size(40.dp).clip(CircleShape).clickable { onText("") }, contentAlignment = Alignment.Center) {
                Icon(CalmIcons.Close, "Clear", tint = c.ink2, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** `.res`: the category tile, "Shell Coburg" over "2.1 km ahead · +3 min" (the minutes in teal), and a + to add. */
@Composable
private fun AlongRouteRow(result: AlongRoutePlace, enabled: Boolean, onClick: () -> Unit) {
    val c = M.colors
    val (icon, colour) = tileFor(result.place)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tile(icon, fill = colour?.copy(alpha = 0.18f) ?: c.surface2, tint = colour ?: c.ink)
        Column(Modifier.weight(1f)) {
            Text(
                AlongRouteLines.title(result.place),
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 19.sp, letterSpacing = (-0.01).em, color = c.ink),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val detail = AlongRouteLines.detail(result)
            val minutes = detail.lastIndexOf(" · ")
            Text(
                buildAnnotatedString {
                    if (minutes < 0) append(detail) else {
                        append(detail.substring(0, minutes + 3))
                        withStyle(SpanStyle(color = c.teal, fontWeight = FontWeight.SemiBold)) { append(detail.substring(minutes + 3)) }
                    }
                },
                style = TextStyle(fontFamily = Inter.text, fontSize = 13.sp, lineHeight = 16.sp, color = c.ink2),
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(CalmIcons.Plus, "Add as a stop", tint = c.accentIcon, modifier = Modifier.size(20.dp))
    }
}

/** The tile's icon and colour by category group, in the same swatches as search results. */
private fun tileFor(place: Place): Pair<ImageVector, Color?> = when {
    place.category == "toilets" -> NavigationIcons.Toilets to ListColours.Blue
    place.category == "restaurant" || place.category == "fast_food" -> NavigationIcons.Food to ListColours.Terracotta
    else -> when (place.category?.let { Categories[it]?.group }) {
        "eat_drink" -> CalmIcons.Cup to ListColours.Terracotta
        "transport" -> CalmIcons.Fuel to ListColours.Blue
        "shop" -> CalmIcons.Basket to ListColours.Violet
        else -> CalmIcons.Pin to null
    }
}
