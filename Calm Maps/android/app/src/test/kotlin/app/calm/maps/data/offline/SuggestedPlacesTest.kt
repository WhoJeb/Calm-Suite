package app.calm.maps.data.offline

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.AreaSuggestion
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.offline.DownloadedArea
import app.calm.maps.core.offline.KnownAreas
import app.calm.maps.core.offline.PlaceAnchor.Kind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestedPlacesTest {
    private val adelaide = KnownAreas.AUSTRALIA.first { it.name == "Adelaide" }
    private val kyabramPoint = LatLng(-36.3132, 145.0481)
    private val kyabram = CityCandidate("Kyabram", "Victoria, Australia", kyabramPoint, Bbox(144.93, -36.38, 145.13, -36.27))

    @Test
    fun aKnownAreaShowsItsNameAndSize() = runTest {
        val list = SuggestedPlaces.resolve(listOf(AreaSuggestion.Known(adelaide, Kind.HERE)), emptyList()) { null }
        assertEquals(listOf(SuggestedPlace("Adelaide", "Metro area, South Australia", adelaide.area, 24)), list)
        assertEquals("Adelaide · 24 MB", list.single().chip)
    }

    @Test
    fun anUnnamedPlaceIsNamedByTheLookupAndHasNoSizeYet() = runTest {
        val list = SuggestedPlaces.resolve(listOf(AreaSuggestion.Unnamed(kyabramPoint, Kind.HERE)), emptyList()) { kyabram }
        assertEquals("Kyabram", list.single().chip)
        assertEquals(kyabram.area, list.single().area)
    }

    @Test
    fun anUnnamedPlaceTheLookupCantNameIsDropped() = runTest {
        val list = SuggestedPlaces.resolve(
            listOf(AreaSuggestion.Unnamed(kyabramPoint, Kind.HERE), AreaSuggestion.Known(adelaide, Kind.SAVED)),
            emptyList(),
        ) { throw java.io.IOException("offline") }
        assertEquals(listOf("Adelaide"), list.map { it.name })
    }

    @Test
    fun aNamedPlaceAlreadyOnThePhoneIsDropped() = runTest {
        val list = SuggestedPlaces.resolve(
            listOf(AreaSuggestion.Unnamed(kyabramPoint, Kind.HERE)),
            listOf(DownloadedArea("Kyabram", Bbox(144.9, -36.4, 145.2, -36.2))),
        ) { kyabram }
        assertEquals(emptyList<SuggestedPlace>(), list)
    }
}
