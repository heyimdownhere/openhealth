// Notices when an app that had been sharing a kind of data regularly stops. "Regularly" is that
// app's own rhythm for that kind: a daily heart rate is missed after two empty days, a weekly
// weigh-in only after weeks. Pure, unit tested.
package app.openhealth.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How far back to look for a rhythm. */
const val RHYTHM_DAYS = 60

/** Kinds watched, named as in What's in Health Connect. [byYou]: only there when you do something. */
enum class Kind(val label: String, val inText: String, val byYou: Boolean) {
    STEPS("Steps", "steps", false),
    HEART("Heart rate", "heart rate", false),
    SLEEP("Sleep", "sleep", false),
    SPO2("Blood oxygen", "blood oxygen", false),
    WORKOUTS("Workouts", "workouts", true),
    WEIGHT("Weight", "weight", true),
}

/** The days on which one app ([source], its friendly name) saved one kind of data. */
data class SourceDays(val kind: Kind, val source: String, val days: Set<LocalDate>)

/** [source] saved [kind] about every [everyDays] days until [last], and nothing since. */
data class Stopped(val kind: Kind, val source: String, val last: LocalDate, val everyDays: Int, val byYou: Boolean) {
    /** Identifies this stop: if data comes back and stops again, [last] differs and it's a new one. */
    val key: String get() = "$last|${kind.name}|$source"
}

/** Too few days, or too short a stretch, say nothing about a rhythm. */
private const val MIN_DAYS = 5
private const val MIN_STRETCH = 10L

/**
 * Whether [d] stopped, as of [today] (which isn't over, so it can't be missed yet). It has to be
 * quiet for clearly longer than its longest pause so far. Data that depends on you ([byYou]) gets
 * at least two weeks and three times the longest pause: a rest week, or a skipped weigh-in, isn't a fault.
 */
fun stopped(d: SourceDays, today: LocalDate, byYou: Boolean = d.kind.byYou): Stopped? {
    val days = d.days.filter { !it.isAfter(today) }.sorted()
    if (days.size < MIN_DAYS || ChronoUnit.DAYS.between(days.first(), days.last()) < MIN_STRETCH) return null
    val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.sorted()
    val longest = gaps.last()
    val usual = gaps[gaps.size / 2]
    val limit = if (byYou) maxOf(14, longest * 3) else longest + maxOf(2, usual)
    val quiet = ChronoUnit.DAYS.between(days.last(), today)
    return if (quiet >= limit) Stopped(d.kind, d.source, days.last(), usual.toInt(), byYou) else null
}

/** Every stop in [all]. An app whose steps come only with its workouts (OpenPad) counts as "when you do something". */
fun findStopped(all: List<SourceDays>, today: LocalDate): List<Stopped> = all.mapNotNull { d ->
    val workouts = all.firstOrNull { it.kind == Kind.WORKOUTS && it.source == d.source }?.days.orEmpty()
    val withWorkouts = d.kind != Kind.WORKOUTS && d.days.isNotEmpty() && d.days.count { it in workouts } >= d.days.size * 0.9
    stopped(d, today, d.kind.byYou || withWorkouts)
}

/** Kinds whose card is hidden aren't warned about: hiding it says you don't follow them. */
fun Kind.shownWith(hidden: Set<Card>): Boolean = when (this) {
    Kind.STEPS -> true
    Kind.HEART, Kind.SPO2 -> Card.HEART !in hidden
    Kind.SLEEP -> Card.SLEEP !in hidden
    Kind.WORKOUTS -> Card.WORKOUTS !in hidden
    Kind.WEIGHT -> Card.WEIGHT !in hidden
}

/** One card per app, the longest silent first; [dismissed] stops are left out. */
fun toWarn(all: List<Stopped>, dismissed: Set<String>): List<Pair<String, List<Stopped>>> =
    all.filter { it.key !in dismissed }.groupBy { it.source }
        .map { (s, l) -> s to l.sortedWith(compareBy({ it.last }, { it.kind })) }.sortedBy { it.second.first().last }

/** Dismissals to keep: ones too old to come up again are dropped. */
fun keepDismissed(keys: Set<String>, today: LocalDate): Set<String> = keys.filter { k ->
    runCatching { LocalDate.parse(k.substringBefore('|')) }.getOrNull()?.isAfter(today.minusDays(RHYTHM_DAYS + 30L)) == true
}.toSet()

/** "steps", "steps and sleep", "steps, heart rate and sleep". */
fun joinWords(l: List<String>): String = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " and " + l.last()

/** "every day", "about every 7 days". */
fun rhythmText(everyDays: Int): String = if (everyDays <= 1) "nearly every day" else "about every $everyDays days"
