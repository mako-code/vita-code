package dev.mako.vita.protocol

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The stretch of time the usage page is about. */
enum class UsageSpan(/** Null for all there is. */ val days: Int?) { Today(1), Week(7), Month(30), Quarter(90), All(null);

    /** Whether it goes back further than two months. */
    val far: Boolean get() = days == null || days > 30
}

/** One bar of the chart: an hour, a day, or a week where days would be too thin. */
data class UsageSlot(val keys: List<String>)

/** The bars of a stretch of time, and what it is compared with. */
data class UsageStretch(
    val span: UsageSpan, val zone: ZoneId, val slots: List<UsageSlot>, val from: Long,
    /** What stands before it, each hour or day with how much of it counts. Empty where nothing is compared. */
    val before: Map<String, Double>,
) {
    val hourly: Boolean get() = span == UsageSpan.Today
    val keys: Set<String> = slots.flatMapTo(HashSet()) { it.keys }

    companion object {
        /** More days than this stand together by week. */
        private const val MostDays = 62

        /** [first] is the first day anything is known of. */
        fun of(span: UsageSpan, now: Instant, zone: ZoneId, first: LocalDate?): UsageStretch {
            val time = now.atZone(zone)
            val today = time.toLocalDate()
            fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant()
            if (span == UsageSpan.Today) {
                val yesterday = today.minusDays(1)
                // As much of yesterday as has passed of today, by the clock on the wall.
                val same = yesterday.atTime(time.toLocalTime()).atZone(zone).toInstant()
                val before = hours(yesterday, zone).associate { it.toString() to (ChronoUnit.SECONDS.between(it, same) / 3600.0).coerceIn(0.0, 1.0) }.filterValues { it > 0 }
                return UsageStretch(span, zone, hours(today, zone).map { UsageSlot(listOf(it.toString())) }, start(today).toEpochMilli(), before)
            }
            val begin = span.days?.let { today.minusDays(it - 1L) } ?: minOf(first ?: today, today.minusDays(6))
            val days = generateSequence(begin) { it.plusDays(1) }.takeWhile { it <= today }.toList()
            if (span == UsageSpan.All) {
                val slots = if (days.size <= MostDays) days.map { UsageSlot(listOf(it.toString())) } else days.reversed().chunked(7).reversed().map { week -> UsageSlot(week.reversed().map { it.toString() }) }
                return UsageStretch(span, zone, slots, start(begin).toEpochMilli(), emptyMap())
            }
            // Nobody is compared with a time from which not everything is known.
            val earlier = days.map { it.minusDays(days.size.toLong()) }
            val known = first != null && first <= earlier.first().plusDays(days.size / 7L)
            val passed = (now.epochSecond - start(today).epochSecond).toDouble() / (start(today.plusDays(1)).epochSecond - start(today).epochSecond)
            return UsageStretch(
                span, zone, days.map { UsageSlot(listOf(it.toString())) }, start(begin).toEpochMilli(),
                if (known) earlier.associate { it.toString() to if (it == earlier.last()) passed else 1.0 } else emptyMap(),
            )
        }

        private fun hours(day: LocalDate, zone: ZoneId): List<Instant> {
            val end = day.plusDays(1).atStartOfDay(zone).toInstant()
            return generateSequence(day.atStartOfDay(zone).toInstant()) { it.plus(1, ChronoUnit.HOURS) }.takeWhile { it < end }.toList()
        }
    }
}

/** The first day something was used. */
val UsageBook.first: LocalDate? get() = entries.filter { it.spent.tokens > 0 }.minOfOrNull { it.bucket.day }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** What was used in the hours or days [stretch] is compared with. Null where there is nothing to compare. */
fun UsageBook.before(stretch: UsageStretch): SpentShare? {
    if (stretch.before.isEmpty()) return null
    var cost = 0.0
    var tokens = 0.0
    for (entry in entries) {
        val part = stretch.before[entry.slot] ?: continue
        cost += entry.spent.cost * part
        tokens += entry.spent.tokens * part
    }
    return SpentShare(cost, tokens)
}

data class SpentShare(val cost: Double, val tokens: Double)

/** How [now] stands to [before]: 0.32 is a third more. Null where before was as good as nothing. */
fun changeOf(now: Double, before: Double): Double? = if (before <= 0 || now / before > 100) null else now / before - 1

/** A turn with where it belongs. [threadId] is the thread the user sees, also for the work of its helpers. */
data class PlacedTurn(
    val environmentId: String, val threadId: String, val projectId: String?, val use: TurnUse, val worth: Double?, val helper: Boolean,
    /** How much of its time lies in the stretch of time that is asked about. */
    val inside: Double = 1.0, val began: Boolean = true,
)

/** The part of a turn that lies between two moments. What it used is taken as spread evenly over it. */
fun TurnUse.inside(from: Long, until: Long): Double {
    val end = endedAt ?: startedAt
    if (end <= startedAt) return if (startedAt in from..until) 1.0 else 0.0
    return ((minOf(end, until) - maxOf(startedAt, from)).toDouble() / (end - startedAt)).coerceIn(0.0, 1.0)
}

data class ThreadUse(val environmentId: String, val threadId: String, val projectId: String?, val spent: Spent, val turns: Int)

data class ProjectUse(val key: String, val spent: Spent, val threads: Int)

/** What the turns of a stretch of time say. Turns of helpers count as what they used and not as turns. */
data class TurnFacts(val turns: Int = 0, val threads: List<ThreadUse> = emptyList(), val average: Spent? = null, val longest: PlacedTurn? = null, val perModel: Map<String, Spent> = emptyMap()) {
    companion object {
        fun of(turns: List<PlacedTurn>): TurnFacts {
            val own = turns.filter { !it.helper && it.began }
            val measured = own.filter { it.use.tokens != null }
            fun List<PlacedTurn>.spent() = fold(Spent()) { sum, it -> sum + Spent((it.worth ?: 0.0) * it.inside, ((it.use.tokens?.total ?: 0) * it.inside).toLong()) }
            fun List<PlacedTurn>.each() = map { it.copy(inside = 1.0) }.spent().let { Spent(it.cost / size, it.tokens / size) }
            return TurnFacts(
                own.size,
                turns.groupBy { it.environmentId to it.threadId }.map { (at, all) -> ThreadUse(at.first, at.second, all.first().projectId, all.spent(), all.count { !it.helper && it.began }) },
                if (measured.isEmpty()) null else measured.each(), own.filter { it.use.lasted != null }.maxByOrNull { it.use.lasted!! },
                measured.filter { it.use.model != null && it.worth != null }.groupBy { it.use.model!! }.mapValues { (_, all) -> all.each() },
            )
        }
    }
}
