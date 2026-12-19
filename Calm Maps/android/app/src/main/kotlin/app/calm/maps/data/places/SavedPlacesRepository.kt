package app.calm.maps.data.places

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.UserAlias
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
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
 * What the list picker hands back for one place: its label and note, the lists it is in, and whether it is Home or
 * Work. Everything here replaces what the place had.
 */
data class SaveChoice(
    val label: String? = null,
    val note: String? = null,
    val lists: Set<String> = emptySet(),
    val home: Boolean = false,
    val work: Boolean = false,
)

/**
 * The user's own places and lists: saved places, Home and Work, recents and the aliases they taught search (the
 * "own places" search layer, mockup 08's saved lists). Stored in Room ([StoredSavedPlacesRepository] over
 * [CalmMapsDatabase], ADR 0004 decision 7). Reads are flows so screens redraw when anything changes.
 */
interface SavedPlacesRepository {
    /** Every list, in the user's order. */
    val lists: Flow<List<SavedList>>

    /** Every saved place: in a list, labelled (Home, Work, "Mum's"), noted, corrected, or holding a role. */
    val places: Flow<List<Place>>

    /** The place that is Home, if set. */
    val home: Flow<Place?>

    /** The place that is Work, if set. */
    val work: Flow<Place?>

    /** Stored places by when they were last used, newest first (ADR 0006: recents are stored places by `lastUsed`). */
    val recents: Flow<List<Place>>

    /** The words the user taught search, oldest first. */
    val aliases: Flow<List<UserAlias>>

    /** The places in one list, in the order they were added. */
    fun placesIn(listId: String): Flow<List<Place>>

    /** One stored place as it changes; null once deleted. */
    fun place(id: UUID): Flow<Place?>

    /** Every stored place (saved and recent), for the own-places search layer. */
    suspend fun allStored(): List<Place>

    /** Shows or hides a list's pins on the map, without deleting anything. */
    suspend fun setShownOnMap(listId: String, shown: Boolean)

    /** Adds an empty list at the end and returns it. */
    suspend fun addList(name: String, colour: ListColour, icon: ListIcon): SavedList

    /**
     * The user opened, routed to or shared [place]: stores it if it isn't yet, marks it used now, and returns the
     * stored place (ADR 0006 decision 1, "stored only once used"). Prunes recents past the cap.
     */
    suspend fun recordUse(place: Place): Place

    /** Saves [place] as [choice] says (label, note, lists, Home, Work); counts as a use. Returns the stored place. */
    suspend fun save(place: Place, choice: SaveChoice): Place

    /** Deletes a stored place: out of every list, no longer Home or Work, gone from recents. */
    suspend fun delete(id: UUID)

    /** Adds or replaces a taught word. */
    suspend fun addAlias(alias: UserAlias)

    suspend fun deleteAlias(term: String)

    companion object {
        /** Labels with a one-tap chip on Home (mockup 01). */
        const val HOME_LABEL = "Home"
        const val WORK_LABEL = "Work"

        @Volatile private var shared: SavedPlacesRepository? = null

        /** Makes [repository] the one [get] returns (`AppContainer` installs the Room-backed one at start). */
        fun install(repository: SavedPlacesRepository) {
            shared = repository
        }

        /**
         * The process-wide repository, for screens that don't take it from `AppContainer`. Before [install] it is an
         * empty in-memory one, so nothing crashes; the app installs Room's at start.
         */
        fun get(): SavedPlacesRepository = shared ?: synchronized(this) {
            shared ?: inMemorySavedPlaces().also { shared = it }
        }
    }
}

/** An empty repository kept in memory, for tests and previews: the same rules as Room's, nothing written. */
fun inMemorySavedPlaces(clock: Clock = Clock.systemDefaultZone()): SavedPlacesRepository =
    StoredSavedPlacesRepository(InMemoryPlacesDao(), clock)

/**
 * [SavedPlacesRepository] over a [PlacesDao]: Room's in the app, [InMemoryPlacesDao] in tests. Every write that
 * touches several tables runs inside [transact] (Room's transaction), and writes are serialised so a match never
 * races a concurrent insert of the same place.
 */
