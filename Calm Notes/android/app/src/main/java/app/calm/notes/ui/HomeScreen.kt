package app.calm.notes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.calm.notes.core.TreeNode
import app.calm.notes.core.bool
import app.calm.notes.core.id
import app.calm.notes.core.str
import app.calm.notes.data.Snapshot
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a long press on a tree line can do. */
sealed interface TreeAction {
    data class NewSubpage(val parent: String) : TreeAction
    data class Favourite(val page: String) : TreeAction
    data class Trash(val page: String) : TreeAction
}

/** The bottom bar's places. Today opens today's note on top (it isn't a tab of its own). */
enum class HomeTab(val label: String, val icon: Ic) {
    HOME("Home", Ic.HOME), PAGES("Pages", Ic.PAGE), DATABASES("Databases", Ic.DATABASE), TODAY("Today", Ic.TODAY)
}

/** A page's colour mark: a stable Meridian swatch from its id (pages carry no colour of their own). */
fun pageColour(page: JsonObject): Color = swatchForId(page.id)

private val EYEBROW_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.UK)

/** "14:02" today, "Yesterday", "Thu" this week, else "12 Dec". */
fun whenEdited(iso: String?, today: LocalDate = LocalDate.now()): String {
    val t = iso?.let { runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()) }.getOrNull() } ?: return ""
    val days = ChronoUnit.DAYS.between(t.toLocalDate(), today)
    return when {
        days <= 0L -> shortTime(iso)
        days == 1L -> "Yesterday"
        days < 7L -> t.format(WEEKDAY)
        else -> t.format(SHORT_DAY)
    }
}

/**
 * The app's home (the Mac's sidebar, as phone screens): a bottom bar between
 * Home (favourites, recent pages, databases), Pages (the whole tree), Databases,
 * and Today (opens today's note). The peach "+" makes a page or a database.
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
    tab: HomeTab = HomeTab.HOME,
    onTab: (HomeTab) -> Unit = {},
) {
    val c = Calm.colors
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var plusMenu by remember { mutableStateOf(false) }
    val favourites = snap.sidebar.favourites.map { it.id }.toSet()

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item {
                    Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        SyncIndicator(snap, onClick = onSync)
                    }
                }
                when (tab) {
                    HomeTab.PAGES -> {
                        item { Header("Calm Notes", "Pages", onSearch, onSettings) }
                        if (snap.sidebar.tree.isEmpty() && snap.loaded) item { Empty("No pages yet. Tap + to write one.") }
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
                        addNodes(snap.sidebar.tree)
                    }
                    HomeTab.DATABASES -> {
                        item { Header("${snap.sidebar.databases.size} database${if (snap.sidebar.databases.size == 1) "" else "s"}", "Databases", onSearch, onSettings) }
                        if (snap.sidebar.databases.isEmpty() && snap.loaded) item { Empty("No databases yet. Tap + to make one.") }
                        databaseLines(snap, onOpen)
                    }
                    else -> {
                        item { Header(LocalDate.now().format(EYEBROW_DAY), "Notes", onSearch, onSettings) }
                        item { FavouriteChips(snap, onToday, onOpen) }
                        val recent = recentPages(snap.sidebar.tree)
                        if (recent.isNotEmpty()) {
                            item { SectionLabel("Recent") }
                            recent.forEachIndexed { i, (page, path) ->
                                item(key = "rec-" + page.id) {
                                    ListLine(pageColour(page), page.str("title") ?: "", subtitle = path, trailing = whenEdited(page.str("updated_at")),
                                        divider = i < recent.lastIndex, onClick = { onOpen(page) })
                                }
                            }
                        } else if (snap.sidebar.tree.isEmpty() && snap.loaded) {
                            item { Empty("No pages yet. Tap + to write one.") }
                        }
                        if (snap.sidebar.databases.isNotEmpty()) {
                            item { SectionLabel("Databases") }
                            databaseLines(snap, onOpen)
                        }
                    }
                }
                item { Spacer(Modifier.height(96.dp)) }
            }
            BottomNav(tab) { t -> if (t == HomeTab.TODAY) onToday() else onTab(t) }
        }
        Fab("New page or database", Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 96.dp)) { plusMenu = true }
        if (plusMenu) ActionSheet("New", listOf(SheetItem("Page") { onNewPage() }, SheetItem("Database") { onNewDatabase() }), onDismiss = { plusMenu = false })
    }
}

private fun LazyListScope.databaseLines(snap: Snapshot, onOpen: (JsonObject) -> Unit) {
    val dbs = snap.sidebar.databases
    dbs.forEachIndexed { i, d ->
        item(key = "db-" + d.id) {
            val n = snap.sidebar.rowCounts[d.id] ?: 0
            ListLine(pageColour(d), d.str("title") ?: "", subtitle = "$n row${if (n == 1) "" else "s"}", trailing = n.toString(),
                divider = i < dbs.lastIndex, onClick = { onOpen(d) })
        }
    }
}

/** The last few pages edited, with the path above each ("Work · Calm Notes"). */
private fun recentPages(tree: List<TreeNode>, max: Int = 5): List<Pair<JsonObject, String>> {
    val out = LinkedHashMap<String, Pair<JsonObject, String>>()
    fun walk(nodes: List<TreeNode>, path: List<String>) {
        for (n in nodes) {
            if (!n.page.bool("is_database") && n.page.id !in out) out[n.page.id] = n.page to path.joinToString(" · ")
            walk(n.children, path + (n.page.str("title")?.ifEmpty { "Untitled" } ?: "Untitled"))
        }
    }
    walk(tree, emptyList())
    return out.values.sortedByDescending { it.first.str("updated_at") ?: "" }.take(max)
}

