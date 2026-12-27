package dev.mako.vita.code.composer

import android.icu.number.Notation
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import android.icu.text.ListFormatter
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.format.Formatter
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.timePattern
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

// Numbers, sizes, times and lists the way the chosen language writes them.

private val locale: Locale get() = Language.resources.configuration.locales[0]

/** A share from 0 to 1. Rounded down, so nothing is called full before it is. */
internal fun percent(share: Float): String = NumberFormat.getPercentInstance(locale).format((if (share >= 1f) 100 else (share.coerceAtLeast(0f) * 100).roundToInt().coerceAtMost(99)) / 100.0)

/** "12K", "1.5M". */
internal fun tokens(count: Long): String =
    NumberFormatter.withLocale(locale).notation(Notation.compactShort()).precision(if (count < 1_000_000) Precision.integer() else Precision.maxFraction(1)).format(count).toString()

internal fun formatBytes(bytes: Long): String = Formatter.formatShortFileSize(Language.context, bytes)

/** "a, b and c". */
internal fun listed(items: Collection<String>): String = ListFormatter.getInstance(locale).format(items)

/** How long a recording is, as players show it. */
internal fun playingTime(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds / 1000)

/** A moment to come: the time if it is today, else with its day. */
internal fun moment(at: String?): String? = at?.let {
    runCatching {
        val time = Instant.parse(it).atZone(ZoneId.systemDefault())
        if (time.toLocalDate() == LocalDate.now()) time.format(DateTimeFormatter.ofPattern(timePattern("jmm", locale), locale))
        else time.format(DateTimeFormatter.ofPattern(timePattern("EEEdMMMjmm", locale), locale))
    }.getOrNull()
}

/**
 * Until when something holds: a time today, else a day, else a date. Where a day changes its form after "until", its
 * short name stands there, which does not.
 */
internal fun until(at: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? = runCatching {
    val time = Instant.parse(at).atZone(zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), time.toLocalDate())
    when {
        days <= 0 -> time.format(DateTimeFormatter.ofPattern(timePattern("jmm", locale), locale))
        days < 7 -> time.format(DateTimeFormatter.ofPattern(if (locale.language == "ru" || locale.language == "pl") "EEE" else "EEEE", locale))
        else -> time.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale))
    }
}.getOrNull()
