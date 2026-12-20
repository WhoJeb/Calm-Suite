package app.calm.maps.core.guidance

import kotlin.math.roundToLong

/** How distances and street names are said aloud, in plain Australian English. */
object Speech {
    /** Below this, distances are said to the nearest [SHORT_STEP_METRES]; from here, to the nearest [LONG_STEP_METRES]. */
    const val SHORT_DISTANCE_METRES = 200.0
    const val SHORT_STEP_METRES = 10.0
    const val LONG_STEP_METRES = 50.0

    /** "120 metres", "300 metres", "1 kilometre", "1.5 kilometres", "12 kilometres". */
    fun distance(metres: Double): String {
        val m = metres.coerceAtLeast(0.0)
        val rounded = if (m < SHORT_DISTANCE_METRES) {
            roundTo(m, SHORT_STEP_METRES).coerceAtLeast(SHORT_STEP_METRES)
        } else {
            roundTo(m, LONG_STEP_METRES)
        }
        if (rounded < 1000) return "${rounded.toLong()} metres"

        val km = if (m < 9950) roundTo(m, 100.0) / 1000 else roundTo(m, 1000.0) / 1000
        val number = if (km % 1.0 == 0.0) km.toLong().toString() else km.toString()
        return if (number == "1") "1 kilometre" else "$number kilometres"
    }

    /** Spells out abbreviations so the voice says "King Street", not "King St". */
    fun street(name: String): String {
        val words = name.trim().split(Regex("\\s+"))
        return words.mapIndexed { i, raw ->
            val word = raw.removeSuffix(".")
            when {
                i == 0 && words.size > 1 && word in LEADING -> LEADING.getValue(word)
                i > 0 && word in STREET_TYPES -> STREET_TYPES.getValue(word)
                i == words.lastIndex && i > 1 && word in COMPASS && isStreetType(words[i - 1]) -> COMPASS.getValue(word)
                else -> raw
            }
        }.joinToString(" ")
    }

    private fun isStreetType(word: String): Boolean {
        val w = word.removeSuffix(".")
        return w in STREET_TYPES || w in STREET_TYPES.values
    }

    private fun roundTo(value: Double, step: Double): Double = (value / step).roundToLong() * step

    private val LEADING = mapOf("St" to "Saint", "Mt" to "Mount")

    internal val STREET_TYPES = mapOf(
        "St" to "Street", "Rd" to "Road", "Hwy" to "Highway", "Pde" to "Parade", "Ave" to "Avenue",
        "Av" to "Avenue", "Dr" to "Drive", "Cres" to "Crescent", "Ct" to "Court", "Pl" to "Place",
        "Tce" to "Terrace", "Bvd" to "Boulevard", "Blvd" to "Boulevard", "Ln" to "Lane", "La" to "Lane",
        "Cl" to "Close", "Gr" to "Grove", "Fwy" to "Freeway", "Mwy" to "Motorway", "Esp" to "Esplanade",
        "Cct" to "Circuit", "Hts" to "Heights", "Sq" to "Square", "Gdns" to "Gardens", "Pkwy" to "Parkway",
        "Pwy" to "Parkway", "Rdwy" to "Roadway", "Gte" to "Gate", "Wy" to "Way", "Cir" to "Circle",
    )

    private val COMPASS = mapOf("N" to "North", "S" to "South", "E" to "East", "W" to "West")
}
