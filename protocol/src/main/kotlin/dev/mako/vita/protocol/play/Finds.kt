package dev.mako.vita.protocol.play

import kotlin.random.Random
import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class FindId(val key: String)

/** Something small the pet brings home. A [rare] one lies farther away: it needs a day off, until nothing else is left. */
data class Find(val id: FindId, val place: Place, val rare: Boolean = false) {
    enum class Place { Wave, Shore, Wood, Sky, House }
}

object Finds {
    val all: List<Find> = listOf(
        place(Find.Place.Wave, "thread", "foam", "echo", "ripple", "bottle", "bubble", rare = setOf("glow", "tide")),
        place(Find.Place.Shore, "seaglass", "whelk", "pebble", "cork", "rope", "sanddollar", rare = setOf("pearl", "compass")),
        place(Find.Place.Wood, "acorn", "cone", "mapleseed", "moss", "hazelnut", "bark", rare = setOf("clover", "amber")),
        place(Find.Place.Sky, "feather", "kite", "cloud", "hailstone", "dandelion", "balloon", rare = setOf("star", "moon")),
        place(Find.Place.House, "button", "sock", "marble", "thimble", "paperclip", "teaspoon", rare = setOf("key", "bolt")),
    ).flatten()

    private val byId = all.associateBy { it.id }

    /** Null for one that a later version of the app knew. */
    fun of(id: FindId): Find? = byId[id]

    /**
     * What the pet brings home as [day] begins, or null. After a day off it always brings something, and every third time
     * it went far enough for something rare. After any other night it brings something every other time.
     */
    internal fun next(growth: Growth, day: Long, rested: Boolean): Find? {
        val chance = Random(day * 104_729 + (growth.pets.values.mapNotNull { it.since }.minOrNull() ?: 0))
        if (!rested && chance.nextInt(2) == 0) return null
        val far = rested && chance.nextInt(3) == 0
        val left = all.filter { it.id !in growth.finds }
        return left.filter { it.rare == far }.ifEmpty { left }.randomOrNull(chance)
    }

    private fun place(place: Find.Place, vararg common: String, rare: Set<String>) = common.map { Find(FindId(it), place) } + rare.map { Find(FindId(it), place, true) }
}
