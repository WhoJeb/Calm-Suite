package app.calm.maps.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.UserAlias
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.Hairline
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * Where "Tell me what you meant" is (ADR 0006 decision 4.6). Not in the mockups: built from mockup 02's parts (the
 * `.label` header, `.chip`s, peach links, result rows).
 */
sealed interface TeachStep {
    /** The words being taught, as typed. */
    val term: String

    /** "What did you mean by 'bowlo'?": a kind of place (a chip), or a particular place (search for it). */
    data class Choose(override val term: String) : TeachStep

    /** Searching again for the particular place: tapping a result teaches [term] for it. */
    data class PickPlace(override val term: String) : TeachStep
}

/** The peach link under a list that found nothing useful. */
@Composable
internal fun TeachLink(term: String, onClick: () -> Unit) {
    PeachLink("Didn\u2019t find it? Tell me what you meant by \u2018$term\u2019", CalmIcons.Edit, onClick)
}

/** A `.label` header in the sheet's style. */
@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = M.type.eyebrow.copy(letterSpacing = 0.14.em),
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
    )
}

/** Step one: pick a kind of place, or go and find the particular place. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoosePanel(term: String, onCategory: (String) -> Unit, onParticularPlace: () -> Unit, onCancel: () -> Unit) {
    val kinds = remember { Categories.all.sortedBy { it.displayName } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "What did you mean by \u2018$term\u2019?",
            style = resultTitleStyle(),
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
        )
        Text(
            "Search will remember it, and you can change it in Your words.",
            style = resultLineStyle(),
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp),
        )
        Label("A particular place")
        PeachLink("Search for it, then tap it", CalmIcons.Search, onParticularPlace)
        Label("A kind of place", Modifier.padding(top = 8.dp))
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (kind in kinds) Chip(kind.displayName, onClick = { onCategory(kind.key) })
        }
        PeachLink("Cancel", CalmIcons.Close, onCancel)
        Box(Modifier.padding(bottom = 12.dp))
    }
}

/** Step two's note above the results: tapping one teaches the word. */
@Composable
internal fun PickPlaceNote(term: String, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Tap the place you mean by \u2018$term\u2019",
            style = resultLineStyle().copy(color = M.colors.accent),
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
            Icon(CalmIcons.Close, "Stop teaching", tint = M.colors.ink2, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * "Your words": every word the user taught, what it means, and a way to rename or delete it. [places] are stored
 * places by id, to name the place a word stands for.
 */
@Composable
internal fun YourWordsPanel(
    aliases: List<UserAlias>,
    places: Map<String, Place>,
    onRename: (UserAlias, String) -> Boolean,
    onDelete: (UserAlias) -> Unit,
    onDone: () -> Unit,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Label("Your words")
        if (aliases.isEmpty()) {
            Text(
                "None yet. When a search finds nothing, tell it what you meant and the word shows up here.",
                style = resultLineStyle(),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        for ((i, alias) in aliases.withIndex()) {
            if (i > 0) Hairline(Modifier.padding(start = 20.dp))
            if (editing == alias.term) {
                RenameRow(alias.term, onDone = { text -> if (onRename(alias, text)) editing = null }, onCancel = { editing = null })
            } else {
                WordRow(alias, TeachWords.meaning(alias, places), onEdit = { editing = alias.term }, onDelete = { onDelete(alias) })
            }
        }
        PeachLink("Back to search", CalmIcons.Back, onDone)
        Box(Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun WordRow(alias: UserAlias, meaning: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(alias.term, style = resultTitleStyle(), maxLines = 1)
            Text(meaning, style = resultLineStyle(), maxLines = 1)
        }
        IconAction(CalmIcons.Edit, "Rename \u2018${alias.term}\u2019", onEdit)
        IconAction(CalmIcons.Close, "Delete \u2018${alias.term}\u2019", onDelete)
    }
}

@Composable
private fun RenameRow(term: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    val c = M.colors
    var text by remember { mutableStateOf(term) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.weight(1f).heightIn(min = 46.dp).background(c.surface2, shape).border(1.dp, c.accent, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = resultTitleStyle().copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { onDone(text) }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        IconAction(CalmIcons.Check, "Save the new word", { onDone(text) }, tint = c.accent)
        IconAction(CalmIcons.Close, "Keep the old word", onCancel)
    }
}

@Composable
private fun IconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, tint: androidx.compose.ui.graphics.Color = M.colors.ink2) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(18.dp))
    }
}
