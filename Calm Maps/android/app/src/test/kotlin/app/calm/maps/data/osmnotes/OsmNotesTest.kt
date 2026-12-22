package app.calm.maps.data.osmnotes

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * The report flow, against a fake API only: a real post would publish a public note on OpenStreetMap, so no test
 * here (or anywhere) constructs [HttpOsmNotesApi] or reaches the network.
 */
class OsmNotesTest {
    private val cafe = Place(
        LatLng(-33.8981, 151.1749), name = "Marlowe & Finch", category = "cafe", source = PlaceSource.OSM,
        sourceId = "node/123456", label = "Mum's favourite", note = "Ask for Sam",
    )

    private class MemoryStore : OutboxStore {
        var json: String? = null
        override fun read() = json
        override fun write(json: String) {
            this.json = json
        }
    }

    /** Answers with [next] each time, and keeps what it was asked to post. */
    private class FakeApi(var next: PostResult) : OsmNotesApi {
        val posted = mutableListOf<OsmNoteDraft>()
        override suspend fun post(note: OsmNoteDraft): PostResult {
            posted += note
            return next
        }
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-19T03:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `the note names the app, the problem and the map's own place, never the user's label or note`() {
        val text = OsmNoteText.build(OsmProblem.WRONG_HOURS, "  Opens at 7 on weekdays now ", cafe)
        assertEquals(
            "Reported from Calm Maps: Wrong hours.\nPlace: Marlowe & Finch\n" +
                "OpenStreetMap object: https://www.openstreetmap.org/node/123456\n\nOpens at 7 on weekdays now",
            text,
        )
        assertFalse(text.contains("Mum"))
        assertFalse(text.contains("Sam"))
    }

    @Test
    fun `a place not from OpenStreetMap gets no object link, and long text is cut`() {
        val gnaf = cafe.copy(source = PlaceSource.GNAF, sourceId = "GAVIC123", name = null)
        val text = OsmNoteText.build(OsmProblem.OTHER, "x".repeat(5000), gnaf)
        assertTrue(text.startsWith("Reported from Calm Maps: Other.\n\n"))
        assertEquals(OsmNoteText.MAX_DETAILS, text.substringAfter("\n\n").length)
    }

    @Test
    fun `Other needs words, the rest don't`() {
        assertFalse(OsmNoteText.canSend(null, "anything"))
        assertTrue(OsmNoteText.canSend(OsmProblem.CLOSED, ""))
        assertFalse(OsmNoteText.canSend(OsmProblem.OTHER, "  "))
        assertTrue(OsmNoteText.canSend(OsmProblem.OTHER, "Entrance is round the back"))
    }

    @Test
    fun `OpenStreetMap's answer gives the note's id and page`() {
        val answer = """{"type":"Feature","geometry":{"type":"Point","coordinates":[151.1749,-33.8981]},
            "properties":{"id":4567890,"url":"https://api.openstreetmap.org/api/0.6/notes/4567890.json","status":"open"}}"""
        assertEquals(4567890L, HttpOsmNotesApi.noteId(answer))
        assertEquals("https://www.openstreetmap.org/note/4567890", HttpOsmNotesApi.noteUrl(4567890))
    }

    @Test
    fun `busy or failing servers are retried, refusals aren't`() {
        assertTrue(HttpOsmNotesApi.classify(429, "") is PostResult.Retry)
        assertTrue(HttpOsmNotesApi.classify(503, "") is PostResult.Retry)
        assertTrue(HttpOsmNotesApi.classify(403, "") is PostResult.Refused)
        assertTrue(HttpOsmNotesApi.classify(400, "No text was given") is PostResult.Refused)
    }

    @Test
    fun `sent at once, the note's link comes back and is remembered`() = runTest {
        val api = FakeApi(PostResult.Posted(42, HttpOsmNotesApi.noteUrl(42)))
        var scheduled = 0
        val outbox = OsmNoteOutbox(api, MemoryStore(), clock) { scheduled++ }
        val note = outbox.draft(cafe.lat, cafe.lng, OsmNoteText.build(OsmProblem.CLOSED, "", cafe))

        assertEquals(SendOutcome.Sent("https://www.openstreetmap.org/note/42"), outbox.send(note))
        assertEquals(0, scheduled)
        assertEquals(listOf(42L), outbox.sent.value.map { it.noteId })
        assertEquals(cafe.lat, api.posted.single().lat, 0.0)
    }

    @Test
    fun `with no signal the note waits on the phone, survives a restart and is sent later`() = runTest {
        val api = FakeApi(PostResult.Retry("no signal"))
        val store = MemoryStore()
        var scheduled = 0
        val outbox = OsmNoteOutbox(api, store, clock) { scheduled++ }
        val note = outbox.draft(cafe.lat, cafe.lng, "Reported from Calm Maps: Closed.")

        assertEquals(SendOutcome.Queued, outbox.send(note))
        assertEquals(1, scheduled)
        assertEquals(listOf(note), outbox.pending.value)

        // The app restarts; the worker runs once there's signal.
        val later = OsmNoteOutbox(api, store, clock) { scheduled++ }
        assertEquals(listOf(note), later.pending.value)
        assertFalse(later.sendPending())
        api.next = PostResult.Posted(7, HttpOsmNotesApi.noteUrl(7))
        assertTrue(later.sendPending())
        assertEquals(emptyList<OsmNoteDraft>(), later.pending.value)
        assertEquals(listOf(7L), later.sent.value.map { it.noteId })
    }

    @Test
    fun `a refused note says why and isn't kept`() = runTest {
        val api = FakeApi(PostResult.Refused(403, "OpenStreetMap only takes notes from signed-in mappers here"))
        val outbox = OsmNoteOutbox(api, MemoryStore(), clock) {}
        val outcome = outbox.send(outbox.draft(cafe.lat, cafe.lng, "Reported from Calm Maps: Other.\n\nx"))
        assertTrue(outcome is SendOutcome.Refused)
        assertEquals(emptyList<OsmNoteDraft>(), outbox.pending.value)
    }
}
