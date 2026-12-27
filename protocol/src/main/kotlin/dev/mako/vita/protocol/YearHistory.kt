package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.PriorityQueue

/** T3's published 2026 reporting window. Comparisons use only its final thirty days. */
object RecapYear {
    const val Year = 2026
    const val Minimum = 20
    val start = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
    val compared = Instant.parse("2026-11-22T00:00:00Z").toEpochMilli()
    val end = Instant.parse("2026-12-22T00:00:00Z").toEpochMilli()
    val firstDay: LocalDate = LocalDate.of(Year, 1, 1)
}

class YearReport(
    val prompts: Int,
    val phone: Int,
    val conversations: Int,
    val settled: Int,
    val longest: Int,
    val daily: Map<LocalDate, Int>,
    val hours: List<Int>,
    val models: Map<String, Int>,
    val families: Map<String, Int>,
    val handoffs: Int,
    val pairs: Map<Pair<String, String>, Int>,
    val peak: Int,
    val peakAt: Long?,
    val recentWorkMs: Long,
    val spend: YearSpend?,
    val highlights: List<YearHighlight>,
) {
    val busiest = daily.maxByOrNull { it.value }?.key
    val busiestHour = hours.indices.maxByOrNull { hours[it] }?.takeIf { prompts > 0 }
    val months = List(12) { month -> daily.entries.sumOf { (day, count) -> if (day.monthValue == month + 1) count else 0 } }
    val streak: Int = run {
        var count = 0
        var best = 0
        var last: LocalDate? = null
        for (day in daily.keys) {
            count = if (last?.plusDays(1) == day) count + 1 else 1
            if (count > best) best = count
            last = day
        }
        best
    }
}

class YearSpend(val usd: Double, val since: Long, val models: Map<String, Double>, val peakDay: LocalDate?, val peakUsd: Double?)
data class YearHighlight(val measure: Measure, val top: Int) {
    enum class Measure { Peak, Handoffs, Busiest, Phone, Night, Weekend, Morning, Minutes }
}

/**
 * Combines one result at a time, keeping no message content, project paths, or titles. Only copies
 * across computers are duplicates. A machine can finish several distinct tasks in one millisecond.
 */
class YearHistory {
    private data class Event(val thread: String, val at: Long)
    private data class Prompt(val event: Event, val family: String?, val model: String?, val phone: Boolean, val typed: Boolean)
    private data class Turn(val thread: String, val from: Long, val until: Long)
    private data class Expense(val thread: String, val model: String?, val provider: String?)

    private val prompts = ArrayList<Prompt>()
    private val turns = ArrayList<Turn>()
    private val settled = HashSet<String>()
    private val taskPairs = HashMap<Pair<String, String>, Int>()
    private var tasks = 0
    private var recentTasks = 0
    private var since: Long? = null
    private val costs = HashMap<Expense, Double>()
    private val dayCosts = HashMap<Event, Double>()
    private val priorPrompts = HashSet<Event>()
    private val priorTasks = HashSet<Event>()
    private val priorTurns = HashSet<Turn>()

