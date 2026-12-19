package app.calm.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.calm.notes.core.DateValue
import app.calm.notes.core.Formula
import app.calm.notes.core.PropertyDef
import app.calm.notes.core.Query
import app.calm.notes.core.QueryContext
import app.calm.notes.core.QueryRow
import app.calm.notes.core.SelectOption
import app.calm.notes.core.asDouble
import app.calm.notes.core.asString
import app.calm.notes.core.jsonOf
import app.calm.notes.core.obj
import app.calm.notes.core.plainText
import app.calm.notes.core.richText
import app.calm.notes.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Showing and editing a database row's property values (spec §4) — used by the
* page screen (the chips under the title, a form when expanded), the list and
 * the board. Computed columns (formula, rollup, created/edited time) are shown
 * with the same evaluator the views filter with (core/Query.kt), never edited.
 */

/**
 * How one value looks on a chip or in a list: its text, the option's glyph and
 * colour name, the status group, the property's name, and for dates whether it
 * is past (overdue).
 */
data class ValueLook(
    val text: String,
    val glyph: String? = null,
    val colour: String? = null,
    val statusGroup: String? = null,
    val type: String = "",
    val propName: String = "",
    val overdue: Boolean = false,
)

object PropertyFormat {
    private val COMPUTED = setOf("formula", "rollup", "created_time", "last_edited_time")
    private val DAY = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK)

    fun isComputed(p: PropertyDef) = p.type in COMPUTED

    /** "2026-12-14" → "Mon 14 Dec" (as in the mockups), keeping a time if there is one. */
    fun shortDate(s: String): String = DateValue.parse(s)?.let { d ->
        runCatching { java.time.LocalDate.of(d.year, d.month, d.day).format(DAY) }.getOrDefault(s.take(10)) +
            if (d.hasTime) " %02d:%02d".format(d.hour, d.minute) else ""
    } ?: s

    fun statusGroup(p: PropertyDef, optionId: String): String? =
        p.config.obj("groups").entries.firstOrNull { (_, ids) -> (ids as? JsonArray)?.any { it.asString() == optionId } == true }?.key

    /** The looks of a row's value for `p` (several for multi-select); empty when there is no value. */
    fun looks(p: PropertyDef, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, all: List<PropertyDef> = listOf(p)): List<ValueLook> {
        val raw = page.obj("props")[p.id]
        fun option(id: String?): SelectOption? = p.options.firstOrNull { it.id == id }
        fun look(text: String, glyph: String? = null, colour: String? = null, group: String? = null, overdue: Boolean = false) =
            ValueLook(text, glyph, colour, group, p.type, p.name, overdue)
        return when (p.type) {
            "title" -> emptyList()
            "select", "status" -> option(raw.asString())?.let { listOf(look(it.name, it.glyph, it.colour, if (p.type == "status") statusGroup(p, it.id) else null)) } ?: emptyList()
            "multi_select" -> (raw as? JsonArray)?.mapNotNull { option(it.asString()) }?.map { look(it.name, it.glyph, it.colour) } ?: emptyList()
            "date" -> (raw as? JsonObject)?.str("start")?.let { s ->
                val end = (raw as JsonObject).str("end")
                listOf(look(shortDate(s) + (end?.let { " → " + shortDate(it) } ?: ""), overdue = s.take(10) < ctx.today))
            } ?: emptyList()
            "checkbox" -> if ((raw as? JsonPrimitive)?.booleanOrNull == true) listOf(look("☑ " + p.name)) else emptyList()
            "number" -> raw.asDouble()?.let { listOf(look(formatNumber(it, p.config.str("format")))) } ?: emptyList()
            "relation" -> (raw as? JsonArray)?.mapNotNull { it.asString() }?.map { look("→ " + titleOf(it).ifEmpty { "Untitled" }) } ?: emptyList()
            "text" -> plainText(raw).takeIf { it.isNotEmpty() }?.let { listOf(look(it)) } ?: emptyList()
            "url", "email", "phone" -> raw.asString()?.takeIf { it.isNotEmpty() }?.let { listOf(look(it)) } ?: emptyList()
            else -> {
                val v = runCatching { Query.RowValues(all, QueryRow.from(page), ctx).formulaValue(p) }.getOrNull() ?: return emptyList()
                listOf(look(if (v is DateValue) shortDate(v.toString()) else Formula.display(v)))
            }
        }
    }

    fun formatNumber(n: Double, format: String?): String = when (format) {
        "percent" -> Formula.numberText(n * 100) + "%"
        "aud", "usd" -> "$" + "%,.2f".format(n)
        "integer" -> "%,d".format(Math.round(n))
        else -> Formula.numberText(n)
    }
}

