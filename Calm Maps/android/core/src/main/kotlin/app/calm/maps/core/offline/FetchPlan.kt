package app.calm.maps.core.offline

/** [length] bytes from [offset] in a file. */
data class ByteSpan(val offset: Long, val length: Long) {
    val end: Long get() = offset + length
}

/** One HTTP range request: [span] of the source, of which only [pieces] (sorted, inside the span) are wanted. */
data class Fetch(val span: ByteSpan, val pieces: List<ByteSpan>)

/**
 * Turns the byte ranges a download wants into few range requests, the way `pmtiles extract` does: neighbouring
 * ranges are joined, and small gaps between them are read through and thrown away, smallest gaps first, while the
 * thrown-away bytes stay within [overfetch] (a share of the wanted bytes). Fewer requests is kinder to the
 * Protomaps host and much faster on a phone. Requests are kept under [maxRequest] bytes (a single range bigger than
 * that is still one request) so a download's progress can be saved between them.
 */
object FetchPlan {
    const val DEFAULT_OVERFETCH = 0.05
    const val DEFAULT_MAX_REQUEST = 8L * 1024 * 1024

    /** [ranges] must be sorted by offset and must not overlap. */
    fun merge(ranges: List<ByteSpan>, overfetch: Double = DEFAULT_OVERFETCH, maxRequest: Long = DEFAULT_MAX_REQUEST): List<Fetch> {
        if (ranges.isEmpty()) return emptyList()
        val n = ranges.size
        // Which gaps (between range i and i+1) may be read through.
        val bridge = BooleanArray(n - 1)
        var budget = overfetch * ranges.sumOf { it.length }
        val order = (0 until n - 1).sortedBy { ranges[it + 1].offset - ranges[it].end }
        for (i in order) {
            val gap = ranges[i + 1].offset - ranges[i].end
            require(gap >= 0) { "ranges overlap or aren't sorted at ${ranges[i]} and ${ranges[i + 1]}" }
            if (gap == 0L) { bridge[i] = true; continue }
            if (gap > budget) break
            budget -= gap
            bridge[i] = true
        }
        val out = ArrayList<Fetch>()
        var pieces = arrayListOf(ranges[0])
        for (i in 1 until n) {
            val start = pieces.first().offset
            if (bridge[i - 1] && ranges[i].end - start <= maxRequest) {
                pieces += ranges[i]
            } else {
                out += Fetch(ByteSpan(start, pieces.last().end - start), pieces)
                pieces = arrayListOf(ranges[i])
            }
        }
        out += Fetch(ByteSpan(pieces.first().offset, pieces.last().end - pieces.first().offset), pieces)
        return out
    }
}
