// Heart rate variability (RMSSD, from a watch via Health Connect): daily averages and how the
// latest day compares with your own usual. Pure and unit tested. A trend, not a diagnosis.
package app.openhealth.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class HrvPoint(val at: Instant, val ms: Double)
data class HrvDay(val date: LocalDate, val ms: Double)

/** Daily averages over the last 30 days, oldest first, and the app that wrote the newest reading. */
data class Hrv(val days: List<HrvDay>, val pkg: String) {
    val source: String get() = sourceName(pkg)
    val latest: HrvDay get() = days.last()
    /** Your usual: the average of the days before the latest one, once there are at least 3. */
    val usual: Double? get() = days.dropLast(1).takeIf { it.size >= 3 }?.map { it.ms }?.average()
}

fun dailyHrv(points: List<HrvPoint>, zone: ZoneId): List<HrvDay> =
    points.groupBy { it.at.atZone(zone).toLocalDate() }
        .map { (d, l) -> HrvDay(d, l.map { it.ms }.average()) }
        .sortedBy { it.date }

enum class HrvLevel { BELOW, USUAL, ABOVE }

/** Within 10% of your usual counts as usual. */
fun hrvLevel(latest: Double, usual: Double): HrvLevel = when {
    latest > usual * 1.1 -> HrvLevel.ABOVE
    latest < usual * 0.9 -> HrvLevel.BELOW
    else -> HrvLevel.USUAL
}

fun hrvText(level: HrvLevel): String = when (level) {
    HrvLevel.ABOVE -> "Above your usual: often a sign you're well rested."
    HrvLevel.USUAL -> "About your usual."
    HrvLevel.BELOW -> "Below your usual: stress, a short night, illness, alcohol or a hard workout can all do this."
}
