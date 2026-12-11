package app.calm.notes.core

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Tree, daily note, captures and views above the writer. */
open class NotesTest {
    /** The store under test: in memory here; RoomStoreTests runs the same tests on Room's SQLite. */
    protected open fun newStore(): NotesStore = MemoryStore()

    private val store = newStore()
    private val notes = Notes(store, zone = { ZoneId.of("Australia/Adelaide") }, clock = { Instant.parse("2026-12-11T02:00:00Z") })

    @Test
    fun newPagesGoToTheEndOfTheirParentAndFormATree() {
        val a = notes.createPage(null, "A")
        val b = notes.createPage(null, "B")
        val c = notes.createPage(a, "C")
        val tree = notes.sidebar().tree
        assertEquals(listOf("A", "B"), tree.map { it.page.str("title") })
        assertEquals(listOf("C"), tree[0].children.map { it.page.str("title") })
        assertEquals(1, tree[0].children[0].depth)
        assertTrue(b.isNotEmpty() && c.isNotEmpty())
    }

    @Test
    fun dailyNoteIsMadeOnceInTheJournal() {
        val day = LocalDate.of(2026, 12, 11)
        val id = notes.dailyNote(day)
        assertEquals(id, notes.dailyNote(day))
        val page = store.get(Table.PAGES, id)!!
        assertEquals("Fri 11 Dec 2026", page.str("title"))
        assertEquals("2026-12-11", page.str("journal_date"))
        val db = notes.database(page.str("database_id")!!)!!
        assertEquals("Journal", db.page.str("title"))
        val date = db.properties.single { it.type == "date" }
        assertEquals("2026-12-11", page.obj("props").obj(date.id).str("start"))
        assertEquals(LocalDate.of(2026, 12, 11), notes.today()) // Adelaide is already on the 11th
    }

    @Test
    fun capturesAppendBlocksAtTheEnd() {
        val p = notes.createPage(null, "Inbox")
        notes.append(p, listOf(Capture.Text("first\n\nsecond")))
        notes.append(p, Notes.classify("https://example.com/a", "Example"))
        val blocks = notes.blocks(p)
        assertEquals(listOf("paragraph", "paragraph", "bookmark"), blocks.map { it.str("type") })
        assertEquals("second", plainText(blocks[1]["text"]))
        assertEquals("example.com", blocks[2].obj("attrs").str("site"))
        assertEquals("Example", blocks[2].obj("attrs").str("title"))
        val positions = blocks.map { it.str("position")!! }
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun viewRowsUseTheSharedEvaluator() {
        val db = notes.createDatabase(null, "Tasks")
        val status = newId()
        notes.writer.apply(RowPatch.upsert(Table.PROPERTIES, status, "database_id" to db, "name" to "Status", "type" to "select", "position" to "a1",
            "config" to mapOf("options" to listOf(mapOf("id" to "todo", "name" to "Todo"), mapOf("id" to "done", "name" to "Done")))))
        notes.createRow(db, "Write", mapOf(status to JsonPrimitive("todo")))
        notes.createRow(db, "Ship", mapOf(status to JsonPrimitive("done")))
        val data = notes.database(db)!!
        val cfg = jsonOf("filter" to mapOf("property" to status, "op" to "is_not", "value" to "done"), "sorts" to emptyList<Any>())
        assertEquals(listOf("Write"), notes.viewRows(data, cfg).map { it.str("title") })
        assertEquals(2, notes.sidebar().rowCounts[db])
    }

    @Test
    fun favouritesToggle() {
        val p = notes.createPage(null, "Fav")
        notes.toggleFavourite(p)
        assertEquals(listOf(p), notes.sidebar().favourites.map { it.id })
        notes.toggleFavourite(p)
        assertTrue(notes.sidebar().favourites.isEmpty())
    }

    @Test
    fun searchFindsTitlesFirst() {
        val a = notes.createPage(null, "Notes about roses")
        val b = notes.createPage(null, "Garden")
        notes.append(b, listOf(Capture.Text("Plant roses in spring")))
        assertEquals(listOf(a, b), notes.search("rose").map { it.pageId })
        assertTrue(notes.search("spring").single().snippet.contains("roses"))
    }

    @Test
    fun capturesNameTheirDatabaseRow() {
        assertEquals("Roses", Notes.captureTitle(Notes.classify("https://example.com/r", "Roses")))
        assertEquals("example.com", Notes.captureTitle(Notes.classify("https://www.example.com/r", null)))
        assertEquals("Buy compost", Notes.captureTitle(Notes.classify("Buy compost\n\nand mulch", null)))
        assertEquals("Picture", Notes.captureTitle(emptyList()))
    }
}
