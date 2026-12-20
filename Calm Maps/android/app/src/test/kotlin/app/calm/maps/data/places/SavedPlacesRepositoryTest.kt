package app.calm.maps.data.places

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.UserAlias
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * The repository's rules over [InMemoryPlacesDao], which behaves like Room's DAO where the rules depend on it
 * (upserts, cascades, query order). Room itself isn't on the unit-test classpath (no Robolectric).
 */
class SavedPlacesRepositoryTest {
    /** A clock the tests move by hand, so "last used" order is certain. */
    private class TestClock(var now: Instant = Instant.parse("2026-12-19T00:00:00Z")) : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("UTC")
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now.also { now = now.plus(Duration.ofSeconds(1)) }
    }

    private val dao = InMemoryPlacesDao()
    private val repository = StoredSavedPlacesRepository(dao, TestClock())

    private val cafe = Place(
        point = LatLng(-33.8961, 151.1771),
        address = Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
        name = "Marlowe & Finch", category = "cafe", source = PlaceSource.OSM, sourceId = "node/1",
    )
    private val house = Place(
        point = LatLng(-33.8936, 151.1829),
        address = Address(houseNumber = "27", street = "Wilson St", locality = "Newtown", state = "NSW", postcode = "2042"),
        source = PlaceSource.GNAF, sourceId = "GANSW1",
    )

    @Test
    fun `the app starts empty`() = runTest {
        assertTrue(repository.lists.first().isEmpty())
        assertTrue(repository.places.first().isEmpty())
        assertTrue(repository.recents.first().isEmpty())
        assertNull(repository.home.first())
        assertNull(repository.work.first())
    }

    @Test
    fun `opening a place stores it once and counts each use`() = runTest {
        val first = repository.recordUse(cafe)
        val again = repository.recordUse(cafe.copy(phone = "+61 2 5550 0142"))
        assertEquals(first.id, again.id)
        assertEquals(2, again.useCount)
        assertEquals("+61 2 5550 0142", again.phone)
        assertEquals(listOf(first.id), repository.recents.first().map { it.id })
        // A recent isn't a saved place.
        assertTrue(repository.places.first().isEmpty())
    }

    @Test
    fun `recents are newest first`() = runTest {
        repository.recordUse(cafe)
        repository.recordUse(house)
        assertEquals(listOf("27", "12"), repository.recents.first().map { it.address.houseNumber })
    }

    @Test
    fun `saving puts a place in lists with a label and note`() = runTest {
        val want = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val favs = repository.addList("Favourites", ListColour.ROSE, ListIcon.HEART)
        val saved = repository.save(cafe, SaveChoice(label = " Cookies ", note = "Go before 10", lists = setOf(want.id, favs.id)))
        assertEquals("Cookies", saved.label)
        assertEquals(setOf(want.id, favs.id), saved.lists)
        assertEquals(listOf(saved.id), repository.placesIn(want.id).first().map { it.id })
        val stored = repository.place(saved.id!!).first()!!
        assertEquals("Go before 10", stored.note)
        assertEquals(setOf(want.id, favs.id), stored.lists)
        assertEquals(listOf("Want to go", "Favourites"), repository.lists.first().map { it.name })
    }

    @Test
    fun `moving keeps the order in lists it stays in and adds at the end of new ones`() = runTest {
        val a = repository.addList("A", ListColour.BLUE, ListIcon.FLAG)
        val b = repository.addList("B", ListColour.GREEN, ListIcon.STAR)
        val cafeSaved = repository.save(cafe, SaveChoice(lists = setOf(a.id)))
        val houseSaved = repository.save(house, SaveChoice(lists = setOf(a.id, b.id)))
        repository.save(cafeSaved, SaveChoice(lists = setOf(a.id, b.id)))
        assertEquals(listOf(cafeSaved.id, houseSaved.id), repository.placesIn(a.id).first().map { it.id })
        assertEquals(listOf(houseSaved.id, cafeSaved.id), repository.placesIn(b.id).first().map { it.id })
        // Out of every list, no label: back to being a recent.
        repository.save(cafeSaved, SaveChoice())
        assertEquals(listOf(houseSaved.id), repository.places.first().map { it.id })
        assertTrue(repository.recents.first().any { it.id == cafeSaved.id })
    }

    @Test
    fun `home and work are roles that name the place`() = runTest {
        val home = repository.save(house, SaveChoice(home = true))
        assertEquals(home.id, repository.home.first()?.id)
        assertEquals("Home", repository.home.first()?.label)
        assertNull(repository.work.first())
        assertEquals(listOf(home.id), repository.places.first().map { it.id })

        // Moving Home to another place takes the name with it; a name the user chose stays.
        val cafeHome = repository.save(cafe, SaveChoice(label = "Mum's", home = true))
        assertEquals(cafeHome.id, repository.home.first()?.id)
        assertEquals("Mum's", repository.home.first()?.label)
        assertNull(repository.place(home.id!!).first()?.label)
    }

    @Test
    fun `picking Home keeps the place's lists, name and note, and the old Home keeps everything but the role`() = runTest {
        val favs = repository.addList("Favourites", ListColour.ROSE, ListIcon.HEART)
        val oldHome = repository.save(house, SaveChoice(lists = setOf(favs.id), home = true))
        val cafeSaved = repository.save(cafe, SaveChoice(label = "Mum's", note = "Side gate", lists = setOf(favs.id)))

        val picked = repository.setHomeOrWork(cafe, PlaceRole.HOME)
        assertEquals(cafeSaved.id, picked.id)
        val home = repository.home.first()!!
        assertEquals(cafeSaved.id, home.id)
        assertEquals("Mum's", home.label)
        assertEquals("Side gate", home.note)
        assertEquals(setOf(favs.id), home.lists)
        // The old Home is still in Favourites, no longer called "Home".
        val old = repository.place(oldHome.id!!).first()!!
        assertNull(old.label)
        assertEquals(setOf(favs.id), old.lists)
        assertNull(repository.work.first())
    }

    @Test
    fun `picking Work stores a new place, named Work, and leaves Home alone`() = runTest {
        val home = repository.save(house, SaveChoice(home = true))
        val work = repository.setHomeOrWork(cafe, PlaceRole.WORK)
        assertEquals(work.id, repository.work.first()?.id)
        assertEquals("Work", repository.work.first()?.label)
        assertEquals(home.id, repository.home.first()?.id)
    }

    @Test
    fun `undoing a pick gives Home back, or clears it when there was none`() = runTest {
        val first = repository.setHomeOrWork(house, PlaceRole.HOME)
        repository.setHomeOrWork(cafe, PlaceRole.HOME)
        repository.setHomeOrWork(first, PlaceRole.HOME)
        assertEquals(first.id, repository.home.first()?.id)
        assertEquals("Home", repository.home.first()?.label)

        repository.clearHomeOrWork(PlaceRole.HOME)
        assertNull(repository.home.first())
        assertNull(repository.place(first.id!!).first()?.label)
    }

    @Test
    fun `deleting a place takes it out of lists, roles and recents`() = runTest {
        val list = repository.addList("A", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(cafe, SaveChoice(lists = setOf(list.id), work = true))
        repository.delete(saved.id!!)
        assertTrue(repository.placesIn(list.id).first().isEmpty())
        assertNull(repository.work.first())
        assertTrue(repository.recents.first().isEmpty())
    }

    @Test
    fun `removing from a list keeps the place in its other lists, with its name, note and Home`() = runTest {
        val favs = repository.addList("Favourites", ListColour.ROSE, ListIcon.HEART)
        val want = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(house, SaveChoice(label = "Mum's", note = "Side gate", lists = setOf(favs.id, want.id), home = true))
        repository.removeFromList(saved.id!!, favs.id)
        assertTrue(repository.placesIn(favs.id).first().isEmpty())
        assertEquals(listOf(saved.id), repository.placesIn(want.id).first().map { it.id })
        val stored = repository.place(saved.id!!).first()!!
        assertEquals("Mum's", stored.label)
        assertEquals("Side gate", stored.note)
        assertEquals(setOf(want.id), stored.lists)
        assertEquals(saved.id, repository.home.first()?.id)
    }

    @Test
    fun `a place taken out of its last list stays saved and is never pruned`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        repository.removeFromList(saved.id!!, list.id)
        val stored = repository.place(saved.id!!).first()!!
        assertTrue(stored.lists.isEmpty())
        assertTrue(stored.kept)
        assertEquals(listOf(saved.id), repository.places.first().map { it.id })
        repeat(StoredPlaces.RECENTS_CAP + 1) { i ->
            repository.recordUse(Place(LatLng(-33.0 - i * 0.001, 151.0), name = "Spot $i", source = PlaceSource.USER))
        }
        assertTrue(saved.id in repository.allStored().map { it.id })
    }

    @Test
    fun `a place something else keeps isn't marked kept when it leaves a list`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val home = repository.save(house, SaveChoice(lists = setOf(list.id), home = true))
        repository.removeFromList(home.id!!, list.id)
        assertFalse(repository.place(home.id!!).first()!!.kept)
        // So moving Home elsewhere later lets it go back to being a recent, as before.
        repository.save(cafe, SaveChoice(home = true))
        assertFalse(home.id in repository.places.first().map { it.id })
    }

    @Test
    fun `Done with no changes on a kept place keeps it`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        repository.removeFromList(saved.id!!, list.id)
        val kept = repository.place(saved.id!!).first()!!
        // The picker opens on it with nothing ticked; Done saves exactly that.
        val choice = app.calm.maps.ui.savedlists.ListPickerState.of(kept, isHome = false, isWork = false).choice(repository.lists.first())
        repository.save(kept, choice)
        val after = repository.place(saved.id!!).first()!!
        assertTrue(after.kept)
        assertEquals(listOf(saved.id), repository.places.first().map { it.id })
    }

    @Test
    fun `a kept place stays saved when it joins a list and is unticked again, until Delete place`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        repository.removeFromList(saved.id!!, list.id)
        repository.save(saved, SaveChoice(lists = setOf(list.id)))
        repository.save(saved, SaveChoice())
        assertTrue(repository.place(saved.id!!).first()!!.kept)
        assertEquals(listOf(saved.id), repository.places.first().map { it.id })
        repository.delete(saved.id!!)
        assertTrue(repository.places.first().isEmpty())
    }

    @Test
    fun `undo puts a removed place back where it was in the list`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val first = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        val second = repository.save(house, SaveChoice(lists = setOf(list.id)))
        val removal = repository.removeFromList(first.id!!, list.id)
        repository.restore(removal)
        assertEquals(listOf(first.id, second.id), repository.placesIn(list.id).first().map { it.id })
        assertEquals(setOf(list.id), repository.place(first.id!!).first()!!.lists)
    }

    @Test
    fun `undo after deleting a place brings back its lists, name, note, Home and taught words`() = runTest {
        val favs = repository.addList("Favourites", ListColour.ROSE, ListIcon.HEART)
        val want = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val other = repository.save(cafe, SaveChoice(lists = setOf(favs.id)))
        val saved = repository.save(house, SaveChoice(note = "Side gate", lists = setOf(favs.id, want.id), home = true))
        repository.addAlias(UserAlias("mums", AliasTarget.PLACE, saved.id.toString(), Instant.EPOCH))
        val removal = repository.delete(saved.id!!)
        assertNull(repository.home.first())
        assertNull(repository.place(saved.id!!).first())

        repository.restore(removal)
        val back = repository.place(saved.id!!).first()!!
        assertEquals("Home", back.label)
        assertEquals("Side gate", back.note)
        assertEquals(setOf(favs.id, want.id), back.lists)
        assertEquals(saved.id, repository.home.first()?.id)
        assertEquals(listOf(other.id, saved.id), repository.placesIn(favs.id).first().map { it.id })
        assertEquals(listOf("mums"), repository.aliases.first().map { it.term })
    }

    @Test
    fun `undo doesn't take Home back from a place given it since`() = runTest {
        val old = repository.save(house, SaveChoice(home = true))
        val removal = repository.delete(old.id!!)
        val now = repository.save(cafe, SaveChoice(home = true))
        repository.restore(removal)
        assertEquals(now.id, repository.home.first()?.id)
        assertTrue(old.id in repository.allStored().map { it.id })
        // It doesn't come back called "Home" either.
        assertNull(repository.place(old.id!!).first()!!.label)
    }

    @Test
    fun `a list can be renamed and given a new colour and icon`() = runTest {
        val list = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val saved = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        repository.editList(list.id, " Coffee ", ListColour.TERRACOTTA, ListIcon.CUP)
        val edited = repository.lists.first().single()
        assertEquals(SavedList(list.id, "Coffee", ListColour.TERRACOTTA, ListIcon.CUP), edited)
        assertEquals(listOf(saved.id), repository.placesIn(list.id).first().map { it.id })
        // A blank name keeps the old one.
        repository.editList(list.id, "  ", ListColour.GREEN, ListIcon.CUP)
        assertEquals("Coffee", repository.lists.first().single().name)
        assertEquals(ListColour.GREEN, repository.lists.first().single().colour)
    }

    @Test
    fun `editing a list keeps its place in the order and whether it shows`() = runTest {
        val a = repository.addList("A", ListColour.BLUE, ListIcon.FLAG)
        repository.addList("B", ListColour.GREEN, ListIcon.STAR)
        repository.setShownOnMap(a.id, false)
        repository.editList(a.id, "A2", ListColour.ROSE, ListIcon.HEART)
        assertEquals(listOf("A2", "B"), repository.lists.first().map { it.name })
        assertFalse(repository.lists.first().first().shownOnMap)
    }

    @Test
    fun `deleting a list keeps its places saved and leaves other lists alone`() = runTest {
        val favs = repository.addList("Favourites", ListColour.ROSE, ListIcon.HEART)
        val want = repository.addList("Want to go", ListColour.BLUE, ListIcon.FLAG)
        val both = repository.save(cafe, SaveChoice(lists = setOf(favs.id, want.id)))
        val only = repository.save(house, SaveChoice(lists = setOf(want.id)))
        repository.deleteList(want.id)
        assertEquals(listOf("Favourites"), repository.lists.first().map { it.name })
        assertEquals(listOf(both.id), repository.placesIn(favs.id).first().map { it.id })
        assertEquals(setOf(both.id, only.id), repository.places.first().map { it.id }.toSet())
        assertTrue(repository.place(only.id!!).first()!!.lists.isEmpty())
    }

    @Test
    fun `undo after deleting a list brings it back with its places in order`() = runTest {
        val a = repository.addList("A", ListColour.ROSE, ListIcon.HEART)
        val b = repository.addList("B", ListColour.BLUE, ListIcon.FLAG)
        repository.addList("C", ListColour.GREEN, ListIcon.STAR)
        repository.setShownOnMap(b.id, false)
        val first = repository.save(cafe, SaveChoice(lists = setOf(b.id)))
        val second = repository.save(house, SaveChoice(lists = setOf(a.id, b.id)))
        val removal = repository.deleteList(b.id)
        repository.restore(removal)
        assertEquals(listOf("A", "B", "C"), repository.lists.first().map { it.name })
        assertEquals(b.copy(shownOnMap = false), repository.lists.first()[1])
        assertEquals(listOf(first.id, second.id), repository.placesIn(b.id).first().map { it.id })
        assertEquals(setOf(a.id, b.id), repository.place(second.id!!).first()!!.lists)
    }

    @Test
    fun `removing from a list it isn't in, or deleting a list that's gone, changes nothing`() = runTest {
        val list = repository.addList("A", ListColour.ROSE, ListIcon.HEART)
        val saved = repository.save(cafe, SaveChoice(label = "Cookies"))
        repository.restore(repository.removeFromList(saved.id!!, list.id))
        repository.restore(repository.deleteList("gone"))
        assertEquals(listOf("A"), repository.lists.first().map { it.name })
        assertEquals("Cookies", repository.place(saved.id!!).first()!!.label)
        assertTrue(repository.place(saved.id!!).first()!!.lists.isEmpty())
    }

    @Test
    fun `hiding a list keeps its places`() = runTest {
        val list = repository.addList("Tassie trip", ListColour.VIOLET, ListIcon.STAR)
        repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        repository.setShownOnMap(list.id, false)
        assertFalse(repository.lists.first().single().shownOnMap)
        assertEquals(1, repository.placesIn(list.id).first().size)
    }

    @Test
    fun `recents past the cap are pruned unless something keeps them`() = runTest {
        val list = repository.addList("Keep", ListColour.GREEN, ListIcon.PIN)
        val kept = repository.save(cafe, SaveChoice(lists = setOf(list.id)))
        val oldest = repository.recordUse(house)
        repeat(StoredPlaces.RECENTS_CAP) { i ->
            repository.recordUse(Place(LatLng(-33.0 - i * 0.001, 151.0), name = "Spot $i", source = PlaceSource.USER))
        }
        val ids = repository.allStored().map { it.id }
        assertFalse(oldest.id in ids)
        assertTrue(kept.id in ids)
        assertEquals(StoredPlaces.RECENTS_CAP + 1, ids.size)
    }

    @Test
    fun `a place a taught word stands for is never pruned`() = runTest {
        val servo = repository.recordUse(house)
        repository.addAlias(UserAlias("the good servo", AliasTarget.PLACE, servo.id.toString(), Instant.EPOCH))
        repeat(StoredPlaces.RECENTS_CAP) { i ->
            repository.recordUse(Place(LatLng(-33.0 - i * 0.001, 151.0), name = "Spot $i", source = PlaceSource.USER))
        }
        assertTrue(servo.id in repository.allStored().map { it.id })
    }

    @Test
    fun `deleting a place forgets the words taught for it`() = runTest {
        val servo = repository.recordUse(house)
        repository.addAlias(UserAlias("the good servo", AliasTarget.PLACE, servo.id.toString(), Instant.EPOCH))
        repository.addAlias(UserAlias("bowlo", AliasTarget.CATEGORY, "club", Instant.EPOCH))
        repository.delete(servo.id!!)
        assertEquals(listOf("bowlo"), repository.aliases.first().map { it.term })
    }

    @Test
    fun `taught words are kept once per spelling`() = runTest {
        repository.addAlias(UserAlias("Bottle-O", AliasTarget.CATEGORY, "liquor", Instant.EPOCH))
        repository.addAlias(UserAlias("bottleo", AliasTarget.CATEGORY, "liquor", Instant.EPOCH.plusSeconds(1)))
        assertEquals(listOf("bottleo"), repository.aliases.first().map { it.term })
        repository.deleteAlias("bottle o")
        assertTrue(repository.aliases.first().isEmpty())
    }

    @Test
    fun `a new list goes at the end, empty and shown`() = runTest {
        repository.addList("Dog parks", ListColour.GREEN, ListIcon.PIN)
        val list = repository.addList("Beaches", ListColour.BLUE, ListIcon.STAR)
        assertEquals(list, repository.lists.first().last())
        assertTrue(list.shownOnMap)
        assertEquals(0, repository.placesIn(list.id).first().size)
    }

    @Test
    fun `the seed is for previews only and still draws mockup 08`() {
        val lists = withPlaces(MockupSeed.lists, MockupSeed.places)
        assertEquals(listOf(12, 3, 5, 14), lists.map { it.count })
        assertNotEquals(MockupSeed.lists, emptyList<SavedList>())
    }

    @Test
    fun `the suburb chip names the nearest saved place's suburb, if close`() {
        val places = MockupSeed.places
        assertEquals("Newtown", nearbyLocality(places, LatLng(-33.8978, 151.1794)))
        assertNull(nearbyLocality(places, LatLng(-37.8136, 144.9631)))
    }
}