    fun add(history: JsonObject) {
        val threads = requireNotNull(history["threads"].arr()).map { it.str()?.takeIf(String::isNotBlank) }
        val models = requireNotNull(history["models"].arr()).map { it.obj()?.get("name").str()?.trim()?.takeIf(String::isNotEmpty) }
        val messages = requireNotNull(history["prompts"].arr())
        val finished = requireNotNull(history["settled"].arr())
        val spans = requireNotNull(history["turns"].arr())
        val delegated = requireNotNull(history["tasks"].arr())
        fun JsonObject.model(field: String) = get(field)?.safeInteger()?.let { models.at(it) }
        fun JsonObject.event(): Event? {
            val thread = threads.at(get("t").safeInteger()) ?: return null
            return Event(thread, get("at").whenInYear() ?: return null)
        }
        val promptStart = prompts.size
        for (entry in messages) {
            val row = entry.obj() ?: continue
            val key = row.event() ?: continue
            if (key in priorPrompts) continue
            prompts += Prompt(key, row["f"].str(), row.model("m"), row["phone"].safeInteger() == 1L, row["untyped"].safeInteger() != 1L)
        }
        for (i in promptStart until prompts.size) priorPrompts.add(prompts[i].event)
        for (item in finished) {
            val pair = item.arr() ?: continue
            if (pair.size == 2 && pair[1].whenInYear() != null) threads.at(pair[0].safeInteger())?.let { settled.add(it) }
        }
        val added = HashSet<Event>()
        for (item in delegated) {
            val row = item.obj() ?: continue
            val event = row.event() ?: continue
            if (event in priorTasks) continue
            added += event
            tasks++
            if (event.at >= RecapYear.compared) recentTasks++
            val from = row.model("from") ?: continue
            val to = row.model("to") ?: continue
            taskPairs.increment(from to to)
        }
        priorTasks.addAll(added)
        val turnStart = turns.size
        for (item in spans) {
            val tuple = item.arr() ?: continue
            if (tuple.size != 3) continue
            val thread = threads.at(tuple[0].safeInteger()) ?: continue
            val start = tuple[1].safeInteger() ?: continue
            val end = tuple[2].whenInYear() ?: continue
            if (end < RecapYear.compared || start !in 0 until end) continue
            val turn = Turn(thread, start, end)
            if (turn !in priorTurns) turns.add(turn)
        }
        for (i in turnStart until turns.size) priorTurns.add(turns[i])
        val spend = history["spend"].obj() ?: return
        val from = spend["since"].safeInteger()?.takeIf { it in 0 until RecapYear.end } ?: return
        since = minOf(from, since ?: from)
        for (item in spend["items"].arr().orEmpty()) {
            val row = item.obj() ?: continue
            val thread = threads.at(row["t"].safeInteger()) ?: continue
            val key = Expense(thread, row.model("m"), row["d"].str())
            costs.max(key, row["usd"].number())
        }
        for (item in spend["byDay"].arr().orEmpty()) {
            val tuple = item.arr() ?: continue
            if (tuple.size != 3) continue
            val thread = threads.at(tuple[0].safeInteger()) ?: continue
            val day = tuple[1].whenInYear() ?: continue
            dayCosts.max(Event(thread, day), tuple[2].number())
        }
    }

    private fun List<String?>.at(index: Long?): String? =
        if (index != null && index >= 0 && index < size) this[index.toInt()] else null

    private fun JsonElement?.whenInYear() = safeInteger()?.takeIf { it in RecapYear.start until RecapYear.end }
    private fun <K> MutableMap<K, Double>.max(key: K, amount: Double?) {
        if (amount != null && amount > (this[key] ?: 0.0)) put(key, amount)
    }
    private fun <K> MutableMap<K, Int>.increment(key: K) { put(key, (this[key] ?: 0) + 1) }
    private fun <K, V : Comparable<V>> Map<K, V>.ranked() =
        entries.sortedWith(compareByDescending<Map.Entry<K, V>> { it.value }.thenBy { it.key.toString() }).associate { it.key to it.value }

    private fun prices(): YearSpend? {
        val start = since ?: return null
        val sum = costs.values.sum().takeIf { it.isFinite() && it > 0 } ?: return null
        val models = HashMap<String, Double>()
        val days = sortedMapOf<LocalDate, Double>()
        costs.forEach { (entry, usd) -> entry.model?.let { models[it] = (models[it] ?: 0.0) + usd } }
        dayCosts.forEach { (key, usd) ->
            val day = LocalDate.ofEpochDay(key.at / 86_400_000)
            days[day] = (days[day] ?: 0.0) + usd
        }
        val peak = days.maxByOrNull { it.value }
        return YearSpend(sum, start, models.ranked(), peak?.key, peak?.value?.takeIf(Double::isFinite))
    }

