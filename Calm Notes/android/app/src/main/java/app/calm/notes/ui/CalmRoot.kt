package app.calm.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.calm.notes.core.Capture
import app.calm.notes.core.bool
import app.calm.notes.core.id
import app.calm.notes.data.Repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** One screen on the stack (the phone's "three panes become screens", ui-concepts Mobile). */
sealed interface Screen {
    data class Page(val id: String) : Screen
    data class Database(val id: String) : Screen
    data object Search : Screen
    data object Settings : Screen
    data object Trash : Screen
    data class Capture(val text: String = "", val images: List<app.calm.notes.core.Capture.Image> = emptyList(), val subject: String? = null) : Screen
}

/** What the activity asks the UI to open (a shortcut, the widget, the share sheet). */
sealed interface OpenRequest {
    data object Today : OpenRequest
    data object QuickCapture : OpenRequest
    data class Share(val text: String, val subject: String?, val images: List<Capture.Image>) : OpenRequest
    data class Page(val id: String) : OpenRequest
}

/** Requests from intents, picked up by [CalmRoot] (set before or after it's shown). */
object Requests { val pending = MutableStateFlow<OpenRequest?>(null) }

/**
 * The app: home at the bottom, screens stacked on top; back pops one. Kept as a
 * plain list (no navigation library) because the app has few screens and the
 * stack is easy to see and test.
 */
@Composable
fun CalmRoot(repo: Repository, onFinish: () -> Unit = {}) {
    val snap by repo.state.collectAsState()
    val dark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>() }
    // Bumped to make the screen on top reload its data (after an edit or a sync).
    var generation by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
    val request by Requests.pending.collectAsState()

    fun open(id: String) = scope.launch {
        val p = repo.page(id) ?: return@launch
        stack += if (p.bool("is_database")) Screen.Database(id) else Screen.Page(id)
    }
    fun openToday() = scope.launch { repo.dailyNote().getOrNull()?.let { stack.removeAll { s -> s !is Screen.Page }; stack += Screen.Page(it) } }

    LaunchedEffect(request) {
        when (val r = request ?: return@LaunchedEffect) {
            OpenRequest.Today -> openToday()
            OpenRequest.QuickCapture -> stack += Screen.Capture()
            is OpenRequest.Share -> stack += Screen.Capture(r.text, r.images, r.subject)
            is OpenRequest.Page -> open(r.id)
        }
        Requests.pending.value = null
    }
    LaunchedEffect(Unit) { repo.remoteChanges.collect { generation++ } }

    NotesTheme(dark) {
        val c = Calm.colors
        Box(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
            HomeScreen(
                snap,
                onOpen = { open(it.id) },
                onToday = { openToday() },
                onSearch = { stack += Screen.Search },
                onSettings = { stack += Screen.Settings },
                onSync = { repo.syncSoon() },
                onNewPage = { scope.launch { repo.createPage(null).getOrNull()?.let { stack += Screen.Page(it) } } },
                onNewDatabase = { scope.launch { repo.createDatabase(null, "Untitled database").getOrNull()?.let { stack += Screen.Database(it) } } },
                onAction = { a ->
                    scope.launch {
                        when (a) {
                            is TreeAction.NewSubpage -> repo.createPage(a.parent).getOrNull()?.let { stack += Screen.Page(it) }
                            is TreeAction.Favourite -> repo.toggleFavourite(a.page)
                            is TreeAction.Trash -> repo.deletePage(a.page)
                        }
                    }
                },
                tab = tab,
                onTab = { tab = it },
            )
            val top = stack.lastOrNull()
            if (top != null) {
                BackHandler { stack.removeAt(stack.lastIndex) }
                val pop: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
                Box(Modifier.fillMaxSize().background(c.background)) {
                    key(stack.size, top) {
                        ScreenHost(repo, snap, top, dark, generation, pop, ::open, onReload = { generation++ }, onTrash = { stack += Screen.Trash }) { done ->
                            pop()
                            if (done != null) stack += Screen.Page(done)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenHost(
    repo: Repository,
    snap: app.calm.notes.data.Snapshot,
    screen: Screen,
    dark: Boolean,
    generation: Int,
    pop: () -> Unit,
    open: (String) -> Unit,
    onReload: () -> Unit,
    onTrash: () -> Unit,
    onCaptured: (String?) -> Unit,
) {
    when (screen) {
        is Screen.Page -> {
            var info by remember { mutableStateOf<PageInfo?>(null) }
            LaunchedEffect(screen.id, generation, snap.sidebar) { info = loadPageInfo(repo, screen.id) ?: run { if (info == null) pop(); info } }
            info?.let { i ->
                // The editor WebView is created once per page; only the chrome around it reloads.
                PageScreen(repo, snap, i, dark, onBack = pop, onOpenPage = open, onSync = { repo.syncSoon() }, onReload = onReload)
            }
        }
        is Screen.Database -> {
            var view by remember { mutableIntStateOf(0) }
            var info by remember { mutableStateOf<DatabaseInfo?>(null) }
            LaunchedEffect(screen.id, generation, view, snap.sidebar) { info = loadDatabaseInfo(repo, screen.id, view) }
            info?.let { i ->
                DatabaseScreen(repo, snap, i, dark, onBack = pop, onOpenRow = open, onSelectView = { view = it }, onSync = { repo.syncSoon() }, onReload = onReload)
            }
        }
        Screen.Search -> SearchScreen(repo, onBack = pop, onOpen = { pop(); open(it) })
        Screen.Settings -> SettingsScreen(repo, snap, onBack = pop, onTrash = onTrash)
        Screen.Trash -> TrashScreen(repo, onBack = pop)
        is Screen.Capture -> CaptureScreen(repo, screen.text, screen.images, screen.subject, onDone = onCaptured)
    }
}
