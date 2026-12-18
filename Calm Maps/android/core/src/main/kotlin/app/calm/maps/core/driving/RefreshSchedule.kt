package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.Duration
import java.time.Instant

/**
 * How often each state's camera list is fetched (ADR 0008 point 2). The daily background job asks
 * [isCameraListDue] per state and fetches only what is due.
 *
 * - SA, WA: weekly, as each new week's list comes out.
 * - VIC, TAS: monthly (30 days).
 * - QLD: quarterly (91 days).
 * - NSW, ACT: publish changes irregularly, so checked weekly; the app compares last-modified/ETag and
 *   downloads only on a change.
 * - NT: no mobile data and a rarely changing fixed list; checked quarterly.
 */
fun cameraListRefreshInterval(state: AuState): Duration = when (state) {
    AuState.SA, AuState.WA, AuState.NSW, AuState.ACT -> Duration.ofDays(7)
    AuState.VIC, AuState.TAS -> Duration.ofDays(30)
    AuState.QLD, AuState.NT -> Duration.ofDays(91)
}

/** Whether [state]'s list should be fetched (or, for NSW and ACT, checked for changes) now. */
fun isCameraListDue(state: AuState, lastFetched: Instant?, now: Instant): Boolean {
    if (lastFetched == null) return true
    return !now.isBefore(lastFetched + cameraListRefreshInterval(state))
}
