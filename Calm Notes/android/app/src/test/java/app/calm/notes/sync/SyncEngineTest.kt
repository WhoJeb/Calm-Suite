package app.calm.notes.sync

import app.calm.notes.core.AssetCache
import app.calm.notes.core.MemoryStore
import app.calm.notes.core.NotesStore
import app.calm.notes.core.Notes
import app.calm.notes.core.RowPatch
import app.calm.notes.core.Table
import app.calm.notes.core.Writer
import app.calm.notes.core.jsonOf
import app.calm.notes.core.newId
import app.calm.notes.core.parseObject
import app.calm.notes.core.plainText
import app.calm.notes.core.richText
import app.calm.notes.core.str
import app.calm.notes.core.obj
import app.calm.notes.core.id
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The sync engine against a small fake calm-server (MockWebServer) that keeps
 * rows, a change sequence and assets like the real one, and can be told to
 * answer with extra rows (a cascade) or a conflict copy.
 */
open class SyncEngineTest {
    /** The store under test: in memory here; RoomStoreTests runs the same tests on Room's SQLite. */
    protected open fun newStore(): NotesStore = MemoryStore()

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val store = newStore()
    private val writer = Writer(store)
    private val notes = Notes(store, writer)
    private lateinit var assets: AssetCache
    private lateinit var engine: SyncEngine

    // ---- fake server state
    private val rows = LinkedHashMap<String, Pair<String, JsonObject>>() // id -> (table, row)
    private val changes = ArrayList<Pair<Long, String>>() // (seq, id)
    private var seq = 0L
    private val pushes = ArrayList<JsonObject>()
    private val serverAssets = HashMap<String, ByteArray>()
    private val events = ArrayList<String>() // "asset <sha>" / "push" in arrival order
    var pageSize = 500
    var failPush = false
    /** Called per pushed mutation; may return extra rows to answer with. */
    var extra: (JsonObject) -> List<Pair<String, JsonObject>> = { emptyList() }

    private fun stamp() = "2026-12-12T00:00:00.000000Z"

    /** Write a row on the fake server: wire fields (prop:x flattened), version bump, change entry. */
    fun serverPut(table: String, id: String, fields: Map<String, JsonElement>, delete: Boolean = false): JsonObject {
        val old = rows[id]?.second
        val v = (old?.get("version")?.jsonPrimitive?.content?.toLong() ?: 0) + 1
        val merged = LinkedHashMap<String, JsonElement>()
        old?.let { merged.putAll(it) }
        merged.putAll(fields)
        merged["id"] = JsonPrimitive(id)
        merged["version"] = JsonPrimitive(v)
        merged["created_at"] = old?.get("created_at") ?: JsonPrimitive(stamp())
        merged["updated_at"] = JsonPrimitive(stamp())
        merged["deleted_at"] = if (delete) JsonPrimitive(stamp()) else (if (fields.isNotEmpty()) JsonNull else old?.get("deleted_at") ?: JsonNull)
        val row = JsonObject(merged)
        rows[id] = table to row
        changes.add(++seq to id)
        return row
    }

    private fun json(s: String) = MockResponse().setHeader("content-type", "application/json").setBody(s)

