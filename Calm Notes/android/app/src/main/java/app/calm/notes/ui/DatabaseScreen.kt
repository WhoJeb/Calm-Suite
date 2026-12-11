package app.calm.notes.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.calm.notes.core.DatabaseData
import app.calm.notes.core.Group
import app.calm.notes.core.PropertyDef
import app.calm.notes.core.QueryContext
import app.calm.notes.core.Views
import app.calm.notes.core.id
import app.calm.notes.core.jsonOf
import app.calm.notes.core.obj
import app.calm.notes.core.parseObject
import app.calm.notes.core.str
import app.calm.notes.data.Repository
import app.calm.notes.data.Snapshot
import app.calm.notes.editor.APP_ORIGIN
import app.calm.notes.editor.NotesWebViews
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A database ready to show: its data, the selected view, that view's rows (filtered and sorted). */
data class DatabaseInfo(val db: DatabaseData, val viewIndex: Int, val rows: List<JsonObject>, val ctx: QueryContext) {
    val view: JsonObject? get() = db.views.getOrNull(viewIndex)
    val config: JsonObject get() = view?.obj("config") ?: JsonObject(emptyMap())
    val type: String get() = view?.str("type") ?: "table"
}

suspend fun loadDatabaseInfo(repo: Repository, id: String, viewIndex: Int): DatabaseInfo? {
    val db = repo.database(id) ?: return null
    val index = viewIndex.coerceIn(0, maxOf(0, db.views.size - 1))
    val config = db.views.getOrNull(index)?.obj("config") ?: JsonObject(emptyMap())
    return DatabaseInfo(db, index, repo.viewRows(db, config), repo.notes.queryContext())
}

/**
 * A database (spec §13 Android): its saved views as tabs; a table or list as a
 * list of rows, a board one column at a time (swipe between columns), and the
 * calendar / timeline drawn by the editor package's components in a WebView.
 */
@Composable
fun DatabaseScreen(
    repo: Repository,
    snap: Snapshot,
    info: DatabaseInfo,
    dark: Boolean,
    onBack: () -> Unit,
    onOpenRow: (String) -> Unit,
    onSelectView: (Int) -> Unit,
    onSync: () -> Unit,
    onReload: () -> Unit,
) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    val db = info.db
    val titleOf: (String) -> String = { id -> info.ctx.titleOf(id) }

    Column(Modifier.fillMaxSize().background(c.background)) {
        TopBar(back = "Calm Notes", onBack = onBack) {
            SyncIndicator(snap, onClick = onSync)
            IconText("+", "New row") { scope.launch { repo.createRow(db.page.id, "").getOrNull()?.let(onOpenRow) } }
        }
        Text(
            listOfNotNull(db.page.str("icon"), db.page.str("title")?.ifEmpty { "Untitled" } ?: "Untitled").joinToString("  "),
            style = Calm.type.pageTitle, color = c.ink, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
        )
        // View tabs: inverted ink marks the open one.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            db.views.forEachIndexed { i, v ->
                val on = i == info.viewIndex
                Text(
                    "${viewGlyph(v.str("type"))} ${v.str("name") ?: "View"}", style = Calm.type.chip,
                    color = if (on) c.surface else c.ink2,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) c.ink else Color.Transparent)
                        .clickable { onSelectView(i) }.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            Text("${info.rows.size} rows", style = Calm.type.monoSmall, color = c.ink3, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        Hairline()
        when (info.type) {
            "board" -> BoardView(info, titleOf, onOpenRow,
                onMove = { row, prop, key -> scope.launch { repo.setProperty(row, prop.id, Views.valueForGroup(prop, key)); onReload() } },
                onNew = { prop, key -> scope.launch {
                    val v = Views.valueForGroup(prop, key)
                    repo.createRow(db.page.id, "", if (v != null) mapOf(prop.id to v) else emptyMap()).getOrNull()?.let(onOpenRow)
                } })
            "calendar", "timeline" -> WebDatabaseView(repo, info, dark, onOpenRow, onReload)
            else -> RowList(info, titleOf, onOpenRow)
        }
    }
}

