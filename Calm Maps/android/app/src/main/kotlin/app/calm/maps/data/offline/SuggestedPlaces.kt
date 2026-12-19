package app.calm.maps.data.offline

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.AreaSuggestion
import app.calm.maps.core.offline.AreaSuggestions
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.offline.DownloadedArea
import kotlin.coroutines.cancellation.CancellationException

/** One chip under "Suggested": the place, its box, and its size when it's known before asking the map build. */
data class SuggestedPlace(val name: String, val detail: String, val area: Bbox, val estimateMb: Int?) {
    /** "Adelaide · 24 MB", or just "Kyabram" until its size is worked out. */
    val chip: String get() = if (estimateMb != null) "$name · $estimateMb MB" else name
}

/** Turns [AreaSuggestions]' picks into chips: known areas as they are, other places named by a lookup. */
object SuggestedPlaces {
    /** Only the known areas, for showing at once while the others are named. */
    fun known(suggestions: List<AreaSuggestion>): List<SuggestedPlace> =
        suggestions.filterIsInstance<AreaSuggestion.Known>().map { it.toPlace() }

    /**
     * Every suggestion as a chip, in order. An unnamed place is named by [nameAt] (Photon's reverse lookup); one it
     * can't name (no connection, nowhere near a town) is left out, and so is one that turns out to be on the phone
     * already under its real name or box.
     */
    suspend fun resolve(
        suggestions: List<AreaSuggestion>,
        downloaded: List<DownloadedArea>,
        nameAt: suspend (LatLng) -> CityCandidate?,
    ): List<SuggestedPlace> = suggestions.mapNotNull { s ->
        when (s) {
            is AreaSuggestion.Known -> s.toPlace()
            is AreaSuggestion.Unnamed -> {
                val found = try {
                    nameAt(s.point)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                found?.takeUnless { AreaSuggestions.isCovered(it.name, it.area, downloaded) }
                    ?.let { SuggestedPlace(it.name, it.detail, it.area, estimateMb = null) }
            }
        }
    }.distinctBy { it.name.lowercase() }

    private fun AreaSuggestion.Known.toPlace() = SuggestedPlace(area.name, area.detail, area.area, area.estimateMb)
}
