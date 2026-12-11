package app.calm.notes.ui

import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.calm.notes.core.PropertyDef
import app.calm.notes.core.QueryContext
import app.calm.notes.core.id
import app.calm.notes.core.str
import app.calm.notes.data.Repository
import app.calm.notes.data.Snapshot
import app.calm.notes.editor.EditorHost
import app.calm.notes.editor.EditorSelection
import app.calm.notes.editor.NotesWebViews
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** What the page screen needs besides the editor (loaded by the root). */
data class PageInfo(
    val page: JsonObject,
    /** Where "‹" goes back to: the parent page / database title, or "Calm Notes". */
    val backTitle: String,
    val favourite: Boolean,
    /** Set when the page is a database row: its database's properties. */
    val properties: List<PropertyDef> = emptyList(),
    val ctx: QueryContext? = null,
)

/**
 * A page: the shared editor in a WebView, a native top bar above it and the
 * native block toolbar above the keyboard (spec §13 Android). Database rows
 * also show their properties as chips (tap to edit them).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageScreen(
    repo: Repository,
    snap: Snapshot,
    info: PageInfo,
    dark: Boolean,
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
    onSync: () -> Unit,
    onReload: () -> Unit,
    /** For screenshot tests only: something to draw instead of the WebView, and a toolbar state. */
    editorOverride: (@Composable (Modifier) -> Unit)? = null,
    selectionOverride: EditorSelection? = null,
) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    val pageId = info.page.id
    var selection by remember(pageId) { mutableStateOf(selectionOverride ?: EditorSelection()) }
    var host by remember(pageId) { mutableStateOf<EditorHost?>(null) }
    var menu by remember { mutableStateOf(false) }
    var propsOpen by remember(pageId) { mutableStateOf(false) }
    val theme = if (dark) "dark" else "light"

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val img = repo.importImage(uri) ?: return@launch
            repo.addAssetRow(img)
            host?.command("turnInto", "image", app.calm.notes.core.jsonOf("asset" to img.sha256, "caption" to JsonArray(emptyList()), "width" to null))
        }
    }

    // Server changes to this page reach the editor (which never touches the caret's block).
    LaunchedEffect(pageId) {
        repo.remoteChanges.collect { changed ->
            if (pageId in changed) {
                val rows = listOfNotNull(repo.page(pageId)) + repo.blocksForRemote(pageId)
                host?.applyRemote(rows)
                onReload()
            }
            if ("*tree" in changed) host?.refreshTitles()
        }
    }
    LaunchedEffect(theme) { host?.setTheme(theme) }

    Column(Modifier.fillMaxSize().background(c.surface).imePadding()) {
        TopBar(back = info.backTitle, onBack = onBack) {
            SyncIndicator(snap, onClick = onSync)
            IconText(if (info.favourite) "★" else "☆", if (info.favourite) "Remove from favourites" else "Add to favourites",
                color = if (info.favourite) c.ink else c.ink2) { scope.launch { repo.toggleFavourite(pageId); onReload() } }
            Box {
                IconText("⋯", "More") { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = c.surface) {
                    DropdownMenuItem(text = { Text("Insert picture", style = Calm.type.ui) }, onClick = {
                        menu = false
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    DropdownMenuItem(text = { Text("New subpage", style = Calm.type.ui) }, onClick = {
                        menu = false
                        scope.launch { repo.createPage(pageId).getOrNull()?.let(onOpenPage) }
                    })
                    DropdownMenuItem(text = { Text("Move to Trash", style = Calm.type.ui, color = c.accentStrong) }, onClick = {
                        menu = false
                        scope.launch { repo.deletePage(pageId); onBack() }
                    })
                }
            }
        }
        Hairline(color = c.hairline2)
        if (info.properties.isNotEmpty() && info.ctx != null) {
            val titleOf: (String) -> String = { id -> info.ctx.titleOf(id) }
            PropertyChips(info.properties, info.page, info.ctx, titleOf, propsOpen) { propsOpen = !propsOpen }
            if (propsOpen) PropertyForm(info.properties, info.page, info.ctx, titleOf) { p, v ->
                scope.launch { repo.setProperty(pageId, p.id, v); onReload() }
            }
            Hairline(color = c.hairline2)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (editorOverride != null) editorOverride(Modifier.fillMaxSize())
            else if (!LocalInspectionMode.current) {
                val bg = c.surface.toArgb()
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).also { web ->
                            web.setBackgroundColor(bg)
                            NotesWebViews.configure(web, NotesWebViews.assetLoader(ctx, repo))
                            host = EditorHost(web, repo, pageId, theme, onOpenPage = onOpenPage, onSelection = { selection = it }).also { it.attach() }
                        }
                    },
                )
            }
        }
        // The toolbar sits on top of the keyboard, only while typing.
        if (WindowInsets.isImeVisible || editorOverride != null) {
            BlockToolbar(selection, onCommand = { name, type -> host?.command(name, type) },
                onImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        }
    }
    DisposableEffect(pageId) { onDispose { host?.destroy() } }
}

