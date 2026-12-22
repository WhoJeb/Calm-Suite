package app.calm.maps.core.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Reading Protomaps' public build list (`builds.json`) and picking the newest build the app's styles can draw. */
class ProtomapsBuildsTest {
    // The shape of https://build-metadata.protomaps.dev/builds.json as read on 2026-12-20, trimmed.
    private val list = """
        [{"key":"20230918.pmtiles","size":114683195425,"uploaded":"2023-09-18T11:02:48.409Z","version":"0.0.0"},
         {"key":"20260811.pmtiles","size":139000000000,"md5sum":"x","uploaded":"2026-08-11T09:00:00.000Z","version":"4.15.1"},
         {"key":"20261218.pmtiles","size":140461951965,"b3sum":"y","uploaded":"2026-12-18T09:04:56.364Z","version":"4.15.2"},
         {"key":"20261219.pmtiles","size":140468972654,"uploaded":"2026-12-19T09:04:01.325Z","version":"4.15.2"}]
    """.trimIndent()

    @Test
    fun readsEachBuildsDateAndSchema() {
        val builds = ProtomapsBuilds.parse(list)
        assertEquals(4, builds.size)
        assertEquals(ProtomapsBuilds.Build("20261219", "4.15.2"), builds.last())
    }

    @Test
    fun theNewestBuildWithTheStylesSchemaWins() {
        assertEquals("20261219", ProtomapsBuilds.newest(ProtomapsBuilds.parse(list), schemaMajor = 4)?.version)
    }

    @Test
    fun aBuildOnANewSchemaIsSkippedBecauseTheStylesCantDrawIt() {
        val withV5 = list.dropLast(1) + """,{"key":"20261220.pmtiles","size":1,"version":"5.0.0"}]"""
        assertEquals("20261219", ProtomapsBuilds.newest(ProtomapsBuilds.parse(withV5), schemaMajor = 4)?.version)
    }

    @Test
    fun oddEntriesAreSkippedNotFatal() {
        val odd = """[{"key":"latest.pmtiles","version":"4.1.0"},{"key":"20261201.pmtiles"},{"nothing":1},
            {"key":"2026121.pmtiles","version":"4.1.0"},{"key":"20261202.pmtiles","version":"4.2.0"}]"""
        assertEquals(listOf(ProtomapsBuilds.Build("20261202", "4.2.0")), ProtomapsBuilds.parse(odd))
    }

    @Test
    fun somethingThatIsntTheListGivesNoBuilds() {
        assertEquals(emptyList(), ProtomapsBuilds.parse("<html>Not found</html>"))
        assertEquals(emptyList(), ProtomapsBuilds.parse("""{"key":"20261219.pmtiles"}"""))
        assertNull(ProtomapsBuilds.newest(emptyList(), schemaMajor = 4))
    }

    @Test
    fun theNewestIsNeverOlderThanAFloor() {
        // The pinned build is kept for good; a list that somehow only has older builds doesn't take the map backwards.
        val old = ProtomapsBuilds.parse("""[{"key":"20260101.pmtiles","version":"4.10.0"}]""")
        assertEquals("20260811", ProtomapsBuilds.newest(old, schemaMajor = 4, floor = "20260811")?.version)
        assertEquals("20261219", ProtomapsBuilds.newest(ProtomapsBuilds.parse(list), schemaMajor = 4, floor = "20260811")?.version)
    }
}
