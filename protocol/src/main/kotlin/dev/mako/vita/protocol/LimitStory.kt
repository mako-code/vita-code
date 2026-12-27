package dev.mako.vita.protocol

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** What a provider said about a limit at one time, kept by the phone. */
data class LimitReading(val at: Long, val usedPercent: Double, val resetsAt: Long)

/** Tokens an agent used in a stretch of time, as the server counted them. */
data class TokenSlot(val from: Long, val to: Long, val tokens: Long)

/** What was left at one time, from 0 to 1. [sure] is false for what was worked out between two known values. */
data class LimitPoint(val at: Long, val left: Double, val sure: Boolean)

/**
 * One limit from its last reset to its next: the line so far and where it may end.
 *
 * Known are the opening of the window, when all of it was left, every [LimitReading] of the phone, and what the
 * provider says now. No provider tells more. Between two of them the server's token counts say when the drop
 * happened, since tokens are what limits are made of. Without counts the drop is spread evenly.
 */
class LimitStory internal constructor(
    val from: Long, val until: Long, val points: List<LimitPoint>, val forecast: LimitForecast?,
    /** What even use leaves at the beginning and at the end. With one account that is all and nothing. */
    val even: Pair<Double, Double>,
) {
    /** When the last value was read. The line ends there. */
    val at: Long get() = points.last().at
    val left: Double get() = points.last().left

    /** What was left at [time]. Null before the first and after the last value. */
    fun leftAt(time: Long): LimitPoint? {
        if (time < points.first().at || time > at) return null
        val next = points.indexOfFirst { it.at >= time }
        val after = points[next]
        if (after.at == time || next == 0) return after
        val before = points[next - 1]
        val share = (time - before.at).toDouble() / (after.at - before.at)
        return LimitPoint(time, before.left + (after.left - before.left) * share, sure = false)
    }

    companion object {
        /** Null when nobody knows when the limit opened or resets, since then there is nothing to draw a line in. */
        fun of(window: LimitPoolWindow, now: Long, readings: (LimitMember) -> List<LimitReading> = { emptyList() }, tokens: List<TokenSlot> = emptyList()): LimitStory? {
            val lines = window.members.map { member -> Line.of(member, now, readings(member), tokens) ?: return null }
            // Accounts of one agent reset at different times. The line begins when all of them are open and ends with the first reset.
            val from = lines.maxOfOrNull { it.from } ?: return null
            val until = lines.minOf { it.until }
            val at = lines.minOf { it.points.last().at }
            if (from >= at || at >= until) return null
            val times = (lines.flatMap { line -> line.points.map { it.at } } + from + at).filter { it in from..at }.toSortedSet()
            val points = times.map { time ->
                val parts = lines.map { it.leftAt(time) }
                LimitPoint(time, lines.indices.sumOf { parts[it].left * lines[it].share }.coerceIn(0.0, 1.0), parts.all { it.sure })
            }
            fun even(time: Long) = lines.sumOf { it.share * (it.until - time) / (it.until - it.from) }.coerceIn(0.0, 1.0)
            return LimitStory(from, until, points, LimitForecast.of(lines, at, until, points.last().left), even(from) to even(until))
        }
    }

    /** The story of one account. */
    internal class Line(val from: Long, val until: Long, val share: Double, val points: List<LimitPoint>, /** How much went in how long, each measured by itself. */ val pieces: List<Piece>) {
        fun leftAt(time: Long): LimitPoint {
            val next = points.indexOfFirst { it.at >= time }
            if (next < 0) return points.last()
            val after = points[next]
            if (after.at == time || next == 0) return after
            val before = points[next - 1]
            return LimitPoint(time, before.left + (after.left - before.left) * (time - before.at) / (after.at - before.at), sure = false)
        }

        companion object {
            fun of(member: LimitMember, now: Long, readings: List<LimitReading>, tokens: List<TokenSlot>): Line? {
                val window = member.window
                val until = window.resetMillis ?: return null
                val from = window.opened(until) ?: return null
                val read = member.account.limits.checkedMillis.takeIf { it in from..now } ?: now
                if (read <= from || until <= now) return null
                // A provider may name a reset a few minutes apart each time. Another window is much farther away.
                val near = (until - from) / 20
                val known = listOf(LimitPoint(from, 1.0, true)) +
                    readings.filter { abs(it.resetsAt - until) <= near && it.at > from && it.at < read }.sortedBy { it.at }.distinctBy { it.at }.map { LimitPoint(it.at, left(it.usedPercent), true) } +
                    LimitPoint(read, left(window.usedPercent), true)
                val points = arrayListOf(known.first())
                val pieces = ArrayList<Piece>()
                for ((before, after) in known.zipWithNext()) {
                    val drop = before.left - after.left
                    val slots = tokens.filter { it.to > before.at && it.from < after.at && it.to > it.from }.sortedBy { it.from }.map { slot ->
                        val start = maxOf(slot.from, before.at)
                        val end = minOf(slot.to, after.at)
                        Triple(start, end, slot.tokens.toDouble() * (end - start) / (slot.to - slot.from))
                    }
                    val sum = slots.sumOf { it.third }
                    if (drop > 0 && sum > 0) {
                        var gone = 0.0
                        var last = before.at
                        for ((start, end, amount) in slots) {
                            if (start > last) { pieces += Piece(start - last, 0.0); if (start < after.at) points += LimitPoint(start, before.left - drop * gone / sum, false) }
                            gone += amount
                            pieces += Piece(end - start, drop * amount / sum)
                            if (end < after.at) points += LimitPoint(end, before.left - drop * gone / sum, false)
                            last = end
                        }
                        if (last < after.at) pieces += Piece(after.at - last, 0.0)
                    } else pieces += Piece(after.at - before.at, drop.coerceAtLeast(0.0))
                    points += after
                }
                return Line(from, until, member.share, points.distinctBy { it.at }, pieces)
            }

            private fun left(usedPercent: Double) = (1 - usedPercent / 100).coerceIn(0.0, 1.0)
        }
    }

    internal class Piece(val lasted: Long, val used: Double)
}

