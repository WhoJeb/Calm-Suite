package app.calm.maps.data.search

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.StreetTypes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Photon's GeoJSON answers (`/api` and `/reverse`) as `:core` Places with split address parts. Pure, so it is tested
 * against saved responses. Photon answers are OpenStreetMap objects, so they get [PlaceSource.OSM] and an OSM
 * `node/…`, `way/…` or `relation/…` source id (ADR 0006 decision 1).
 */
object PhotonJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Every feature in [body] that has a point; anything unreadable is skipped, not fatal. */
    fun parse(body: String): List<Place> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val features = (root["features"] as? JsonArray) ?: return emptyList()
        return features.mapNotNull { runCatching { feature(it.jsonObject) }.getOrNull() }
    }

    private fun feature(f: JsonObject): Place? {
        val coords = f["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return null
        val lon = coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return null
        val lat = coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return null
        val point = LatLng.orNull(lat, lon) ?: return null
        val p = f["properties"]?.jsonObject ?: return null
        fun s(key: String) = p[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }

        val type = s("type")
        val name = s("name")
        val country = s("countrycode")?.uppercase() ?: "AU"
        val osmKey = s("osm_key")
        val osmValue = s("osm_value")
        val isStreet = type == "street"
        val isArea = type in AREA_TYPES

        val address = Address(
            houseNumber = s("housenumber"),
            street = (if (isStreet) name else s("street"))?.let(::streetDisplay),
            locality = (if (isArea) name else null) ?: s("district") ?: s("locality") ?: s("city"),
            state = s("state")?.let { stateCode(it, country) },
            postcode = s("postcode"),
            country = country,
        )
        return Place(
            point = point,
            address = address,
            name = name.takeIf { !isStreet },
            category = category(osmKey, osmValue),
            source = PlaceSource.OSM,
            sourceId = osmSourceId(s("osm_type"), p["osm_id"]?.jsonPrimitive?.contentOrNull),
        )
    }

    /** Photon types that name a whole area rather than a spot in it. */
    private val AREA_TYPES = setOf("city", "district", "locality", "county")

    /** `N`/`W`/`R` plus the id → `node/123`, `way/45`, `relation/6`. */
    fun osmSourceId(osmType: String?, osmId: String?): String? {
        val kind = when (osmType?.uppercase()) {
            "N" -> "node"
            "W" -> "way"
            "R" -> "relation"
            else -> return null
        }
        return osmId?.let { "$kind/$it" }
    }

    /**
     * A street in its display form, with the abbreviated type (ADR 0006 decision 1): `Smith Street` → `Smith St`,
     * `St Kilda Road` → `St Kilda Rd`, `Smith Street North` → `Smith St N`. The name keeps its own capitals; a lone
     * word (`The Avenue`'s `Avenue` is a name here) is left as it is.
     */
    fun streetDisplay(street: String): String {
        val words = street.trim().split(Regex("\\s+"))
        if (words.size < 2) return street.trim()
        val last = words.last()
        val beforeLast = words[words.size - 2]
        val suffix = StreetTypes.suffix(last)
        if (words.size >= 3 && suffix != null && StreetTypes.display(beforeLast) != null && words.size - 2 > 0 && !isArticle(words.first(), words.size - 2)) {
            return (words.dropLast(2) + StreetTypes.display(beforeLast)!! + suffix.uppercase()).joinToString(" ")
        }
        val type = StreetTypes.display(last) ?: return street.trim()
        if (isArticle(words.first(), words.size - 1)) return street.trim()
        return (words.dropLast(1) + type).joinToString(" ")
    }

    /** `The Avenue`, `The Parade`: the type word is the street's name. */
    private fun isArticle(first: String, nameWords: Int) = nameWords == 1 && first.equals("the", ignoreCase = true)

    /** An Australian state's name as its code (`New South Wales` → `NSW`); other countries keep their region's name. */
    fun stateCode(state: String, country: String): String {
        if (!country.equals("AU", ignoreCase = true)) return state
        return AuState.fromCode(state)?.code
            ?: AuState.entries.firstOrNull { it.fullName.equals(state, ignoreCase = true) }?.code
            ?: state
    }

    /** OSM `key=value` → Calm category key, for the categories Calm knows (ADR 0006 decision 1). */
    private val CATEGORIES: Map<String, String> = mapOf(
        "amenity:fuel" to "fuel",
        "amenity:charging_station" to "charging_station",
        "amenity:parking" to "parking",
        "shop:supermarket" to "supermarket",
        "shop:alcohol" to "liquor",
        "shop:convenience" to "convenience",
        "shop:deli" to "deli",
        "shop:newsagent" to "newsagent",
        "shop:charity" to "charity_shop",
        "shop:second_hand" to "charity_shop",
        "shop:hardware" to "hardware",
        "shop:doityourself" to "hardware",
        "shop:bakery" to "bakery",
        "amenity:pub" to "pub",
        "tourism:hotel" to "hotel",
        "amenity:bar" to "bar",
        "amenity:cafe" to "cafe",
        "amenity:restaurant" to "restaurant",
        "amenity:fast_food" to "fast_food",
        "amenity:pharmacy" to "pharmacy",
        "shop:chemist" to "pharmacy",
        "amenity:doctors" to "doctors",
        "amenity:clinic" to "doctors",
        "amenity:hospital" to "hospital",
        "amenity:dentist" to "dentist",
        "tourism:motel" to "motel",
        "amenity:social_club" to "club",
        "club:sport" to "club",
        "amenity:waste_transfer_station" to "waste_transfer",
        "amenity:recycling" to "recycling",
        "amenity:toilets" to "toilets",
        "amenity:atm" to "atm",
        "amenity:bank" to "bank",
    )

    /** OSM keys whose objects are places of their own (a park, a station), as opposed to buildings and roads. */
    private val PLACE_KEYS = setOf("amenity", "shop", "tourism", "leisure", "railway", "historic", "natural", "office", "craft", "club")

    /**
     * The Calm category for an OSM tag; an unmapped tag on a place key keeps its OSM value (`park`, `station`) so the
     * card can still say what it is. Buildings, roads and boundaries have none: they are addresses.
     */
    fun category(osmKey: String?, osmValue: String?): String? {
        if (osmKey == null || osmValue == null) return null
        CATEGORIES["$osmKey:$osmValue"]?.let { return it }
        return osmValue.takeIf { osmKey in PLACE_KEYS && it != "yes" }
    }

    /** The OSM tags Photon should filter on for a Calm category (`fuel` → `amenity:fuel`), for category searches. */
    fun osmTagsFor(category: String): List<String> = CATEGORIES.filterValues { it == category }.keys.toList()
}
