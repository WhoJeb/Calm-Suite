package app.calm.notes.ui

import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalView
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
    /** The titles of the pages (or database) above it, outermost first: the eyebrow. */
    val crumbs: List<String> = emptyList(),
)

/**
 * A page: a back chevron, the peach favourite star and ⋯; the path as an eyebrow;
 * the shared editor in a WebView (its first line is the 900 title) and the
 * native formatting bar above the keyboard (spec §13 Android). Database rows
 * also show their properties as pills (tap to edit them).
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

    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        TopBar(back = info.backTitle, onBack = onBack) {
            IconBtn(Ic.STAR, if (info.favourite) "Remove from favourites" else "Add to favourites",
                tint = if (info.favourite) c.accent else c.ink2, filled = info.favourite) { scope.launch { repo.toggleFavourite(pageId); onReload() } }
            IconBtn(Ic.MORE, "More") { menu = true }
        }
        // The path above the page, as the eyebrow over its title (the title itself is the editor's first line).
        Eyebrow(info.crumbs.joinToString(" · ").ifEmpty { "Calm Notes" }, style = Calm.type.label,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp))
        if (info.properties.isNotEmpty() && info.ctx != null) {
            val titleOf: (String) -> String = { id -> info.ctx.titleOf(id) }
            PropertyChips(info.properties, info.page, info.ctx, titleOf, propsOpen) { propsOpen = !propsOpen }
            if (propsOpen) {
                PropertyForm(info.properties, info.page, info.ctx, titleOf) { p, v ->
                    scope.launch { repo.setProperty(pageId, p.id, v); onReload() }
                }
                Hairline(color = c.hairline2)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (editorOverride != null) editorOverride(Modifier.fillMaxSize())
            else if (!LocalInspectionMode.current) {
                val bg = c.background.toArgb()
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
                onMark = { host?.toggleMark(it) }, onType = { host?.insertText(it) },
                onImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        }
    }
    if (menu) ActionSheet(
        null,
        listOf(
            SheetItem("Insert picture") { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            SheetItem("New subpage") { scope.launch { repo.createPage(pageId).getOrNull()?.let(onOpenPage) } },
            SheetItem("Move to Trash", danger = true) { scope.launch { repo.deletePage(pageId); onBack() } },
        ),
        onDismiss = { menu = false },
    )
    DisposableEffect(pageId) { onDispose { host?.destroy() } }
}

/**
 * The formatting bar above the keyboard (phone mockup): `Aa ☐ • B I @ / ⋯ ↵`.
 * Aa text / heading (cycles 1 → 2 → 3 → text) · ☐ to-do · • bullet · B bold ·
 * I italic · @ mention a page · / the block menu · ⋯ the rest (numbered list,
 * indent / outdent, move up / down, other block types, underline, strike, code,
 * picture, undo, redo) · ↵ (peach) done: puts the keyboard away. What's on at
 * the caret (its block type, bold, italic) is tinted the way the active view is.
 */
@Composable
fun BlockToolbar(sel: EditorSelection, onCommand: (String, String?) -> Unit, onMark: (String) -> Unit = {}, onType: (String) -> Unit = {}, onImage: () -> Unit) {
    val c = Calm.colors
    val view = LocalView.current
    var more by remember { mutableStateOf(false) }
    val inBlock = sel.blockId != null
    val type = sel.blockType
    Column(Modifier.fillMaxWidth().background(c.surface)) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            ToolButton("Aa", "Text or heading", type.startsWith("heading_"), inBlock) {
                onCommand("turnInto", when (type) { "heading_1" -> "heading_2"; "heading_2" -> "heading_3"; "heading_3" -> "paragraph"; else -> "heading_1" })
            }
            ToolButton("☐", "To-do", type == "to_do", inBlock) { onCommand("turnInto", if (type == "to_do") "paragraph" else "to_do") }
            ToolButton("•", "Bulleted list", type == "bulleted_list_item", inBlock) { onCommand("turnInto", if (type == "bulleted_list_item") "paragraph" else "bulleted_list_item") }
            ToolButton("B", "Bold", "b" in sel.marks, inBlock) { onMark("b") }
            ToolButton("I", "Italic", "i" in sel.marks, inBlock, italic = true) { onMark("i") }
            ToolButton("@", "Mention a page", false, inBlock) { onType("@") }
            ToolButton("/", "Block menu", false, inBlock) { onType("/") }
            ToolButton("⋯", "More", false, true) { more = true }
            ToolButton("↵", "Done typing", false, true, tint = c.accentText) {
                val imm = view.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(view.windowToken, 0)
            }
        }
    }
    if (more) ActionSheet(
        "Block",
        listOf(
            SheetItem("Numbered list", enabled = inBlock) { onCommand("turnInto", if (type == "numbered_list_item") "paragraph" else "numbered_list_item") },
            SheetItem("Indent", enabled = sel.canIndent) { onCommand("indent", null) },
            SheetItem("Outdent", enabled = sel.canOutdent) { onCommand("outdent", null) },
            SheetItem("Move up", enabled = sel.canMoveUp) { onCommand("moveUp", null) },
            SheetItem("Move down", enabled = sel.canMoveDown) { onCommand("moveDown", null) },
        ) +
            listOf("paragraph" to "Turn into text", "quote" to "Turn into quote", "callout" to "Turn into callout", "toggle" to "Turn into toggle",
                "code" to "Turn into code", "divider" to "Turn into divider")
                .map { (t, label) -> SheetItem(label, enabled = inBlock) { onCommand("turnInto", t) } } +
            listOf("u" to "Underline", "s" to "Strikethrough", "c" to "Inline code")
                .map { (m, label) -> SheetItem(if (m in sel.marks) "$label (on)" else label, enabled = inBlock) { onMark(m) } } +
            listOf(SheetItem("Picture", enabled = inBlock) { onImage() }, SheetItem("Undo") { onCommand("undo", null) }, SheetItem("Redo") { onCommand("redo", null) }),
        onDismiss = { more = false },
    )
}

@Composable
private fun ToolButton(glyph: String, label: String, active: Boolean, enabled: Boolean, tint: androidx.compose.ui.graphics.Color? = null, italic: Boolean = false, onClick: () -> Unit) {
    val c = Calm.colors
    Box(
        Modifier.size(width = 36.dp, height = 40.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) c.segmentActive else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; selected = active },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = if (italic) Calm.type.toolbar.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) else Calm.type.toolbar, color = when { active -> c.accentText; !enabled -> c.ink3; tint != null -> tint; else -> c.ink })
    }
}

/** Build [PageInfo] for a page id (null when it is gone). */
suspend fun loadPageInfo(repo: Repository, id: String): PageInfo? {
    val page = repo.page(id) ?: return null
    val crumbs = repo.breadcrumb(id)
    val names = crumbs.map { it.str("title")?.ifEmpty { "Untitled" } ?: "Untitled" }
    val back = names.lastOrNull() ?: "Calm Notes"
    val dbId = page.str("database_id")
    val props = if (dbId != null) repo.properties(dbId) else emptyList()
    val ctx = if (dbId != null) repo.notes.queryContext() else null
    return PageInfo(page, back, repo.isFavourite(id), props, ctx, names)
}