    @Before
    fun setUp() {
        assets = AssetCache(tmp.newFolder("assets"))
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.encodedPath == "/v1/devices") {
                    val body = parseObject(request.body.readUtf8())
                    return if (body.str("pairing_code") == "GOOD") json("""{"device_id":"d1","token":"tok"}""")
                    else MockResponse().setResponseCode(403).setBody("""{"error":{"kind":"forbidden","message":"bad code"}}""")
                }
                if (request.getHeader("Authorization") != "Bearer tok") {
                    return MockResponse().setResponseCode(401).setBody("""{"error":{"kind":"unauthorized","message":"no"}}""")
                }
                if (url.encodedPath.startsWith("/v1/notes/assets/")) {
                    val sha = url.pathSegments.last()
                    return if (request.method == "PUT") {
                        val bytes = request.body.readByteArray()
                        check(AssetCache.sha256(bytes) == sha) { "hash mismatch" }
                        serverAssets[sha] = bytes; events += "asset $sha"; json("""{"sha256":"$sha"}""")
                    } else serverAssets[sha]?.let { MockResponse().setBody(okio.Buffer().write(it)) } ?: MockResponse().setResponseCode(404)
                }
                return when (url.encodedPath) {
                    "/v1/notes/sync/push" -> {
                        if (failPush) return MockResponse().setResponseCode(500).setBody("""{"error":{"kind":"server","message":"x"}}""")
                        val body = parseObject(request.body.readUtf8())
                        pushes += body; events += "push"
                        val results = body["mutations"]!!.jsonArray.map { m ->
                            val mo = m.jsonObject
                            val id = mo.str("row_id")!!
                            val table = mo.str("table")!!
                            val row = if (mo.str("op") == "delete") serverPut(table, id, emptyMap(), true) else serverPut(table, id, mo["fields"]!!.jsonObject)
                            val ex = extra(mo).joinToString(",") { (t, r) -> """{"table":"$t","row":$r}""" }
                            """{"mutation_id":${mo["mutation_id"]},"status":"applied","row":$row,"extra_rows":[$ex]}"""
                        }
                        json("""{"results":[${results.joinToString(",")}]}""")
                    }
                    "/v1/notes/sync/pull" -> {
                        val since = url.queryParameter("since")!!.toLong()
                        val after = changes.filter { it.first > since }
                        val page = after.take(pageSize)
                        val items = page.map { (_, id) -> """{"table":"${rows[id]!!.first}","row":${rows[id]!!.second}}""" }
                        val cursor = page.lastOrNull()?.first ?: since
                        json("""{"changes":[${items.joinToString(",")}],"cursor":$cursor,"has_more":${after.size > page.size}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        store.setValue(Keys.SERVER_URL, server.url("/").toString())
        engine = SyncEngine(store, writer, HttpNotesApi(server.url("/").toString()), assets)
    }

    @After fun tearDown() = server.shutdown()

    private fun paired() { store.setValue(Keys.TOKEN, "tok"); store.setValue(Keys.DEVICE_ID, "d1") }

    @Test
    fun notPairedIsQuiet() {
        assertEquals(SyncOutcome.NotPaired, engine.sync())
    }

    @Test
    fun pairingStoresTheTokenAndAWrongCodeIsAFriendlyFailure() {
        assertTrue(engine.pair("Pixel", "BAD") is SyncOutcome.Failed)
        assertNull(store.getValue(Keys.TOKEN))
        assertTrue(engine.pair("Pixel", "GOOD") is SyncOutcome.Ok)
        assertEquals("tok", store.getValue(Keys.TOKEN))
        assertEquals("d1", store.getValue(Keys.DEVICE_ID))
    }

    @Test
    fun unreachableServerKeepsTheOutbox() {
        paired()
        notes.createPage(null, "Offline page")
        server.shutdown()
        assertTrue(engine.sync() is SyncOutcome.Offline)
        assertEquals(2, store.outboxCount()) // page + placement
        assertEquals("Server not reachable", store.getValue(Keys.LAST_STATUS))
    }

    @Test
    fun serverErrorDuringPushKeepsTheOutbox() {
        paired()
        notes.createPage(null, "P")
        failPush = true
        assertTrue(engine.sync() is SyncOutcome.Failed)
        assertEquals(2, store.outboxCount())
    }

    @Test
    fun revokedTokenUnpairsButKeepsNotes() {
        store.setValue(Keys.TOKEN, "old")
        val p = notes.createPage(null, "Mine")
        assertTrue(engine.sync() is SyncOutcome.Unauthorized)
        assertNull(store.getValue(Keys.TOKEN))
        assertEquals("Mine", store.get(Table.PAGES, p)!!.str("title"))
    }

    @Test
    fun pushesCoalescedRowsInOrderThenPullsWithCursorPaging() {
        paired()
        val p = notes.createPage(null, "Draft")
        val b = newId()
        writer.apply(RowPatch.upsert(Table.BLOCKS, b, "page_id" to p, "position" to "a0", "type" to "paragraph", "text" to richText("h")))
        // The person keeps typing before any push: still ONE entry for the block.
        writer.apply(RowPatch.upsert(Table.BLOCKS, b, "text" to richText("he")))
        writer.apply(RowPatch.upsert(Table.BLOCKS, b, "text" to richText("hello")))
        // Another device's pages already on the server.
        for (i in 1..5) serverPut("pages", newId(), jsonOf("title" to "Other $i", "source" to "mac"))
        pageSize = 2
        val r = engine.sync()
        assertTrue(r.toString(), r is SyncOutcome.Ok)
        val sent = pushes.single()["mutations"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("pages", "placements", "blocks"), sent.map { it.str("table") })
        assertEquals("hello", plainText(sent[2]["fields"]!!.jsonObject["text"]))
        assertEquals(0L, sent[2]["base_version"]!!.jsonPrimitive.content.toLong())
        assertEquals(0, store.outboxCount())
        assertEquals(6, store.all(Table.PAGES).size)
        assertEquals(seq.toString(), store.getValue(Keys.CURSOR))
        assertEquals(1L, store.get(Table.BLOCKS, b)!!["version"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun deletesAreSentWithoutFields() {
        paired()
        val p = notes.createPage(null, "Bye")
        engine.sync()
        notes.deletePage(p)
        engine.sync()
        val del = pushes.last()["mutations"]!!.jsonArray.single().jsonObject
        assertEquals("delete", del.str("op"))
        assertFalse(del.containsKey("fields"))
        assertEquals(1L, del["base_version"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun pullRebasesPendingLocalFields() {
        paired()
        val p = newId()
        serverPut("pages", p, jsonOf("title" to "Original", "icon" to "■", "source" to "mac"))
        engine.sync()
        // Local edit (pending) while another device changes the icon.
        notes.setTitle(p, "Mine")
        serverPut("pages", p, jsonOf("icon" to "◆"))
        engine.pull("tok")
        val local = store.get(Table.PAGES, p)!!
        assertEquals("Mine", local.str("title"))
        assertEquals("◆", local.str("icon"))
        assertEquals(1, store.outboxCount())
        engine.sync()
        val serverRow = rows[p]!!.second
        assertEquals("Mine", serverRow.str("title"))
        assertEquals("◆", serverRow.str("icon"))
    }

    @Test
    fun propertyValuesTravelAsPropFields() {
        paired()
        val db = notes.createDatabase(null, "Tasks")
        val row = notes.createRow(db, "Task")
        engine.sync()
        notes.setProperty(row, "p-due", jsonOf("start" to "2026-12-14", "end" to null, "tz" to null))
        engine.sync()
        val m = pushes.last()["mutations"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("prop:p-due"), m["fields"]!!.jsonObject.keys)
        // And come back from the server into props.
        serverPut("pages", row, jsonOf("prop:p-due" to jsonOf("start" to "2026-12-15", "end" to null, "tz" to null)))
        engine.sync()
        assertEquals("2026-12-15", store.get(Table.PAGES, row)!!.obj("props").obj("p-due").str("start"))
    }

    @Test
    fun extraRowsFromAPushAreStored() {
        paired()
        val p = notes.createPage(null, "Parent")
        val b = newId()
        writer.apply(RowPatch.upsert(Table.BLOCKS, b, "page_id" to p, "position" to "a0", "type" to "paragraph", "text" to richText("mine")))
        engine.sync()
        // Concurrent edits collide: the server keeps ours and answers with a conflict copy.
        val copy = newId()
        extra = { m ->
            if (m.str("row_id") == b) listOf("blocks" to serverPut("blocks", copy, jsonOf("page_id" to p, "parent_block_id" to null,
                "position" to "a0V", "type" to "paragraph", "text" to richText("theirs"), "attrs" to emptyMap<String, Any>(), "conflict_of" to b)))
            else emptyList()
        }
        writer.apply(RowPatch.upsert(Table.BLOCKS, b, "text" to richText("mine!")))
        engine.sync()
        val c = store.get(Table.BLOCKS, copy)!!
        assertEquals(b, c.str("conflict_of"))
        assertEquals(listOf("mine!", "theirs"), notes.blocks(p).map { plainText(it["text"]) })
    }

    @Test
    fun assetsAreUploadedBeforeTheBlockThatShowsThem() {
        paired()
        val p = notes.createPage(null, "Photos")
        val bytes = ByteArray(1000) { (it % 251).toByte() }
        val sha = assets.put(bytes)
        notes.append(p, listOf(app.calm.notes.core.Capture.Image(sha, "image/png", bytes.size.toLong(), "a.png", 10, 10)))
        engine.sync()
        assertEquals(listOf("asset $sha", "push"), events)
        assertTrue(serverAssets[sha]!!.contentEquals(bytes))
        // Known now: a later push of the same block doesn't upload again.
        events.clear()
        val img = notes.blocks(p).single { it.str("type") == "image" }
        writer.apply(RowPatch.upsert(Table.BLOCKS, img.id, "attrs" to jsonOf("asset" to sha, "caption" to richText("cap"), "width" to 50)))
        engine.sync()
        assertEquals(listOf("push"), events)
    }

    @Test
    fun missingAssetsAreFetchedIntoTheOfflineCache() {
        paired()
        val bytes = "a picture from the Mac".toByteArray()
        val sha = AssetCache.sha256(bytes)
        serverAssets[sha] = bytes
        assertTrue(engine.fetchAsset(sha)!!.contentEquals(bytes))
        assertTrue(assets.has(sha))
        server.shutdown()
        assertTrue("served from the cache offline", engine.fetchAsset(sha)!!.contentEquals(bytes))
    }

    @Test
    fun pairingWithAnotherServerResendsEverything() {
        assertTrue(engine.pair("Pixel", "GOOD") is SyncOutcome.Ok)
        val p = notes.createPage(null, "Kept")
        engine.sync()
        assertEquals(0, store.outboxCount())
        store.setValue(Keys.SERVER_URL, server.url("/other/").toString())
        engine.pair("Pixel", "GOOD")
        assertEquals(2, store.outboxCount())
        assertEquals(0L, store.pendingOutbox(10).first { it.rowId == p }.baseVersion)
        assertNull(store.getValue(Keys.CURSOR))
    }
}
