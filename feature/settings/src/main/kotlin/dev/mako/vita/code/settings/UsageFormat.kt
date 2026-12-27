package dev.mako.vita.code.settings

import android.content.res.Resources
import android.icu.text.CompactDecimalFormat
import android.icu.text.ListFormatter
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import dev.mako.vita.code.data.timePattern
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

fun dollars(value: Double, locale: Locale = Locale.getDefault()): String = NumberFormat.getCurrencyInstance(locale).run {
    currency = Currency.getInstance("USD")
    // Beyond a thousand dollars the cents are noise.
    val digits = if (value >= 1000) 0 else 2
    minimumFractionDigits = digits
    maximumFractionDigits = digits
    if (value > 0 && value < 0.01) "<" + format(0.01) else format(value)
}

/** A shortened number: 950, 12.4K, 3.14M. */
fun tokens(value: Double, locale: Locale = Locale.getDefault()): String =
    CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT).apply { maximumSignificantDigits = 3 }.format(value)

fun percent(share: Double, digits: Int = 0): String = NumberFormat.getPercentInstance().run {
    maximumFractionDigits = digits
    if (digits == 0 && share > 0 && share < 0.01) "<" + format(0.01) else format(share)
}

fun number(value: Double, digits: Int = 1): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = digits }.format(value)

/** The two largest units of a stretch of time: 2d 4h, 3h 10m, 12m. */
fun span(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(1)
    val units = listOf(MeasureUnit.DAY to minutes / 1440, MeasureUnit.HOUR to minutes / 60 % 24, MeasureUnit.MINUTE to minutes % 60).dropWhile { it.second == 0L }.take(2).filter { it.second > 0 }
    return measured(MeasureFormat.FormatWidth.NARROW, units)
}

internal fun measured(width: MeasureFormat.FormatWidth, units: List<Pair<MeasureUnit, Long>>): String =
    MeasureFormat.getInstance(Locale.getDefault(), width).formatMeasures(*units.map { (unit, count) -> Measure(count, unit) }.toTypedArray())

/** How long ago in whole words, and "now" within the first minute. */
fun since(at: Long, now: Long): String =
    if (now - at < DateUtils.MINUTE_IN_MILLIS) RelativeDateTimeFormatter.getInstance().format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
    else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()

/** The largest unit of a stretch of time that has passed: 35 days ago. */
private fun ago(ms: Long): String {
    val minutes = ms / DateUtils.MINUTE_IN_MILLIS
    val (count, unit) = when {
        minutes >= 1440 -> minutes / 1440 to RelativeDateTimeFormatter.RelativeUnit.DAYS
        minutes >= 60 -> minutes / 60 to RelativeDateTimeFormatter.RelativeUnit.HOURS
        else -> minutes to RelativeDateTimeFormatter.RelativeUnit.MINUTES
    }
    return RelativeDateTimeFormatter.getInstance().format(count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
}

/** Several names as one, the way the language joins them. */
fun listed(names: Collection<String>): String = ListFormatter.getInstance(Locale.getDefault()).format(names)

/** When a limit opens again, said as a sentence. Null when nobody knows. */
fun resetText(at: Long?, now: Long, resources: Resources): String? = when {
    at == null -> null
    // Asked every few minutes, so one that is long past was not read since.
    at < now - 10 * DateUtils.MINUTE_IN_MILLIS -> resources.getString(R.string.settings_reset_since, ago(now - at))
    at <= now -> resources.getString(R.string.settings_resets_now)
    else -> resources.getString(R.string.settings_resets_in, span(at - now))
}

/** The name of a bar: a day, or an hour of a day. */
fun slotName(slot: String, zone: ZoneId, long: Boolean, locale: Locale = Locale.getDefault()): String {
    val hour = runCatching { Instant.parse(slot).atZone(zone) }.getOrNull()
    if (hour != null) return hour.format(DateTimeFormatter.ofPattern(timePattern(if (long) "EEEjmm" else "j", locale), locale))
    val day = runCatching { LocalDate.parse(slot) }.getOrNull() ?: return slot
    return day.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, if (long) "EEEdMMM" else "dMMM"), locale))
}

/** Keeps an address out of screenshots and glances until its owner asks to see it. */
fun masked(name: String): String = if ('@' in name) "${name.first()}•••@•••" else name
