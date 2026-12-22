package app.calm.maps.data.places

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Reads and writes of the place tables, kept small and plain so [InMemoryPlacesDao] can stand in for Room in
 * tests and previews. The rules (matching, pruning, roles) live in [StoredSavedPlacesRepository], not here.
 *
 * Places are written with upsert, never `REPLACE`: a replace deletes the row first, and the delete would cascade
 * to the place's lists and roles.
 */
@Dao
interface PlacesDao {
    @Query("SELECT * FROM place")
    fun observePlaces(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM saved_list ORDER BY position, createdAt")
    fun observeLists(): Flow<List<SavedListEntity>>

    @Query("SELECT * FROM place_list ORDER BY position")
    fun observeMemberships(): Flow<List<PlaceListEntity>>

    @Query("SELECT * FROM place_role")
    fun observeRoles(): Flow<List<PlaceRoleEntity>>

    @Query("SELECT * FROM alias ORDER BY createdAt")
    fun observeAliases(): Flow<List<AliasEntity>>

    @Query("SELECT * FROM place")
    suspend fun places(): List<PlaceEntity>

    @Query("SELECT * FROM saved_list ORDER BY position, createdAt")
    suspend fun lists(): List<SavedListEntity>

    @Query("SELECT * FROM place_list ORDER BY position")
    suspend fun memberships(): List<PlaceListEntity>

    @Query("SELECT * FROM place_role")
    suspend fun roles(): List<PlaceRoleEntity>

    @Query("SELECT * FROM alias ORDER BY createdAt")
    suspend fun aliases(): List<AliasEntity>

    @Upsert
    suspend fun upsertPlace(place: PlaceEntity)

    /** Deletes places; their list memberships and roles go with them (foreign keys cascade). */
    @Query("DELETE FROM place WHERE id IN (:ids)")
    suspend fun deletePlaces(ids: List<String>)

    @Upsert
    suspend fun upsertList(list: SavedListEntity)

    @Query("UPDATE saved_list SET hiddenOnMap = :hidden WHERE id = :id")
    suspend fun setListHidden(id: String, hidden: Boolean)

    @Query("DELETE FROM place_list WHERE placeId = :placeId")
    suspend fun clearMemberships(placeId: String)

    @Query("DELETE FROM place_list WHERE placeId = :placeId AND listId = :listId")
    suspend fun removeMembership(placeId: String, listId: String)

    /** Deletes a list; its memberships go with it (the foreign key cascades), its places stay. */
    @Query("DELETE FROM saved_list WHERE id = :id")
    suspend fun deleteList(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemberships(rows: List<PlaceListEntity>)

    @Upsert
    suspend fun upsertRole(role: PlaceRoleEntity)

    @Query("DELETE FROM place_role WHERE role = :role")
    suspend fun clearRole(role: String)

    @Upsert
    suspend fun upsertAlias(alias: AliasEntity)

    @Query("DELETE FROM alias WHERE `key` = :key")
    suspend fun deleteAlias(key: String)

    /** Forgets the words taught for particular places (`targetKind` PLACE) that are among [placeIds]. */
    @Query("DELETE FROM alias WHERE targetKind = 'PLACE' AND target IN (:placeIds)")
    suspend fun deletePlaceAliases(placeIds: List<String>)
}
