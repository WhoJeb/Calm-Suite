package app.calm.maps.data.places

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.Normalise
import app.calm.maps.core.search.UserAlias
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.UUID

/** Rows to `:core` types and back. Pure, so the mapping is tested without Room. */
object PlaceRows {
    private val attributesSerializer = MapSerializer(String.serializer(), String.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    /** [place] as a row with [id]; [now] stamps `updatedAt` (and `createdAt` when the place has none). */
    fun toEntity(place: Place, id: UUID, now: Instant): PlaceEntity {
        val a = place.address
        return PlaceEntity(
            id = id.toString(),
            lat = place.lat,
            lon = place.lng,
            unit = a.unit,
            unitType = a.unitType,
            level = a.level,
            houseNumber = a.houseNumber,
            street = a.street,
            locality = a.locality,
            state = a.state,
            postcode = a.postcode,
            country = a.country,
            name = place.name,
            category = place.category,
            source = place.source.name,
            sourceId = place.sourceId,
            label = place.label,
            note = place.note,
            icon = place.icon,
            correctedByUser = place.correctedByUser,
            lastUsed = place.lastUsed?.toEpochMilli(),
            useCount = place.useCount,
            phone = place.phone,
            website = place.website,
            openingHours = place.openingHours,
            brand = place.brand,
            attributes = json.encodeToString(attributesSerializer, place.attributes),
            addressKey = place.addressKey,
            createdAt = (place.createdAt ?: now).toEpochMilli(),
            updatedAt = now.toEpochMilli(),
            kept = place.kept,
        )
    }

    /** A row as a Place in [lists]. Unknown sources (a newer app's row) read as the user's own. */
    fun toPlace(row: PlaceEntity, lists: Set<String> = emptySet()): Place = Place(
        point = LatLng(row.lat, row.lon),
        address = Address(
            unit = row.unit,
            unitType = row.unitType,
            level = row.level,
            houseNumber = row.houseNumber,
            street = row.street,
            locality = row.locality,
            state = row.state,
            postcode = row.postcode,
            country = row.country,
        ),
        name = row.name,
        category = row.category,
        source = PlaceSource.entries.firstOrNull { it.name == row.source } ?: PlaceSource.USER,
        sourceId = row.sourceId,
        id = UUID.fromString(row.id),
        label = row.label,
        note = row.note,
        lists = lists,
        icon = row.icon,
        correctedByUser = row.correctedByUser,
        lastUsed = row.lastUsed?.let(Instant::ofEpochMilli),
        useCount = row.useCount,
        phone = row.phone,
        website = row.website,
        openingHours = row.openingHours,
        brand = row.brand,
        attributes = runCatching { json.decodeFromString(attributesSerializer, row.attributes) }.getOrDefault(emptyMap()),
        createdAt = Instant.ofEpochMilli(row.createdAt),
        updatedAt = Instant.ofEpochMilli(row.updatedAt),
        kept = row.kept,
    )

    fun toEntity(list: SavedList, position: Int, now: Instant) = SavedListEntity(
        id = list.id,
        name = list.name,
        colour = list.colour.name,
        icon = list.icon.name,
        hiddenOnMap = !list.shownOnMap,
        position = position,
        createdAt = now.toEpochMilli(),
    )

    fun toList(row: SavedListEntity) = SavedList(
        id = row.id,
        name = row.name,
        colour = ListColour.entries.firstOrNull { it.name == row.colour } ?: ListColour.ROSE,
        icon = ListIcon.entries.firstOrNull { it.name == row.icon } ?: ListIcon.PIN,
        shownOnMap = !row.hiddenOnMap,
    )

    fun toEntity(alias: UserAlias) = AliasEntity(
        key = aliasKey(alias.term),
        term = alias.term.trim(),
        targetKind = alias.targetKind.name,
        target = alias.target,
        createdAt = alias.createdAt.toEpochMilli(),
    )

    fun toAlias(row: AliasEntity): UserAlias? {
        val kind = AliasTarget.entries.firstOrNull { it.name == row.targetKind } ?: return null
        return UserAlias(row.term, kind, row.target, Instant.ofEpochMilli(row.createdAt))
    }

    /** One row per word however it is spelt: `Bottle-O`, `bottleo` and `bottle o` share a key. */
    fun aliasKey(term: String): String = Normalise.compact(term)
}

/** The rules for which stored place a Place is, and which recents to let go (ADR 0006 decision 1). */
object StoredPlaces {
    /** Recents kept past this many only if something else keeps them (a list, label, note, fix or role). */
    const val RECENTS_CAP = 200

    /** Two addresses this close with the same address key are one place. */
    const val SAME_ADDRESS_METRES = 30.0

    /** A pin with no address this close to a stored one, with the same name, is the same pin. */
    const val SAME_PIN_METRES = 5.0

    /**
     * The stored place [place] already is, if any: the same id; else the same source record (an address fix only
     * matches another fix); else the same address and name within [SAME_ADDRESS_METRES]; else, for a place with
     * no address, the same name within [SAME_PIN_METRES].
     */
    fun match(stored: List<Place>, place: Place): Place? {
        place.id?.let { id -> stored.firstOrNull { it.id == id }?.let { return it } }
        if (place.sourceId != null) {
            stored.firstOrNull {
                it.source == place.source && it.sourceId == place.sourceId && it.correctedByUser == place.correctedByUser
            }?.let { return it }
        }
        val near = stored.filter { it.correctedByUser == place.correctedByUser && it.name == place.name }
        return if (!place.address.isEmpty) {
            near.firstOrNull { it.addressKey == place.addressKey && Geo.distanceMetres(it.point, place.point) <= SAME_ADDRESS_METRES }
        } else {
            near.firstOrNull { it.address.isEmpty && Geo.distanceMetres(it.point, place.point) <= SAME_PIN_METRES }
        }
    }

    /**
     * The ids to prune: places past the [cap] most recently used that nothing keeps. A place is kept by a list, a
     * label or note, being an address fix or kept ([Place.isOwn]), or by holding a role ([keep]).
     */
    fun toPrune(stored: List<Place>, keep: Set<UUID>, cap: Int = RECENTS_CAP): List<UUID> =
        stored.sortedWith(compareByDescending<Place> { it.lastUsed ?: java.time.Instant.MIN }.thenByDescending { it.updatedAt })
            .drop(cap)
            .filter { !it.isOwn && it.id !in keep }
            .mapNotNull { it.id }

    /**
     * [stored] refreshed from a newer copy of the same record: only the name, category and details change, and never
     * on an address fix (a stored place is a snapshot). Blank details in [fresh] don't wipe known ones.
     */
    fun refresh(stored: Place, fresh: Place): Place {
        if (stored.correctedByUser || stored.source != fresh.source || stored.sourceId == null || stored.sourceId != fresh.sourceId) return stored
        return stored.copy(
            name = fresh.name ?: stored.name,
            category = fresh.category ?: stored.category,
            phone = fresh.phone ?: stored.phone,
            website = fresh.website ?: stored.website,
            openingHours = fresh.openingHours ?: stored.openingHours,
            brand = fresh.brand ?: stored.brand,
            attributes = stored.attributes + fresh.attributes,
        )
    }
}
