// Own phone step counting (opt-in, off by default): turns readings of the phone's step
// counter into step spans to save in Health Connect. Pure, unit tested.
//
// Android's step counter (TYPE_STEP_COUNTER) is a running total since the phone started:
// it goes back to 0 after every restart. Each reading is compared with the last one;
// the difference is the steps taken in between.
package app.openhealth.data

import java.time.Instant
import java.time.ZoneId

/** The last reading: the phone's boot number (-1 if unknown), the counter, and when (epoch ms). */
data class CounterState(val boot: Int, val counter: Long, val at: Long)

/** [steps] taken between [from] and [to] (epoch ms). */
data class StepSpan(val from: Long, val to: Long, val steps: Long)

/** What a reading gives: a span to save (or none), and the state to keep once it's saved. */
data class Tick(val span: StepSpan?, val next: CounterState)

/** Faster than anyone walks or runs for long: more than this is a sensor glitch, not steps. */
const val MAX_STEPS_PER_MINUTE = 300

/** Why the last reading didn't go through (shown in Settings); null when it did. */
enum class PhoneStepsProblem { MOTION, SAVE }

/** How often the phone is asked for a reading. */
const val PHONE_STEPS_EVERY_MS = 15 * 60_000L

/**
 * Compare a new reading with [last].
 * - No last reading (just turned on): this one is the starting point, nothing to save.
 * - Same boot: the steps are the difference.
 * - The phone restarted (new boot number, or the counter went down): the counter started
 *   again from 0, so all of it is new, counted from the restart ([bootAt]).
 *   Steps between the last reading and the restart are lost (at most one interval).
 * - The clock went back, or an impossible jump: start again from this reading, save nothing.
 */
fun countSteps(last: CounterState?, boot: Int, counter: Long, now: Long, bootAt: Long): Tick {
    val next = CounterState(boot, counter, now)
    if (last == null || counter < 0 || now <= last.at) return Tick(null, next)
    val restarted = (boot != -1 && last.boot != -1 && boot != last.boot) || counter < last.counter
    val steps = if (restarted) counter else counter - last.counter
    val from = (if (restarted) maxOf(last.at, bootAt) else last.at).coerceAtMost(now - 1000)
    if (steps <= 0) return Tick(null, next)
    val minutes = (now - from + 59_999) / 60_000
    if (steps > MAX_STEPS_PER_MINUTE * minutes) return Tick(null, next)
    return Tick(StepSpan(from, now, steps), next)
}

/**
 * Split a span at local midnights, sharing the steps by time, so each day gets its own
 * part even when the phone slept through the evening. The parts add up to the whole.
 */
fun splitAtMidnight(span: StepSpan, zone: ZoneId): List<StepSpan> {
    val midnights = generateSequence(Instant.ofEpochMilli(span.from).atZone(zone).toLocalDate().plusDays(1)) { it.plusDays(1) }
        .map { it.atStartOfDay(zone).toInstant().toEpochMilli() }.takeWhile { it < span.to }.toList()
    val total = (span.to - span.from).toDouble()
    var given = 0L
    return (listOf(span.from) + midnights + span.to).zipWithNext { a, b ->
        val soFar = if (b == span.to) span.steps else Math.round(span.steps * ((b - span.from) / total))
        StepSpan(a, b, soFar - given).also { given = soFar }
    }.filter { it.steps > 0 }
}
