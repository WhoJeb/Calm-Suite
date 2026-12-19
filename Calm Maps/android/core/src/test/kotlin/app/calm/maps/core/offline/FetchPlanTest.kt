package app.calm.maps.core.offline

import kotlin.test.Test
import kotlin.test.assertEquals

class FetchPlanTest {
    private fun r(offset: Long, length: Long) = ByteSpan(offset, length)

    @Test
    fun touchingRangesBecomeOneRequest() {
        val fetches = FetchPlan.merge(listOf(r(0, 100), r(100, 100), r(200, 50)), overfetch = 0.0, maxRequest = 1_000_000)
        assertEquals(listOf(ByteSpan(0, 250)), fetches.map { it.span })
        assertEquals(listOf(r(0, 100), r(100, 100), r(200, 50)), fetches.single().pieces)
    }

    @Test
    fun smallGapsAreFetchedThroughWhileTheWasteStaysWithinTheOverfetchShare() {
        // 390 wanted bytes at 5% may waste 19: the 10-byte gap is read through, the 9,700-byte one isn't.
        val ranges = listOf(r(0, 100), r(100, 100), r(210, 90), r(10_000, 100))
        val fetches = FetchPlan.merge(ranges, overfetch = 0.05, maxRequest = 1_000_000)
        assertEquals(listOf(ByteSpan(0, 300), ByteSpan(10_000, 100)), fetches.map { it.span })
    }

    @Test
    fun theSmallestGapsAreSpentFirst() {
        // Budget 0.1 * 300 = 30: the 5 and 20 byte gaps fit (25), the 25 byte gap would not.
        val ranges = listOf(r(0, 100), r(125, 100), r(245, 50), r(300, 50))
        val fetches = FetchPlan.merge(ranges, overfetch = 0.1, maxRequest = 1_000_000)
        assertEquals(listOf(ByteSpan(0, 100), ByteSpan(125, 225)), fetches.map { it.span })
    }

    @Test
    fun requestsStayUnderTheSizeCapSoProgressCanBeSaved() {
        val ranges = (0 until 5).map { r(it * 100L, 100) }
        val fetches = FetchPlan.merge(ranges, overfetch = 0.0, maxRequest = 250)
        assertEquals(listOf(200L, 200L, 100L), fetches.map { it.span.length })
    }

    @Test
    fun oneTileBiggerThanTheCapIsStillOneRequest() {
        val fetches = FetchPlan.merge(listOf(r(0, 1_000), r(1_000, 10)), overfetch = 0.0, maxRequest = 500)
        assertEquals(listOf(ByteSpan(0, 1_000), ByteSpan(1_000, 10)), fetches.map { it.span })
    }

    @Test
    fun nothingWantedIsNoRequests() {
        assertEquals(emptyList(), FetchPlan.merge(emptyList(), overfetch = 0.05, maxRequest = 100))
    }
}
