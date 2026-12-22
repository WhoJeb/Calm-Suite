package app.calm.maps.core.geo

/** Where a home state came from, strongest first. */
enum class HomeStateSource { CHOSEN, HOME_PLACE, PHONE, DOWNLOADS }

/** The home state and where it came from ("Home is in Victoria", "the phone was in South Australia"). */
data class HomeState(val state: AuState, val source: HomeStateSource)

/**
 * Works out the home state (ADR 0005 amendment 2026-12-20 (2)). Nothing is assumed: with nothing to go on, there is
 * none. The order:
 *
 * 1. the user's own choice;
 * 2. Home's saved place, if it is in Australia (Home moving to another state moves it);
 * 3. the last state worked out ([stored]), so it holds from one launch to the next, unless a stronger source than the
 *    one it came from is known now (a phone fix beats downloads);
 * 4. where the phone is: only the first fix counts, since once it is stored a later fix elsewhere is a trip;
 * 5. the state most downloads are in, the oldest download breaking a tie.
 */
object HomeStateRule {
    /**
     * @param chosen the state the user picked, or null for "work it out".
     * @param homePlace the state Home's saved place is in, or null (no Home, or Home abroad).
     * @param phone the state of a fix the app already has, or null (no fix, or abroad).
     * @param downloads the state each city download's centre is in, oldest download first.
     * @param stored the last result, kept on the phone.
     */
    fun decide(
        chosen: AuState?,
        homePlace: AuState?,
        phone: AuState?,
        downloads: List<AuState>,
        stored: HomeState?,
    ): HomeState? {
        if (chosen != null) return HomeState(chosen, HomeStateSource.CHOSEN)
        if (homePlace != null) return HomeState(homePlace, HomeStateSource.HOME_PLACE)
        // A choice the user has since taken back doesn't stick.
        val kept = stored?.takeIf { it.source != HomeStateSource.CHOSEN }
        val fresh = phone?.let { HomeState(it, HomeStateSource.PHONE) }
            ?: mostDownloaded(downloads)?.let { HomeState(it, HomeStateSource.DOWNLOADS) }
        return when {
            kept == null -> fresh
            fresh != null && fresh.source.ordinal < kept.source.ordinal -> fresh
            else -> kept
        }
    }

    private fun mostDownloaded(downloads: List<AuState>): AuState? {
        val counts = downloads.groupingBy { it }.eachCount()
        val most = counts.values.maxOrNull() ?: return null
        return downloads.first { counts.getValue(it) == most }
    }
}
