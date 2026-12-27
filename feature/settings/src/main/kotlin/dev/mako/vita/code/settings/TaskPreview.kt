package dev.mako.vita.code.settings

import android.content.res.Resources
import android.text.format.DateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How far ahead a day is looked for. Every weekday comes within one week, and the first may already be over today. */
private const val DaysAhead = 8L * 2

/**
 * When a task runs next. A clock time is one on the computer, so without its [zone] nobody can say. An interval counts
 * from [known], the next run the computer has announced, or else from now.
 */
internal fun nextRuns(schedule: TaskSchedule, zone: ZoneId?, now: Instant, known: Instant? = null, count: Int = 2): List<Instant> = when (schedule.kind) {
    TaskWhen.Webhook -> emptyList()
    TaskWhen.Once -> listOfNotNull(schedule.runAt?.takeIf { it.isAfter(now) })
    TaskWhen.Interval -> schedule.intervalMs?.let { every ->
        val first = known?.takeIf { it.isAfter(now) } ?: now.plusMillis(every)
        List(count) { first.plus(Duration.ofMillis(every).multipliedBy(it.toLong())) }
    }.orEmpty()
    TaskWhen.Time -> {
        val time = runCatching { LocalTime.parse(schedule.time.padStart(5, '0')) }.getOrNull()
        if (zone == null || time == null) emptyList()
        else {
            val today = now.atZone(zone).toLocalDate()
            // An hour that a change of the clock leaves out moves on by as much, as the clock itself does.
            (0L..DaysAhead).asSequence().map(today::plusDays).filter { it.dayOfWeek.value % 7 in schedule.days }
                .map { it.atTime(time).atZone(zone).toInstant() }.filter { it.isAfter(now) }.take(count).toList()
        }
    }
}

/** A run on this phone's clock, and on that of [machine] where it shows another time. */
internal fun runText(at: Instant, here: ZoneId, there: ZoneId?, machine: String, clock24: Boolean, resources: Resources): String {
    val locale = Locale.getDefault()
    val pattern = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (clock24) "EEEdMMMHm" else "EEEdMMMhm"), locale)
    val mine = pattern.format(at.atZone(here))
    if (there == null || there.rules.getOffset(at) == here.rules.getOffset(at)) return mine
    return resources.getString(R.string.setup_task_both, mine, pattern.format(at.atZone(there)), machine)
}
