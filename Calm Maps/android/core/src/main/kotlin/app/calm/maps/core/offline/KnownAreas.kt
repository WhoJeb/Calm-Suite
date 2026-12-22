package app.calm.maps.core.offline

/**
 * A city or region the app knows the shape of, for "Suggested" on the Offline maps screen: its name, a line about it,
 * the box to download and the map's size to zoom 15.
 */
data class KnownArea(val name: String, val detail: String, val area: Bbox, val estimateMb: Int)

/**
 * Australia's capitals and larger regional cities, kept on the phone so the place the user is in can be named and
 * sized with no lookup. Boxes take in the built-up area and its near suburbs. Sizes were planned against the
 * 20260811 Protomaps build on 2026-12-19 (`RealExtractCheck.estimatesTheKnownAreas`); a newer build moves them a little.
 * Somewhere not listed here is named with Photon instead (`CityLookup.at`).
 */
object KnownAreas {
    private fun area(name: String, detail: String, west: Double, south: Double, east: Double, north: Double, mb: Int) =
        KnownArea(name, detail, Bbox(west, south, east, north), mb)

    val AUSTRALIA: List<KnownArea> = listOf(
        // Capitals.
        area("Melbourne", "Metro area, Victoria", 144.50, -38.20, 145.50, -37.50, 98),
        area("Sydney", "Metro area, New South Wales", 150.50, -34.20, 151.35, -33.55, 61),
        area("Brisbane", "Metro area, Queensland", 152.70, -27.75, 153.25, -27.10, 43),
        area("Perth", "Metro area, Western Australia", 115.65, -32.60, 116.10, -31.60, 37),
        area("Adelaide", "Metro area, South Australia", 138.45, -35.20, 138.80, -34.65, 24),
        area("Hobart", "City and suburbs, Tasmania", 147.10, -43.05, 147.50, -42.70, 11),
        area("Canberra", "City and Queanbeyan, ACT", 148.95, -35.50, 149.30, -35.15, 17),
        area("Darwin", "City and Palmerston, Northern Territory", 130.80, -12.60, 131.10, -12.30, 4),
        // Victoria.
        area("Geelong", "City and Bellarine, Victoria", 144.20, -38.35, 144.70, -38.00, 15),
        area("Ballarat", "City, Victoria", 143.70, -37.70, 143.95, -37.45, 6),
        area("Bendigo", "City, Victoria", 144.15, -36.90, 144.40, -36.65, 5),
        area("Shepparton", "City and Mooroopna, Victoria", 145.30, -36.45, 145.50, -36.30, 2),
        area("Mildura", "City, Victoria", 142.05, -34.30, 142.25, -34.12, 3),
        area("Warrnambool", "City, Victoria", 142.40, -38.45, 142.55, -38.33, 1),
        area("Latrobe Valley", "Traralgon, Morwell and Moe, Victoria", 146.20, -38.30, 146.65, -38.12, 4),
        // New South Wales.
        area("Newcastle", "City and Lake Macquarie, New South Wales", 151.55, -33.10, 151.85, -32.75, 9),
        area("Central Coast", "Gosford and Wyong, New South Wales", 151.20, -33.55, 151.60, -33.15, 9),
        area("Wollongong", "City and Illawarra, New South Wales", 150.75, -34.60, 151.00, -34.25, 5),
        area("Albury–Wodonga", "Both sides of the Murray", 146.80, -36.20, 147.05, -35.98, 4),
        area("Wagga Wagga", "City, New South Wales", 147.25, -35.20, 147.50, -35.02, 3),
        area("Coffs Harbour", "City, New South Wales", 153.00, -30.40, 153.20, -30.18, 2),
        area("Port Macquarie", "Town, New South Wales", 152.80, -31.55, 152.95, -31.38, 2),
        area("Tamworth", "City, New South Wales", 150.85, -31.20, 151.05, -31.02, 1),
        area("Orange", "City, New South Wales", 149.00, -33.35, 149.20, -33.20, 2),
        area("Dubbo", "City, New South Wales", 148.55, -32.32, 148.70, -32.18, 1),
        // Queensland.
        area("Gold Coast", "City and Tweed Heads", 153.15, -28.25, 153.55, -27.75, 12),
        area("Sunshine Coast", "Caloundra to Noosa, Queensland", 152.90, -26.90, 153.20, -26.35, 8),
        area("Toowoomba", "City, Queensland", 151.85, -27.65, 152.05, -27.45, 3),
        area("Townsville", "City, Queensland", 146.65, -19.40, 146.95, -19.15, 4),
        area("Cairns", "City and northern beaches, Queensland", 145.65, -17.05, 145.85, -16.75, 5),
        area("Mackay", "City, Queensland", 149.05, -21.25, 149.25, -21.05, 2),
        area("Rockhampton", "City, Queensland", 150.40, -23.45, 150.60, -23.30, 2),
        area("Bundaberg", "City, Queensland", 152.25, -24.95, 152.45, -24.80, 2),
        area("Hervey Bay", "City, Queensland", 152.75, -25.35, 152.95, -25.22, 1),
        // South Australia.
        area("Mount Gambier", "City, South Australia", 140.70, -37.90, 140.85, -37.75, 1),
        // Western Australia.
        area("Bunbury", "City, Western Australia", 115.55, -33.42, 115.75, -33.25, 2),
        area("Geraldton", "City, Western Australia", 114.55, -28.85, 114.70, -28.70, 1),
        area("Kalgoorlie", "Kalgoorlie–Boulder, Western Australia", 121.40, -30.82, 121.55, -30.70, 1),
        area("Albany", "Town, Western Australia", 117.80, -35.10, 118.00, -34.95, 1),
        // Tasmania.
        area("Launceston", "City and Tamar, Tasmania", 147.05, -41.55, 147.25, -41.35, 4),
        area("Devonport", "City, Tasmania", 146.30, -41.22, 146.42, -41.14, 1),
        // Northern Territory.
        area("Alice Springs", "Town, Northern Territory", 133.80, -23.78, 133.95, -23.65, 1),
    )
}
