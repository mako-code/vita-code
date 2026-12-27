package dev.mako.vita.code.settings

import android.content.res.Resources
import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import dev.mako.vita.code.data.timePattern
import dev.mako.vita.code.ui.word
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** What a sentence about a limit is made of. The page has the whole limit, and the widget only what it keeps of one. */
interface SaidLimit {
    val left: Int

    /** When nothing will be left at this pace, if that is before the reset. */
    val runsOut: Long?
    fun resetsAt(now: Long): Long?
    fun name(resources: Resources): String
}

/** An account by its name, with the limit that ends first. */
interface SaidAccount {
    val name: String
    val tightest: SaidLimit
}

/** What the page says first, and the quiet line below it. */
data class UsageHead(val title: String, val line: String = "")

private fun format(pattern: String, at: Long): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(timePattern(pattern), Locale.getDefault())).together()

/** An hour without its minutes. On a 24 hour clock that is a mere number in English, which nobody takes for a time. */
private fun hour(at: Long): String = format("j", at).let { if (Locale.getDefault().language == "en" && it.all(Char::isDigit)) "$it:00" else it }

/** Keeps "Jan 3" or "2h 9m" on one line. */
private fun String.together() = replace(' ', '\u00a0')

/** A time to come, as it stands within a sentence: "in 39m", "tomorrow", "on Friday". [exact] adds the time of the day. */
internal fun whenIs(at: Long, now: Long, resources: Resources, exact: Boolean = false): String {
    val zone = ZoneId.systemDefault()
    fun day(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val days = day(at).toEpochDay() - day(now).toEpochDay()
    // An hour after midnight is soon, and not another day.
    if (days <= 0 || at - now < 6 * 3_600_000L) return resources.getString(R.string.usage_in, span(at - now).together())
    val word = when {
        days == 1L -> resources.getString(R.string.usage_tomorrow)
        days <= 6 -> resources.getStringArray(R.array.usage_on_days)[day(at).dayOfWeek.value - 1]
        else -> resources.getString(R.string.usage_on_date, format("dMMM", at).together())
    }
    // An estimate knows no minutes.
    return if (exact) resources.getString(R.string.usage_at, word, hour(at)) else word
}

/** The same as short as a row has room for: "6:02 AM", "Sat", "Jan 3". */
internal fun shortly(at: Long, now: Long): String = format(if (at - now < 20 * 3_600_000L) "jmm" else if (at - now < 6 * 86_400_000L) "EEE" else "dMMM", at)

/**
 * The same for words that stand for hours without being written anew, as on the home screen: "at 6:02 PM", "on Friday".
 * An [estimate] of a time that is hours away knows no minutes.
 */
private fun whenStill(at: Long, now: Long, resources: Resources, estimate: Boolean): String = when {
    at - now < 20 * 3_600_000L -> resources.getString(R.string.usage_at_time, if (estimate && at - now >= 6 * 3_600_000L) hour(at) else format("jmm", at))
    at - now < 6 * 86_400_000L -> resources.getStringArray(R.array.usage_on_days)[Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).dayOfWeek.value - 1]
    else -> resources.getString(R.string.usage_on_date, format("dMMM", at))
}

/** A stretch of time in its largest unit, in words: "3 days". */
private fun roughly(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(1)
    val (unit, count) = when {
        minutes >= 2 * 1440 -> MeasureUnit.DAY to (minutes + 720) / 1440
        minutes >= 90 -> MeasureUnit.HOUR to (minutes + 30) / 60
        else -> MeasureUnit.MINUTE to minutes
    }
    return measured(MeasureFormat.FormatWidth.WIDE, listOf(unit to count))
}

/** Whether somebody has to think of it: little is left, or it ends before it is given back. */
internal fun SaidLimit.tight(now: Long): Boolean = left <= 30 || runsOut?.let { it > now } == true

internal fun leftOf(remaining: Int, showUsed: Boolean, resources: Resources): String =
    resources.getString(if (showUsed) R.string.settings_percent_used else R.string.settings_percent_left, percent((if (showUsed) 100 - remaining else remaining) / 100.0))

