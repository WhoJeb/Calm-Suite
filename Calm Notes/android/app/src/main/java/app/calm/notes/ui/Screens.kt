package app.calm.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.calm.notes.core.Capture
import app.calm.notes.core.Notes
import app.calm.notes.core.SearchResult
import app.calm.notes.core.bool
import app.calm.notes.core.id
import app.calm.notes.core.str
import app.calm.notes.data.Repository
import app.calm.notes.data.Snapshot
import app.calm.notes.sync.SyncEngine
import app.calm.notes.sync.SyncOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Search across titles, text and property values (Room FTS; spec §10 search, on the phone). */
@Composable
fun SearchScreen(repo: Repository, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val c = Calm.colors
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Search as you type, a beat after the last key.
    LaunchedEffect(q) { delay(150); results = if (q.isBlank()) emptyList() else repo.search(q) }
    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        TopBar(back = "Calm Notes", onBack = onBack)
        Field(q, { q = it }, "Search pages", Modifier.padding(horizontal = 16.dp).focusRequester(focus),
            keyboard = KeyboardOptions(imeAction = ImeAction.Search))
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.pageId }) { r ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(r.pageId) }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.icon ?: if (r.database != null) "▤" else "¶", style = Calm.type.mono, color = c.ink2, modifier = Modifier.width(24.dp))
                        Text(r.title.ifEmpty { "Untitled" }, style = Calm.type.row, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (r.database != null) Text(r.database, style = Calm.type.monoSmall, color = c.ink3, maxLines = 1)
                    }
                    if (r.snippet.isNotEmpty()) Text(r.snippet, style = Calm.type.small, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 24.dp, top = 2.dp))
                }
                Hairline(color = c.hairline2)
            }
            if (q.isNotBlank() && results.isEmpty()) item {
                Text("Nothing found.", style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(20.dp))
            }
        }
    }
}

fun outcomeText(r: SyncOutcome) = when (r) {
    is SyncOutcome.Ok -> "Done."
    SyncOutcome.NotPaired -> "Pair this phone first."
    is SyncOutcome.Offline -> "The server is not reachable right now. Changes stay on this phone and sync later."
    is SyncOutcome.Unauthorized -> "The server no longer knows this phone. Pair again."
    is SyncOutcome.Failed -> r.message
}

/**
 * Settings: the server, pairing (the same pairing-code flow as Calm Calendar:
 * make a code in the server's admin page, type it here), sync status, Trash and
 * the theme.
 */
@Composable
fun SettingsScreen(repo: Repository, snap: Snapshot, onBack: () -> Unit, onTrash: () -> Unit) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(snap.serverUrl) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        TopBar(back = "Calm Notes", onBack = onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Settings", style = Calm.type.pageTitle, color = c.ink)
            SectionTitle("Sync")
            Text("Your notes sync only with your own server, over Tailscale.", style = Calm.type.small, color = c.ink2)
            Field(url, { url = it }, "Server URL", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
            if (url.trim().trimEnd('/') != snap.serverUrl) TextAction("Use this server") { scope.launch { repo.setServerUrl(url); message = "Server saved." } }
            if (!snap.paired) {
                Field(code, { code = it }, "Pairing code", keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done))
                TextAction("Pair this phone", strong = true, enabled = code.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    scope.launch {
                        repo.setServerUrl(url)
                        message = "Pairing…"
                        val r = repo.pair(code.trim())
                        message = if (r is SyncOutcome.Ok) "Paired." else outcomeText(r)
                        if (r is SyncOutcome.Ok) code = ""
                    }
                }
            }
            FormLine("Status", if (snap.syncing) "Syncing…" else (snap.status ?: if (snap.paired) "Paired" else "Not paired"))
            FormLine("Last sync", snap.lastSync?.let { shortTime(it) } ?: "Never")
            FormLine("Waiting to send", "${snap.outboxCount} change${if (snap.outboxCount == 1) "" else "s"}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextAction("Sync now", strong = true, enabled = !snap.syncing) { scope.launch { message = outcomeText(repo.sync()) } }
                if (snap.paired) TextAction("Unpair") {
                    scope.launch {
                        message = "Unpairing…"
                        message = when (repo.unpair()) {
                            SyncEngine.Unpaired.NOT_REVOKED -> "Unpaired here, but the server couldn't be told. Revoke this phone in the server's admin page."
                            else -> "Unpaired. Your notes stay on this phone."
                        }
                    }
                }
            }
            message?.let { Text(it, style = Calm.type.small, color = c.ink2) }

            SectionTitle("Look")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("switchboard" to "Switchboard", "paper" to "Paper").forEach { (key, label) ->
                    val on = snap.theme == key
                    Text(label, style = Calm.type.chip, color = if (on) c.surface else c.ink2,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) c.ink else Color.Transparent)
                            .clickable { scope.launch { repo.setTheme(key) } }.padding(horizontal = 12.dp, vertical = 9.dp))
                }
            }
            Text("Light or dark follows the phone.", style = Calm.type.small, color = c.ink2)

            SectionTitle("Trash")
            TextAction("Open Trash", onClick = onTrash)
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text.uppercase(), style = Calm.type.label, color = Calm.colors.ink2)
    Hairline()
}