class StoredSavedPlacesRepository(
    private val dao: PlacesDao,
    private val clock: Clock,
    private val transact: suspend (suspend () -> Unit) -> Unit = { it() },
) : SavedPlacesRepository {
    private val writes = Mutex()

    private val stored: Flow<List<Place>> =
        combine(dao.observePlaces(), dao.observeMemberships()) { rows, memberships -> assemble(rows, memberships) }

    private val roles: Flow<Map<PlaceRole, String>> = dao.observeRoles().map(::roleMap)

    override val lists: Flow<List<SavedList>> = dao.observeLists().map { rows -> rows.map(PlaceRows::toList) }

    override val places: Flow<List<Place>> = combine(stored, roles) { all, r ->
        val roleIds = r.values.toSet()
        all.filter { it.isOwn || it.id.toString() in roleIds }
    }

    override val home: Flow<Place?> = role(PlaceRole.HOME)
    override val work: Flow<Place?> = role(PlaceRole.WORK)

    override val recents: Flow<List<Place>> = stored.map { all ->
        all.filter { it.lastUsed != null }.sortedByDescending { it.lastUsed }
    }

    override val aliases: Flow<List<UserAlias>> = dao.observeAliases().map { rows -> rows.mapNotNull(PlaceRows::toAlias) }

    override fun placesIn(listId: String): Flow<List<Place>> = combine(stored, dao.observeMemberships()) { all, memberships ->
        val byId = all.associateBy { it.id.toString() }
        memberships.filter { it.listId == listId }.mapNotNull { byId[it.placeId] }
    }

    override fun place(id: UUID): Flow<Place?> = stored.map { all -> all.firstOrNull { it.id == id } }.distinctUntilChanged()

    override suspend fun allStored(): List<Place> = assemble(dao.places(), dao.memberships())

    override suspend fun setShownOnMap(listId: String, shown: Boolean) = dao.setListHidden(listId, !shown)

    override suspend fun addList(name: String, colour: ListColour, icon: ListIcon): SavedList = writes.withLock {
        val list = SavedList(UUID.randomUUID().toString(), name.trim(), colour, icon)
        val position = (dao.lists().maxOfOrNull { it.position } ?: -1) + 1
        dao.upsertList(PlaceRows.toEntity(list, position, clock.instant()))
        list
    }

    override suspend fun recordUse(place: Place): Place = writes.withLock {
        var result: Place? = null
        transact {
            result = use(place)
            prune()
        }
        result!!
    }

    override suspend fun save(place: Place, choice: SaveChoice): Place = writes.withLock {
        var result: Place? = null
        transact {
            val used = use(place)
            val id = used.id!!
            val updated = used.copy(label = choice.label?.trim()?.ifEmpty { null }, note = choice.note?.trim()?.ifEmpty { null })
            dao.upsertPlace(PlaceRows.toEntity(updated, id, clock.instant()))

            // Lists: keep the place where it was in lists it stays in; new lists get it at the end.
            val all = dao.memberships()
            val known = dao.lists().map { it.id }.toSet()
            val kept = all.filter { it.placeId == id.toString() && it.listId in choice.lists }
            val added = (choice.lists intersect known) - kept.map { it.listId }.toSet()
            dao.clearMemberships(id.toString())
            val rows = kept + added.map { listId ->
                PlaceListEntity(id.toString(), listId, (all.filter { it.listId == listId }.maxOfOrNull { it.position } ?: -1) + 1)
            }
            if (rows.isNotEmpty()) dao.insertMemberships(rows)

            setRole(PlaceRole.HOME, id, choice.home)
            setRole(PlaceRole.WORK, id, choice.work)
            prune()
            result = updated.copy(lists = rows.map { it.listId }.toSet())
        }
        result!!
    }

    override suspend fun delete(id: UUID) = writes.withLock {
        transact {
            dao.deletePlaces(listOf(id.toString()))
            dao.deletePlaceAliases(listOf(id.toString()))
        }
    }

    override suspend fun addAlias(alias: UserAlias) = dao.upsertAlias(PlaceRows.toEntity(alias))

    override suspend fun deleteAlias(term: String) = dao.deleteAlias(PlaceRows.aliasKey(term))

    // ---- Inside a transaction --------------------------------------------------------------------------------

    /** Stores [place] (or finds it), marks it used now, and returns it as stored. */
    private suspend fun use(place: Place): Place {
        val now = clock.instant()
        val existing = StoredPlaces.match(allStored(), place)
        val used = if (existing != null) {
            StoredPlaces.refresh(existing, place).copy(lastUsed = now, useCount = existing.useCount + 1)
        } else {
            place.copy(id = UUID.randomUUID(), lists = emptySet(), lastUsed = now, useCount = 1, createdAt = now)
        }
        dao.upsertPlace(PlaceRows.toEntity(used, used.id!!, now))
        return used.copy(updatedAt = now)
    }

    /**
     * Makes [id] the [role] place, or stops it being one. A place given a role with no label of its own takes the
     * role's name as its label, so it reads "Home" everywhere and search finds it by that word; the label goes again
     * when the role does (unless the user has renamed it).
     */
    private suspend fun setRole(role: PlaceRole, id: UUID, on: Boolean) {
        val current = roleMap(dao.roles())[role]
        val rows = dao.places().associateBy { it.id }
        if (on) {
            if (current != null && current != id.toString()) dropRoleLabel(rows[current], role)
            dao.upsertRole(PlaceRoleEntity(role.name, id.toString()))
            rows[id.toString()]?.takeIf { it.label == null }?.let { dao.upsertPlace(it.copy(label = role.label)) }
        } else if (current == id.toString()) {
            dao.clearRole(role.name)
            dropRoleLabel(rows[current], role)
        }
    }

    private suspend fun dropRoleLabel(row: PlaceEntity?, role: PlaceRole) {
        if (row != null && row.label == role.label) dao.upsertPlace(row.copy(label = null))
    }

    /** Lets old recents go, but never a role's place or a place a taught word stands for. */
    private suspend fun prune() {
        val taught = dao.aliases().filter { it.targetKind == AliasTarget.PLACE.name }.mapNotNull { runCatching { UUID.fromString(it.target) }.getOrNull() }
        val keep = dao.roles().map { UUID.fromString(it.placeId) }.toSet() + taught
        val ids = StoredPlaces.toPrune(allStored(), keep)
        if (ids.isNotEmpty()) dao.deletePlaces(ids.map { it.toString() })
    }

    private fun role(role: PlaceRole): Flow<Place?> = combine(stored, roles) { all, r ->
        r[role]?.let { id -> all.firstOrNull { it.id.toString() == id } }
    }.distinctUntilChanged()

    private fun roleMap(rows: List<PlaceRoleEntity>): Map<PlaceRole, String> =
        rows.mapNotNull { row -> PlaceRole.entries.firstOrNull { it.name == row.role }?.let { it to row.placeId } }.toMap()

    private fun assemble(rows: List<PlaceEntity>, memberships: List<PlaceListEntity>): List<Place> {
        val lists = memberships.groupBy({ it.placeId }, { it.listId })
        return rows.map { PlaceRows.toPlace(it, lists[it.id].orEmpty().toSet()) }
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
