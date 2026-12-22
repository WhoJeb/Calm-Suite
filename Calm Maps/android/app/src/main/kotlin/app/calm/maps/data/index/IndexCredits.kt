package app.calm.maps.data.index

import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.osm.OsmIndexBuilder

/**
 * The credits the on-phone search index's sources require, for the app's credits (each index file also keeps its own
 * line in `meta`).
 *
 * - **G-NAF** (Geoscape Australia, via data.gov.au) is under the Open G-NAF End User Licence Agreement: CC BY 4.0's
 *   terms plus one restriction. G-NAF must not be used to generate an address, or a list of addresses, for sending mail
 *   unless each address has been checked against another source. Calm Maps only finds and shows addresses on the
 *   phone, never sends mail or exports address lists, so it stays inside that. Attribution, a link to the licence and
 *   noting changes are owed only when the data is shared; the app keeps the credit anyway.
 * - **OpenStreetMap** places are under the ODbL; the credit is the usual "© OpenStreetMap contributors".
 */
object IndexCredits {
    const val GNAF = GnafAddressesBuilder.CREDIT
    const val GNAF_LICENCE_URL =
        "https://data.gov.au/data/dataset/19432f89-dc3a-4ef3-b943-5326ef1dbecc/resource/09f74802-08b1-4214-a6ea-3591b2753d30/download/20160226-eula-open-g-naf.pdf"
    const val OSM = OsmIndexBuilder.CREDIT

    val all: List<String> = listOf(GNAF, OSM)
}
