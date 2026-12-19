package app.calm.maps.core.drivermode

/**
 * The user's pace-note scale, 1 the tightest and [top] the fastest (ADR 0009 decision 1). A corner's grade comes from
 * its tightest radius alone, against fixed thresholds: the same corner gets the same number at any speed.
 */
enum class GradeScale(val top: Int, val label: String, private val upperRadii: DoubleArray) {
    /** Under 20 m is a 1, under 35 a 2, 60 a 3, 100 a 4, 150 a 5; anything more open a 6. */
    ONE_TO_SIX(6, "1–6", doubleArrayOf(20.0, 35.0, 60.0, 100.0, 150.0)),

    /** Under 12 m is a 1, then 20, 30, 45, 65, 90, 125, 175, 250; anything more open a 10. */
    ONE_TO_TEN(10, "1–10", doubleArrayOf(12.0, 20.0, 30.0, 45.0, 65.0, 90.0, 125.0, 175.0, 250.0));

    fun grade(radiusMetres: Double): Int {
        val i = upperRadii.indexOfFirst { radiusMetres < it }
        return if (i < 0) top else i + 1
    }

    companion object {
        val DEFAULT = ONE_TO_SIX

        fun named(name: String?): GradeScale = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
