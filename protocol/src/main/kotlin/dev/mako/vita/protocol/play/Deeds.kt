package dev.mako.vita.protocol.play

/**
 * What a person does with their own hands. [Settle] and [Snooze] bring no experience, only achievements and wishes. Nobody
 * reports a [Wish]: it is fulfilled by the deeds it asks for.
 */
enum class Deed { Message, Answer, Read, Merge, Review, Care, Wish, Settle, Snooze }

/** What else is known about a deed. It never changes what the deed is worth. */
enum class How {
    /** A message: asks for a plan, was dictated, has a picture, was polished. */
    Plan, Voice, Picture, Polished,

    /** An answer: to a question and not to a request for permission, in words of one's own, a no, within five minutes. */
    Question, Words, No, Soon,

    /** A review: asks for changes, approves. */
    Changes, Approves,

    /** A merge: all checks had passed. */
    Green,

    /** Settled: had been untouched for a week, was the last one open. */
    Old, Last,

    /** What was done for the pet. Every [Deed.Care] has one of these. */
    Stroke, Treat,
}

/**
 * Something somebody did.
 *
 * [key] is the same whenever the same thing is seen again: a message's id, a request's id, a run's id, the address of a
 * pull request, the id of a wish. For care it is new each time. It is never saved as it is. [at] is the phone's time in
 * ms, [day] the local day since 1970. [ran] is how long the phone has been on in ms, which nobody can set, and [boot] the
 * number of its start. With them a clock that was moved is noticed. Both are null for what is only learned of later, like
 * a message written at a computer. [words] is a number that stands for the words of a message and is never saved.
 */
data class Did(val deed: Deed, val key: String, val at: Long, val day: Long, val how: Set<How> = emptySet(), val ran: Long? = null, val words: Int? = null, val boot: Int? = null)

/** A deed brings [each] experience for the next [times] of a day. */
internal class Part(val times: Int, val each: Int)

/**
 * What a deed is worth as a day goes on. It is counted under [count], up to [most] of it on a day: what goes beyond that
 * brings nobody closer to anything. [kept] of its keys are remembered so that nothing counts twice.
 */
internal class Worth(val count: Count, val kept: Int, val most: Int, vararg val parts: Part) {
    /** What the one after [before] others of the same day brings. */
    fun of(before: Int): Int {
        var left = before
        for (part in parts) if (left < part.times) return part.each else left -= part.times
        return 0
    }
}

/** docs/PETS.md says why. */
internal val Worths: Map<Deed, Worth> = mapOf(
    // The first one of a day brings 20 for the day and 10 for itself.
    Deed.Message to Worth(Count.Messages, 400, 30, Part(1, 30), Part(4, 10), Part(10, 6), Part(15, 3)),
    Deed.Answer to Worth(Count.Answers, 200, 10, Part(1, 8), Part(4, 2)),
    Deed.Read to Worth(Count.Reads, 300, 10, Part(1, 8), Part(2, 2)),
    Deed.Merge to Worth(Count.Merges, 200, 10, Part(2, 20)),
    Deed.Review to Worth(Count.Reviews, 200, 10, Part(2, 20)),
    Deed.Care to Worth(Count.Cares, 0, 20, Part(2, 5)),
    Deed.Wish to Worth(Count.Wishes, 0, WishesADay, Part(WishesADay, 10)),
    Deed.Settle to Worth(Count.Settles, 200, 20),
    Deed.Snooze to Worth(Count.Snoozes, 100, 10),
)

/** The most that one day brings. */
const val DayMost = 300

/** After a day off so much of the next one counts one and a half times. */
const val RestedMost = 100

/** Messages closer together than this are one. */
const val OneMessageMs = 20_000L
