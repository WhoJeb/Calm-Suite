package app.calm.calendar.sync

import app.calm.calendar.core.Calendar
import app.calm.calendar.core.CalmJson
import app.calm.calendar.core.EntityKind
import app.calm.calendar.core.Event
import app.calm.calendar.core.MemoryStore
import app.calm.calendar.core.Meta
import app.calm.calendar.core.Writer
import app.calm.calendar.core.parseObject
import kotlinx.serialization.json.JsonObject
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
import org.junit.Test

/**
 * The sync engine against a small fake calm-server (MockWebServer) that keeps
 * rows and a change sequence like the real one.
 */
class SyncEngineTest {
    private lateinit var server: MockWebServer
    private val store = MemoryStore()
    private val writer = Writer(store)
    private lateinit var engine: SyncEngine

    /** Fake server state. */
    private val rows = LinkedHashMap<String, Pair<String, JsonObject>>() // id -> (entity, row)
    private val changes = ArrayList<Pair<Long, String>>() // (seq, id)
    private var seq = 0L
    val pushes = ArrayList<JsonObject>()
    var pageSize = 500
    var failPush = false

    private fun meta(v: Long, deleted: Boolean) = mapOf(
        "version" to kotlinx.serialization.json.JsonPrimitive(v),
        "created_at" to kotlinx.serialization.json.JsonPrimitive("2027-01-01T00:00:00.000000Z"),
        "updated_at" to kotlinx.serialization.json.JsonPrimitive("2027-01-01T00:00:00.000000Z"),
        "deleted_at" to if (deleted) kotlinx.serialization.json.JsonPrimitive("2027-01-01T00:00:00.000000Z") else kotlinx.serialization.json.JsonNull,
    )