private fun viewGlyph(type: String?) = when (type) {
    "board" -> "▥"; "calendar" -> "▦"; "timeline" -> "▤"; "gallery" -> "▣"; "list" -> "☰"; else -> "▤"
}

/** Table and list views: one line per row with its first values as chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RowList(info: DatabaseInfo, titleOf: (String) -> String, onOpenRow: (String) -> Unit) {
    val c = Calm.colors
    val visible = info.config["visible"].let { v -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } }
    val props = info.db.properties.filter { it.type != "title" && (visible == null || it.id in visible) }
    if (info.rows.isEmpty()) {
        Text("No rows in this view.", style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(20.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(info.rows, key = { it.id }) { row ->
            Column(Modifier.fillMaxWidth().clickable { onOpenRow(row.id) }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                val title = row.str("title") ?: ""
                Text(listOfNotNull(row.str("icon"), title.ifEmpty { "Untitled" }).joinToString("  "), style = Calm.type.row,
                    color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val looks = props.flatMap { p -> PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties) }.take(4)
                if (looks.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        looks.forEach { Chip(it.text, washFor(it), it.glyph) }
                    }
                }
            }
            Hairline(color = c.hairline2)
        }
    }
}

/**
 * A board on a phone: ONE column fills the screen, swipe sideways for the next
 * (a row of column names on top shows where you are and jumps there). Long-press
 * a card to move it to another column.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BoardView(
    info: DatabaseInfo,
    titleOf: (String) -> String,
    onOpenRow: (String) -> Unit,
    onMove: (String, PropertyDef, String) -> Unit,
    onNew: (PropertyDef, String) -> Unit,
) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    val prop = Views.boardProperty(info.db.properties, info.config)
    if (prop == null) {
        Text("A board needs a select or status property to make its columns. Add one on the Mac.", style = Calm.type.small,
            color = c.ink2, modifier = Modifier.padding(20.dp))
        return
    }
    val groups = Views.groupRows(info.rows, prop)
    val pager = rememberPagerState { groups.size }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(c.band).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            groups.forEachIndexed { i, g ->
                val on = i == pager.currentPage
                Text("${g.option?.glyph ?: "○"} ${g.label} ${g.rows.size}", style = Calm.type.chip, color = if (on) c.surface else c.ink2,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) c.ink else Color.Transparent)
                        .clickable { scope.launch { pager.animateScrollToPage(i) } }.padding(horizontal = 10.dp, vertical = 7.dp))
            }
        }
        Hairline()
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            BoardColumn(groups[page], groups, prop, info, titleOf, onOpenRow, onMove, onNew)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun BoardColumn(
    g: Group, all: List<Group>, prop: PropertyDef, info: DatabaseInfo, titleOf: (String) -> String,
    onOpenRow: (String) -> Unit, onMove: (String, PropertyDef, String) -> Unit, onNew: (PropertyDef, String) -> Unit,
) {
    val c = Calm.colors
    val others = info.db.properties.filter { it.type != "title" && it.id != prop.id }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        item { Spacer(Modifier.height(10.dp)) }
        items(g.rows, key = { it.id }) { row ->
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.padding(bottom = 8.dp)) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c.surface).border(1.dp, c.hairline, RoundedCornerShape(8.dp))
                        .combinedClickable(onClick = { onOpenRow(row.id) }, onLongClick = { menu = true }, onLongClickLabel = "Move to column")
                        .padding(12.dp),
                ) {
                    val title = row.str("title") ?: ""
                    Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (title.isEmpty()) c.ink3 else c.ink)
                    val looks = others.flatMap { p -> PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties) }.take(3)
                    if (looks.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            looks.forEach { Chip(it.text, washFor(it), it.glyph) }
                        }
                    }
                }
                DropdownMenu(menu, { menu = false }, containerColor = c.surface) {
                    all.filter { it.key != g.key }.forEach { target ->
                        DropdownMenuItem(text = { Text("→ ${target.label}", style = Calm.type.ui) }, onClick = { menu = false; onMove(row.id, prop, target.key) })
                    }
                }
            }
        }
        item {
            Text("+ New", style = Calm.type.mono, color = c.ink2, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp)).clickable { onNew(prop, g.key) }.padding(vertical = 14.dp, horizontal = 4.dp))
        }
    }
}

/**
 * Calendar and timeline views, drawn by the editor package's own components
 * (window.calmViews) in a WebView — the same code as on the Mac, so drags,
 * spans and "+N more" behave identically. See assets/editor/views.html.
 */
