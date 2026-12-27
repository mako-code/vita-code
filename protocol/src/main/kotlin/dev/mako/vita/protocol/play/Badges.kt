package dev.mako.vita.protocol.play

import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class BadgeId(val key: String)

enum class Family { Messages, Answers, Reading, Settling, Merged, Days, Care, Pets, Finds, Wishes, Seasons, Odd }

/**
 * An achievement. [steps] is how much of [measure] each of its one to four steps needs. A [hidden] one is not shown before
 * it is earned, only that there is one.
 */
class Badge internal constructor(val id: BadgeId, val family: Family, val steps: List<Int>, val hidden: Boolean, internal val measure: (Growth) -> Int)

/** [step] of the badge's steps are reached, on [days] since 1970. [have] of [next] are there, and [next] is null after the last step. */
data class BadgeState(val step: Int, val steps: Int, val have: Int, val next: Int?, val days: List<Long>, private val last: Int = 0) {
    /** How much of the way from the last step to the next one is done, 0 to 1. */
    val share: Float get() = if (next == null) 1f else ((have - last).toFloat() / (next - last)).coerceIn(0f, 1f)
}

fun Growth.badge(id: BadgeId): BadgeState {
    val badge = Badges.inAlbum(id, earned[id].orEmpty().size) ?: return BadgeState(0, 0, 0, null, emptyList())
    val days = earned[id].orEmpty()
    return BadgeState(days.size.coerceAtMost(badge.steps.size), badge.steps.size, badge.measure(this), badge.steps.getOrNull(days.size), days, badge.steps.getOrNull(days.size - 1) ?: 0)
}

/** The [most] achievements that are nearest to their next step. Where nothing is begun, those that need least come first, from different families. */
fun Growth.nearest(most: Int): List<Badge> {
    val open = Badges.all.filter { !it.hidden }.map { it to badge(it.id) }.filter { it.second.next != null }
    val order = compareByDescending<Pair<Badge, BadgeState>> { it.second.share }.thenBy { it.second.next!! - it.second.have }.thenBy { (badge, _) -> Badges.all.filter { it.family == badge.family }.indexOf(badge) }
    return open.sortedWith(order).take(most).map { it.first }
}

/** The [most] achievements of which a step was reached last, the newest first. */
fun Growth.latest(most: Int): List<Badge> = earned.entries.filter { it.value.isNotEmpty() }.reversed().sortedByDescending { it.value.last() }.mapNotNull { Badges.of(it.key) }.take(most)

