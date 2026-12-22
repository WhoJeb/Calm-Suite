package app.calm.maps.core.guidance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where the next turn prompt will be said, so the voice can make it ahead (ADR 0010 decision 3). */
class NextCueTest {

    @Test
    fun `in town the next cue below the car is 200 m, then 50 m`() {
        assertEquals(200.0, VoiceCues.nextCueDistance(distanceMetres = 400.0, speedMps = 0.0, limitKmh = 50))
        assertEquals(50.0, VoiceCues.nextCueDistance(distanceMetres = 150.0, speedMps = 0.0, limitKmh = 50))
        assertNull(VoiceCues.nextCueDistance(distanceMetres = 40.0, speedMps = 0.0, limitKmh = 50), "every cue passed")
    }

    @Test
    fun `on a fast road it is 1 km, 500 m, 200 m, plus the speech lead`() {
        // At 25 m/s the cue fires 1.5 s (37.5 m) early, so the prompt is said at about 537.5 m.
        assertEquals(537.5, VoiceCues.nextCueDistance(distanceMetres = 800.0, speedMps = 25.0, limitKmh = 100))
        assertEquals(1_000.0, VoiceCues.nextCueDistance(distanceMetres = 3_000.0, speedMps = 0.0, limitKmh = 100))
    }

    @Test
    fun `a cue the car is already inside is not next`() {
        assertEquals(237.5, VoiceCues.nextCueDistance(distanceMetres = 530.0, speedMps = 25.0, limitKmh = 100))
    }
}
