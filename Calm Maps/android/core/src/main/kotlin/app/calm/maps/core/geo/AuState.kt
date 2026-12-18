package app.calm.maps.core.geo

/**
 * An Australian state or territory: each publishes its own camera lists, has its own school-zone rules and
 * its own time zone. The enum name is the short code addresses use (`NSW`, `VIC`).
 */
enum class AuState(val fullName: String, val zoneId: String) {
    NSW("New South Wales", "Australia/Sydney"),
    VIC("Victoria", "Australia/Melbourne"),
    QLD("Queensland", "Australia/Brisbane"),
    SA("South Australia", "Australia/Adelaide"),
    WA("Western Australia", "Australia/Perth"),
    TAS("Tasmania", "Australia/Hobart"),
    ACT("Australian Capital Territory", "Australia/Sydney"),
    NT("Northern Territory", "Australia/Darwin"),
    ;

    val code: String get() = name

    companion object {
        /** The state for a short code in any case (`vic`, `NSW`), or null for anything else. */
        fun fromCode(code: String?): AuState? {
            val upper = code?.trim()?.uppercase() ?: return null
            return entries.firstOrNull { it.name == upper }
        }
    }
}
