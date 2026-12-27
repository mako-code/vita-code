package dev.mako.vita.protocol.play

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.Period
import kotlin.math.floor

/** Counted once on a day, as soon as they are so. */
internal val DayMarks: Map<Count, (Today, LocalDate) -> Boolean> = mapOf(
    Count.ReadFirst to { now, _ -> now[Count.Reads] > 0 && now[Count.Messages] == 0 },
    Count.ReadDays to { now, _ -> now[Count.Reads] > 0 },
    Count.ReadThree to { now, _ -> now[Count.Reads] >= 3 },
    Count.SettleDays to { now, _ -> now[Count.Settles] > 0 },
    Count.BothSides to { now, _ -> now[Count.Merges] > 0 && now[Count.Reviews] > 0 },
    Count.CareDays to { now, _ -> now[Count.Cares] > 0 },
    Count.AllCare to { now, _ -> now[Count.Strokes] > 0 && now[Count.Treats] > 0 },
    Count.WishDays to { now, _ -> now[Count.Wishes] > 0 },
    Count.AllWishes to { now, _ -> now[Count.Wishes] >= WishesADay },
    Count.Tickled to { now, _ -> now[Count.Strokes] >= 10 },
    Count.Fed to { now, _ -> now[Count.Treats] >= 6 },
    Count.Fridays to { _, date -> date.dayOfMonth == 13 && date.dayOfWeek == DayOfWeek.FRIDAY },
    Count.LeapDays to { _, date -> date.month == Month.FEBRUARY && date.dayOfMonth == 29 },
    Count.FullMoons to { _, date -> date.fullMoon() },
)

/** Known only once the day is over. */
internal val DayEnds: Map<Count, (Today) -> Boolean> = mapOf(
    Count.BriefDays to { day -> day[Count.Messages] in 1..3 },
    Count.QuietDays to { day -> day[Count.Cares] > 0 && Work.all { day[it] == 0 } },
    Count.SingleDays to { day -> day[Count.Messages] == 1 && day[Count.Cares] == 0 && Work.all { it == Count.Messages || day[it] == 0 } },
)

private val Work = listOf(Count.Messages, Count.Answers, Count.Reads, Count.Merges, Count.Reviews, Count.Settles, Count.Snoozes)

/** Each of them counts once in every year, on whichever of its days somebody is there first. */
internal val Seasons: Map<Count, (LocalDate, Growth) -> String?> = mapOf(
    Count.Solstices to { date, _ -> date.within(6, 19..23) ?: date.within(12, 19..23) },
    Count.Equinoxes to { date, _ -> date.within(3, 18..22) ?: date.within(9, 20..24) },
    Count.NewYears to { date, _ -> date.within(1, 1..7) },
    Count.Birthdays to { date, growth ->
        growth.pets.values.mapNotNull { it.since }.distinct().firstNotNullOfOrNull { since ->
            val first = LocalDate.ofEpochDay(since)
            val years = Period.between(first, date).years.toLong()
            if (years >= 1 && date.toEpochDay() - first.plusYears(years).toEpochDay() in 0..6) "$since/$years" else null
        }
    },
)

private fun LocalDate.within(month: Int, days: IntRange): String? = if (monthValue == month && dayOfMonth in days) "$year/$month" else null

/** From the mean length of a month, so it can be off by half a day. */
internal fun LocalDate.fullMoon(): Boolean {
    fun moons(day: Long) = floor((day - FirstFull) / MoonDays)
    return moons(toEpochDay()) != moons(toEpochDay() + 1)
}

private const val MoonDays = 29.530588

/** The full moon of 21 January 2000, in days since 1970. */
private const val FirstFull = 10977.19
