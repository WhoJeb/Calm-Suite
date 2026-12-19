package app.calm.maps.data.places

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.UUID

/** One of the five list colours (`--rose`, `--blue`, `--green`, `--violet`, `--terra` in the mockups). */
enum class ListColour { ROSE, BLUE, GREEN, VIOLET, TERRACOTTA }

/** The icon a list's tile and pins carry (the mockups' `#i-heart`, `#i-flag`, `#i-brief`, `#i-star` and friends). */
enum class ListIcon { HEART, FLAG, BRIEFCASE, STAR, PIN, CUP, HOME }

/**
 * GLOSSARY "Saved list": a named list of places with its own colour and icon, shown or hidden on the map as a
 * whole. A place belongs to a list when the list's [id] is in [Place.lists].
 */
data class SavedList(
    val id: String,
    val name: String,
    val colour: ListColour,
    val icon: ListIcon,
    val shownOnMap: Boolean = true,
)

/**
 * The user's own places and lists (the "own places" search layer, Home and Work, the saved lists of mockup 08).
 * The seam for storage: [InMemorySavedPlacesRepository] now, Room later (ADR 0004 decision 7). Reads are flows so
 * screens redraw when a list changes; writes suspend because Room's will.
 */
interface SavedPlacesRepository {
    /** Every list, in the user's order. */
    val lists: Flow<List<SavedList>>

    /** Every saved place: in a list, labelled (Home, Work, "Mum's"), noted or corrected. */
    val places: Flow<List<Place>>

    /** The place labelled Home, if set. */
    val home: Flow<Place?>

    /** The place labelled Work, if set. */
    val work: Flow<Place?>

    /** The places in one list, in the order they were added. */
    fun placesIn(listId: String): Flow<List<Place>>

    /** Shows or hides a list's pins on the map, without deleting anything. */
    suspend fun setShownOnMap(listId: String, shown: Boolean)

    /** Adds an empty list at the end and returns it. */
    suspend fun addList(name: String, colour: ListColour, icon: ListIcon): SavedList

    companion object {
        /** Labels with a one-tap chip on Home (mockup 01). */
        const val HOME_LABEL = "Home"
        const val WORK_LABEL = "Work"

        @Volatile private var shared: SavedPlacesRepository? = null

        /**
         * The process-wide repository. TODO(AppContainer): own this there (`AppContainer.savedPlaces`, Room-backed)
         * once the shell takes repositories; screens reach it through here until then.
         */
        fun get(): SavedPlacesRepository = shared ?: synchronized(this) {
            shared ?: InMemorySavedPlacesRepository().also { shared = it }
        }
    }
}

/** Kept in memory and lost when the process ends; seeded with [MockupSeed] (the lists drawn in mockup 08). */
class InMemorySavedPlacesRepository(
    lists: List<SavedList> = MockupSeed.lists,
    places: List<Place> = MockupSeed.places,
) : SavedPlacesRepository {
    private val listState = MutableStateFlow(lists)
    private val placeState = MutableStateFlow(places)

    override val lists: StateFlow<List<SavedList>> = listState.asStateFlow()
    override val places: StateFlow<List<Place>> = placeState.asStateFlow()
    override val home: Flow<Place?> = placeState.map { all -> all.firstOrNull { it.label == SavedPlacesRepository.HOME_LABEL } }
    override val work: Flow<Place?> = placeState.map { all -> all.firstOrNull { it.label == SavedPlacesRepository.WORK_LABEL } }

    override fun placesIn(listId: String): Flow<List<Place>> = placeState.map { all -> all.filter { listId in it.lists } }

    override suspend fun setShownOnMap(listId: String, shown: Boolean) =
        listState.update { all -> all.map { if (it.id == listId) it.copy(shownOnMap = shown) else it } }

    override suspend fun addList(name: String, colour: ListColour, icon: ListIcon): SavedList {
        val list = SavedList(UUID.randomUUID().toString(), name, colour, icon)
        listState.update { it + list }
        return list
    }
}

/** A list with its places, as the screens show it. */
data class ListWithPlaces(val list: SavedList, val places: List<Place>) {
    val count: Int get() = places.size
}

/** Pairs each list with its places, keeping the lists' order. */
fun withPlaces(lists: List<SavedList>, places: List<Place>): List<ListWithPlaces> =
    lists.map { list -> ListWithPlaces(list, places.filter { list.id in it.lists }) }

/**
 * The suburb of the nearest saved place within [withinMetres] of [point], or null. A stand-in for the suburb
 * chip on Home until the on-phone index can say which suburb a point is in (ADR 0006).
 */
fun nearbyLocality(places: List<Place>, point: LatLng, withinMetres: Double = 1_500.0): String? =
    places.asSequence()
        .filter { it.address.locality != null }
        .map { it to Geo.distanceMetres(it.point, point) }
        .filter { (_, d) -> d <= withinMetres }
        .minByOrNull { (_, d) -> d }
        ?.first?.address?.locality