@Composable
private fun Header(eyebrow: String, title: String, onSearch: () -> Unit, onSettings: () -> Unit) {
    ScreenHeader(eyebrow, title) {
        IconBtn(Ic.SEARCH, "Search", onClick = onSearch)
        IconBtn(Ic.TUNE, "Settings", onClick = onSettings)
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, style = Calm.type.small, color = Calm.colors.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
}

/** Today and the favourites as outlined chips with their colour squares. */
@Composable
private fun FavouriteChips(snap: Snapshot, onToday: () -> Unit, onOpen: (JsonObject) -> Unit) {
    val c = Calm.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineChip("Today", swatch = c.accent, height = 34.dp, onClick = onToday)
        snap.sidebar.favourites.forEach { p ->
            val count = if (p.bool("is_database")) snap.sidebar.rowCounts[p.id] else null
            OutlineChip(listOfNotNull(p.str("title")?.ifEmpty { "Untitled" } ?: "Untitled", count?.toString()).joinToString(" "),
                swatch = pageColour(p), height = 34.dp, onClick = { onOpen(p) })
        }
    }
}

/** The bottom bar: Home / Pages / Databases / Today, the active one in peach. */
@Composable
fun BottomNav(tab: HomeTab, onTab: (HomeTab) -> Unit) {
    val c = Calm.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
            for (t in HomeTab.entries) {
                val on = t == tab
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab, onClickLabel = t.label) { onTab(t) }.semantics { selected = on }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, if (on) c.accent else c.ink2, size = 24.dp, filled = on)
                    Spacer(Modifier.height(5.dp))
                    Text(t.label, style = Calm.type.nav, color = if (on) c.accentText else c.ink2)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeLine(n: TreeNode, open: Boolean, favourite: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onAction: (TreeAction) -> Unit) {
    val c = Calm.colors
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "Page actions")
            .padding(start = (18 * n.depth).dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The disclosure triangle has its own 40dp target so it doesn't open the page.
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = n.children.isNotEmpty(), onClickLabel = if (open) "Collapse" else "Expand", onClick = onToggle),
            contentAlignment = Alignment.Center) {
            if (n.children.isNotEmpty()) Text(if (open) "▾" else "▸", style = Calm.type.monoSmall, color = c.ink2)
            else Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(pageColour(n.page)))
        }
        Spacer(Modifier.width(4.dp))
        val title = n.page.str("title") ?: ""
        Text(title.ifEmpty { "Untitled" }, style = Calm.type.ui.copy(fontSize = Calm.type.row.fontSize), color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (n.page.bool("ada_unreviewed")) Text("a", style = Calm.type.monoSmall.copy(fontWeight = FontWeight.Bold), color = c.ink2,
            modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(4.dp)).background(c.surface).padding(horizontal = 5.dp, vertical = 1.dp))
        if (n.children.isNotEmpty()) Text(n.children.size.toString(), style = Calm.type.mono, color = c.ink2, modifier = Modifier.padding(start = 8.dp))
    }
    if (menu) ActionSheet(
        n.page.str("title")?.ifEmpty { "Untitled" } ?: "Untitled",
        listOf(
            SheetItem("New subpage") { onAction(TreeAction.NewSubpage(n.page.id)) },
            SheetItem(if (favourite) "Remove from favourites" else "Add to favourites") { onAction(TreeAction.Favourite(n.page.id)) },
            SheetItem("Move to Trash", danger = true) { onAction(TreeAction.Trash(n.page.id)) },
        ),
        onDismiss = { menu = false },
    )
}