object Badges {
    private val catalog = listOf(
        badge("firstwords", Family.Messages, Count.Messages, 1),
        badge("conversation", Family.Messages, Count.Messages, 100, 500, 2000, 5000),
        badge("planner", Family.Messages, Count.Plans, 1, 10, 50),
        badge("voice", Family.Messages, Count.Voiced, 1, 25, 100),
        badge("picture", Family.Messages, Count.Pictures, 1, 25),
        badge("polish", Family.Messages, Count.Polished, 1, 25),
        badge("brief", Family.Messages, Count.BriefDays, 1, 10, 30),

        badge("answers", Family.Answers, Count.Answers, 1, 50, 250, 1000),
        badge("questions", Family.Answers, Count.Questions, 10, 50, 200),
        badge("ownwords", Family.Answers, Count.OwnWords, 1, 25, 100),
        badge("no", Family.Answers, Count.Noes, 1, 10, 50),
        badge("soon", Family.Answers, Count.Soon, 1, 25, 100),

        badge("reader", Family.Reading, Count.Reads, 1, 100, 500, 1500),
        badge("readdays", Family.Reading, Count.ReadDays, 7, 30, 100),
        badge("readfirst", Family.Reading, Count.ReadFirst, 1, 10, 50),
        badge("readthree", Family.Reading, Count.ReadThree, 1, 10, 30),

        badge("settler", Family.Settling, Count.Settles, 1, 25, 100, 500),
        badge("settledays", Family.Settling, Count.SettleDays, 7, 30, 100),
        badge("dust", Family.Settling, Count.Olds, 1, 10, 50),
        badge("clear", Family.Settling, Count.Clears, 1, 10, 30),
        badge("later", Family.Settling, Count.Snoozes, 1, 10, 50),

        badge("merged", Family.Merged, Count.Merges, 1, 10, 50, 200),
        badge("green", Family.Merged, Count.Greens, 1, 10, 50),
        badge("reviews", Family.Merged, Count.Reviews, 1, 10, 50, 200),
        badge("changes", Family.Merged, Count.Changes, 1, 10, 50),
        badge("approved", Family.Merged, Count.Approvals, 1, 10, 50),
        badge("bothsides", Family.Merged, Count.BothSides, 1, 10),

        badge("days", Family.Days, Count.Days, 7, 30, 100, 365),
        badge("together", Family.Days, 14, 60, 180, 365) { growth -> growth.pets.values.mapNotNull { it.since }.minOrNull()?.let { ((growth.today?.day ?: it) - it).toInt() } ?: 0 },
        badge("dayoff", Family.Days, Count.Returns, 1, 10, 30, 100),
        badge("twooff", Family.Days, Count.TwoOff, 1, 10, 30),
        badge("weekoff", Family.Days, Count.WeekOff, 1, 3),
        badge("quiet", Family.Days, Count.QuietDays, 1, 10, 30),

        badge("strokes", Family.Care, Count.Strokes, 1, 20, 100),
        badge("plays", Family.Care, Count.Cares, 10, 100, 365),
        badge("treats", Family.Care, Count.Treats, 1, 15, 75),
        badge("caredays", Family.Care, Count.CareDays, 3, 21, 90, 180),
        badge("allcare", Family.Care, Count.AllCare, 1, 10, 50),
        badge("named", Family.Care, 1, 3) { growth -> growth.pets.values.count { it.name != null } },

        badge("grown", Family.Pets, 1, 2, 3) { growth -> stageOf(growth.highest()) },
        badge("raised", Family.Pets, 2, 5, 10, 21) { it.above(5) },
        badge("grownups", Family.Pets, 2, 4, 8) { it.above(10) },
        badge("met", Family.Pets, 3, 10, 21) { growth -> growth.pets.values.count { it.days > 0 } },
        badge("companion", Family.Pets, 30, 100, 300) { growth -> growth.pets.values.maxOfOrNull { it.days } ?: 0 },
        badge("wardrobe", Family.Pets, 1, 4, 8, 18) { it.wears().size },
        badge("dressed", Family.Pets, 1) { growth -> growth.pets.values.maxOfOrNull { kept -> kept.wear.size }?.let { if (it >= 4) 1 else 0 } ?: 0 },

        badge("finds", Family.Finds, 1, 10, 25, 40) { it.finds.size },
        badge("wave", Family.Finds, 4, 8) { it.from(Find.Place.Wave) },
        badge("shore", Family.Finds, 4, 8) { it.from(Find.Place.Shore) },
        badge("wood", Family.Finds, 4, 8) { it.from(Find.Place.Wood) },
        badge("sky", Family.Finds, 4, 8) { it.from(Find.Place.Sky) },
        badge("house", Family.Finds, 4, 8) { it.from(Find.Place.House) },
        badge("rare", Family.Finds, 1, 5, 10) { growth -> growth.finds.keys.count { Finds.of(it)?.rare == true } },

        badge("wishes", Family.Wishes, Count.Wishes, 1, 25, 100, 300),
        badge("allwishes", Family.Wishes, Count.AllWishes, 1, 7, 30),
        badge("wishdays", Family.Wishes, Count.WishDays, 7, 30, 100),
        badge("variety", Family.Wishes, 3, 6, 10) { growth -> growth.counts.keys.count { it.startsWith(WishPrefix) } },

        badge("months", Family.Seasons, 3, 6, 12) { it[Count.MonthSet].countOneBits() },
        badge("solstice", Family.Seasons, Count.Solstices, 1, 2, 4),
        badge("equinox", Family.Seasons, Count.Equinoxes, 1, 2, 4),
        badge("newyear", Family.Seasons, Count.NewYears, 1, 2),
        badge("birthday", Family.Seasons, Count.Birthdays, 1, 2),
        badge("fullmoon", Family.Seasons, Count.FullMoons, 1, 6, 12),

        badge("echo", Family.Odd, Count.Echoes, 1),
        badge("clock", Family.Odd, Count.ClockMoves, 1),
        badge("tickled", Family.Odd, Count.Tickled, 1),
        badge("fed", Family.Odd, Count.Fed, 1),
        badge("single", Family.Odd, Count.SingleDays, 1),
        badge("friday", Family.Odd, Count.Fridays, 1),
        badge("leapday", Family.Odd, Count.LeapDays, 1),
        badge("power", Family.Odd, Count.Messages, 1024),
        badge("sock", Family.Odd, 100) { growth -> growth.finds[FindId("sock")]?.let { ((growth.today?.day ?: it) - it).toInt() } ?: 0 },
    )

    // Keep every date in old albums. Never ask for a clock change, a leap year or the same message
    // milestone twice. A seasonal goal can be completed in one year even with a single pet.
    private val byId = catalog.associateBy { it.id }

    internal fun inAlbum(id: BadgeId, earned: Int): Badge? {
        val badge = byId[id] ?: return null
        val steps = when (id.key) {
            "clock", "leapday", "friday", "power" -> 0
            "solstice", "equinox" -> 2
            "newyear", "birthday" -> 1
            else -> return badge
        }
        val count = maxOf(steps, earned)
        if (count == 0) return null
        return Badge(id, badge.family, badge.steps.take(count), badge.hidden, badge.measure)
    }

    fun album(growth: Growth): List<Badge> = catalog.mapNotNull { inAlbum(it.id, growth.earned[it.id].orEmpty().size) }

    val all: List<Badge> = album(Growth())

    /** Null for one that a later version of the app knew. */
    fun of(id: BadgeId): Badge? = byId[id]

    private fun badge(id: String, family: Family, count: Count, vararg steps: Int) = badge(id, family, *steps) { it[count] }

    private fun badge(id: String, family: Family, vararg steps: Int, measure: (Growth) -> Int) = Badge(BadgeId(id), family, steps.toList(), family == Family.Odd, measure)

    private fun Growth.above(level: Int) = pets.values.count { levelOf(it.total) >= level }
    private fun Growth.from(place: Find.Place) = finds.keys.count { Finds.of(it)?.place == place }
}
