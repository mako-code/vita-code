package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.of
import java.time.DayOfWeek
import java.time.LocalDateTime

/** What this moment of the week and the year is, what is rarest first. */
fun occasionsAt(now: LocalDateTime): List<Occasion> = listOfNotNull(
    Occasion.Monday.takeIf { now.dayOfWeek == DayOfWeek.MONDAY && now.hour in 5..11 },
    Occasion.Friday.takeIf { now.dayOfWeek == DayOfWeek.FRIDAY && now.hour >= 16 },
    Occasion.Morning.takeIf { now.hour in 5..9 },
    Occasion.Night.takeIf { now.hour >= 22 || now.hour < 5 },
    when (now.monthValue) { 12, 1, 2 -> Occasion.Winter; in 3..5 -> Occasion.Spring; in 6..8 -> Occasion.Summer; else -> Occasion.Autumn },
)

/** Which habit comes next. The same one comes again only after some hours, or it would be a tic and no habit. */
class Habits {
    private val last = HashMap<Pair<Pet, Occasion>, Long>()

    /** Only one that [fits] the place. */
    fun next(pet: Pet, occasions: List<Occasion>, now: Long, fits: (Act) -> Boolean = { true }): Habit? {
        val habit = occasions.firstNotNullOfOrNull { on -> pet.nature.habits.find { it.on == on && fits(it.act) && now - (last[pet to on] ?: -AgainMs) >= AgainMs } } ?: return null
        last[pet to habit.on] = now
        return habit
    }

    private companion object { const val AgainMs = 5 * 60 * 60_000L }
}

/** What the user has not been told yet about [pet] and their achievements. [told] holds how far that was, by name. */
fun Growth.untold(pet: Pet, told: Map<String, Int>): List<News> = buildList {
    val now = of(pet.key)
    if (now.level > (told[pet.key] ?: 1)) add(News.Level(pet.key, now.level))
    if (now.stage > (told[pet.key + Stage] ?: 0)) add(News.Form(pet.key, now.stage))
    for ((badge, days) in earned) if (days.size > (told[badge.key + Badge] ?: 0)) add(News.Earned(badge, days.size))
}

/** [told] after [news] have been shown. */
fun told(told: Map<String, Int>, news: List<News>): Map<String, Int> = told + news.mapNotNull {
    when (it) {
        is News.Level -> it.pet to it.level
        is News.Form -> it.pet + Stage to it.stage
        is News.Earned -> it.badge.key + Badge to it.step
        else -> null
    }
}

/** Somebody has seen [news] in a room, so the message box does not say them again. */
fun Prefs.saw(news: List<News>) {
    val before = this[CarePrefs.told]
    val higher = told(emptyMap(), news).filter { (what, far) -> far > (before[what] ?: 0) }
    if (higher.isNotEmpty()) this[CarePrefs.told] = before + higher
}

/** The level of [pet] of which somebody was told last, wherever that was, or null if they never were. */
fun Prefs.toldLevel(pet: Pet): Int? = this[CarePrefs.told][pet.key]

private const val Stage = "/stage"
private const val Badge = "/badge"
