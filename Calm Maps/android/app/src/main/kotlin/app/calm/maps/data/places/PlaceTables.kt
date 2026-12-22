package app.calm.maps.data.places

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * The Room tables for the app's own places (ADR 0004 decision 7, ADR 0006 decisions 1 and 4.6). Plain rows only:
 * [PlaceRows] turns them into `:core` Places and back, so the mapping is tested without a database.
 */

/** One stored Place: a saved place, a Home or Work, an address fix or a recent. Times are epoch milliseconds. */
@Entity(
    tableName = "place",
    indices = [Index("addressKey"), Index("source", "sourceId"), Index("lastUsed")],
)
data class PlaceEntity(
    @PrimaryKey val id: String,
    val lat: Double,
    val lon: Double,
    val unit: String?,
    val unitType: String?,
    val level: String?,
    val houseNumber: String?,
    val street: String?,
    val locality: String?,
    val state: String?,
    val postcode: String?,
    val country: String,
    val name: String?,
    val category: String?,
    /** A [app.calm.maps.core.place.PlaceSource] name. */
    val source: String,
    val sourceId: String?,
    val label: String?,
    val note: String?,
    val icon: String?,
    val correctedByUser: Boolean,
    val lastUsed: Long?,
    val useCount: Int,
    val phone: String?,
    val website: String?,
    val openingHours: String?,
    val brand: String?,
    /** The place's attributes (`toilets=yes`) as a JSON object. */
    val attributes: String,
    /** Derived from the address, indexed: finds duplicates and address fixes (ADR 0006 decision 1). */
    val addressKey: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Kept as saved with nothing else keeping it (taken out of its last list); version 5, [SavedPlacesSchema]. */
    @ColumnInfo(defaultValue = "0") val kept: Boolean = false,
)

/** A saved list: name, one of the five colours, an icon, and whether its pins are hidden on the map. */
@Entity(tableName = "saved_list")
data class SavedListEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** A [ListColour] name. */
    val colour: String,
    /** A [ListIcon] name. */
    val icon: String,
    val hiddenOnMap: Boolean,
    /** The list's place in the user's order. */
    val position: Int,
    val createdAt: Long,
)

/** `place_list(placeId, listId, position)`: a place in a list, in the order it was added (ADR 0006 decision 1). */
@Entity(
    tableName = "place_list",
    primaryKeys = ["placeId", "listId"],
    foreignKeys = [
        ForeignKey(entity = PlaceEntity::class, parentColumns = ["id"], childColumns = ["placeId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = SavedListEntity::class, parentColumns = ["id"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("listId")],
)
data class PlaceListEntity(val placeId: String, val listId: String, val position: Int)

/** Home and Work: a role names one stored place (a reference, not a copy; ADR 0006 decision 1). */
@Entity(
    tableName = "place_role",
    foreignKeys = [
        ForeignKey(entity = PlaceEntity::class, parentColumns = ["id"], childColumns = ["placeId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("placeId")],
)
data class PlaceRoleEntity(@PrimaryKey val role: String, val placeId: String)

/** `alias(term, targetKind, target, createdAt)`: a word the user taught search (ADR 0006 decision 4.6). */
@Entity(tableName = "alias")
data class AliasEntity(
    /** The term, normalised and run together (`bottle-o` → `bottleo`), so one word has one row. */
    @PrimaryKey val key: String,
    /** The term as the user typed it. */
    val term: String,
    /** An [app.calm.maps.core.search.AliasTarget] name. */
    val targetKind: String,
    val target: String,
    val createdAt: Long,
)

/** The roles a place can hold. */
enum class PlaceRole(val label: String) {
    HOME(SavedPlacesRepository.HOME_LABEL),
    WORK(SavedPlacesRepository.WORK_LABEL),
}
