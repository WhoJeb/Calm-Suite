package app.calm.notes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.calm.notes.core.TreeNode
import app.calm.notes.core.bool
import app.calm.notes.core.id
import app.calm.notes.core.str
import app.calm.notes.data.Snapshot
import kotlinx.serialization.json.JsonObject

/** What a long press on a tree line can do. */
sealed interface TreeAction {
    data class NewSubpage(val parent: String) : TreeAction
    data class Favourite(val page: String) : TreeAction
    data class Trash(val page: String) : TreeAction
}

/** A page's mark in lists: its icon, else ⌗ for a database, ¶ for a page. */
fun pageGlyph(page: JsonObject): String = page.str("icon")?.takeIf { it.isNotBlank() } ?: if (page.bool("is_database")) "⌗" else "¶"

/**
 * The home screen = the Mac's tree pane, as a screen of its own (ui-concepts,
 * Mobile: "the three panes become three screens you move between with the back
 * gesture"). Today's note, favourites, the page tree and the databases.
 * Which tree nodes are open is remembered on this phone only (spec §2: not synced).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    snap: Snapshot,
    onOpen: (JsonObject) -> Unit,
    onToday: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSync: () -> Unit,
    onNewPage: () -> Unit,
    onNewDatabase: () -> Unit,
    onAction: (TreeAction) -> Unit,
) {
    val c = Calm.colors
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var plusMenu by remember { mutableStateOf(false) }
    val favourites = snap.sidebar.favourites.map { it.id }.toSet()

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(back = "Calm Notes", onBack = null) {
                SyncIndicator(snap, onClick = onSync)
                IconText("⌕", "Search", onClick = onSearch, style = Calm.type.ui.copy(fontSize = Calm.type.heading.fontSize))
                IconText("⚙", "Settings", onClick = onSettings)
            }
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    ListLine("◇", "Today", trailing = java.time.LocalDate.now().let { "%02d-%02d".format(it.monthValue, it.dayOfMonth) }, onClick = onToday)
                }
                if (snap.sidebar.favourites.isNotEmpty()) {
                    item { SectionLabel("Favourites") }
                    snap.sidebar.favourites.forEach { p -> item(key = "fav-" + p.id) { ListLine(pageGlyph(p), p.str("title") ?: "", onClick = { onOpen(p) }) } }
                }
                item { SectionLabel("Pages") }
                fun addNodes(nodes: List<TreeNode>) {
                    for (n in nodes) {
                        item(key = "pl-" + n.placementId) {
                            TreeLine(n, n.placementId in expanded, n.page.id in favourites,
                                onToggle = { expanded = if (n.placementId in expanded) expanded - n.placementId else expanded + n.placementId },
                                onOpen = { onOpen(n.page) }, onAction = onAction)
                        }
                        if (n.placementId in expanded) addNodes(n.children)
                    }
                }
                if (snap.sidebar.tree.isEmpty() && snap.loaded) {
                    item { Text("No pages yet. Tap + to write one.", style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                }
                addNodes(snap.sidebar.tree)
                if (snap.sidebar.databases.isNotEmpty()) {
                    item { SectionLabel("Databases") }
                    snap.sidebar.databases.forEach { d ->
                        item(key = "db-" + d.id) {
                            ListLine(pageGlyph(d), d.str("title") ?: "", trailing = (snap.sidebar.rowCounts[d.id] ?: 0).toString(), onClick = { onOpen(d) })
                        }
                    }
                }
                item { Spacer(Modifier.height(96.dp)) }
            }
        }
        // "+" at the bottom right: a flat ink-edged square, like Calendar's quick add.
        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.ink2, RoundedCornerShape(14.dp))
                    .clickable(onClickLabel = "New") { plusMenu = true },
                contentAlignment = Alignment.Center,
            ) { Text("+", style = Calm.type.pageTitle, color = c.ink) }
            DropdownMenu(expanded = plusMenu, onDismissRequest = { plusMenu = false }, containerColor = c.surface) {
                DropdownMenuItem(text = { Text("New page", style = Calm.type.ui) }, onClick = { plusMenu = false; onNewPage() })
                DropdownMenuItem(text = { Text("New database", style = Calm.type.ui) }, onClick = { plusMenu = false; onNewDatabase() })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeLine(n: TreeNode, open: Boolean, favourite: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onAction: (TreeAction) -> Unit) {
    val c = Calm.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp))
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "Page actions")
                .padding(start = (4 + 18 * n.depth).dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The disclosure triangle has its own 40dp target so it doesn't open the page.
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = n.children.isNotEmpty(), onClickLabel = if (open) "Collapse" else "Expand", onClick = onToggle),
                contentAlignment = Alignment.Center) {
                Text(if (n.children.isEmpty()) "" else if (open) "▾" else "▸", style = Calm.type.monoSmall, color = c.ink3)
            }
            Text(pageGlyph(n.page), style = Calm.type.mono, color = c.ink2, modifier = Modifier.width(24.dp))
            val title = n.page.str("title") ?: ""
            Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (n.page.bool("ada_unreviewed")) Text("a", style = Calm.type.monoSmall, color = c.ink2,
                modifier = Modifier.border(1.dp, c.hairline, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
            if (n.children.isNotEmpty()) Text(n.children.size.toString(), style = Calm.type.mono, color = c.ink2, modifier = Modifier.padding(start = 8.dp))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
            DropdownMenuItem(text = { Text("New subpage", style = Calm.type.ui) }, onClick = { menu = false; onAction(TreeAction.NewSubpage(n.page.id)) })
            DropdownMenuItem(text = { Text(if (favourite) "Remove from favourites" else "Add to favourites", style = Calm.type.ui) },
                onClick = { menu = false; onAction(TreeAction.Favourite(n.page.id)) })
            DropdownMenuItem(text = { Text("Move to Trash", style = Calm.type.ui, color = c.accentStrong) }, onClick = { menu = false; onAction(TreeAction.Trash(n.page.id)) })
        }
    }
}
