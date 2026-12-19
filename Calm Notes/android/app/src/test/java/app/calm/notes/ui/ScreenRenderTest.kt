package app.calm.notes.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import android.graphics.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import app.calm.notes.core.AssetCache
import app.calm.notes.core.MemoryStore
import app.calm.notes.core.Notes
import app.calm.notes.core.RowPatch
import app.calm.notes.core.Table
import app.calm.notes.core.id
import app.calm.notes.core.jsonOf
import app.calm.notes.core.newId
import app.calm.notes.data.Repository
import app.calm.notes.editor.EditorSelection
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/**
 * Renders the native screens (Compose, real Inter font) to PNGs in
 * Calm Notes/android/docs, at the Pixel 9a's 412×915 dp, light and dark, to
 * compare with the phone mockup. The page screen's editor area shows the
 * headless-Chromium screenshot of the SAME editor assets (docs/webview-page-*.png,
 * made by the WebView check) — Robolectric can't run a WebView.
 *
 * It asserts only that each screen rendered; looking at the PNGs is the review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi", application = android.app.Application::class)
class ScreenRenderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val shots = File(System.getProperty("calm.shots") ?: "docs")
    private val store = MemoryStore()
    // A fixed "now" so the daily note and dates in the pictures don't move.
    private val notes = Notes(store, zone = { ZoneId.of("Australia/Adelaide") }, clock = { Instant.parse("2026-12-12T03:32:00Z") })
    private val repo = Repository(ApplicationProvider.getApplicationContext(), store, AssetCache(Files.createTempDirectory("assets").toFile()))

    private var rowId = ""
    private var tasks = ""

    /** A small workspace like the mockup's: projects, a Tasks database with a board, the Journal. */
    private fun seed() {
        val projects = notes.createPage(null, "Projects", "◫")
        notes.createPage(projects, "Calm Notes")
        notes.createPage(projects, "Calm Time")
        val reading = notes.createPage(null, "Reading list")
        notes.createPage(null, "Garden")
        notes.dailyNote()
        tasks = notes.createDatabase(null, "Tasks")
        val status = newId(); val due = newId(); val area = newId()
        notes.writer.apply(
            RowPatch.upsert(Table.PAGES, tasks, "icon" to "⌗"),
            RowPatch.upsert(Table.PROPERTIES, status, "database_id" to tasks, "name" to "Status", "type" to "status", "position" to "a1",
                "config" to mapOf(
                    "options" to listOf(mapOf("id" to "todo", "name" to "To do", "glyph" to "○"), mapOf("id" to "doing", "name" to "Doing", "glyph" to "◆"),
                        mapOf("id" to "done", "name" to "Done", "glyph" to "●")),
                    "groups" to mapOf("todo" to listOf("todo"), "doing" to listOf("doing"), "done" to listOf("done")))),
            RowPatch.upsert(Table.PROPERTIES, due, "database_id" to tasks, "name" to "Due", "type" to "date", "config" to emptyMap<String, Any>(), "position" to "a2"),
            RowPatch.upsert(Table.PROPERTIES, area, "database_id" to tasks, "name" to "Area", "type" to "select", "position" to "a3",
                "config" to mapOf("options" to listOf(mapOf("id" to "calm", "name" to "Calm", "glyph" to "■", "colour" to "brown")))),
            RowPatch.upsert(Table.VIEWS, newId(), "database_id" to tasks, "name" to "Board", "type" to "board", "position" to "a1",
                "config" to mapOf("board_property" to status)),
        )
        fun task(title: String, st: String, day: String) = notes.createRow(tasks, title, mapOf(
            status to JsonPrimitive(st), due to jsonOf("start" to day, "end" to null, "tz" to null), area to JsonPrimitive("calm")))
        rowId = task("Design review", "doing", "2026-12-14")
        task("Quiet sync indicator", "doing", "2026-12-12")
        task("Board grouping", "doing", "2026-12-13")
        task("Icon set for page types", "todo", "2026-12-14")
        task("Pairing flow", "done", "2026-12-10")
        notes.toggleFavourite(reading)
        notes.toggleFavourite(projects)
        runBlocking { repo.reload() }
    }

    /**
     * One setContent per test (a compose rule allows only one), light then dark
     * through a state. The window is drawn into a bitmap by hand: Compose's
     * captureToImage waits for a hardware redraw Robolectric doesn't deliver.
     */
    private fun shoot(name: String, modes: List<Boolean>, content: @Composable (Boolean) -> Unit) {
        var dark by mutableStateOf(modes.first())
        compose.setContent { NotesTheme(dark) { content(dark) } }
        for (d in modes) {
            dark = d
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            shots.mkdirs()
            File(shots, "$name-${if (d) "dark" else "light"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(bmp.width > 0)
        }
    }

    private fun webShot(name: String): @Composable (Modifier) -> Unit {
        val f = File(shots, name)
        val img = if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
        return { m ->
            Box(m) {
                if (img != null) Image(img, "editor (WebView, from headless Chromium)", Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
            }
        }
    }

    @Test
    fun home() {
        seed()
        shoot("android-home", listOf(false, true)) {
            HomeScreen(repo.state.value.let { it.copy(lastSync = "2026-12-12T03:32:00Z", paired = true) }, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }

    @Test
    fun pagesTab() {
        seed()
        shoot("android-pages", listOf(true)) {
            HomeScreen(repo.state.value.let { it.copy(lastSync = "2026-12-12T03:32:00Z", paired = true) }, {}, {}, {}, {}, {}, {}, {}, {}, tab = HomeTab.PAGES)
        }
    }

    @Test
    fun pageWithToolbar() {
        seed()
        val info = runBlocking { loadPageInfo(repo, rowId) }!!.copy(backTitle = "Calm Notes")
        val sel = EditorSelection("b5", "to_do", canIndent = true, canOutdent = false, canMoveUp = true, canMoveDown = true, marks = setOf("b"))
        val light = webShot("webview-page-light.png")
        val night = webShot("webview-page-dark.png")
        shoot("android-page", listOf(false, true)) { dark ->
            PageScreen(repo, repo.state.value.copy(lastSync = "2026-12-12T03:32:00Z", paired = true), info, dark, {}, {}, {}, {},
                editorOverride = if (dark) night else light, selectionOverride = sel)
        }
    }

    @Test
    fun board() {
        seed()
        val info = runBlocking { loadDatabaseInfo(repo, tasks, 1) }!!
        shoot("android-board", listOf(false, true)) { dark ->
            DatabaseScreen(repo, repo.state.value.copy(lastSync = "2026-12-12T03:32:00Z", paired = true), info, dark, {}, {}, {}, {}, {})
        }
    }

    @Test
    fun settings() {
        seed()
        shoot("android-settings", listOf(false)) { SettingsScreen(repo, repo.state.value, {}, {}) }
    }

    @Test
    fun capture() {
        seed()
        shoot("android-capture", listOf(true)) { CaptureScreen(repo, "Remember to pick a code theme", emptyList(), null) {} }
    }
}
