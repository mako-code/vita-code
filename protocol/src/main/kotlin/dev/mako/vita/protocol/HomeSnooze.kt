package dev.mako.vita.protocol

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.json.JsonElement

/** A wake so far out that it never comes. The thread sleeps until someone wakes it. */
const val IndefiniteSnooze = 253402300799000L

private val wireTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneId.of("UTC"))

/** Time as servers write it, always with milliseconds, since they compare some of it as text. */
fun wireTime(at: Long): String = wireTime.format(Instant.ofEpochMilli(at))

sealed interface SnoozeSetting {
    data class After(val minutes: Int) : SnoozeSetting

    /** [day] is "today", "tomorrow" or a weekday. */
    data class At(val day: String, val time: LocalTime) : SnoozeSetting

    companion object {
        val Default: List<SnoozeSetting> = listOf(
            After(60), After(180), At("today", LocalTime.of(18, 0)), At("tomorrow", LocalTime.of(9, 0)), At("monday", LocalTime.of(9, 0)),
        )

        /** The presets in a server's settings. An entry this app does not know is left out. */
        fun of(settings: JsonElement?): List<SnoozeSetting> = settings.arr()?.mapNotNull { entry ->
            val one = entry.obj() ?: return@mapNotNull null
            when (one["kind"].str()) {
                "after" -> one["minutes"].long()?.takeIf { it > 0 }?.let { After(it.toInt()) }
                "at" -> {
                    val time = runCatching { LocalTime.parse(one["time"].str().orEmpty()) }.getOrNull()
                    val day = one["day"].str()
                    if (time == null || day == null || (day != "today" && day != "tomorrow" && weekday(day) == null)) null else At(day, time)
                }
                else -> null
            }
        } ?: Default
    }
}

private fun weekday(name: String): DayOfWeek? = DayOfWeek.entries.find { it.name.equals(name, ignoreCase = true) }

data class SnoozeChoice(val label: String, val detail: String, val until: Long, val setting: SnoozeSetting?) {
    /** A duration counts from the tap. A set time keeps what was shown. Null once that has passed. */
    fun pickedAt(now: Long): Long? = when (setting) {
        is SnoozeSetting.After -> now + setting.minutes * 60_000L
        else -> until.takeIf { it > now }
    }
}

/** The snooze menu, soonest first, with one row for each wake minute. */
fun snoozeChoices(settings: List<SnoozeSetting>, now: ZonedDateTime, formatTime: (LocalTime) -> String, locale: Locale = Locale.getDefault(), words: HomeWords = HomeWords.current): List<SnoozeChoice> =
    settings.mapNotNull { snoozeChoice(it, now, formatTime, locale, words) }
        .sortedBy { it.until / 60_000 }
        .distinctBy { it.until / 60_000 } + SnoozeChoice(words.untilWoken(), "", IndefiniteSnooze, null)

private fun snoozeChoice(setting: SnoozeSetting, now: ZonedDateTime, formatTime: (LocalTime) -> String, locale: Locale, words: HomeWords): SnoozeChoice? {
    val nowMs = now.toInstant().toEpochMilli()
    val today = now.toLocalDate()
    val wake: ZonedDateTime
    val label: String
    val namesDay: Boolean
    when (setting) {
        is SnoozeSetting.After -> {
            wake = now.plusMinutes(setting.minutes.toLong())
            label = durationLabel(setting.minutes, words)
            namesDay = false
        }
        is SnoozeSetting.At -> {
            val day = weekday(setting.day)
            val ahead = when {
                setting.day == "today" -> 0
                setting.day == "tomorrow" -> 1
                else -> ((day!!.value - now.dayOfWeek.value + 7) % 7).let { if (it == 0) 7 else it }
            }
            wake = occurrence(today.plusDays(ahead.toLong()).atTime(setting.time), now.zone, nowMs)
            if (wake.toInstant().toEpochMilli() <= nowMs) return null
            // Labels follow the real gap, so a Monday option on a Sunday reads "Tomorrow".
            label = when {
                ahead == 0 -> if (setting.time.hour < 12) words.thisMorning() else if (setting.time.hour < 17) words.thisAfternoon() else words.thisEvening()
                ahead == 1 -> words.tomorrow()
                day == DayOfWeek.MONDAY -> words.nextWeek()
                else -> day!!.getDisplayName(TextStyle.FULL_STANDALONE, locale).let { if (ahead == 7) words.nextWeekday(it) else it }
            }
            namesDay = !(ahead > 1 && day == DayOfWeek.MONDAY)
        }
    }
    val time = formatTime(wake.toLocalTime())
    val date = wake.toLocalDate()
    val detail = when {
        namesDay || date == today -> time
        date < today.plusDays(7) -> words.dayAndTime(date.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale), time)
        else -> words.dayAndTime(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date), time)
    }
    return SnoozeChoice(label, detail, wake.toInstant().toEpochMilli(), setting)
}

private fun durationLabel(minutes: Int, words: HomeWords): String = when {
    minutes % (24 * 60) == 0 -> words.inDays(minutes / (24 * 60))
    minutes % 60 == 0 -> words.inHours(minutes / 60)
    else -> words.inMinutes(minutes)
}

/** When clocks go back a local time happens twice. The second one still counts once the first has passed. */
private fun occurrence(at: LocalDateTime, zone: ZoneId, now: Long): ZonedDateTime {
    val first = at.atZone(zone)
    return if (first.toInstant().toEpochMilli() > now) first else first.withLaterOffsetAtOverlap()
}

/** What a sleeping row counts down: "35m", "3h", "2d" or "∞". */
fun wakeLabel(until: Long, now: Long, words: HomeWords = HomeWords.current): String {
    if (until >= IndefiniteSnooze) return "∞"
    if (until <= now) return words.wakesNow()
    val minutes = maxOf(1, until / 60_000 - now / 60_000).toInt()
    return when {
        minutes < 60 -> words.wakesInMinutes(minutes)
        minutes < 24 * 60 -> words.wakesInHours((minutes + 59) / 60)
        else -> words.wakesInDays((minutes + 24 * 60 - 1) / (24 * 60))
    }
}
