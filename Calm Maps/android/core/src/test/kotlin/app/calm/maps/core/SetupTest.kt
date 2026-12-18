package app.calm.maps.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Proves the :core setup: JUnit via kotlin.test, and the kotlinx-serialization plugin. */
class SetupTest {
    @Serializable
    private data class Probe(val name: String, val lat: Double, val lon: Double)

    @Test
    fun placeholderStyleIsServedOverHttps() {
        assertTrue(MapStyles.PLACEHOLDER.startsWith("https://"))
    }

    @Test
    fun serializationRoundTrips() {
        val probe = Probe("Newtown", -33.8978, 151.1794)
        assertEquals(probe, Json.decodeFromString<Probe>(Json.encodeToString(probe)))
    }
}
