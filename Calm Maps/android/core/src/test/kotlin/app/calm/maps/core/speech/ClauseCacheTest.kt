package app.calm.maps.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Recent clauses kept ready to play (ADR 0010 decision 3). */
class ClauseCacheTest {

    @Test
    fun `keeps what was put, by clause and rate`() {
        val cache = ClauseCache(maxEntries = 4, maxSamples = 1_000)
        val audio = FloatArray(10)
        cache.put("In 200 metres,", 1f, audio)
        assertSame(audio, cache.get("In 200 metres,", 1f))
        assertNull(cache.get("In 200 metres,", 1.25f), "a different rate is different audio")
        assertNull(cache.get("In 300 metres,", 1f))
    }

    @Test
    fun `drops the least recently used past the entry limit`() {
        val cache = ClauseCache(maxEntries = 2, maxSamples = 1_000)
        cache.put("a", 1f, FloatArray(1))
        cache.put("b", 1f, FloatArray(1))
        cache.get("a", 1f)
        cache.put("c", 1f, FloatArray(1))
        assertNull(cache.get("b", 1f))
        assertEquals(setOf("a", "c"), setOf("a", "b", "c").filter { cache.get(it, 1f) != null }.toSet())
    }

    @Test
    fun `drops the oldest past the sample budget, and never keeps one bigger than it`() {
        val cache = ClauseCache(maxEntries = 10, maxSamples = 100)
        cache.put("a", 1f, FloatArray(60))
        cache.put("b", 1f, FloatArray(60))
        assertNull(cache.get("a", 1f))
        assertEquals(60, cache.get("b", 1f)?.size)
        cache.put("huge", 1f, FloatArray(101))
        assertNull(cache.get("huge", 1f))
        assertEquals(60, cache.samples)
    }

    @Test
    fun `clear empties it`() {
        val cache = ClauseCache(maxEntries = 10, maxSamples = 100)
        cache.put("a", 1f, FloatArray(5))
        cache.clear()
        assertNull(cache.get("a", 1f))
        assertEquals(0, cache.samples)
    }
}
