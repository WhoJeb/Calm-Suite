package app.calm.maps.data.places

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.UserAlias
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant
import java.util.UUID

class PlaceRowsTest {
    private val now = Instant.parse("2026-12-19T01:02:03Z")
    private val id = UUID.fromString("00000000-0000-0000-0000-000000000042")

    private val place = Place(
        point = LatLng(-33.8961, 151.1771),
        address = Address(unit = "3", unitType = "shop", level = "1", houseNumber = "12-14", street = "Smith St",
            locality = "Newtown", state = "NSW", postcode = "2042", country = "AU"),
        name = "Marlowe & Finch", category = "cafe", source = PlaceSource.OSM, sourceId = "node/1",
        label = "Cookies", note = "Go before 10", icon = "cup", correctedByUser = true,
        lastUsed = Instant.parse("2026-12-18T00:00:00Z"), useCount = 3,
        phone = "+61 2 5550 0142", website = "https://marloweandfinch.example", openingHours = "Mo-Fr 07:00-15:00",
        brand = "M&F", attributes = mapOf("wheelchair" to "yes", "toilets" to "no"),
        createdAt = Instant.parse("2026-12-01T00:00:00Z"),
    )

    @Test
    fun `a place survives a round trip through its row`() {
        val row = PlaceRows.toEntity(place, id, now)
        assertEquals(id.toString(), row.id)
        assertEquals(place.addressKey, row.addressKey)
        assertEquals(now.toEpochMilli(), row.updatedAt)
        val back = PlaceRows.toPlace(row, setOf("a", "b"))
        assertEquals(place.copy(id = id, lists = setOf("a", "b"), updatedAt = now), back)
    }

    @Test
    fun `a new place's creation time is now`() {
        val row = PlaceRows.toEntity(place.copy(createdAt = null, lastUsed = null), id, now)
        assertEquals(now.toEpochMilli(), row.createdAt)
        assertNull(row.lastUsed)
    }

    @Test
    fun `bad stored values fall back instead of crashing`() {
        val row = PlaceRows.toEntity(place, id, now).copy(source = "SOMETHING_NEW", attributes = "not json")
        val back = PlaceRows.toPlace(row)
        assertEquals(PlaceSource.USER, back.source)
        assertEquals(emptyMap<String, String>(), back.attributes)
    }

    @Test
    fun `lists keep their colour, icon and map switch`() {
        val list = SavedList("x", "Tassie trip", ListColour.VIOLET, ListIcon.STAR, shownOnMap = false)
        val row = PlaceRows.toEntity(list, 3, now)
        assertEquals(true, row.hiddenOnMap)
        assertEquals(3, row.position)
        assertEquals(list, PlaceRows.toList(row))
    }

    @Test
    fun `aliases are keyed by their run-together spelling`() {
        val alias = UserAlias(" Bottle-O ", AliasTarget.CATEGORY, "liquor", now)
        val row = PlaceRows.toEntity(alias)
        assertEquals(PlaceRows.aliasKey("bottleo"), row.key)
        assertEquals(UserAlias("Bottle-O", AliasTarget.CATEGORY, "liquor", now), PlaceRows.toAlias(row))
        assertNull(PlaceRows.toAlias(row.copy(targetKind = "NOPE")))
    }

    // ---- Which stored place is it? ----

    private val stored = listOf(
        place.copy(id = id, correctedByUser = false),
        Place(LatLng(-33.9, 151.2), name = "Dropped", source = PlaceSource.USER, id = UUID.randomUUID()),
    )

    @Test
    fun `the same record matches by id, then by source id`() {
        assertSame(stored[0], StoredPlaces.match(stored, place.copy(id = id)))
        assertSame(stored[0], StoredPlaces.match(stored, place.copy(correctedByUser = false, name = "Renamed upstream")))
        // An address fix is its own place, not the record it corrects.
        assertNull(StoredPlaces.match(stored, place.copy(correctedByUser = true, sourceId = "node/1")))
    }

    @Test
    fun `without a source id, the same address and name nearby match`() {
        val fromLink = place.copy(source = PlaceSource.GOOGLE_LINK, sourceId = null, correctedByUser = false, point = LatLng(-33.8962, 151.1772))
        assertSame(stored[0], StoredPlaces.match(stored, fromLink))
        assertNull(StoredPlaces.match(stored, fromLink.copy(point = LatLng(-33.90, 151.18))))
    }

    @Test
    fun `a pin with no address matches only a pin of the same name a few metres away`() {
        assertSame(stored[1], StoredPlaces.match(stored, Place(LatLng(-33.90002, 151.2), name = "Dropped", source = PlaceSource.USER)))
        assertNull(StoredPlaces.match(stored, Place(LatLng(-33.9002, 151.2), name = "Dropped", source = PlaceSource.USER)))
    }

    @Test
    fun `a refresh changes details, never the address or a fix`() {
        val fresh = place.copy(name = "Marlowe and Finch", phone = null, address = Address(street = "Elsewhere St"), correctedByUser = false)
        val base = stored[0]
        val refreshed = StoredPlaces.refresh(base, fresh)
        assertEquals("Marlowe and Finch", refreshed.name)
        assertEquals(base.phone, refreshed.phone)
        assertEquals(base.address, refreshed.address)
        val fix = base.copy(correctedByUser = true)
        assertSame(fix, StoredPlaces.refresh(fix, fresh))
    }

    @Test
    fun `pruning drops only unkept places past the cap`() {
        fun used(n: Long, own: Boolean = false) = Place(
            LatLng(-33.0, 151.0), source = PlaceSource.USER, id = UUID.randomUUID(),
            lastUsed = Instant.EPOCH.plusSeconds(n), label = if (own) "Mine" else null,
        )
        val newest = used(5)
        val labelled = used(1, own = true)
        val role = used(2)
        val loose = used(3)
        val prune = StoredPlaces.toPrune(listOf(labelled, role, loose, newest), keep = setOf(role.id!!), cap = 1)
        assertEquals(listOf(loose.id), prune)
    }
}
