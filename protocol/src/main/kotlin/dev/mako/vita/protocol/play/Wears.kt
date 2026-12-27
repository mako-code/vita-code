package dev.mako.vita.protocol.play

import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class WearId(val key: String)

/**
 * Something to wear. It comes with the [level] of any pet, and from then on fits all of them. A pet wears one thing at each
 * [place]. What stands at [Place.Season] is around the pet, not on it, and fits a time of the year. It may be worn at any.
 */
data class Wear(val id: WearId, val level: Int, val place: Place) {
    enum class Place { Head, Eyes, Neck, Back, Seat, Season }
}

object Wears {
    val all: List<Wear> = listOf(
        wear("scarf", 3, Wear.Place.Neck),
        wear("glasses", 5, Wear.Place.Eyes),
        wear("cushion", 6, Wear.Place.Seat),
        wear("beanie", 9, Wear.Place.Head),
        wear("satchel", 12, Wear.Place.Back),
        wear("bell", 15, Wear.Place.Neck),
        wear("blossom", 18, Wear.Place.Season),
        wear("strawhat", 21, Wear.Place.Head),
        wear("rug", 24, Wear.Place.Seat),
        wear("cape", 27, Wear.Place.Back),
        wear("parasol", 30, Wear.Place.Season),
        wear("paperhat", 32, Wear.Place.Head),
        wear("bowtie", 33, Wear.Place.Neck),
        wear("driftwood", 36, Wear.Place.Seat),
        wear("headphones", 39, Wear.Place.Head),
        wear("leaves", 42, Wear.Place.Season),
        wear("lantern", 45, Wear.Place.Back),
        wear("lights", 48, Wear.Place.Season),
    )

    private val byId = all.associateBy { it.id }

    fun of(id: WearId): Wear? = byId[id]

    private fun wear(id: String, level: Int, place: Wear.Place) = Wear(WearId(id), level, place)
}
