package app.calm.maps.data.places

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import java.util.UUID

/**
 * Made-up saved places that look like mockups 01 and 08: Home and Work, and the four lists (Favourites, Want to
 * go, Work sites, Tassie trip). Only for the in-memory repository and previews; Room starts empty.
 *
 * "Want to go" holds the three places mockup 08 draws open (the mockup's "8 places" count is for a longer list
 * than it shows), so the open list matches the picture.
 */
object MockupSeed {
    const val FAVOURITES = "favourites"
    const val WANT_TO_GO = "want-to-go"
    const val WORK_SITES = "work-sites"
    const val TASSIE = "tassie-trip"

    val lists: List<SavedList> = listOf(
        SavedList(FAVOURITES, "Favourites", ListColour.ROSE, ListIcon.HEART),
        SavedList(WANT_TO_GO, "Want to go", ListColour.BLUE, ListIcon.FLAG),
        SavedList(WORK_SITES, "Work sites", ListColour.GREEN, ListIcon.BRIEFCASE),
        SavedList(TASSIE, "Tassie trip · March", ListColour.VIOLET, ListIcon.STAR, shownOnMap = false),
    )

    val places: List<Place> = listOf(
        place(null, null, "27", "Wilson St", "Newtown", "NSW", "2042", -33.8936, 151.1829, label = SavedPlacesRepository.HOME_LABEL),
        place(null, null, "100", "Market St", "Sydney", "NSW", "2000", -33.8707, 151.2071, label = SavedPlacesRepository.WORK_LABEL),

        // Want to go (mockup 08, open)
        place("Marlowe & Finch", "cafe", "12", "Smith St", "Newtown", "NSW", "2042", -33.8961, 151.1771, WANT_TO_GO,
            note = "Miso caramel cookie. Go before 10, it sells out."),
        place("Hollow Oak Books", "bookshop", "201", "King St", "Newtown", "NSW", "2042", -33.8949, 151.1812, WANT_TO_GO),
        place("Sydney Park wetlands", "park", null, "Sydney Park Rd", "St Peters", "NSW", "2044", -33.9104, 151.1836, WANT_TO_GO,
            note = "Sunset loop with the dog"),

        // Favourites (12)
        place(null, null, "8", "Camden St", "Enmore", "NSW", "2042", -33.9006, 151.1738, FAVOURITES, label = "Mum's"),
        place("Corner Bao", "restaurant", "154", "Enmore Rd", "Enmore", "NSW", "2042", -33.8992, 151.1746, FAVOURITES),
        place("Little Tern Bakery", "bakery", "33", "Australia St", "Camperdown", "NSW", "2050", -33.8921, 151.1801, FAVOURITES),
        place("Fig & Fennel", "cafe", "76", "Erskineville Rd", "Erskineville", "NSW", "2043", -33.9019, 151.1857, FAVOURITES),
        place("Camperdown Park", "park", null, "Mallett St", "Camperdown", "NSW", "2050", -33.8913, 151.1774, FAVOURITES),
        place("The Leaning Gum", "pub", "180", "Wilson St", "Newtown", "NSW", "2042", -33.8941, 151.1846, FAVOURITES),
        place("Saltbush Pharmacy", "pharmacy", "310", "King St", "Newtown", "NSW", "2042", -33.8981, 151.1782, FAVOURITES),
        place("Enmore Park pool", "pool", null, "Black St", "Marrickville", "NSW", "2204", -33.9031, 151.1712, FAVOURITES),
        place("Brightwater Deli", "deli", "52", "Station St", "Newtown", "NSW", "2042", -33.8995, 151.1797, FAVOURITES),
        place("Paper Moon Cinema", "cinema", "4", "Church St", "Newtown", "NSW", "2042", -33.8967, 151.1806, FAVOURITES),
        place("Petersham Bowling Club", "club", "77", "Brighton St", "Petersham", "NSW", "2049", -33.8955, 151.1553, FAVOURITES),
        place("Riverside Bike Co", "bicycle", "9", "Mary St", "Newtown", "NSW", "2042", -33.8946, 151.1834, FAVOURITES),

        // Work sites (5)
        place("Site 14", "construction", "61", "Australia St", "Camperdown", "NSW", "2050", -33.8957, 151.1817, WORK_SITES),
        place("Site 9", "construction", "18", "Bourke Rd", "Alexandria", "NSW", "2015", -33.9086, 151.1978, WORK_SITES),
        place("Site 21", "construction", "240", "Illawarra Rd", "Marrickville", "NSW", "2204", -33.9113, 151.1550, WORK_SITES),
        place("Site 3", "construction", "5", "Regent St", "Redfern", "NSW", "2016", -33.8925, 151.2018, WORK_SITES),
        place("Site 17", "construction", "1", "Coward St", "Mascot", "NSW", "2020", -33.9230, 151.1880, WORK_SITES),

        // Tassie trip · March (14, hidden on the map)
        place("Salamanca Place", "market", null, "Salamanca Pl", "Battery Point", "TAS", "7004", -42.8866, 147.3313, TASSIE,
            note = "Saturday market"),
        place("kunanyi / Mt Wellington summit", "viewpoint", null, "Pinnacle Rd", "Wellington Park", "TAS", "7054", -42.8964, 147.2357, TASSIE),
        place("Arthur Circus", "park", null, "Arthur Circus", "Battery Point", "TAS", "7004", -42.8899, 147.3335, TASSIE),
        place("Richmond Bridge", "attraction", null, "Wellington St", "Richmond", "TAS", "7025", -42.7351, 147.4389, TASSIE),
        place("Port Arthur Historic Site", "attraction", null, "Arthur Hwy", "Port Arthur", "TAS", "7182", -43.1458, 147.8512, TASSIE),
        place("Tessellated Pavement", "viewpoint", null, "Pirates Bay Dr", "Eaglehawk Neck", "TAS", "7179", -43.0059, 147.9334, TASSIE),
        place("Wineglass Bay lookout", "viewpoint", null, "Wineglass Bay Track", "Coles Bay", "TAS", "7215", -42.1520, 148.2935, TASSIE,
            note = "Go early, car park fills"),
        place("Bicheno Blowhole", "viewpoint", null, "Esplanade", "Bicheno", "TAS", "7215", -41.8774, 148.3049, TASSIE),
        place("Bay of Fires", "beach", null, "The Gardens Rd", "Binalong Bay", "TAS", "7216", -41.2490, 148.3089, TASSIE),
        place("Cataract Gorge", "park", null, "Basin Rd", "Launceston", "TAS", "7250", -41.4440, 147.1213, TASSIE),
        place("Dove Lake", "viewpoint", null, "Dove Lake Rd", "Cradle Mountain", "TAS", "7306", -41.6589, 145.9615, TASSIE),
        place("Russell Falls", "viewpoint", null, "Lake Dobson Rd", "National Park", "TAS", "7140", -42.6727, 146.7146, TASSIE),
        place("Lake St Clair", "viewpoint", null, "Lake St Clair Rd", "Derwent Bridge", "TAS", "7140", -42.1151, 146.1716, TASSIE),
        place("The Neck, Bruny Island", "viewpoint", null, "Bruny Island Main Rd", "South Bruny", "TAS", "7150", -43.2737, 147.3467, TASSIE),
    )

    private fun place(
        name: String?,
        category: String?,
        houseNumber: String?,
        street: String,
        locality: String,
        state: String,
        postcode: String,
        lat: Double,
        lng: Double,
        list: String? = null,
        note: String? = null,
        label: String? = null,
    ) = Place(
        point = LatLng(lat, lng),
        address = Address(houseNumber = houseNumber, street = street, locality = locality, state = state, postcode = postcode),
        name = name,
        category = category,
        source = PlaceSource.USER,
        id = UUID.nameUUIDFromBytes("${label ?: name}|$street|$locality".toByteArray()),
        label = label,
        note = note,
        lists = setOfNotNull(list),
    )
}
