package dev.mako.vita.code.push

import kotlinx.serialization.Serializable

/** Something a computer can tell of. Only what leads to an alert may wake a phone that sleeps. */
data class News(val name: String, val urgent: Boolean)

/** What to ask a computer for, from what the user wants to hear. An answer given elsewhere only takes an alert away again, which can wait. */
fun newsWanted(whenNeeded: Boolean, onlyWhenNeeded: Boolean): List<News> = buildList {
    if (whenNeeded) add(News("thread.needs_input", urgent = true))
    // Also asked for when only requests matter, since a turn that failed is always told.
    add(News("thread.run_settled", urgent = !onlyWhenNeeded))
    add(News("thread.input_resolved", urgent = false))
}

/** Why a computer brings no pushes. */
@Serializable
enum class PushTrouble {
    /** Its T3 Code does not know such events yet. */
    TooOld,

    /** The sign-in was taken back on the computer. Only the user brings it back. */
    Refused,

    /** This phone may not give out sign-ins there. */
    NotAllowed,

    /** It can't reach the relay, or the relay did not take it. */
    NoWay,

    /** The phone reaches it only where others could read along, and what is agreed on for pushes never goes there. */
    OpenWay,
}

/**
 * What looks at one computer have cost that were for nothing. A push is only a word, so whoever holds an address could
 * have the phone look all day. [LooksAtOnce] such looks go through at once, and one of them comes back every [LookBackMs].
 */
@Serializable
data class Looks(
    /** When all of them are back. */
    val full: Long = 0,
    /** When the last look began that still counts as one for nothing. */
    val last: Long = 0,
) {
    /** How long the next look has to wait, which is never longer than [LookBackMs]. A second push changes nothing about it. */
    fun wait(now: Long): Long =
        // A clock that was set back proves nothing. The look that follows puts this right.
        if (now < last) 0 else maxOf(last + LookGapMs - now, full - (LooksAtOnce - 1) * LookBackMs - now, 0).coerceAtMost(LookBackMs)

    /** A look begins. It counts as one for nothing until [spared]. */
    fun begun(now: Long): Looks = Looks(maxOf(full, now).coerceAtMost(now + (LooksAtOnce - 1) * LookBackMs) + LookBackMs, now)

    /** The look that began last was not for nothing, so it costs nothing and holds up no other. */
    fun spared(): Looks = if (last == 0L) this else Looks(full - LookBackMs, 0)
}

/** What the phone has agreed on with one computer. */
@Serializable
data class PushComputer(
    val word: String,
    val secret: String,
    /** For whom [urgent] and [calm] were sealed. For anybody else they are useless. */
    val sealedFor: String,
    val urgent: String,
    val calm: String,
    /** When both addresses end. */
    val sealedUntil: Long = 0,
    val token: String? = null,
    val tokenEnds: Long = 0,
    /** The news it was asked for, and whether each goes to the urgent address. */
    val held: Map<String, Boolean> = emptyMap(),
    /** When it was asked last. */
    val asked: Long = 0,
    val trouble: PushTrouble? = null,
    val troubleSince: Long = 0,
    /** It said that a push did not get through, and none has come from it since. */
    val lost: Boolean = false,
    val looks: Looks = Looks(),
) {
    /** When it stops telling unless it is asked again. */
    val ends: Long get() = if (held.isEmpty()) 0 else minOf(asked + LeaseMs, sealedUntil)

    fun address(urgent: Boolean): String = if (urgent) this.urgent else calm

    /** Whether its news reaches this phone by itself. A clock that was set back proves nothing. */
    fun reaches(now: Long): Boolean = trouble == null && !lost && sealedFor.isNotEmpty() && held.isNotEmpty() && now >= asked && now < ends

    /** Whether asking again is of any use now. */
    fun due(now: Long, wanted: List<News>, sealedFor: String): Boolean = when (trouble) {
        PushTrouble.Refused -> false
        PushTrouble.TooOld, PushTrouble.NotAllowed -> now - troubleSince !in 0..<TroubleRestsMs
        PushTrouble.NoWay, PushTrouble.OpenWay -> now - troubleSince !in 0..<FreshMs
        null -> held != wanted.associate { it.name to it.urgent } || this.sealedFor != sealedFor || now - asked !in 0..<FreshMs
    }

    /** Whether the relay takes anything for the addresses at all. */
    fun sealed(now: Long): Boolean = now < sealedUntil

    /** Whether it was given addresses that lead to this phone. None was made yet, or the name they were sealed for is gone. */
    val given: Boolean get() = sealedFor.isNotEmpty()

    /** The addresses are made anew about once a day. One that ends too late was made by a wrong clock, and the relay refuses it. */
    fun needsSeal(now: Long): Boolean = sealedUntil - now !in AddressAheadMs..AddressLivesMs

    /** The sign-in is made anew while the old one still works, so there is no gap. */
    fun needsSignIn(now: Long): Boolean = token == null || tokenEnds - now < SignInAheadMs
}