    fun serverPut(entity: String, id: String, fields: JsonObject, delete: Boolean = false): JsonObject {
        val old = rows[id]?.second
        val v = (old?.get("version")?.jsonPrimitive?.content?.toLong() ?: 0) + 1
        val merged = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        old?.let { merged.putAll(it) }
        merged.putAll(fields)
        merged["id"] = kotlinx.serialization.json.JsonPrimitive(id)
        merged.putAll(meta(v, delete || old?.get("deleted_at")?.let { it !is kotlinx.serialization.json.JsonNull } == true))
        val row = JsonObject(merged)
        rows[id] = entity to row
        changes.add(++seq to id)
        return row
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!
                if (path.encodedPath == "/v1/devices") {
                    val body = parseObject(request.body.readUtf8())
                    return if (body["pairing_code"]!!.jsonPrimitive.content == "GOOD") json("""{"device_id":"d1","token":"tok"}""")
                    else MockResponse().setResponseCode(403).setBody("""{"error":{"kind":"forbidden","message":"bad code"}}""")
                }
                if (request.getHeader("Authorization") != "Bearer tok") {
                    return MockResponse().setResponseCode(401).setBody("""{"error":{"kind":"unauthorized","message":"no"}}""")
                }
                return when (path.encodedPath) {
                    "/v1/sync/push" -> {
                        if (failPush) return MockResponse().setResponseCode(500).setBody("""{"error":{"kind":"server","message":"x"}}""")
                        val body = parseObject(request.body.readUtf8())
                        pushes += body
                        val results = body["mutations"]!!.jsonArray.map { m ->
                            val mo = m.jsonObject
                            val id = mo["id"]!!.jsonPrimitive.content
                            val entity = mo["entity"]!!.jsonPrimitive.content
                            val row = if (mo["op"]!!.jsonPrimitive.content == "delete") serverPut(entity, id, JsonObject(emptyMap()), true)
                            else serverPut(entity, id, mo["fields"]!!.jsonObject)
                            """{"mutation_id":${mo["mutation_id"]},"status":"applied","row":$row}"""
                        }
                        json("""{"results":[${results.joinToString(",")}]}""")
                    }
                    "/v1/sync/pull" -> {
                        val since = path.queryParameter("since")!!.toLong()
                        // Latest change per row after `since`, in change order.
                        val after = changes.filter { it.first > since }
                        val page = after.take(pageSize)
                        val items = page.map { (_, id) -> """{"entity":"${rows[id]!!.first}","row":${rows[id]!!.second}}""" }
                        val cursor = page.lastOrNull()?.first ?: since
                        json("""{"changes":[${items.joinToString(",")}],"cursor":"$cursor","has_more":${after.size > page.size}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        engine = SyncEngine(store, writer, HttpSyncApi(server.url("/").toString()))
    }

    @After fun tearDown() = server.shutdown()

    private fun json(s: String) = MockResponse().setHeader("content-type", "application/json").setBody(s)

    private fun fields(row: app.calm.calendar.core.SyncRow) = row.fields()

    private fun seed() {
        store.put(Calendar("11111111-1111-1111-1111-111111111111", "Personal", glyph = "●", meta = Meta(1, seeded = true)))
        store.put(Event("22222222-2222-2222-2222-222222222222", "11111111-1111-1111-1111-111111111111", "Sample",
            start = "2027-01-04T09:00:00", end = "2027-01-04T10:00:00", timezone = "UTC", meta = Meta(1, seeded = true)))
    }

    @Test
    fun notPairedIsQuiet() {
        assertEquals(SyncOutcome.NotPaired, engine.sync())
    }

    @Test
    fun pairingStoresTheTokenAndWrongCodeIsAFriendlyFailure() {
        assertTrue(engine.pair("Pixel", "BAD") is SyncOutcome.Failed)
        assertNull(store.getValue(Keys.TOKEN))
        assertTrue(engine.pair("Pixel", "GOOD") is SyncOutcome.Ok)
        assertEquals("tok", store.getValue(Keys.TOKEN))
        assertEquals("d1", store.getValue(Keys.DEVICE_ID))
    }

    @Test
    fun unreachableServerKeepsTheOutbox() {
        store.setValue(Keys.TOKEN, "tok")
        writer.put(Calendar("c1", "Work"))
        server.shutdown()
        val r = engine.sync()
        assertTrue(r is SyncOutcome.Offline)
        assertEquals(1, store.outboxCount())
        assertEquals("Server not reachable", store.getValue(Keys.LAST_STATUS))
    }

    @Test
    fun serverErrorDuringPushKeepsTheOutbox() {
        store.setValue(Keys.TOKEN, "tok")
        writer.put(Calendar("c1", "Work"))
        failPush = true
        assertTrue(engine.sync() is SyncOutcome.Failed)
        assertEquals(1, store.outboxCount())
    }

    @Test
    fun revokedTokenIsReported() {
        store.setValue(Keys.TOKEN, "old")
        assertTrue(engine.sync() is SyncOutcome.Unauthorized)
    }

    @Test
    fun pushesInOrderThenPullsWithCursorPaging() {
        store.setValue(Keys.TOKEN, "tok")
        store.setValue(Keys.FIRST_PULL_DONE, "1")
        writer.put(Calendar("c1", "Work"))
        writer.put(Event("e1", "c1", "A", start = "2027-01-04T09:00:00", end = "2027-01-04T10:00:00", timezone = "UTC"))
        writer.put((store.get(EntityKind.EVENT, "e1") as Event).copy(title = "B"))
        // Another device's rows already on the server.
        for (i in 1..5) serverPut("label", "l$i", CalmJson.parseToJsonElement("""{"name":"L$i","colour":"#111111"}""").jsonObject)
        pageSize = 2
        val r = engine.sync()
        assertTrue(r.toString(), r is SyncOutcome.Ok)
        val sent = pushes.single()["mutations"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("c1", "e1", "e1"), sent.map { it["id"]!!.jsonPrimitive.content })
        assertEquals("""{"title":"B"}""", sent[2]["fields"].toString())
        assertEquals(1L, sent[2]["base_version"]!!.jsonPrimitive.content.toLong())
        assertEquals(0, store.outboxCount())
        assertEquals(5, store.all(EntityKind.LABEL).size)
        assertEquals(seq.toString(), store.getValue(Keys.CURSOR))
        assertEquals("B", (store.get(EntityKind.EVENT, "e1") as Event).title)
        assertEquals(2, store.get(EntityKind.EVENT, "e1")!!.meta.version)
    }

    @Test
    fun deletesAreSentWithoutFields() {
        store.setValue(Keys.TOKEN, "tok"); store.setValue(Keys.FIRST_PULL_DONE, "1")
        writer.put(Calendar("c1", "Work"))
        engine.sync()
        writer.delete(EntityKind.CALENDAR, "c1")
        engine.sync()
        val del = pushes.last()["mutations"]!!.jsonArray.single().jsonObject
        assertEquals("delete", del["op"]!!.jsonPrimitive.content)
        assertFalse(del.containsKey("fields"))
    }

    @Test
    fun pullRebasesPendingLocalFields() {
        store.setValue(Keys.TOKEN, "tok"); store.setValue(Keys.FIRST_PULL_DONE, "1")
        val e = Event("e1", "c1", "Original", location = "Here", start = "2027-01-04T09:00:00", end = "2027-01-04T10:00:00", timezone = "UTC")
        serverPut("event", "e1", e.fields())
        engine.pull("tok")
        // Local edit (pending) while another device changes the location.
        writer.put((store.get(EntityKind.EVENT, "e1") as Event).copy(title = "Mine"))
        serverPut("event", "e1", CalmJson.parseToJsonElement("""{"location":"There"}""").jsonObject)
        engine.pull("tok")
        val local = store.get(EntityKind.EVENT, "e1") as Event
        assertEquals("Mine", local.title)
        assertEquals("There", local.location)
        assertEquals(1, store.outboxCount())
        // Next round pushes the title; server row now has both.
        engine.sync()
        val serverRow = rows["e1"]!!.second
        assertEquals("Mine", serverRow["title"]!!.jsonPrimitive.content)
        assertEquals("There", serverRow["location"]!!.jsonPrimitive.content)
    }

    @Test
    fun seedRuleEmptyServerPromotesSeedRows() {
        seed()
        store.setValue(Keys.TOKEN, "tok")
        val r = engine.sync()
        assertTrue(r is SyncOutcome.Ok)
        assertEquals(setOf("11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222"), rows.keys)
        assertTrue(store.all(EntityKind.CALENDAR).none { it.meta.seeded })
        assertEquals(0, store.outboxCount())
        // The calendar is created before the event that uses it.
        val sent = pushes.flatMap { p -> p["mutations"]!!.jsonArray.map { it.jsonObject["entity"]!!.jsonPrimitive.content } }
        assertEquals(listOf("calendar", "event"), sent)
    }

    @Test
    fun seedRuleServerWithCalendarsDropsUneditedSeeds() {
        seed()
        serverPut("calendar", "c-real", Calendar("c-real", "Family", glyph = "◆").let(::fields))
        store.setValue(Keys.TOKEN, "tok")
        engine.sync()
        assertEquals(listOf("c-real"), store.all(EntityKind.CALENDAR).map { it.id })
        assertTrue(store.all(EntityKind.EVENT).isEmpty())
        assertEquals(setOf("c-real"), rows.keys)
    }

    @Test
    fun seedRuleKeepsEditedSeedsAndTheirCalendar() {
        seed()
        writer.put((store.get(EntityKind.EVENT, "22222222-2222-2222-2222-222222222222") as Event).copy(title = "My real event"))
        serverPut("calendar", "c-real", Calendar("c-real", "Family").let(::fields))
        store.setValue(Keys.TOKEN, "tok")
        engine.sync()
        assertEquals(setOf("c-real", "11111111-1111-1111-1111-111111111111"), store.all(EntityKind.CALENDAR).map { it.id }.toSet())
        assertEquals("My real event", (rows["22222222-2222-2222-2222-222222222222"]!!.second["title"])!!.jsonPrimitive.content)
        assertTrue(rows.containsKey("11111111-1111-1111-1111-111111111111"))
        assertEquals(0, store.outboxCount())
    }
}