/** The sentence about all accounts, of which [limits] has the one first that ends first. A [still] one stays true while it stands there. */
internal fun headOfAll(limits: List<SaidAccount>, showUsed: Boolean, now: Long, resources: Resources, still: Boolean = false): UsageHead {
    val first = limits.first()
    val limit = first.tightest
    val name = first.name
    val reset = limit.resetsAt(now)
    fun resets() = if (still) limit.resetsShortly(now, resources) else resetText(reset, now, resources)
    val out = limit.runsOut?.takeIf { it > now }
    val left = leftOf(limit.left, showUsed, resources)
    return when {
        limit.left <= 0 -> UsageHead(resources.getString(R.string.usage_empty_now, name), resets().orEmpty())
        out != null -> UsageHead(resources.getString(R.string.usage_empty_soon, name, if (still) whenStill(out, now, resources, estimate = true) else whenIs(out, now, resources)), resources.getString(R.string.usage_before_reset, roughly((reset ?: out) - out)))
        limit.left <= 30 -> UsageHead(resources.getString(R.string.usage_low, name), sentences(left, lasts(reset, now, resources, still)))
        limits.size == 1 -> UsageHead(resources.getString(R.string.usage_room_one, name), sentences(left, resets()))
        else -> UsageHead(resources.getString(R.string.usage_room_all), resources.getString(R.string.usage_lowest, name, left))
    }
}

/** What becomes of it: when it is empty, or that it lasts. */
internal fun UsageLimit.then(now: Long, resources: Resources): String? {
    val reset = resetsAt(now)
    val out = empties(now)
    return when {
        left <= 0 -> resetText(reset, now, resources)
        out != null -> resources.getString(R.string.usage_empties, whenIs((out + 1_800_000) / 3_600_000 * 3_600_000, now, resources, exact = true).takeIf { out - now >= 6 * 3_600_000L } ?: whenIs(out, now, resources))
        else -> lasts(reset, now, resources)
    }
}

/** When it will be empty although something is left now, if that is before the reset. */
internal fun SaidLimit.empties(now: Long): Long? = runsOut?.takeIf { it > now && left > 0 }

/** The same in the line of a row: "Empty Sat, resets Tue". With both on one day it is the hours that count. */
internal fun SaidLimit.emptyThenBack(now: Long, resources: Resources): String? {
    val out = empties(now) ?: return null
    val back = resetsAt(now)?.takeIf { it > out } ?: return null
    // An estimate knows no minutes, and from tomorrow on it is the day that counts.
    fun day(time: Long) = format("yMMMd", time)
    val first = if (out - now < 6 * 3_600_000L) format("jmm", out) else if (day(out) == day(now)) hour(out) else if (out - now < 6 * 86_400_000L) format("EEE", out) else shortly(out, now)
    val second = shortly(back, now)
    return if (first != second) resources.getString(R.string.usage_row_empty, first, second) else resources.getString(R.string.usage_row_empty, "${format("EEE", out)} ${hour(out)}", hour(back))
}

/** What a finger on the curve asks for. */
internal fun headOf(value: AskedValue, showUsed: Boolean, resources: Resources): UsageHead {
    fun said(left: Double) = leftOf((left * 100).roundToInt().coerceIn(0, 100), showUsed, resources)
    val between = value.between ?: return UsageHead(said(value.left), if (value.sure) moment(value.time) else resources.getString(R.string.settings_asked_estimated, moment(value.time)))
    val ends = listOf(between.first, between.second).map { if (showUsed) 1 - it else it }.sorted()
    return UsageHead(said(value.left), resources.getString(R.string.settings_asked_ahead, moment(value.time), percent(ends[0]), percent(ends[1])))
}

/** "Resets Sat", or null when that time has come. */
internal fun SaidLimit.resetsShortly(now: Long, resources: Resources): String? = resetsAt(now)?.takeIf { it > now }?.let { resources.getString(R.string.usage_resets, shortly(it, now)) }

/** When a limit is given back, in the line below its account: "Weekly, resets Sat". */
internal fun SaidLimit.about(now: Long, resources: Resources): String =
    resetsAt(now)?.takeIf { it > now }?.let { resources.getString(R.string.usage_row_resets, name(resources), shortly(it, now)) } ?: listOfNotNull(name(resources), resetText(resetsAt(now), now, resources)).joinToString(". ")

private fun lasts(reset: Long?, now: Long, resources: Resources, still: Boolean = false): String? = reset?.takeIf { it > now }?.let { resources.getString(R.string.usage_lasts_until, if (still) whenStill(it, now, resources, estimate = false) else whenIs(it, now, resources)) } ?: resetText(reset, now, resources)

private fun sentences(vararg parts: String?): String = parts.filterNot { it.isNullOrEmpty() }.joinToString(". ")

/** A day of the week and a time, or a date and a time when it is farther away. */
internal fun moment(at: Long): String = format(if (kotlin.math.abs(at - System.currentTimeMillis()) < 6 * 86_400_000L) "EEEjmm" else "dMMMjmm", at)