/** News of a computer that this phone has not looked at yet. */
@Serializable
data class Owed(
    /** By the phone's clock. */
    val since: Long,
    /** The user was told that there is something, since the computer could not be asked what. */
    val said: Boolean = false,
    /** False when only Firebase said that something was thrown away, which may have been about other computers. */
    val sure: Boolean = true,
    /** How often something was heard, and how much of that this phone has looked for. */
    val heard: Int = 1,
    val looked: Int = 0,
) {
    val due: Boolean get() = looked < heard
}

/** All the phone keeps about pushes. It lies encrypted, since it holds sign-ins. */
@Serializable
data class PushBook(
    /** This phone's name at Firebase. Null until it has one. */
    val installation: String? = null,
    val computers: Map<String, PushComputer> = emptyMap(),
    val owed: Map<String, Owed> = emptyMap(),
    /** [installation] is to be given up, so that nothing sealed for it leads here any more. Google has to be asked for that. */
    val leaving: Boolean = false,
    /** Null without one, and then there are no pushes. */
    val relay: PushRelay? = null,
    /** The relay in whose project [installation] was asked for, from before Firebase hears of it until the name is given up. */
    val named: PushRelay? = null,
    /** Since when the name is to be given up, as long as Google has not let it go. */
    val givingUp: Long = 0,
) {
    fun with(id: String, computer: PushComputer?): PushBook = if (computer == null) copy(computers = computers - id, owed = owed - id) else copy(computers = computers + (id to computer))

    /** What was agreed on with a computer. What pushes and looks have shown about it meanwhile stays. */
    fun agreed(id: String, computer: PushComputer): PushBook =
        with(id, computers[id]?.let { computer.copy(lost = it.lost, looks = it.looks) } ?: computer)

    private fun change(id: String, what: (PushComputer) -> PushComputer): PushBook = computers[id]?.let { with(id, what(it)) } ?: this

    /**
     * What [id] was given must not lead here any more, whether it is switched off or removed, and whatever it answers.
     * An address ends only with the name it was sealed for, so that is given up. A computer that holds none costs no name.
     */
    fun takenBack(id: String): PushBook = if (installation != null && computers[id]?.given == true) copy(leaving = true) else this

    /** Computers that are not in [all] any more. What they were given is taken back from them. */
    fun without(all: Set<String>): PushBook = (computers.keys - all).fold(this) { book, id -> book.takenBack(id).with(id, null) }

    /**
     * Without what is left of a relay the user has not entered: up to 0.12 one was built in, whose name for this phone has no
     * [named]. Nobody here knows any more whose project that name is from, so Google can't be asked to delete it. Nothing is
     * sealed for it again, and what was ends within [AddressLivesMs]. The computers keep their place, to be told.
     */
    fun withoutBuiltIn(): PushBook = if (installation != null && named?.firebase == null || relay?.ready == false) copy(relay = null).left() else this

    /** The name is one for another relay than the user has now, so it goes, with every address sealed for it. */
    val moves: Boolean get() = named != null && relay?.isSameAs(named) != true

    /** The relay the user has said more about itself, now or anew. An answer that comes after it was changed counts for nothing. */
    fun heardFrom(relay: PushRelay): PushBook = if (this.relay?.address == relay.address) copy(relay = relay) else this

    /** By when a name counts for nothing that Google has not let go, although no relay of the user's needs it any more. */
    val nameGoes: Long? get() = if (givingUp > 0 && (moves || relay == null)) givingUp + AddressLivesMs else null

    /** Whether there is nothing to do for pushes, not even something to take back. */
    val idle: Boolean get() = this == PushBook(relay = relay)

    /** The name is given up. Every address was sealed for it. */
    fun left(): PushBook = copy(installation = null, named = null, leaving = false, givingUp = 0, computers = computers.mapValues { it.value.copy(sealedFor = "") })

    /** A push with [word] came, sent at [sent]. A word nobody here has given out changes nothing. */
    fun heard(word: String, sent: Long): PushBook = computers.entries.firstOrNull { it.value.word == word }?.key?.let { id -> change(id) { it.copy(lost = false) }.owes(id, sent) } ?: this

    /** Firebase threw pushes away, so any computer may have news. */
    fun heardAny(since: Long): PushBook = computers.keys.fold(this) { book, id -> book.owes(id, since, sure = false) }

    fun owes(id: String, since: Long, sure: Boolean = true): PushBook =
        copy(owed = owed + (id to (owed[id]?.let { it.copy(since = minOf(it.since, since), sure = it.sure || sure, heard = it.heard + 1) } ?: Owed(since, sure = sure))))

    /** The computer said that a push from it did not get through since it was asked last. */
    fun missed(id: String): PushBook = change(id) { it.copy(lost = true) }.let { book -> book.owes(id, book.computers[id]?.asked ?: 0) }

    /** What was [owed] by [id] is told. What came while that was read stays owed. */
    fun toldOf(id: String, owed: Owed): PushBook =
        copy(owed = this.owed[id]?.takeIf { it.heard > owed.heard }?.let { this.owed + (id to it.copy(said = false, looked = owed.heard)) } ?: (this.owed - id))

    /** The computer answers. What could not be read from it before may be read now. */
    fun answers(id: String): PushBook = owed[id]?.takeIf { !it.due }?.let { copy(owed = owed + (id to it.copy(heard = it.heard + 1))) } ?: this

    private fun wait(id: String, now: Long): Long = computers[id]?.looks?.wait(now) ?: 0
    private val due: Set<String> get() = owed.filterValues { it.due }.keys

    /** Whom to look at now. */
    fun toLookAt(now: Long): Set<String> = due.filterTo(HashSet()) { wait(it, now) == 0L }

    /** How long until there is somebody to look at. Null when nothing is owed that was not looked for. */
    fun nextLook(now: Long): Long? = due.minOfOrNull { wait(it, now) }

    /** A look at [ids] begins. */
    fun looking(ids: Set<String>, now: Long): PushBook = ids.fold(this) { book, id -> book.change(id) { it.copy(looks = it.looks.begun(now)) } }

    /** The look that began with [before] is over. What is still owed could not be read, and the user hears of it in [said]. */
    fun lookedFor(before: Map<String, Owed>, said: Set<String>): PushBook =
        copy(owed = owed.mapValues { (id, owed) -> before[id]?.let { owed.copy(looked = it.heard, said = owed.said || id in said) } ?: owed })

    /** The last look at [id] was not for nothing: something had happened there, or the phone was connected to it anyway. */
    fun spared(id: String): PushBook = change(id) { it.copy(looks = it.looks.spared()) }

    fun reaching(now: Long): Set<String> = computers.filterValues { it.reaches(now) }.keys

    /** The next moment at which a computer stops telling. */
    fun nextEnd(now: Long): Long? = computers.values.filter { it.reaches(now) }.minOfOrNull { it.ends }
}

/** As long as T3 Code grants at most. */
const val LeaseMs = 60 * 60_000L

/**
 * How long the phone sleeps between two renewals. Android may bring the alarm later by three quarters of this, which is
 * still within [LeaseMs].
 */
const val RenewEveryMs = 30 * 60_000L

/** What was asked for so lately is not asked for again, however many pushes come. The next alarm still comes within [LeaseMs]. */
private const val FreshMs = 5 * 60_000L

/**
 * How long an address is good for, and how much of that is always left. Whoever has got hold of one can wake the phone
 * no longer than this. The relay takes a week at most.
 */
const val AddressLivesMs = 3 * 24 * 60 * 60_000L
private const val AddressAheadMs = 2 * 24 * 60 * 60_000L

/** News often comes with pushes about nothing between, as where an answer was given at the computer before the phone had looked. */
private const val LooksAtOnce = 10

/** Two pushes about the same thing are one look. */
private const val LookGapMs = 5_000L

/** No look waits longer than this, and no day has more than 288 looks for nothing beyond the first [LooksAtOnce]. */
const val LookBackMs = 5 * 60_000L
private const val TroubleRestsMs = 24 * 60 * 60_000L
private const val SignInAheadMs = 3 * 24 * 60 * 60_000L
