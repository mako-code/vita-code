package dev.mako.vita.protocol.play

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * All that is saved about the pets of this phone: counts, days, and short sums of the keys that must not count twice. No
 * word of a message, no title, no address. Ids and counts are saved by name, so that an older app keeps what a newer one
 * has written. What a user sees comes from [of], [badge], [Wishes.of] and [wears].
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Growth(
    @EncodeDefault val version: Int = 1,
    val pets: Map<String, Kept> = emptyMap(),
    /** The last day that somebody did something, or null before the first deed. */
    val today: Today? = null,
    /** How often each [Count] has happened. Read it with `growth[Count.Messages]`. */
    val counts: Map<String, Int> = emptyMap(),
    /** The day of each step that was reached. */
    val earned: Map<BadgeId, List<Long>> = emptyMap(),
    /** What was brought home, and on which day. */
    val finds: Map<FindId, Long> = emptyMap(),
    /** Sums of the keys of each [Deed], the newest last. */
    val seen: Map<String, List<String>> = emptyMap(),
    /** Since when a pet has been out without a break, in ms. What was written at a computer before that does not count. */
    val from: Long? = null,
)

/** What is saved of one pet. [days] is how many days it was out, [since] the first of them. */
@Serializable
data class Kept(val total: Long = 0, val since: Long? = null, val days: Int = 0, val name: String? = null, val wear: List<WearId> = emptyList())

/** One day, from its first deed to the first deed of the next. */
@Serializable
data class Today(
    val day: Long,
    /** A moment at which the phone's clock was believed: its time, how long the phone had been on, and the number of its start. */
    val at: Long,
    val ran: Long? = null,
    val boot: Int? = null,
    val experience: Int = 0,
    /** How much of what comes next still counts one and a half times. */
    val rested: Int = 0,
    val counts: Map<String, Int> = emptyMap(),
    val wishes: List<WishId> = emptyList(),
    val granted: List<WishId> = emptyList(),
    /** The pets that were out. */
    val out: List<String> = emptyList(),
    val lastMessage: Long? = null,
    @Transient val lastWords: Int? = null,
)

/**
 * How far one pet is. [stage] is 0 to 3, its form. [into] of the [needs] experience to the next level are there, and both
 * are 0 at the last level. [since] is the day since 1970 it was first out, null if it never was.
 */
data class PetGrowth(val level: Int, val stage: Int, val into: Int, val needs: Int, val total: Long, val since: Long?, val name: String?, val days: Int = 0, val wear: Set<WearId> = emptySet())

/** [gained] is the experience the deed brought, wishes it fulfilled included. */
data class Grown(val growth: Growth, val gained: Int, val news: List<News>)

sealed interface News {
    data class Level(val pet: String, val level: Int) : News

    /** Comes after the [Level] that brings it. */
    data class Form(val pet: String, val stage: Int) : News

    /** [step] counts from 1. */
    data class Earned(val badge: BadgeId, val step: Int) : News
    data class Found(val find: FindId) : News
    data class Wished(val wish: WishId) : News
    data class Wear(val wear: WearId) : News
}

const val LastLevel = 50

/** The levels at which a pet takes its next form. */
val FormLevels: List<Int> = listOf(1, 10, 25, 50)

/** All the experience that [level] needs. Each level needs 30 more than the one before. */
fun experienceOf(level: Int): Long = (level - 1).let { 30L * it + 15L * it * (it + 1) }

fun levelOf(total: Long): Int = (LastLevel downTo 1).first { total >= experienceOf(it) }

fun stageOf(level: Int): Int = FormLevels.indexOfLast { level >= it }

/** How far [pet] is, by its serial name, "nook". */
fun Growth.of(pet: String): PetGrowth {
    val kept = pets[pet] ?: Kept()
    val level = levelOf(kept.total)
    val last = level == LastLevel
    return PetGrowth(
        level, stageOf(level),
        if (last) 0 else (kept.total - experienceOf(level)).toInt(), if (last) 0 else (experienceOf(level + 1) - experienceOf(level)).toInt(),
        kept.total, kept.since, kept.name, kept.days, kept.wear.toSet(),
    )
}

/** What can be worn: all that comes with the highest level any pet has. */
fun Growth.wears(): List<Wear> = highest().let { level -> Wears.all.filter { it.level <= level } }

/** Gives [pet] a name, or takes it away. */
fun Growth.named(pet: String, name: String?): Growth = change(pet) { it.copy(name = name?.trim()?.take(NameMost)?.ifEmpty { null }) }

/** Puts [wear] on in the place of what was there. What is worn already comes off, and null takes everything off. */
fun Growth.worn(pet: String, wear: WearId?): Growth {
    if (wear == null) return change(pet) { it.copy(wear = emptyList()) }
    val place = wears().find { it.id == wear }?.place ?: return this
    return change(pet) { kept ->
        kept.copy(wear = if (wear in kept.wear) kept.wear - wear else kept.wear.filter { Wears.of(it)?.place != place } + wear)
    }
}

const val NameMost = 24

internal fun Growth.change(pet: String, how: (Kept) -> Kept): Growth = copy(pets = pets + (pet to how(pets[pet] ?: Kept())))
