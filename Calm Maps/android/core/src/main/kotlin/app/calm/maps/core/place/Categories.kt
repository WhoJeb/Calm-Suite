package app.calm.maps.core.place

/**
 * One Calm category: its key (what [Place.category] holds), the name shown on result lines, its top-level
 * group (places only merge within a group, ADR 0006 decision 2) and the plain words that search for it.
 */
data class Category(val key: String, val displayName: String, val group: String, val words: List<String>)

/** The shared list every source's categories map to (ADR 0006 decision 1). */
object Categories {
    private const val TRANSPORT = "transport"
    private const val SHOP = "shop"
    private const val EAT_DRINK = "eat_drink"
    private const val HEALTH = "health"
    private const val STAY = "stay"
    private const val LEISURE = "leisure"
    private const val WASTE = "waste"
    private const val AMENITY = "amenity"
    private const val MONEY = "money"

    val all: List<Category> = listOf(
        Category("fuel", "Petrol station", TRANSPORT, listOf("petrol", "petrol station", "fuel", "service station", "gas station")),
        Category("charging_station", "EV charging", TRANSPORT, listOf("ev charging", "ev charger", "charging station")),
        Category("parking", "Parking", TRANSPORT, listOf("parking", "car park")),
        Category("supermarket", "Supermarket", SHOP, listOf("supermarket", "grocery", "groceries")),
        Category("liquor", "Bottle shop", SHOP, listOf("liquor", "liquor store", "bottle shop")),
        Category("convenience", "Convenience store", SHOP, listOf("convenience store", "corner shop")),
        Category("deli", "Deli", SHOP, emptyList()),
        Category("newsagent", "Newsagent", SHOP, emptyList()),
        Category("charity_shop", "Op shop", SHOP, listOf("charity shop", "thrift store", "opportunity shop")),
        Category("hardware", "Hardware store", SHOP, listOf("hardware", "hardware store")),
        Category("bakery", "Bakery", SHOP, listOf("bakery", "bakers")),
        // In Australia a "hotel" is usually a pub, so they share a group and can merge.
        Category("pub", "Pub", EAT_DRINK, emptyList()),
        Category("hotel", "Hotel", EAT_DRINK, emptyList()),
        Category("bar", "Bar", EAT_DRINK, listOf("bar")),
        Category("cafe", "Cafe", EAT_DRINK, listOf("cafe", "coffee", "coffee shop")),
        Category("restaurant", "Restaurant", EAT_DRINK, listOf("restaurant")),
        Category("fast_food", "Fast food", EAT_DRINK, listOf("fast food", "takeaway")),
        Category("pharmacy", "Pharmacy", HEALTH, listOf("pharmacy")),
        Category("doctors", "Doctor", HEALTH, listOf("doctor", "doctors", "medical center")),
        Category("hospital", "Hospital", HEALTH, listOf("hospital")),
        Category("dentist", "Dentist", HEALTH, listOf("dentist")),
        Category("motel", "Motel", STAY, listOf("motel", "accommodation")),
        Category("club", "Club", LEISURE, listOf("club")),
        Category("waste_transfer", "Waste transfer station", WASTE, listOf("waste transfer station", "rubbish dump", "dump")),
        Category("recycling", "Recycling centre", WASTE, listOf("recycling", "recycling centre")),
        Category("toilets", "Toilets", AMENITY, listOf("public toilet", "public toilets")),
        Category("atm", "ATM", MONEY, listOf("atm", "cash machine")),
        Category("bank", "Bank", MONEY, listOf("bank")),
    )

    private val byKey = all.associateBy { it.key }

    operator fun get(key: String): Category? = byKey[key]

    fun displayName(key: String): String? = byKey[key]?.displayName

    /** True when two categories may be the same place: both in one top-level group, or either unknown. */
    fun sameGroup(a: String?, b: String?): Boolean {
        if (a == null || b == null) return true
        val ga = byKey[a]?.group ?: a
        val gb = byKey[b]?.group ?: b
        return ga == gb
    }
}
