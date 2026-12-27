package dev.mako.vita.protocol.play

import kotlinx.serialization.Serializable
import kotlin.random.Random

@JvmInline
@Serializable
value class WishId(val key: String)

/**
 * Something the pet would like today. [times] is how often it has to be done. One that [needs] something is only wished
 * for once that has been done before, so nobody is asked for what their setup cannot do.
 */
class Wish internal constructor(val id: WishId, val times: Int, internal val count: Count, internal val kind: Kind, internal val needs: Count? = null) {
    internal enum class Kind { Pet, Work, Way }
}

/** [have] of the [Wish.times] are done. */
data class WishState(val have: Int, val granted: Boolean)

const val WishesADay = 3
internal const val WishPrefix = "wish/"

/** None needs more agents, more money or late hours, and none asks for more than three of anything. */
object Wishes {
    val all: List<Wish> = listOf(
        wish("stroke", 1, Count.Strokes, Wish.Kind.Pet),
        wish("cuddle", 3, Count.Strokes, Wish.Kind.Pet),
        wish("treat", 1, Count.Treats, Wish.Kind.Pet),
        wish("picnic", 2, Count.Treats, Wish.Kind.Pet),
        wish("allcare", 1, Count.AllCare, Wish.Kind.Pet),

        wish("hello", 1, Count.Messages, Wish.Kind.Work),
        wish("read", 1, Count.Reads, Wish.Kind.Work),
        wish("readtwo", 2, Count.Reads, Wish.Kind.Work, Count.Reads),
        wish("readthree", 3, Count.Reads, Wish.Kind.Work, Count.ReadThree),
        wish("settle", 1, Count.Settles, Wish.Kind.Work),
        wish("settletwo", 2, Count.Settles, Wish.Kind.Work, Count.Settles),
        wish("settlethree", 3, Count.Settles, Wish.Kind.Work, Count.Settles),

        wish("later", 1, Count.Snoozes, Wish.Kind.Way, Count.Snoozes),
        wish("dust", 1, Count.Olds, Wish.Kind.Way, Count.Olds),
        wish("plan", 1, Count.Plans, Wish.Kind.Way, Count.Plans),
        wish("voice", 1, Count.Voiced, Wish.Kind.Way, Count.Voiced),
        wish("picture", 1, Count.Pictures, Wish.Kind.Way, Count.Pictures),
        wish("polish", 1, Count.Polished, Wish.Kind.Way, Count.Polished),
        wish("answer", 1, Count.Answers, Wish.Kind.Way, Count.Answers),
        wish("soon", 1, Count.Soon, Wish.Kind.Way, Count.Soon),
        wish("ownwords", 1, Count.OwnWords, Wish.Kind.Way, Count.OwnWords),
        wish("review", 1, Count.Reviews, Wish.Kind.Way, Count.Reviews),
    )

    // Wishes already drawn today can still be granted by caring for the pet. Future days
    // draw only from the distinct tasks above.
    private val byId = (all + listOf(
        wish("play", 1, Count.Cares, Wish.Kind.Pet),
        wish("romp", 2, Count.Cares, Wish.Kind.Pet),
    )).associateBy { it.id }

    fun of(id: WishId): Wish? = byId[id]

    /**
     * Three wishes, the same ones all [day]: they are drawn from what was known before its first deed and then kept. One is
     * for the pet, one is about the work, and one is a way of working that somebody already has, as soon as there is one.
     */
    fun of(day: Long, growth: Growth): List<Wish> {
        val open = growth.today
        if (open != null && day <= open.day) return open.wishes.mapNotNull(::of)
        val chance = Random(day * 7919 + (growth.pets.values.mapNotNull { it.since }.minOrNull() ?: 0))
        val able = all.filter { it.needs == null || growth[it.needs] > 0 }
            .shuffled(chance).sortedBy { open != null && it.id in open.wishes }
        val chosen = ArrayList<Wish>(WishesADay)
        // One pet wish at most. Even with an empty jar, the other two can supply both treats.
        // On the first day the pet asks for a stroke, so there is always a way to start.
        chosen += able.first { it.kind == Wish.Kind.Pet && (growth[Count.Wishes] > 0 || it.count == Count.Strokes) }
        chosen += able.first { it.kind == Wish.Kind.Work }
        chosen += able.firstOrNull { it.kind == Wish.Kind.Way }
            ?: able.first { it.kind == Wish.Kind.Work && it.count != chosen[1].count }
        return chosen
    }

    private fun wish(id: String, times: Int, count: Count, kind: Wish.Kind, needs: Count? = null) = Wish(WishId(id), times, count, kind, needs)
}

/** How far [wish] is on [day]. */
fun Growth.wish(wish: Wish, day: Long): WishState {
    val now = today?.takeIf { day <= it.day } ?: return WishState(0, false)
    val granted = wish.id in now.granted
    return WishState(if (granted) wish.times else now[wish.count].coerceAtMost(wish.times), granted)
}
