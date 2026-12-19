package app.calm.maps.core.driving

import java.time.LocalDate

/**
 * How far back the hotspot layer looks for mobile cameras that were actually used (Driving data, "Hotspots: cameras
 * used in the last …"). Counted back from the newest day in the usage data, not from today: SA publishes fines
 * monthly, weeks after the month ends, so "the last 5 days" from today would always be empty.
 *
 * @property chip the setting's short label, "12 mo".
 * @property words the same in a sentence, "12 months".
 * @property mediumFrom how many days used makes a site's shading the middle step ([HotspotShade.MEDIUM]).
 * @property strongFrom how many days used makes it the strongest ([HotspotShade.STRONG]).
 *
 * The steps were set from SA's real data to November 2026: about the busiest third of used sites are medium or
 * stronger and the busiest tenth strong (for 12 months and longer, strong is about once a month on average). Short
 * windows have few days to count, so they step at 2 and 3 days.
 */
enum class HotspotWindow(
    val chip: String,
    val words: String,
    private val days: Long = 0,
    private val months: Long = 0,
    val mediumFrom: Int,
    val strongFrom: Int,
) {
    DAYS_5("5 d", "5 days", days = 5, mediumFrom = 2, strongFrom = 3),
    WEEKS_2("2 wk", "2 weeks", days = 14, mediumFrom = 2, strongFrom = 3),
    MONTHS_1("1 mo", "month", months = 1, mediumFrom = 2, strongFrom = 3),
    MONTHS_3("3 mo", "3 months", months = 3, mediumFrom = 2, strongFrom = 5),
    MONTHS_6("6 mo", "6 months", months = 6, mediumFrom = 3, strongFrom = 8),
    MONTHS_12("12 mo", "12 months", months = 12, mediumFrom = 5, strongFrom = 12),
    MONTHS_18("18 mo", "18 months", months = 18, mediumFrom = 7, strongFrom = 18),
    MONTHS_24("24 mo", "24 months", months = 24, mediumFrom = 8, strongFrom = 24),
    ;

    /** The window's first day, when it ends on [lastDay] (both included). */
    fun firstDay(lastDay: LocalDate): LocalDate =
        if (days > 0) lastDay.minusDays(days - 1) else lastDay.minusMonths(months).plusDays(1)

    companion object {
        val DEFAULT = MONTHS_12

        /** The longest window: the phone keeps enough usage data for it. */
        val LONGEST = MONTHS_24

        fun fromName(name: String?): HotspotWindow? = entries.firstOrNull { it.name == name }
    }
}

/** How a mobile camera site is drawn on the hotspot layer. */
enum class HotspotShade {
    /** From a list of approved sites with no usage data (VIC, NSW, QLD): drawn only at street-level zoom. */
    APPROVED_ONLY,

    /** Not used in the window, shown only by "Show all approved sites": faint, and never alerts. */
    UNUSED,
    LIGHT,
    MEDIUM,
    STRONG,
}

/**
 * How often a mobile camera site was used in the hotspot window ([Alert.hotspot]).
 *
 * @property days distinct days a camera was used there; 0 only when "Show all approved sites" brings back an unused site.
 */
data class HotspotUse(val days: Int, val shade: HotspotShade)

/** The shading for a site used on [usedDays] days in [window]; null days means a list with no usage data. */
fun hotspotShade(usedDays: Int?, window: HotspotWindow): HotspotShade = when {
    usedDays == null -> HotspotShade.APPROVED_ONLY
    usedDays <= 0 -> HotspotShade.UNUSED
    usedDays >= window.strongFrom -> HotspotShade.STRONG
    usedDays >= window.mediumFrom -> HotspotShade.MEDIUM
    else -> HotspotShade.LIGHT
}

/**
 * On how many distinct days each site was used in [window], counted back from [MobileCameraUsage.latestDay]; sites not
 * used are left out. [codesBySite] gives each site's location codes (a street usually has one per direction).
 */
fun usedDaysBySite(usage: MobileCameraUsage, codesBySite: Map<String, List<String>>, window: HotspotWindow): Map<String, Int> {
    val last = usage.latestDay ?: return emptyMap()
    val first = window.firstDay(last)
    return codesBySite.mapValues { (_, codes) -> usage.daysUsed(codes, first, last) }.filterValues { it > 0 }
}

/**
 * Mobile camera sites from states with usage data ([usedDays], days used per site id in [window], by source) kept only
 * where cameras were used in the window, each carrying [Alert.hotspot]. With [showAllApproved], unused sites stay at 0 days
 * (drawn faint, never alerting). A matched stretch (`<site>#2`) goes by its site. Other Alerts, and other states' mobile
 * sites, are returned as they are.
 */
fun withCameraUsage(
    alerts: List<Alert>,
    usedDays: Map<AlertSource, Map<String, Int>>,
    window: HotspotWindow,
    showAllApproved: Boolean,
): List<Alert> =
    alerts.mapNotNull { alert ->
        val bySite = usedDays[alert.source]
        if (bySite == null || alert.type !in MOBILE_CAMERA_TYPES) return@mapNotNull alert
        val days = bySite[SiteMatches.siteIdOf(alert.id)] ?: 0
        if (days == 0 && !showAllApproved) null else alert.copy(hotspot = HotspotUse(days, hotspotShade(days, window)))
    }