/**
 * The keyboard toolbar of the phone mockup: `¶ H ☐ • ⌗ | ⇥ ⇤ ↑ ↓ ⋯`.
 * ¶ paragraph · H heading (cycles 1 → 2 → 3) · ☐ to-do · • bullet · ⌗ numbered
 * list · ⇥ indent · ⇤ outdent · ↑/↓ move the block · ⋯ the other block types.
 * The button of the caret's block type is drawn inverted (ink), the Switchboard
 * way of saying "selected". Each button sends one `command` over the bridge.
 */
@Composable
fun BlockToolbar(sel: EditorSelection, onCommand: (String, String?) -> Unit, onImage: () -> Unit) {
    val c = Calm.colors
    var more by remember { mutableStateOf(false) }
    val inBlock = sel.blockId != null
    val type = sel.blockType
    Column(Modifier.fillMaxWidth().background(c.band)) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolButton("¶", "Text", type == "paragraph", inBlock) { onCommand("turnInto", "paragraph") }
            ToolButton("H", "Heading", type.startsWith("heading_"), inBlock) {
                onCommand("turnInto", when (type) { "heading_1" -> "heading_2"; "heading_2" -> "heading_3"; "heading_3" -> "paragraph"; else -> "heading_1" })
            }
            ToolButton("☐", "To-do", type == "to_do", inBlock) { onCommand("turnInto", if (type == "to_do") "paragraph" else "to_do") }
            ToolButton("•", "Bulleted list", type == "bulleted_list_item", inBlock) { onCommand("turnInto", if (type == "bulleted_list_item") "paragraph" else "bulleted_list_item") }
            ToolButton("⌗", "Numbered list", type == "numbered_list_item", inBlock) { onCommand("turnInto", if (type == "numbered_list_item") "paragraph" else "numbered_list_item") }
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(22.dp).background(c.hairline))
            ToolButton("⇥", "Indent", false, sel.canIndent) { onCommand("indent", null) }
            ToolButton("⇤", "Outdent", false, sel.canOutdent) { onCommand("outdent", null) }
            ToolButton("↑", "Move up", false, sel.canMoveUp) { onCommand("moveUp", null) }
            ToolButton("↓", "Move down", false, sel.canMoveDown) { onCommand("moveDown", null) }
            Spacer(Modifier.weight(1f))
            Box {
                ToolButton("⋯", "More block types", false, true) { more = true }
                DropdownMenu(more, { more = false }, containerColor = c.surface) {
                    listOf("quote" to "❝  Quote", "callout" to "▣  Callout", "toggle" to "▸  Toggle", "code" to "{}  Code", "divider" to "—  Divider")
                        .forEach { (t, label) ->
                            DropdownMenuItem(text = { Text(label, style = Calm.type.ui) }, enabled = inBlock, onClick = { more = false; onCommand("turnInto", t) })
                        }
                    DropdownMenuItem(text = { Text("▢  Picture", style = Calm.type.ui) }, enabled = inBlock, onClick = { more = false; onImage() })
                    DropdownMenuItem(text = { Text("↶  Undo", style = Calm.type.ui) }, onClick = { more = false; onCommand("undo", null) })
                    DropdownMenuItem(text = { Text("↷  Redo", style = Calm.type.ui) }, onClick = { more = false; onCommand("redo", null) })
                }
            }
        }
    }
}

@Composable
private fun ToolButton(glyph: String, label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Calm.colors
    Box(
        Modifier.size(width = 34.dp, height = 40.dp).clip(RoundedCornerShape(6.dp))
            .background(if (active) c.ink else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; selected = active },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = Calm.type.toolbar, color = when { active -> c.surface; enabled -> c.ink; else -> c.ink3 })
    }
}

/** Build [PageInfo] for a page id (null when it is gone). */
suspend fun loadPageInfo(repo: Repository, id: String): PageInfo? {
    val page = repo.page(id) ?: return null
    val crumbs = repo.breadcrumb(id)
    val back = crumbs.lastOrNull()?.str("title")?.ifEmpty { "Untitled" } ?: "Calm Notes"
    val dbId = page.str("database_id")
    val props = if (dbId != null) repo.properties(dbId) else emptyList()
    val ctx = if (dbId != null) repo.notes.queryContext() else null
    return PageInfo(page, back, repo.isFavourite(id), props, ctx)
}