/** When the window opened: its length before its reset. A month is as long as that month was. */
private fun LimitWindow.opened(resets: Long): Long? = when {
    (windowDurationMins ?: 0) > 0 -> resets - windowDurationMins!! * 60_000
    kind == "weekly" -> resets - 7 * 86_400_000L
    kind == "monthly" -> Instant.ofEpochMilli(resets).atOffset(ZoneOffset.UTC).minusMonths(1).toInstant().toEpochMilli()
    kind == "session" -> resets - 5 * 3_600_000L
    else -> null
}

/**
 * Where a limit may stand when it resets, if the user goes on as in this window.
 *
 * The pace is what was used divided by the time that took. It is not weighted towards today, because a week has
 * its own rhythm. How far off it may be comes from how unevenly it was used: with a rate r and pieces of time tᵢ
 * in which dᵢ went, the unevenness is s² = (Σ(dᵢ − r·tᵢ)²/tᵢ + 2·r²·τ) / (n − 1 + 2). The second term is an
 * assumption that counts as two pieces: before anything is known, use comes in bursts of τ, a fourteenth of the
 * window. It fades as real pieces come in, so little data gives a wide fan. Pieces are joined to at least τ, or
 * nights and lunch breaks would pass for independent evidence.
 *
 * Over the time T that remains the variance is s²·(T + T²/E), E being the time observed: chance on the way ahead,
 * and a pace that is itself only an estimate. What is used can't be negative, so the ends are spread as a
 * log-normal around the pace. The fan shows the middle 80 %.
 */
class LimitForecast internal constructor(val at: Long, val until: Long, val left: Double, /** More that goes until the reset at this pace, which may be more than there is. */ val use: Double, private val spread: Double) {
    /** What is left at the reset at this pace. */
    val end: Double get() = (left - use).coerceAtLeast(0.0)

    /** When nothing is left at this pace, if that is before the reset. */
    val runsOut: Long? get() = if (use <= left) null else at + ((until - at) * (left / use)).toLong()

    /** How much is left at the reset on one way of the fan, from -1, the most that may be used, to 1, the least. Below 0 it runs out on the way. */
    fun endOf(way: Double): Double = left - use * exp(-way * Edge * spread)

    val worst: Double get() = endOf(-1.0).coerceAtLeast(0.0)
    val best: Double get() = endOf(1.0).coerceAtLeast(0.0)

    fun leftAt(time: Long, way: Double = 0.0): Double {
        val share = ((time - at).toDouble() / (until - at)).coerceIn(0.0, 1.0)
        return (left + (endOf(way) - left) * share).coerceIn(0.0, 1.0)
    }

    internal companion object {
        /** Standard deviations to the tenth and the ninetieth of a hundred ends. */
        private const val Edge = 1.2816
        private const val Bursts = 14
        private const val Assumed = 2

        /** Null when nothing was used yet or the window has hardly begun. There is no pace then. */
        fun of(lines: List<LimitStory.Line>, at: Long, until: Long, left: Double): LimitForecast? {
            val ahead = (until - at).toDouble()
            var use = 0.0
            var variance = 0.0
            for (line in lines) {
                val seen = line.pieces.sumOf { it.lasted }.toDouble()
                val used = line.pieces.sumOf { it.used }
                val length = (line.until - line.from).toDouble()
                if (seen < length / 200) return null
                if (used <= 0) continue
                val burst = length / Bursts
                val rate = used / seen
                val pieces = joined(line.pieces, burst)
                val uneven = pieces.sumOf { (it.used - rate * it.lasted).let { off -> off * off } / it.lasted }
                val scatter = (uneven + Assumed * rate * rate * burst) / (pieces.size - 1 + Assumed)
                use += line.share * rate * ahead
                variance += line.share * line.share * scatter * (ahead + ahead * ahead / seen)
            }
            if (use <= 0) return null
            return LimitForecast(at, until, left, use, sqrt(ln(1 + variance / (use * use))))
        }

        private fun joined(pieces: List<LimitStory.Piece>, least: Double): List<LimitStory.Piece> {
            val joined = ArrayList<LimitStory.Piece>()
            var lasted = 0L
            var used = 0.0
            for (piece in pieces) {
                lasted += piece.lasted
                used += piece.used
                if (lasted >= least) {
                    joined += LimitStory.Piece(lasted, used)
                    lasted = 0
                    used = 0.0
                }
            }
            // What is left over is too short to stand by itself.
            if (lasted > 0) joined += (joined.removeLastOrNull() ?: LimitStory.Piece(0, 0.0)).let { LimitStory.Piece(it.lasted + lasted, it.used + used) }
            return joined
        }
    }
}

/** Which usage an agent's limits are spent by, as [UsageTotals] name it. */
fun usageAgentOf(driver: String): UsageAgent? = when (driver) {
    "claudeAgent" -> UsageAgent.Claude
    else -> UsageAgent.of(driver)
}
