package app.calm.maps.data.osmnotes

import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlinx.serialization.Serializable
import java.util.Locale

/** What's wrong with a place, as the report sheet offers it (spec "Report a problem to OpenStreetMap"). */
enum class OsmProblem(val label: String) {
    WRONG_NAME("Wrong name"),
    WRONG_PLACE("Wrong place"),
    CLOSED("Closed"),
    WRONG_HOURS("Wrong hours"),
    OTHER("Other"),
}

/**
 * One OpenStreetMap note, ready to post: where ([lat], [lon]) and what it says. [id] is the app's own, to keep it
 * apart from others while it waits for signal; OpenStreetMap never sees it.
 */
@Serializable
data class OsmNoteDraft(val id: String, val lat: Double, val lon: Double, val text: String, val createdAtMillis: Long)

/** A note OpenStreetMap has taken: [url] is its public page. */
@Serializable
data class SentOsmNote(val noteId: Long, val url: String, val sentAtMillis: Long)

/**
 * The note's words. Anonymous notes are public, so they say only what's needed to fix the map: the prefix naming the
 * app (OpenStreetMap asks apps to say who they are), the problem, the place's name and OpenStreetMap object as the
 * map already has them, and what the user typed. Never the user's own label or note for the place, nor anything
 * about them or where they are.
 */
object OsmNoteText {
    const val PREFIX = "Reported from Calm Maps:"

    /** OpenStreetMap takes up to 2000 characters; the user's part is kept well inside that. */
    const val MAX_DETAILS = 1_000

    fun build(problem: OsmProblem, details: String, place: Place?): String = buildString {
        append(PREFIX).append(' ').append(problem.label).append('.')
        place?.name?.takeIf { it.isNotBlank() }?.let { append("\nPlace: ").append(it.trim()) }
        osmObjectUrl(place)?.let { append("\nOpenStreetMap object: ").append(it) }
        val said = details.trim().take(MAX_DETAILS)
        if (said.isNotEmpty()) append("\n\n").append(said)
    }

    /** `https://www.openstreetmap.org/node/123` for a place from OpenStreetMap that names its object. */
    fun osmObjectUrl(place: Place?): String? {
        if (place?.source != PlaceSource.OSM) return null
        val ref = place.sourceId ?: return null
        return if (OSM_REF.matches(ref)) "https://www.openstreetmap.org/$ref" else null
    }

    /** Whether the report can be sent: "Other" needs words; the rest say enough on their own. */
    fun canSend(problem: OsmProblem?, details: String): Boolean =
        problem != null && (problem != OsmProblem.OTHER || details.isNotBlank())

    /** The note's spot, to 7 decimals (about 1 cm), as OpenStreetMap's own forms send it. */
    fun coordinate(value: Double): String = String.format(Locale.ROOT, "%.7f", value)

    private val OSM_REF = Regex("(node|way|relation)/\\d+")
}