@SuppressLint("JavascriptInterface")
@Composable
fun WebDatabaseView(repo: Repository, info: DatabaseInfo, dark: Boolean, onOpenRow: (String) -> Unit, onReload: () -> Unit) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(info)
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    val bg = c.surface.toArgb()
    val theme = if (dark) "dark" else "light"

    fun show() {
        val i = current
        val props = i.db.properties
        val message = if (i.type == "calendar") jsonOf(
            "type" to "show", "kind" to "calendar", "theme" to theme, "today" to i.ctx.today,
            "items" to JsonArray(Views.calendarItems(i.rows, props, i.config).map { it.toJson() }),
        ) else jsonOf(
            "type" to "show", "kind" to "timeline", "theme" to theme, "today" to i.ctx.today, "scale" to (i.config.str("timeline_scale") ?: "week"),
            "items" to JsonArray(Views.timelineItems(i.rows, props, i.config).map { it.toJson() }),
        )
        web?.evaluateJavascript("window.calmViewHost && window.calmViewHost.receive(${NotesWebViews.jsString(message.toString())})", null)
    }

    val bridge = remember {
        object {
            val main = Handler(Looper.getMainLooper())

            @JavascriptInterface
            fun post(json: String) {
                val m = runCatching { parseObject(json) }.getOrNull() ?: return
                main.post {
                    val i = current
                    when (m.str("type")) {
                        "viewsReady" -> { ready = true; show() }
                        "open" -> m.str("id")?.let(onOpenRow)
                        "move", "change" -> {
                            val row = i.db.rows.firstOrNull { it.id == m.str("id") } ?: return@post
                            val start = m.str("start") ?: return@post
                            val config = if (i.type == "calendar") JsonObject(i.config + ("end_property" to kotlinx.serialization.json.JsonNull)) else i.config
                            scope.launch { repo.setProperties(row.id, Views.dateValues(row, i.db.properties, config, start, m.str("end"))); onReload() }
                        }
                        "create" -> {
                            val dp = Views.dateProperty(i.db.properties, i.config) ?: return@post
                            val day = m.str("day") ?: return@post
                            scope.launch {
                                repo.createRow(i.db.page.id, "", mapOf(dp.id to jsonOf("start" to day, "end" to null, "tz" to null))).getOrNull()?.let(onOpenRow)
                            }
                        }
                        "scale" -> i.view?.let { v ->
                            scope.launch { repo.setViewConfig(v.id, JsonObject(i.config + ("timeline_scale" to JsonPrimitive(m.str("scale") ?: "week")))); onReload() }
                        }
                    }
                }
            }
        }
    }

    if (Views.dateProperty(info.db.properties, info.config) == null && info.type == "calendar") {
        Text("A calendar needs a date property. Add one on the Mac.", style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(20.dp))
        return
    }
    if (LocalInspectionMode.current) return
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).also { w ->
                w.setBackgroundColor(bg)
                NotesWebViews.configure(w, NotesWebViews.assetLoader(ctx, repo))
                w.addJavascriptInterface(bridge, "CalmBridge")
                w.loadUrl("$APP_ORIGIN/assets/editor/views.html")
                web = w
            }
        },
        update = { if (ready) show() },
    )
    DisposableEffect(Unit) { onDispose { web?.destroy() } }
}
