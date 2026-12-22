package app.calm.maps.data.offline.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The route build is automatic work (Wi-Fi and charging), so it runs as plain WorkManager jobs that Android stops after
 * about 10 minutes. It splits itself into runs: each run starts at the first unfinished step and takes only the steps
 * that fit in [RouteBuildPlan.RUN_BUDGET_MS] by their estimates, then hands over to the next run.
 */
class RouteRunsTest {
    private val melbourne = RouteBuildPlan.MELBOURNE_OSM_BYTES
    private val native = RouteBuildPlan.TILE_STEPS + RouteBuildPlan.SPEEDS
    private val minute = 60_000L

    @Test
    fun `Melbourne's native steps all fit in one run after its download`() {
        val steps = RouteBuildPlan.nativeStepsForRun(done = setOf("download"), osmBytes = melbourne, elapsedMs = 2 * minute, ranThisRun = true)
        assertEquals(native, steps)
    }

    @Test
    fun `a run picks up at the first unfinished step`() {
        val steps = RouteBuildPlan.nativeStepsForRun(
            done = setOf("download", "parse", "graph"), osmBytes = melbourne, elapsedMs = 0, ranThisRun = false,
        )
        assertEquals(native.drop(2), steps)
    }

    @Test
    fun `a big area is split across runs, each within the budget`() {
        val big = melbourne * 12
        val done = mutableSetOf("download")
        var runs = 0
        while (done.size < 1 + native.size) {
            val steps = RouteBuildPlan.nativeStepsForRun(done, big, elapsedMs = 0, ranThisRun = false)
            assertTrue(steps.isNotEmpty())
            val estimate = steps.sumOf { RouteBuildPlan.estimateMs(it, big) }
            assertTrue("run $runs: $estimate ms", steps.size == 1 || estimate <= RouteBuildPlan.RUN_BUDGET_MS)
            done += steps.map { it.key }
            runs++
        }
        assertTrue("runs: $runs", runs >= 2)
    }

    @Test
    fun `a run that has done nothing yet always takes one step, however long`() {
        val huge = melbourne * 200
        val steps = RouteBuildPlan.nativeStepsForRun(setOf("download"), huge, elapsedMs = 0, ranThisRun = false)
        assertEquals(listOf(RouteBuildPlan.TILE_STEPS.first()), steps)
    }

    @Test
    fun `a run that spent its time downloading leaves the build to the next run`() {
        val steps = RouteBuildPlan.nativeStepsForRun(setOf("download"), melbourne, elapsedMs = 8 * minute + 30_000, ranThisRun = true)
        assertEquals(emptyList<RouteBuildPlan.Step>(), steps)
    }

    @Test
    fun `the budget leaves room under Android's 10 minutes`() {
        assertTrue(RouteBuildPlan.RUN_BUDGET_MS <= 9 * minute)
    }
}