@Composable
private fun FormLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = Calm.type.small, color = Calm.colors.ink2, modifier = Modifier.width(140.dp))
        Text(value, style = Calm.type.mono, color = Calm.colors.ink, modifier = Modifier.weight(1f))
    }
}

/** Deleted pages, newest first; tap to bring one back (with what was deleted along with it). */
@Composable
fun TrashScreen(repo: Repository, onBack: () -> Unit) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    var pages by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    LaunchedEffect(Unit) { pages = repo.trash() }
    Column(Modifier.fillMaxSize().background(c.background)) {
        TopBar(back = "Settings", onBack = onBack)
        Text("Trash", style = Calm.type.pageTitle, color = c.ink, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(8.dp))
        if (pages.isEmpty()) Text("Trash is empty.", style = Calm.type.small, color = c.ink2, modifier = Modifier.padding(20.dp))
        LazyColumn {
            items(pages, key = { it.id }) { p ->
                ListLine(if (p.bool("is_database")) "⌗" else "¶", p.str("title") ?: "", trailing = "restore") {
                    scope.launch { repo.restorePage(p.id); pages = repo.trash() }
                }
            }
        }
    }
}

/**
 * Quick capture (app shortcut, widget "+", and the share sheet): type or paste,
 * then add it to today's note or to the end of any page.
 */
@Composable
fun CaptureScreen(
    repo: Repository,
    initialText: String,
    images: List<Capture.Image>,
    subject: String?,
    onDone: (String?) -> Unit,
) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initialText) }
    var target by remember { mutableStateOf<SearchResult?>(null) }
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (initialText.isEmpty() && images.isEmpty()) focus.requestFocus() }
    LaunchedEffect(q) { delay(150); results = if (q.isBlank()) emptyList() else repo.search(q).take(6) }

    fun save() = scope.launch {
        val items = Notes.classify(text, subject) + images
        val chosen = target?.pageId?.let { repo.page(it) }
        val pageId = when {
            chosen == null -> repo.dailyNote().getOrNull()
            // A database: the capture becomes a new row, titled by its first line (or the link's title).
            chosen.bool("is_database") -> repo.createRow(chosen.id, Notes.captureTitle(items)).getOrNull()
            else -> chosen.id
        } ?: return@launch
        // Text becomes paragraphs (a lone link a bookmark); pictures become an assets row + image block each.
        repo.capture(pageId, items)
        onDone(pageId)
    }

    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        TopBar(back = "Cancel", onBack = { onDone(null) }) {
            TextAction("Add", strong = true, enabled = text.isNotBlank() || images.isNotEmpty()) { save() }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quick capture", style = Calm.type.pageTitle, color = c.ink, modifier = Modifier.padding(start = 4.dp))
            Field(text, { text = it }, "Write something…", Modifier.focusRequester(focus), singleLine = false, minHeight = 140.dp,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            if (images.isNotEmpty()) Text("${images.size} picture${if (images.size == 1) "" else "s"} attached", style = Calm.type.mono, color = c.ink2)
            Text("ADD TO", style = Calm.type.label, color = c.ink2)
            val t = target
            ListLine("◇", "Today's note", selected = t == null) { target = null }
            Text("A database gets a new row; a page gets the text at its end.", style = Calm.type.small, color = c.ink3)
            if (t != null) ListLine(t.icon ?: "¶", t.title, selected = true) {}
            Field(q, { q = it }, "Or find a page…", keyboard = KeyboardOptions(imeAction = ImeAction.Search), actions = KeyboardActions())
            results.forEach { r -> ListLine(r.icon ?: "¶", r.title) { target = r; q = "" } }
        }
    }
}
