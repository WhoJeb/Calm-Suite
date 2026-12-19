package app.calm.notes.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
 * A database (spec §13 Android): the eyebrow "DATABASE · 12 ROWS" over its
 * title, its saved views as pill chips (the open one tinted), then a table or
 * list as rows with a colour bar, a board as its columns one under the other
 * (eyebrow + count, cards with a colour bar), and the calendar / timeline drawn
 * by the editor package's components in a WebView. The peach "+" adds a row.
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

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(back = "Calm Notes", onBack = onBack) { SyncIndicator(snap, onClick = onSync) }
            ScreenHeader("Database · ${info.rows.size} row${if (info.rows.size == 1) "" else "s"}", db.page.str("title") ?: "", Modifier.padding(top = 0.dp))
            // The saved views: outlined pills, the open one tinted peach.
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                db.views.forEachIndexed { i, v ->
                    OutlineChip(v.str("name") ?: "View", selected = i == info.viewIndex, height = 34.dp, onClick = { onSelectView(i) })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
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
        Fab("New row", Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            scope.launch { repo.createRow(db.page.id, "").getOrNull()?.let(onOpenRow) }
        }
    }
}

/** A row's colour (its left bar): its first coloured select option, else its database's colour. */
@Composable
fun rowColour(row: JsonObject, info: DatabaseInfo, titleOf: (String) -> String): Color {
    for (p in info.db.properties) {
        if (p.type != "select") continue
        val look = PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties).firstOrNull() ?: continue
        optionColour(look)?.let { return it }
    }
    return swatchForId(info.db.page.id)
}

/**
 * A row's second line: its other values, the date first. A past date on a row
 * that isn't done reads "Overdue · Sat 12 Dec", in rose.
 */
@Composable
private fun rowSubtitle(looks: List<ValueLook>, done: Boolean): AnnotatedString {
    val c = Calm.colors
    val date = looks.firstOrNull { it.type == "date" }
    val rest = looks.filter { it !== date && it.type != "status" }.take(2).map { it.text }
    val overdue = date?.overdue == true && !done
    return buildAnnotatedString {
        if (date != null) {
            if (overdue) withStyle(SpanStyle(color = c.danger)) { append("Overdue · ${date.text}") } else append(date.text)
        }
        rest.forEach { if (length > 0) append(" · "); append(it) }
    }
}

/** Is the row in its status's "done" group? */
private fun isDone(row: JsonObject, info: DatabaseInfo, titleOf: (String) -> String): Boolean =
    info.db.properties.filter { it.type == "status" }.any { p ->
        PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties).any { it.statusGroup == "done" }
    }

/** Table and list views: one row per line, a colour bar, the title, its status pill and other values. */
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
        item { Hairline() }
        items(info.rows, key = { it.id }) { row ->
            val looks = props.flatMap { p -> PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties) }
            val status = looks.firstOrNull { it.type == "status" }
            val sub = rowSubtitle(looks, isDone(row, info, titleOf))
            Row(Modifier.fillMaxWidth().clickable { onOpenRow(row.id) }.height(IntrinsicSize.Min).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(rowColour(row, info, titleOf)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val title = row.str("title") ?: ""
                    Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (title.isEmpty()) c.ink3 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sub.isNotEmpty()) Text(sub, style = Calm.type.small, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp))
                }
                if (status != null) { Spacer(Modifier.width(10.dp)); ValueChip(status, height = 24.dp) }
            }
            Hairline(color = c.hairline2)
        }
        item { Spacer(Modifier.height(96.dp)) }
    }
}

/**
 * A board on a phone: its columns one under the other, each an eyebrow with a
 * count over its cards (colour bar, title, the row's date and values). Tap a
 * card to open it; long-press to move it to another column; "+ New" under a
 * column adds a row there.
 */
@Composable
fun BoardView(
    info: DatabaseInfo,
    titleOf: (String) -> String,
    onOpenRow: (String) -> Unit,
    onMove: (String, PropertyDef, String) -> Unit,
    onNew: (PropertyDef, String) -> Unit,
) {
    val c = Calm.colors
    val prop = Views.boardProperty(info.db.properties, info.config)
    if (prop == null) {
        Text("A board needs a select or status property to make its columns. Add one on the Mac.", style = Calm.type.small,
            color = c.ink2, modifier = Modifier.padding(20.dp))
        return
    }
    val groups = Views.groupRows(info.rows, prop)
    val others = info.db.properties.filter { it.type != "title" && it.id != prop.id }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        for (g in groups) {
            item(key = "h-" + g.key) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Eyebrow(g.label, color = c.ink, style = Calm.type.label)
                    Spacer(Modifier.width(8.dp))
                    Text(g.rows.size.toString(), style = Calm.type.mono, color = c.ink2)
                }
            }
            items(g.rows, key = { g.key + "/" + it.id }) { row -> BoardCard(row, g, groups, prop, others, info, titleOf, onOpenRow, onMove) }
            item(key = "n-" + g.key) {
                Text("+ New", style = Calm.type.small, color = c.ink2, modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "New row in ${g.label}") { onNew(prop, g.key) }.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 16.dp))
            }
        }
        item { Spacer(Modifier.height(96.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoardCard(
    row: JsonObject, g: Group, all: List<Group>, prop: PropertyDef, others: List<PropertyDef>, info: DatabaseInfo,
    titleOf: (String) -> String, onOpenRow: (String) -> Unit, onMove: (String, PropertyDef, String) -> Unit,
) {
    val c = Calm.colors
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface)
            .combinedClickable(onClick = { onOpenRow(row.id) }, onLongClick = { menu = true }, onLongClickLabel = "Move to column")
            .height(IntrinsicSize.Min).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(rowColour(row, info, titleOf)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val title = row.str("title") ?: ""
            Text(title.ifEmpty { "Untitled" }, style = Calm.type.row, color = if (title.isEmpty()) c.ink3 else c.ink)
            val looks = others.flatMap { p -> PropertyFormat.looks(p, row, info.ctx, titleOf, info.db.properties) }
            val sub = rowSubtitle(looks, isDone(row, info, titleOf))
            if (sub.isNotEmpty()) Text(sub, style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(top = 3.dp))
        }
    }
    if (menu) ActionSheet("Move to", all.filter { it.key != g.key }.map { target -> SheetItem(target.label) { onMove(row.id, prop, target.key) } },
        onDismiss = { menu = false })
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
    val bg = c.background.toArgb()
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
