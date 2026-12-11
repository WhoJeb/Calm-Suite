package app.calm.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
 * page screen (the chips under the top bar, a form when expanded), the list and
 * the board. Computed columns (formula, rollup, created/edited time) are shown
 * with the same evaluator the views filter with (core/Query.kt), never edited.
 */

/** How one value looks on a chip or in a list: text, a glyph, and a wash. */
data class ValueLook(val text: String, val glyph: String? = null, val colour: String? = null, val statusGroup: String? = null)

object PropertyFormat {
    private val COMPUTED = setOf("formula", "rollup", "created_time", "last_edited_time")

    fun isComputed(p: PropertyDef) = p.type in COMPUTED

    /** "2026-12-14" → "12-14" (the mockup's short dates), keeping a time if there is one. */
    fun shortDate(s: String): String = DateValue.parse(s)?.let { d ->
        "%02d-%02d".format(d.month, d.day) + if (d.hasTime) " %02d:%02d".format(d.hour, d.minute) else ""
    } ?: s

    fun statusGroup(p: PropertyDef, optionId: String): String? =
        p.config.obj("groups").entries.firstOrNull { (_, ids) -> (ids as? JsonArray)?.any { it.asString() == optionId } == true }?.key

    /** The looks of a row's value for `p` (several for multi-select); empty when there is no value. */
    fun looks(p: PropertyDef, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, all: List<PropertyDef> = listOf(p)): List<ValueLook> {
        val raw = page.obj("props")[p.id]
        fun option(id: String?): SelectOption? = p.options.firstOrNull { it.id == id }
        return when (p.type) {
            "title" -> emptyList()
            "select", "status" -> option(raw.asString())?.let { listOf(ValueLook(it.name, it.glyph, it.colour, if (p.type == "status") statusGroup(p, it.id) else null)) } ?: emptyList()
            "multi_select" -> (raw as? JsonArray)?.mapNotNull { option(it.asString()) }?.map { ValueLook(it.name, it.glyph, it.colour) } ?: emptyList()
            "date" -> (raw as? JsonObject)?.str("start")?.let { s ->
                val end = (raw as JsonObject).str("end")
                listOf(ValueLook(shortDate(s) + (end?.let { " → " + shortDate(it) } ?: ""), colour = "blue"))
            } ?: emptyList()
            "checkbox" -> if ((raw as? JsonPrimitive)?.booleanOrNull == true) listOf(ValueLook("☑ " + p.name)) else emptyList()
            "number" -> raw.asDouble()?.let { listOf(ValueLook(formatNumber(it, p.config.str("format")))) } ?: emptyList()
            "relation" -> (raw as? JsonArray)?.mapNotNull { it.asString() }?.map { ValueLook("→ " + titleOf(it).ifEmpty { "Untitled" }) } ?: emptyList()
            "text" -> plainText(raw).takeIf { it.isNotEmpty() }?.let { listOf(ValueLook(it)) } ?: emptyList()
            "url", "email", "phone" -> raw.asString()?.takeIf { it.isNotEmpty() }?.let { listOf(ValueLook(it)) } ?: emptyList()
            else -> {
                val v = runCatching { Query.RowValues(all, QueryRow.from(page), ctx).formulaValue(p) }.getOrNull() ?: return emptyList()
                listOf(ValueLook(if (v is DateValue) shortDate(v.toString()) else Formula.display(v)))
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

@Composable
fun washFor(look: ValueLook): Color {
    val c = Calm.colors
    return when (look.statusGroup) {
        "doing" -> c.washDoing
        "done" -> c.washDone
        "todo" -> c.washTodo
        else -> if (look.colour == "blue") c.washBlue else tintWash(look.colour, c)
    }
}

/** The one-line summary under the top bar: the first few values, then "+N ▾" (tap to expand). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PropertyChips(props: List<PropertyDef>, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, expanded: Boolean, onToggle: () -> Unit) {
    val looks = props.flatMap { p -> PropertyFormat.looks(p, page, ctx, titleOf, props) }
    val shown = looks.take(3)
    FlowRow(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "Hide properties" else "Show properties", onClick = onToggle)
            .padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shown.forEach { Chip(it.text, washFor(it), it.glyph) }
        val more = looks.size - shown.size
        Text(
            (if (more > 0) "+$more " else if (looks.isEmpty()) "properties " else "") + if (expanded) "▴" else "▾",
            style = Calm.type.monoSmall, color = Calm.colors.ink3, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 2.dp),
        )
    }
}

/** Every property as an editable line (the expanded form at the top of a row page). */
@Composable
fun PropertyForm(props: List<PropertyDef>, page: JsonObject, ctx: QueryContext, titleOf: (String) -> String, onSet: (PropertyDef, JsonElement?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        for (p in props) {
            if (p.type == "title") continue
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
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
                if (look != null) Chip(look.text, washFor(look), look.glyph) else Text("Empty", style = Calm.type.small, color = c.ink3)
            }
            DropdownMenu(open, { open = false }, containerColor = c.surface) {
                p.options.forEach { o ->
                    DropdownMenuItem(text = { Text(listOfNotNull(o.glyph, o.name).joinToString(" "), style = Calm.type.ui) }, onClick = { open = false; onSet(p, JsonPrimitive(o.id)) })
                }
                DropdownMenuItem(text = { Text("Clear", style = Calm.type.ui, color = c.ink2) }, onClick = { open = false; onSet(p, null) })
            }
        }
        "multi_select" -> {
            val chosen = (raw as? JsonArray)?.mapNotNull { it.asString() } ?: emptyList()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                p.options.forEach { o ->
                    val on = o.id in chosen
                    Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                        val next = if (on) chosen - o.id else chosen + o.id
                        onSet(p, JsonArray(next.map(::JsonPrimitive)))
                    }) { Chip(o.name, if (on) tintWash(o.colour, c) else Color.Transparent, if (on) o.glyph ?: "●" else "○") }
                }
            }
        }
        "checkbox" -> {
            val on = (raw as? JsonPrimitive)?.booleanOrNull == true
            Text(if (on) "☑" else "☐", style = Calm.type.heading, color = c.ink, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSet(p, JsonPrimitive(!on)) }.padding(8.dp))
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
            Text(looks.joinToString(", ") { it.text }.ifEmpty { "—" }, style = Calm.type.mono, color = c.ink2)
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
