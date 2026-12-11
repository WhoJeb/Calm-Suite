package app.calm.calendar.sync

import app.calm.calendar.core.MemoryStore
import app.calm.calendar.core.Writer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Unpairing revokes the device on the server first, but never depends on it. */
class UnpairTest {
    private lateinit var server: MockWebServer
    private val store = MemoryStore()
    private lateinit var engine: SyncEngine

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        engine = SyncEngine(store, Writer(store), HttpSyncApi(server.url("/").toString()))
        store.setValue(Keys.TOKEN, "tok")
        store.setValue(Keys.DEVICE_ID, "d-1")
    }

    @After fun tearDown() = server.shutdown()

    private fun assertForgotten() {
        assertNull(store.getValue(Keys.TOKEN))
        assertNull(store.getValue(Keys.DEVICE_ID))
    }

    @Test
    fun revokesThenForgetsTheToken() {
        server.enqueue(MockResponse().setHeader("content-type", "application/json")
            .setBody("""{"device_id":"d-1","revoked_at":"2026-12-11T10:00:00.000000Z"}"""))
        assertEquals(SyncEngine.Unpaired.REVOKED, engine.unpair())
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1/devices/d-1/revoke", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertForgotten()
        assertEquals("Not paired", store.getValue(Keys.LAST_STATUS))
    }

    @Test
    fun unauthorizedMeansAlreadyRevoked() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"kind":"unauthorized","message":"unknown or revoked token"}}"""))
        assertEquals(SyncEngine.Unpaired.ALREADY_REVOKED, engine.unpair())
        assertForgotten()
        assertEquals("Not paired", store.getValue(Keys.LAST_STATUS))
    }

    @Test
    fun aNetworkFailureStillUnpairsWithAQuietStatus() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertEquals(SyncEngine.Unpaired.NOT_REVOKED, engine.unpair())
        assertForgotten()
        assertTrue(store.getValue(Keys.LAST_STATUS)!!.contains("couldn't be told"))
    }

    @Test
    fun forbiddenMeansNotRevokedButStillUnpairs() {
        // Revoke is self-only: another device's id gives 403.
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"kind":"forbidden","message":"a device may only revoke itself"}}"""))
        assertEquals(SyncEngine.Unpaired.NOT_REVOKED, engine.unpair())
        assertForgotten()
        assertTrue(store.getValue(Keys.LAST_STATUS)!!.contains("couldn't be told"))
    }

    @Test
    fun aServerErrorStillUnpairs() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"kind":"server","message":"boom"}}"""))
        assertEquals(SyncEngine.Unpaired.NOT_REVOKED, engine.unpair())
        assertForgotten()
    }
}
