package dev.mako.vita.code.home

import android.icu.text.ListFormatter
import android.icu.text.NumberFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import dev.mako.vita.code.data.Language
import dev.mako.vita.protocol.ListDay
import dev.mako.vita.protocol.ThreadSection
import java.util.Locale

private val locale: Locale get() = Language.resources.configuration.locales[0]

/** Words where there is no composable: menus, messages, and rows that are put together off the main thread. */
internal fun say(@StringRes id: Int, vararg details: Any): String = if (details.isEmpty()) Language.resources.getString(id) else Language.resources.getString(id, *details)

/** The count comes first among the placeholders, then [details]. */
internal fun sayCount(@PluralsRes id: Int, count: Int, vararg details: Any): String = Language.resources.getQuantityString(id, count, count, *details)

/** A short message and why. The reason is a sentence of its own, often in a server's words. */
internal fun sayBoth(first: String, second: String?): String =
    second?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { say(R.string.home_two_sentences, first.trimEnd('.'), it) } ?: first

internal fun sayList(names: List<String>): String = ListFormatter.getInstance(locale).format(names)

internal fun sayNumber(value: Number, digits: Int = 0): String = NumberFormat.getInstance(locale).apply { maximumFractionDigits = digits }.format(value)

internal fun sayPercent(value: Int): String = NumberFormat.getPercentInstance(locale).format(value / 100.0)

/** How long something runs: "42s", then whole minutes. */
internal fun sayElapsed(seconds: Long): String = when {
    seconds < 60 -> say(R.string.home_time_seconds, seconds)
    seconds < 3600 -> say(R.string.home_time_minutes, seconds / 60)
    else -> say(R.string.home_time_hours, seconds / 3600, seconds % 3600 / 60)
}

@get:StringRes
internal val ThreadSection.words: Int
    get() = when (this) {
        ThreadSection.Pinned -> R.string.home_section_pinned
        ThreadSection.Active -> R.string.home_section_recent
        ThreadSection.Snoozed -> R.string.home_section_snoozed
        ThreadSection.Settled -> R.string.home_section_settled
    }

@get:StringRes
internal val ListDay.words: Int
    get() = when (this) {
        ListDay.Today -> R.string.home_day_today
        ListDay.Yesterday -> R.string.home_day_yesterday
        ListDay.Earlier -> R.string.home_day_earlier
    }