/**
 * The fill of a status pill: peach while doing, green when done, the neutral
 * pill for to do; null for anything that isn't a status (drawn outlined).
 */
@Composable
fun statusFill(look: ValueLook): Color? {
    val c = Calm.colors
    if (look.type != "status") return null
    return when (look.statusGroup) {
        "doing" -> c.accent
        "done" -> Swatch.green
        "todo" -> c.neutralPill
        else -> swatchForName(look.colour) ?: c.neutralPill
    }
}

/** The colour a select value marks a row with (its left bar), or null. */
fun optionColour(look: ValueLook): Color? = if (look.type == "select" || look.type == "multi_select") swatchForName(look.colour) else null

/**
 * One value as Meridian draws it: a status as a filled pill with dark ink; a
 * date as an outlined chip with a calendar ("Due Tue 22 Dec"); a coloured
 * option as an outlined chip with its swatch square; anything else outlined.
 */
@Composable
fun ValueChip(look: ValueLook, modifier: Modifier = Modifier, withName: Boolean = false, height: androidx.compose.ui.unit.Dp = 28.dp) {
    val c = Calm.colors
    val fill = statusFill(look)
    when {
        fill != null -> Pill(look.text, fill, modifier, ink = if (fill == c.neutralPill) c.ink else inkOn(fill), height = height)
        look.type == "date" -> OutlineChip((if (withName) look.propName + " " else "") + look.text, modifier, icon = Ic.CALENDAR, height = height)
        else -> OutlineChip(look.text, modifier, swatch = swatchForName(look.colour)?.takeIf { look.colour != null }, height = height,
            muted = look.type == "multi_select" && look.colour == null)
    }
}

