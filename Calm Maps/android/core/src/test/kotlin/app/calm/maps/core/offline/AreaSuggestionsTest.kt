package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.AreaSuggestion.Known
import app.calm.maps.core.offline.PlaceAnchor.Kind
import kotlin.test.Test
import kotlin.test.assertEquals

class AreaSuggestionsTest {
    private val adelaideCbd = LatLng(-34.9285, 138.6007)

    @Test
    fun inAdelaideTheFirstSuggestionIsAdelaide() {
        val first = AreaSuggestions.suggest(listOf(PlaceAnchor(adelaideCbd, Kind.HERE)), downloaded = emptyList()).first()
        assertEquals("Adelaide", (first as Known).area.name)
    }

    private val melbourneCbd = LatLng(-37.8136, 144.9631)
    private val fitzroy = LatLng(-37.7985, 144.978)
    private val bondi = LatLng(-33.8915, 151.2767)
    private val geelong = LatLng(-38.1499, 144.3617)

    private fun names(list: List<AreaSuggestion>) = list.map { (it as Known).area.name }

    @Test
    fun placesTheUserGoesComeNextOncePerCityNearestFirst() {
        val anchors = listOf(
            PlaceAnchor(adelaideCbd, Kind.HERE),
            PlaceAnchor(bondi, Kind.SAVED),
            PlaceAnchor(melbourneCbd, Kind.HOME),
            PlaceAnchor(fitzroy, Kind.RECENT),
        )
        assertEquals(listOf("Adelaide", "Melbourne", "Sydney"), names(AreaSuggestions.suggest(anchors, downloaded = emptyList())))
    }

    @Test
    fun aPlaceInsideTwoAreasGoesToTheSmallerOne() {
        // Geelong's box and Melbourne's overlap at Werribee's edge; the city centre is Geelong's.
        val first = AreaSuggestions.suggest(listOf(PlaceAnchor(geelong, Kind.HERE)), downloaded = emptyList()).first()
        assertEquals("Geelong", (first as Known).area.name)
    }

    @Test
    fun citiesAlreadyOnThePhoneAreLeftOut() {
        val anchors = listOf(PlaceAnchor(melbourneCbd, Kind.HERE), PlaceAnchor(bondi, Kind.HOME))
        val melbourne = DownloadedArea("Melbourne", Bbox(144.50, -38.20, 145.50, -37.50))
        assertEquals(listOf("Sydney"), names(AreaSuggestions.suggest(anchors, listOf(melbourne))))
    }

    @Test
    fun aDownloadUnderTheSameNameCountsEvenWithADifferentBox() {
        val smallAdelaide = DownloadedArea("adelaide", Bbox(138.57, -34.95, 138.63, -34.90))
        assertEquals(emptyList(), AreaSuggestions.suggest(listOf(PlaceAnchor(adelaideCbd, Kind.HERE)), listOf(smallAdelaide)))
    }

    @Test
    fun aSmallPieceOfTheCityOnThePhoneStillLeavesTheCitySuggested() {
        val cbdOnly = DownloadedArea("Map area", Bbox(138.57, -34.95, 138.63, -34.90))
        assertEquals(listOf("Adelaide"), names(AreaSuggestions.suggest(listOf(PlaceAnchor(adelaideCbd, Kind.HERE)), listOf(cbdOnly))))
    }

    @Test
    fun atMostFourAreSuggested() {
        val anchors = listOf(
            LatLng(-34.93, 138.60), LatLng(-37.81, 144.96), LatLng(-33.87, 151.21), LatLng(-27.47, 153.03),
            LatLng(-31.95, 115.86), LatLng(-42.88, 147.33),
        ).map { PlaceAnchor(it, Kind.SAVED) }
        assertEquals(4, AreaSuggestions.suggest(anchors, downloaded = emptyList()).size)
    }

    @Test
    fun somewhereNotInTheListIsLeftForTheScreenToNameAndNearbyPlacesJoinIt() {
        val kyabram = LatLng(-36.3132, 145.0481)
        val tongala = LatLng(-36.2503, 144.9509) // 11 km away
        val list = AreaSuggestions.suggest(
            listOf(PlaceAnchor(kyabram, Kind.HERE), PlaceAnchor(tongala, Kind.SAVED), PlaceAnchor(melbourneCbd, Kind.HOME)),
            downloaded = emptyList(),
        )
        assertEquals(2, list.size)
        assertEquals(AreaSuggestion.Unnamed(kyabram, Kind.HERE), list[0])
        assertEquals("Melbourne", (list[1] as Known).area.name)
    }

    @Test
    fun withoutALocationHomeComesFirstThenWork() {
        val anchors = listOf(
            PlaceAnchor(bondi, Kind.RECENT),
            PlaceAnchor(adelaideCbd, Kind.WORK),
            PlaceAnchor(melbourneCbd, Kind.HOME),
        )
        assertEquals(listOf("Melbourne", "Adelaide", "Sydney"), names(AreaSuggestions.suggest(anchors, downloaded = emptyList())))
    }

    @Test
    fun noLocationAndNoPlacesMeansNoSuggestions() {
        assertEquals(emptyList(), AreaSuggestions.suggest(emptyList(), downloaded = emptyList()))
    }
}
