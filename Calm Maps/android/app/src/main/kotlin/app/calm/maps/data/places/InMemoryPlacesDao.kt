package app.calm.maps.data.places

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * [PlacesDao] in memory, with Room's behaviour where the repository relies on it: upserts by primary key,
 * deleting a place or list removes its memberships and roles (the foreign keys' cascade), and reads come back in
 * the queries' order. For tests and previews; nothing is written anywhere.
 */
class InMemoryPlacesDao : PlacesDao {
    private data class Tables(
        val places: Map<String, PlaceEntity> = emptyMap(),
        val lists: Map<String, SavedListEntity> = emptyMap(),
        val memberships: List<PlaceListEntity> = emptyList(),
        val roles: Map<String, PlaceRoleEntity> = emptyMap(),
        val aliases: Map<String, AliasEntity> = emptyMap(),
    )

    private val tables = MutableStateFlow(Tables())

    private fun Tables.sortedLists() = lists.values.sortedWith(compareBy({ it.position }, { it.createdAt }))
    private fun Tables.sortedMemberships() = memberships.sortedBy { it.position }

    override fun observePlaces(): Flow<List<PlaceEntity>> = tables.map { it.places.values.toList() }
    override fun observeLists(): Flow<List<SavedListEntity>> = tables.map { it.sortedLists() }
    override fun observeMemberships(): Flow<List<PlaceListEntity>> = tables.map { it.sortedMemberships() }
    override fun observeRoles(): Flow<List<PlaceRoleEntity>> = tables.map { it.roles.values.toList() }
    override fun observeAliases(): Flow<List<AliasEntity>> = tables.map { t -> t.aliases.values.sortedBy { it.createdAt } }

    override suspend fun places(): List<PlaceEntity> = tables.value.places.values.toList()
    override suspend fun lists(): List<SavedListEntity> = tables.value.sortedLists()
    override suspend fun memberships(): List<PlaceListEntity> = tables.value.sortedMemberships()
    override suspend fun roles(): List<PlaceRoleEntity> = tables.value.roles.values.toList()

    override suspend fun upsertPlace(place: PlaceEntity) = tables.update { it.copy(places = it.places + (place.id to place)) }

    override suspend fun deletePlaces(ids: List<String>) = tables.update { t ->
        t.copy(
            places = t.places - ids.toSet(),
            memberships = t.memberships.filter { it.placeId !in ids },
            roles = t.roles.filterValues { it.placeId !in ids },
        )
    }

    override suspend fun upsertList(list: SavedListEntity) = tables.update { it.copy(lists = it.lists + (list.id to list)) }

    override suspend fun setListHidden(id: String, hidden: Boolean) = tables.update { t ->
        val list = t.lists[id] ?: return@update t
        t.copy(lists = t.lists + (id to list.copy(hiddenOnMap = hidden)))
    }

    override suspend fun removeMembership(placeId: String, listId: String) =
        tables.update { t -> t.copy(memberships = t.memberships.filter { !(it.placeId == placeId && it.listId == listId) }) }

    override suspend fun deleteList(id: String) = tables.update { t ->
        t.copy(lists = t.lists - id, memberships = t.memberships.filter { it.listId != id })
    }

    override suspend fun clearMemberships(placeId: String) =
        tables.update { t -> t.copy(memberships = t.memberships.filter { it.placeId != placeId }) }

    override suspend fun insertMemberships(rows: List<PlaceListEntity>) = tables.update { t ->
        require(rows.all { it.placeId in t.places && it.listId in t.lists }) { "FOREIGN KEY constraint failed" }
        val keys = rows.map { it.placeId to it.listId }.toSet()
        t.copy(memberships = t.memberships.filter { (it.placeId to it.listId) !in keys } + rows)
    }

    override suspend fun upsertRole(role: PlaceRoleEntity) = tables.update { t ->
        require(role.placeId in t.places) { "FOREIGN KEY constraint failed" }
        t.copy(roles = t.roles + (role.role to role))
    }

    override suspend fun clearRole(role: String) = tables.update { it.copy(roles = it.roles - role) }

    override suspend fun upsertAlias(alias: AliasEntity) = tables.update { it.copy(aliases = it.aliases + (alias.key to alias)) }

    override suspend fun deleteAlias(key: String) = tables.update { it.copy(aliases = it.aliases - key) }

    override suspend fun aliases(): List<AliasEntity> = tables.value.aliases.values.sortedBy { it.createdAt }

    override suspend fun deletePlaceAliases(placeIds: List<String>) = tables.update { t ->
        t.copy(aliases = t.aliases.filterValues { !(it.targetKind == "PLACE" && it.target in placeIds) })
    }
}
