package app.calm.calendar.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class SseParserTest {
    private fun parse(text: String): List<SseEvent> {
        val p = SseParser()
        return text.split("\n").mapNotNull { p.line(it) }
    }

    @Test
    fun pingsAndCommentsAreIgnored() {
        assertEquals(emptyList<SseEvent>(), parse(": connected\n\n: ping\n\n"))
    }

    @Test
    fun changedEventsCarryTheirData() {
        val evs = parse(": ping\n\nevent: changed\ndata: {\"cursor\": \"42\"}\n\n")
        assertEquals(listOf(SseEvent("changed", "{\"cursor\": \"42\"}")), evs)
    }

    @Test
    fun multiLineDataDefaultTypeAndNoSpaceAfterColon() {
        val evs = parse("data:one\ndata: two\n\nevent:changed\ndata:3\n\n")
        assertEquals(listOf(SseEvent("message", "one\ntwo"), SseEvent("changed", "3")), evs)
    }

    @Test
    fun anEventWithoutDataIsDroppedAndStateResets() {
        val evs = parse("event: changed\n\ndata: x\n\n")
        assertEquals(listOf(SseEvent("message", "x")), evs)
    }

    @Test
    fun cursorComparison() {
        assertTrue(LiveStream.isNewer("10", "9"))
        assertFalse(LiveStream.isNewer("9", "10"))
        assertFalse(LiveStream.isNewer("10", "10"))
        assertTrue(LiveStream.isNewer("1", null))
        assertTrue(LiveStream.isNewer("abc", "abd")) // opaque: different means newer
    }

    @Test
    fun backoffDoublesToAMinuteAndResets() {
        val b = Backoff()
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), List(8) { b.next() })
        b.reset()
        assertEquals(1_000L, b.next())
    }
}

/** The stream loop against MockWebServer, with a recorded (instant) sleep. */
class LiveStreamTest {
    private lateinit var server: MockWebServer
    private val sleeps = ArrayList<Long>()
    private var nudges = 0
    private var cursor: String? = "4"
    private var paired = true

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() = server.shutdown()

    private fun sse(body: String) = MockResponse().setHeader("content-type", "text/event-stream").setBody(body)
    private val unauthorized = MockResponse().setResponseCode(401).setBody("""{"error":{"kind":"unauthorized","message":"no"}}""")

    private fun stream(maxSleeps: Int = 20) = LiveStream(
        config = { if (paired) server.url("/").toString() to "tok" else null },
        storedCursor = { cursor },
        onNudge = { nudges++ },
        sleep = { ms ->
            sleeps += ms
            if (sleeps.size >= maxSleeps) throw CancellationException("enough")
        },
    )

    private fun run(s: LiveStream) = runBlocking {
        try { withTimeout(10_000) { s.run() } } catch (_: CancellationException) {}
    }

    @Test
    fun nudgesOnlyForNewerCursorsAndSendsTheToken() {
        server.enqueue(sse(": connected\n\n: ping\n\nevent: changed\ndata: {\"cursor\": \"5\"}\n\nevent: changed\ndata: {\"cursor\": \"3\"}\n\n"))
        server.enqueue(unauthorized)
        run(stream())
        assertEquals(1, nudges)
        val req = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/v1/sync/stream", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertEquals(2, server.requestCount) // stopped after the 401
    }

    @Test
    fun backsOffExponentiallyAndResetsAfterAGoodConnection() {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(sse(": connected\n\n")) // good, then the server closes it
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(unauthorized)
        run(stream())
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 1_000L, 2_000L), sleeps)
        assertEquals(6, server.requestCount)
    }

    @Test
    fun reconnectingAfterADropPullsOnce() {
        server.enqueue(sse(": connected\n\n"))
        server.enqueue(sse(": connected\n\n"))
        server.enqueue(unauthorized)
        run(stream())
        assertEquals(1, nudges) // the second connection may have missed changes
        assertEquals(listOf(1_000L, 1_000L), sleeps)
    }

    @Test
    fun unreachableServerKeepsRetryingUpToAMinute() {
        val url = server.url("/").toString()
        server.shutdown() // connection refused from now on
        val s = LiveStream(
            config = { url to "tok" }, storedCursor = { cursor }, onNudge = { nudges++ },
            sleep = { ms -> sleeps += ms; if (sleeps.size >= 8) throw CancellationException("enough") },
        )
        run(s)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), sleeps)
        assertEquals(0, nudges)
    }

    @Test
    fun doesNothingWhenUnpaired() {
        paired = false
        run(stream())
        assertEquals(0, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }
}
