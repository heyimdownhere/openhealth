// Which cached day pages need reading again. A refresh re-reads today in place and marks every
// other cached day stale; a stale day is read again the next time it's shown, and its old page
// stays on screen until the new one is in (no "Reading…" flash, no scroll jump). Pure, unit tested.
package app.openhealth.data

import java.time.LocalDate

class StaleDays {
    private val stale = HashSet<LocalDate>()

    /** After a refresh: every day in [cached] needs reading again. */
    fun markAll(cached: Collection<LocalDate>) { stale += cached }

    fun isStale(d: LocalDate): Boolean = d in stale

    /** [d] was just read. */
    fun read(d: LocalDate) { stale -= d }

    /** Read [d] when it isn't [cached] yet, or when it's stale. */
    fun needsRead(d: LocalDate, cached: Boolean): Boolean = !cached || d in stale
}
