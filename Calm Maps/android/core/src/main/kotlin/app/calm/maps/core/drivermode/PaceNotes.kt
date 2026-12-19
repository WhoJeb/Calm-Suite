package app.calm.maps.core.drivermode

import kotlin.math.roundToInt

/** How one corner of a call leads into the next: straight away ("into") or shortly after ("and"). */
enum class Link(val word: String) { INTO("into"), AND("and") }

/**
 * One call (GLOSSARY "Pace note"): one corner, or up to three close ones chained, or the finish of a point-to-point
 * course. [links] has one fewer entry than [corners].
 */
data class PaceNote(
    val corners: List<Corner>,
    val links: List<Link> = emptyList(),
    /** Where the finish line is, for the finish note; null for a corner note. */
    val finishMetres: Double? = null,
) {
    /** Where along the course the call is about: its first corner's start, or the finish line. */
    val startMetres: Double get() = finishMetres ?: corners.first().startMetres

    val isFinish: Boolean get() = finishMetres != null
}

/** Groups corners into calls and words them (ADR 0009 decision 2). Fixed short words only. */
object PaceNotes {
    /** The next corner starts within this many metres of the last ending: "into". */
    const val INTO_METRES = 30.0
    /** ...within this many: "and". Further apart, a new call. */
    const val AND_METRES = 80.0
    const val MAX_CORNERS = 3
    const val FINISH = "finish"

    /** The calls for [course] (corners found on its shape), in driving order. */
    fun forCourse(course: Course): List<PaceNote> =
        build(Corners.find(CoursePath.of(course), course.smoothingMetres), course.lengthMetres, course.closed)

    /**
     * Groups [corners] (in driving order) into calls. On a circuit the grouping starts after a real gap, so a corner
     * just before the line chains into the first one after it; a point-to-point course ends with a finish call.
     */
    fun build(corners: List<Corner>, lengthMetres: Double, closed: Boolean): List<PaceNote> {
        if (corners.isEmpty()) return if (closed) emptyList() else listOf(PaceNote(emptyList(), finishMetres = lengthMetres))
        val n = corners.size
        fun gapBefore(i: Int): Double {
            if (i == 0) return if (closed) corners[0].startMetres + lengthMetres - corners[n - 1].endMetres else Double.POSITIVE_INFINITY
            return corners[i].startMetres - corners[i - 1].endMetres
        }
        val first = if (closed) (0 until n).firstOrNull { gapBefore(it) > AND_METRES } ?: 0 else 0
        val notes = mutableListOf<PaceNote>()
        var group = mutableListOf<Corner>()
        var links = mutableListOf<Link>()
        for (k in 0 until n) {
            val i = (first + k) % n
            val gap = gapBefore(i)
            val link = when {
                k == 0 -> null
                gap <= INTO_METRES -> Link.INTO
                gap <= AND_METRES -> Link.AND
                else -> null
            }
            if (link != null && group.size < MAX_CORNERS) {
                group += corners[i]
                links += link
            } else {
                if (group.isNotEmpty()) notes += PaceNote(group, links)
                group = mutableListOf(corners[i])
                links = mutableListOf()
            }
        }
        if (group.isNotEmpty()) notes += PaceNote(group, links)
        if (!closed) notes += PaceNote(emptyList(), finishMetres = lengthMetres)
        return notes
    }

    /** The call as the screen shows it: "6 right into 3 left", "long 8 right, don't cut", "finish". */
    fun text(note: PaceNote, scale: GradeScale): String = spoken(note, scale, null)

    /** The call as said, with the distance to it ([distanceMetres], rounded) after the first corner: "10 left in 200". */
    fun spoken(note: PaceNote, scale: GradeScale, distanceMetres: Double?): String {
        val distance = distanceMetres?.let(::roundedDistance)?.let { " in $it" }.orEmpty()
        if (note.isFinish) return FINISH + distance
        return buildString {
            note.corners.forEachIndexed { i, corner ->
                if (i > 0) append(' ').append(note.links[i - 1].word).append(' ')
                append(main(corner, scale))
                if (i == 0) append(distance)
                if (corner.dontCut) append(", don't cut")
                corner.exit?.let { append(", exit ").append(it) }
            }
        }
    }

    private fun main(corner: Corner, scale: GradeScale): String {
        val side = if (corner.turn == Turn.LEFT) "left" else "right"
        return when (corner.junction) {
            Junction.ROUNDABOUT, Junction.UTURN -> corner.junction.word
            null -> buildString {
                if (corner.long) append("long ")
                append(scale.grade(corner.radiusMetres)).append(' ')
                append(side)
                if (corner.tightens) append(" tightens") else if (corner.opens) append(" opens")
            }
            else -> corner.junction.word + " " + side
        }
    }

    /** A distance as it's said: not at all under 100 m, to the nearest 50 up to 250 m, to the nearest 100 beyond. */
    fun roundedDistance(metres: Double): Int? = when {
        metres < 100 -> null
        metres < 250 -> (metres / 50).roundToInt() * 50
        else -> (metres / 100).roundToInt() * 100
    }
}