/** The row of chips under a row page's title: the first few values, then "+N" / "Properties" (tap to edit them all). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PropertyChips(props: List<PropertyDef>, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, expanded: Boolean, onToggle: () -> Unit) {
    val looks = props.flatMap { p -> PropertyFormat.looks(p, page, ctx, titleOf, props) }
    val shown = looks.take(4)
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shown.forEach { ValueChip(it, Modifier.clickable(onClickLabel = "Edit properties", onClick = onToggle), withName = true) }
        val more = looks.size - shown.size
        OutlineChip(
            (if (more > 0) "+$more" else if (looks.isEmpty()) "+ Property" else "Properties") + if (expanded) "  ▴" else "  ▾",
            muted = true, height = 28.dp, onClick = onToggle,
        )
    }
}

/** Every property as an editable line (the expanded form at the top of a row page). */
@Composable
fun PropertyForm(props: List<PropertyDef>, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, onSet: (PropertyDef, JsonElement?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        for (p in props) {
            if (p.type == "title") continue
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, style = Calm.type.small, color = Calm.colors.ink2, modifier = Modifier.width(110.dp))
                Column(Modifier.weight(1f)) { PropertyEditor(p, props, page, ctx, titleOf, onSet) }
            }
            Hairline(color = Calm.colors.hairline2)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PropertyEditor(p: PropertyDef, all: List<PropertyDef>, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, onSet: (PropertyDef, JsonElement?) -> Unit) {
    val c = Calm.colors
    val raw = page.obj("props")[p.id]
    when (p.type) {
        "select", "status" -> {
            var open by remember { mutableStateOf(false) }
            val look = PropertyFormat.looks(p, page, ctx, titleOf, all).firstOrNull()
            Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = true }.padding(vertical = 4.dp)) {
                if (look != null) ValueChip(look) else Text("Empty", style = Calm.type.small, color = c.ink3)
            }
            DropdownMenu(open, { open = false }, containerColor = c.surface) {
                p.options.forEach { o ->
                    DropdownMenuItem(text = { Text(o.name, style = Calm.type.ui) }, leadingIcon = { Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(swatchForName(o.colour) ?: c.hairline)) }, onClick = { open = false; onSet(p, JsonPrimitive(o.id)) })
                }
                DropdownMenuItem(text = { Text("Clear", style = Calm.type.ui, color = c.ink2) }, onClick = { open = false; onSet(p, null) })
            }
        }
        "multi_select" -> {
            val chosen = (raw as? JsonArray)?.mapNotNull { it.asString() } ?: emptyList()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                p.options.forEach { o ->
                    val on = o.id in chosen
                    OutlineChip(o.name, swatch = swatchForName(o.colour), selected = on, height = 30.dp, onClick = {
                        val next = if (on) chosen - o.id else chosen + o.id
                        onSet(p, JsonArray(next.map(::JsonPrimitive)))
                    })
                }
            }
        }
        "checkbox" -> {
            val on = (raw as? JsonPrimitive)?.booleanOrNull == true
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = if (on) "Uncheck" else "Check") { onSet(p, JsonPrimitive(!on)) },
                contentAlignment = Alignment.CenterStart) { CheckBox(on) }
        }
        "date" -> {
            val start = (raw as? JsonObject)?.str("start") ?: ""
            EditText(start, "YYYY-MM-DD", KeyboardType.Text) { s ->
                onSet(p, if (s.isBlank()) null else if (DateValue.parse(s.trim()) != null) jsonOf("start" to s.trim(), "end" to (raw as? JsonObject)?.str("end"), "tz" to (raw as? JsonObject)?.str("tz")) else return@EditText)
            }
        }
        "number" -> EditText(raw.asDouble()?.let { Formula.numberText(it) } ?: "", "Empty", KeyboardType.Decimal) { s ->
            onSet(p, if (s.isBlank()) null else s.trim().toDoubleOrNull()?.let { JsonPrimitive(it) } ?: return@EditText)
        }
        "text" -> EditText(plainText(raw), "Empty", KeyboardType.Text) { s -> onSet(p, if (s.isEmpty()) null else richText(s)) }
        "url", "email", "phone" -> EditText(raw.asString() ?: "", "Empty", when (p.type) { "url" -> KeyboardType.Uri; "email" -> KeyboardType.Email; else -> KeyboardType.Phone }) { s ->
            onSet(p, if (s.isBlank()) null else JsonPrimitive(s.trim()))
        }
        else -> {
            // Relations, formulas, rollups and times: shown, edited on the Mac (or computed).
            val looks = PropertyFormat.looks(p, page, ctx, titleOf, all)
            Text(looks.joinToString(", ") { it.text }.ifEmpty { "—" }, style = Calm.type.small, color = c.ink2)
        }
    }
}

/** A field that saves when the keyboard's Done is pressed or focus leaves with a change. */
@Composable
private fun EditText(initial: String, placeholder: String, type: KeyboardType, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Field(
        text, { text = it }, placeholder,
        keyboard = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done),
        actions = KeyboardActions(onDone = { if (text != initial) onSave(text) }),
        modifier = Modifier.background(Color.Transparent).onFocusLost { if (text != initial) onSave(text) },
        minHeight = 40.dp,
    )
}

/** Run `action` when this element loses focus (after having had it). */
fun Modifier.onFocusLost(action: () -> Unit): Modifier = composed {
    var had by remember { mutableStateOf(false) }
    onFocusChanged { state ->
        if (state.isFocused) had = true else if (had) { had = false; action() }
    }
}

/** A Meridian checkbox: a rounded square, peach with a dark tick when checked. */
@Composable
fun CheckBox(on: Boolean, modifier: Modifier = Modifier) {
    val c = Calm.colors
    Box(
        modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (on) c.accent else Color.Transparent)
            .border(2.dp, if (on) c.accent else c.ink3, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) { if (on) Text("✓", style = Calm.type.pill, color = c.accentInk) }
}
