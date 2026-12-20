package app.calm.maps.core.speech

/**
 * Recently made clauses of speech, ready to play (ADR 0010 decision 3): "In 200 metres,", pace calls, "Lap closed.".
 * Keyed by the clause and its rate; the least recently used go first once there are more than [maxEntries] or more
 * than [maxSamples] samples in all. Thread-safe.
 */
class ClauseCache(private val maxEntries: Int, private val maxSamples: Int) {
    private val map = LinkedHashMap<Pair<String, Float>, FloatArray>(16, 0.75f, true)

    /** Samples held now. */
    var samples: Int = 0
        private set

    @Synchronized
    fun get(clause: String, rate: Float): FloatArray? = map[clause to rate]

    @Synchronized
    fun put(clause: String, rate: Float, audio: FloatArray) {
        if (audio.size > maxSamples) return
        map.put(clause to rate, audio)?.let { samples -= it.size }
        samples += audio.size
        val oldest = map.entries.iterator()
        while ((map.size > maxEntries || samples > maxSamples) && oldest.hasNext()) {
            samples -= oldest.next().value.size
            oldest.remove()
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
        samples = 0
    }
}
