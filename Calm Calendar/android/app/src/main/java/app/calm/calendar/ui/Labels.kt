package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.calm.calendar.core.Label
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.launch
import java.util.UUID

/** Muted label colours that sit on both Paper and Warm Night (same set as the Mac). */
val LABEL_PALETTE = listOf(
    "#3F6C8C" to "Slate",
    "#8A6A2F" to "Ochre",
    "#4D7A55" to "Moss",
    "#7A5C8C" to "Plum",
    "#9A4F3F" to "Brick",
    "#5E584D" to "Stone",
)

private fun parseHex(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color(0xFF5E584D))

/** A flat colour square with a hairline edge; a heavier ink edge when selected. */
@Composable
private fun Swatch(hex: String, modifier: Modifier = Modifier, selected: Boolean = false, size: Int = 18) {
    val c = Calm.colors
    Box(
        modifier.size(size.dp)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.ink else c.hairline)
            .padding(if (selected) 3.dp else 1.dp)
            .background(parseHex(hex)),
    )
}

/** Settings → Labels: list, add, rename, recolour, delete (with confirmation). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelsSection(repo: Repository, snap: Snapshot) {
    val scope = rememberCoroutineScope()
    val labels = snap.labels.sortedBy { it.name.lowercase() }
    var newName by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) } // label id whose name/colour is open
    var nameText by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun uses(id: String) = snap.events.count { it.isLive() && id in it.labelIds } +
        snap.overrides.count { it.isLive() && it.labelIds?.contains(id) == true }

    fun save(l: Label) = scope.launch {
        if (l.name.isBlank()) { error = "A label needs a name."; return@launch }
        val r = repo.putLabel(l)
        error = r.exceptionOrNull()?.message
    }

    Text("Labels", style = Calm.type.section)
    Text("Labels sync to all your devices. Tap a name to rename or recolour it.", style = Calm.type.small)
    if (labels.isEmpty()) Text("No labels yet.", style = Calm.type.small, modifier = Modifier.padding(vertical = 8.dp))
    for (l in labels) Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch(l.colour, Modifier.padding(end = 12.dp))
            if (editing == l.id) {
                Field(
                    nameText, { nameText = it }, "Name", Modifier.weight(1f),
                    keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                TextAction("Done") {
                    if (nameText.trim() != l.name) save(l.copy(name = nameText.trim()))
                    editing = null
                }
            } else {
                Text(
                    l.name, style = Calm.type.body,
                    modifier = Modifier.weight(1f)
                        .clickable(onClickLabel = "Rename or recolour") { editing = l.id; nameText = l.name; confirming = null }
                        .padding(vertical = 8.dp),
                )
                TextAction("Delete") { confirming = l.id; editing = null }
            }
        }
        if (editing == l.id) {
            FlowRow(Modifier.padding(start = 30.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((hex, name) in LABEL_PALETTE) {
                    Swatch(
                        hex, size = 32, selected = hex.equals(l.colour, ignoreCase = true),
                        modifier = Modifier
                            .semantics { contentDescription = name; selected = hex.equals(l.colour, ignoreCase = true) }
                            .clickable(onClickLabel = "Use $name") { if (!hex.equals(l.colour, ignoreCase = true)) save(l.copy(colour = hex)) },
                    )
                }
            }
        }
        if (confirming == l.id) {
            val n = uses(l.id)
            Column(Modifier.padding(start = 30.dp, bottom = 8.dp)) {
                Text(
                    "Delete “${l.name}”?" + when (n) {
                        0 -> " No events use it."
                        1 -> " It comes off 1 event."
                        else -> " It comes off $n events."
                    },
                    style = Calm.type.line,
                )
                Row {
                    TextAction("Delete", strong = true) {
                        confirming = null
                        scope.launch { error = repo.deleteLabel(l.id).exceptionOrNull()?.message }
                    }
                    TextAction("Keep") { confirming = null }
                }
            }
        }
        Hairline()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(
            newName, { newName = it }, "New label", Modifier.weight(1f),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        TextAction("Add", enabled = newName.isNotBlank()) {
            val used = labels.map { it.colour.uppercase() }.toSet()
            val colour = LABEL_PALETTE.map { it.first }.firstOrNull { it !in used } ?: LABEL_PALETTE[labels.size % LABEL_PALETTE.size].first
            save(Label(UUID.randomUUID().toString(), newName.trim(), colour))
            newName = ""
        }
    }
    error?.let { Text(it, style = Calm.type.small) }
}