    fun report(zone: ZoneId): YearReport {
        val calendar = sortedMapOf<LocalDate, Int>()
        val dailyRecent = HashMap<LocalDate, Int>()
        val hours = IntArray(24)
        val sent = HashMap<String, Int>()
        val models = HashMap<String, Int>()
        val families = HashMap<String, Int>()
        val last = HashMap<String, Long>()
        var count = 0
        var phone = 0
        val recent = Comparisons()
        prompts.sortBy { it.event.at }
        for (prompt in prompts) {
            val (thread, at) = prompt.event
            val local = Instant.ofEpochMilli(at).atZone(zone)
            // T3 groups the early morning with the prior evening, including across daylight-saving changes.
            val day = local.toLocalDate().minusDays(if (local.hour < 6) 1 else 0).coerceAtLeast(RecapYear.firstDay)
            val compared = at >= RecapYear.compared
            if (compared) recent.include(day, local.hour, prompt.phone)
            if (!prompt.typed) continue
            val previous = last.put(thread, at)
            if (previous != null && at - previous < 2_000) continue
            count++
            if (prompt.phone) phone++
            hours[local.hour]++
            calendar.increment(day)
            if (compared) dailyRecent.increment(day)
            sent.increment(thread)
            prompt.model?.let { models.increment(it) }
            prompt.family?.let { families.increment(it) }
        }
        // Expire intervals before adding starts at the same instant. No two-event array per turn.
        val ends = PriorityQueue<Long>()
        var peak = 0
        var peakAt: Long? = null
        var work = 0L
        turns.sortBy(Turn::from)
        for (turn in turns) {
            while (ends.isNotEmpty() && ends.peek() <= turn.from) ends.remove()
            ends.add(turn.until)
            if (ends.size > peak) { peak = ends.size; peakAt = turn.from }
            work += minOf(turn.until - turn.from, 86_400_000)
        }
        val highlights = if (count < RecapYear.Minimum) emptyList() else recent.highlights(peak, recentTasks, dailyRecent, work)
        return YearReport(
            count, phone, sent.size, sent.keys.count { it in settled }, sent.values.maxOrNull() ?: 0,
            calendar, hours.toList(), models.ranked(), families.ranked(), tasks, taskPairs.ranked(), peak, peakAt, work, prices(), highlights,
        )
    }
}

/** Conservative bands sampled from T3's 2026 public aggregates (indices 26, 37, 63). No analytics request. */
private class Comparisons {
    private var total = 0
    private var mobile = 0
    private var night = 0
    private var morning = 0
    private var weekend = 0

    fun include(day: LocalDate, hour: Int, phone: Boolean) {
        total++
        if (phone) mobile++
        if (hour < 5) night++
        if (hour in 5..8) morning++
        if (day.dayOfWeek.value >= 6) weekend++
    }

    fun highlights(peak: Int, handedOff: Int, daily: Map<LocalDate, Int>, work: Long): List<YearHighlight> {
        val results = ArrayList<YearHighlight>()
        fun band(measure: YearHighlight.Measure, value: Double, ten: Double, five: Double, one: Double) {
            val top = when {
                value >= one -> 1
                value >= five -> 5
                value >= ten -> 10
                else -> return
            }
            results += YearHighlight(measure, top)
        }
        band(YearHighlight.Measure.Peak, peak.toDouble(), 13.0, 19.0, 41.0)
        band(YearHighlight.Measure.Handoffs, handedOff.toDouble(), 834.0, 1636.0, 5105.0)
        val high = daily.values.maxOrNull()
        if (high != null && daily.values.count { it == high } == 1) band(YearHighlight.Measure.Busiest, high.toDouble(), 173.0, 232.0, 391.0)
        if (total >= 50) {
            band(YearHighlight.Measure.Phone, mobile.toDouble() / total, .368, .547, .917)
            band(YearHighlight.Measure.Night, night.toDouble() / total, .291, .365, .529)
            band(YearHighlight.Measure.Weekend, weekend.toDouble() / total, .495, .63, .924)
            band(YearHighlight.Measure.Morning, morning.toDouble() / total, .176, .237, .380)
            band(YearHighlight.Measure.Minutes, work / 60_000.0 / total, 25.8, 40.5, 103.0)
        }
        return results.sortedBy { it.top }
    }
}
