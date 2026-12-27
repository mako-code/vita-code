package dev.mako.vita.protocol.play

import java.security.MessageDigest
import java.time.LocalDate
import java.util.Base64
import kotlin.math.abs
import kotlin.math.min

/** What [did] makes of this, for the [pet] that is out. Without one nothing is counted, and what was seen before changes nothing. */
fun Growth.after(did: Did, pet: String?): Grown {
    if (pet == null || did.deed == Deed.Wish) return Grown(this, 0, emptyList())
    val sum = sumOf(did.key).takeIf { Worths.getValue(did.deed).kept > 0 }
    if (sum != null && seen[did.deed.name]?.contains(sum) == true) return Grown(this, 0, emptyList())
    return Growing(this, did, pet).run(sum)
}

/** Remembers that [key] was seen, so that it never counts. */
fun Growth.knowing(deed: Deed, key: String): Growth {
    val sum = sumOf(key)
    val known = seen[deed.name].orEmpty()
    return if (sum in known) this else copy(seen = seen + (deed.name to (known + sum).takeLast(Worths.getValue(deed).kept)))
}

/** A key as it is kept: too short to be turned back, long enough that no two are the same. */
internal fun sumOf(key: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).copyOf(9))

/** What a deed means for the day that is open. */
internal enum class Turn {
    Same,

    /** It begins the next one. */
    Next,

    /** The clock says another day but was moved. The open day goes on. */
    Held,

    /** The open day was begun by a clock that ran far ahead. It goes on as the day it really is, or nothing would count for years. */
    Back,
}

/**
 * A day that is over never opens again, so going back brings nothing. Going ahead is noticed by the time the phone has
 * been on: a clock that was moved opens no day until a real one has passed. Only a restart hides that.
 */
internal fun Today.turn(did: Did): Turn {
    val passed = passed(did)
    val moved = passed != null && abs(did.at - at - passed) > MovedMs
    return when {
        moved && did.day != day && passed!! >= DayMs -> Turn.Next
        moved && did.day > day -> Turn.Held
        did.day > day -> Turn.Next
        did.ran != null && did.at < at - FarMs -> Turn.Back
        else -> Turn.Same
    }
}

/** The time since [Today.at] by a clock nobody can set, or null when the phone was restarted since. */
private fun Today.passed(did: Did): Long? = if (did.ran != null && ran != null && did.boot != null && did.boot == boot) did.ran - ran else null

private const val DayMs = 24 * 60 * 60_000L

/** A day that was begun too early by less than this simply comes. */
private const val FarMs = 7 * DayMs

/** The network corrects a clock by seconds. */
private const val MovedMs = 10 * 60_000L

/** One deed being worked in. It lives only for that long. */
private class Growing(private var growth: Growth, private val did: Did, private val pet: String) {
    private lateinit var now: Today
    private val news = ArrayList<News>()
    private var gained = 0

    fun run(sum: String?): Grown {
        open()
        if (sum != null) remember(did.deed.name, sum, Worths.getValue(did.deed).kept)
        out()
        if (did.deed != Deed.Message || isNew()) count()
        mark()
        grant()
        mark()
        growth = growth.copy(today = now)
        val rewarded = growth.rewarded(now.day)
        return Grown(rewarded.growth, gained, news + rewarded.news)
    }

    private fun open() {
        val before = growth.today
        val turn = before?.turn(did) ?: Turn.Next
        if (before != null && turn != Turn.Next) {
            now = when {
                turn == Turn.Back -> before.copy(day = did.day, at = did.at, ran = did.ran, boot = did.boot)
                // Restarted: from here on this start of the phone is what a moved clock is measured by.
                did.ran != null && did.boot != before.boot -> before.copy(at = did.at, ran = did.ran, boot = did.boot)
                else -> before
            }
            if (turn == Turn.Held && now[Count.ClockMoves] == 0) add(Count.ClockMoves)
            return
        }
        val away = if (before == null) 1 else min(did.day - before.day, before.passed(did)?.let { it / DayMs + 1 } ?: Long.MAX_VALUE)
        val wishes = Wishes.of(did.day, growth).map { it.id }
        val known = did.ran != null || before == null
        now = Today(
            did.day, if (known) did.at else before.at, if (known) did.ran else before.ran, if (known) did.boot else before.boot,
            rested = if (away >= 2) RestedMost else 0, wishes = wishes, lastMessage = before?.lastMessage, lastWords = before?.lastWords,
        )
        if (before != null) {
            DayEnds.forEach { (count, holds) -> if (holds(before)) add(count) }
            if (away >= 2) add(Count.Returns)
            if (away >= 3) add(Count.TwoOff)
            if (away >= 8) add(Count.WeekOff)
            Finds.next(growth, did.day, rested = away >= 2)?.let { find ->
                growth = growth.copy(finds = growth.finds + (find.id to did.day))
                news += News.Found(find.id)
            }
        }
        add(Count.Days)
    }

    private fun remember(list: String, sum: String, most: Int) {
        growth = growth.copy(seen = growth.seen + (list to (growth.seen[list].orEmpty() + sum).takeLast(most)))
    }

    private fun out() {
        if (pet in now.out) return
        now = now.copy(out = now.out + pet)
        growth = growth.change(pet) { it.copy(since = it.since ?: now.day, days = it.days + 1) }
    }

    /** False for a message that comes right after another one, or says the same as the one before. */
    private fun isNew(): Boolean {
        val echo = did.words != null && did.words == now.lastWords
        val close = now.lastMessage?.let { abs(did.at - it) < OneMessageMs } == true
        now = now.copy(lastWords = did.words, lastMessage = if (echo || close) now.lastMessage else did.at)
        if (echo) add(Count.Echoes)
        return !echo && !close
    }

    private fun count() {
        val worth = Worths.getValue(did.deed)
        val before = now[worth.count]
        if (before >= worth.most) return
        add(worth.count)
        // Nothing is open any more once a day, however often that comes about.
        did.how.forEach { how -> Hows[how]?.takeIf { it != Count.Clears || now[it] == 0 }?.let(::add) }
        earn(worth.of(before))
    }

    private fun grant() {
        for (id in now.wishes) {
            val wish = Wishes.of(id) ?: continue
            if (id in now.granted || now[wish.count] < wish.times) continue
            now = now.copy(granted = now.granted + id)
            news += News.Wished(id)
            earn(Worths.getValue(Deed.Wish).of(now[Count.Wishes]))
            add(Count.Wishes)
            growth = growth.copy(counts = growth.counts.plusOne(WishPrefix + id.key))
        }
    }

    private fun add(count: Count) {
        now = now.copy(counts = now.counts.plusOne(count.name))
        growth = growth.copy(counts = growth.counts.plusOne(count.name))
    }

    private fun earn(plain: Int) {
        val twice = min(plain, now.rested)
        // Halves are not lost: what is given in all is half of all that was rested.
        val used = RestedMost - now.rested
        val more = if (twice > 0) (used + twice) / 2 - used / 2 else 0
        val gets = min(plain + more, DayMost - now.experience)
        now = now.copy(experience = now.experience + gets, rested = now.rested - twice)
        if (gets == 0) return
        gained += gets
        val was = growth.of(pet)
        val highest = growth.highest()
        growth = growth.change(pet) { it.copy(total = it.total + gets) }
        val one = growth.of(pet)
        for (level in was.level + 1..one.level) news += News.Level(pet, level)
        for (stage in was.stage + 1..one.stage) news += News.Form(pet, stage)
        Wears.all.filter { it.level in highest + 1..one.level }.forEach { news += News.Wear(it.id) }
    }

    private fun mark() {
        val date = LocalDate.ofEpochDay(now.day)
        DayMarks.forEach { (count, holds) -> if (now[count] == 0 && holds(now, date)) add(count) }
        Seasons.forEach { (count, key) ->
            val name = key(date, growth)?.let { "${count.name}/$it" } ?: return@forEach
            if (growth.seen[SeasonList]?.contains(name) == true) return@forEach
            remember(SeasonList, name, 24)
            add(count)
        }
        val month = 1 shl (date.monthValue - 1)
        if (growth[Count.MonthSet] and month == 0) growth = growth.copy(counts = growth.counts + (Count.MonthSet.name to (growth[Count.MonthSet] or month)))
    }

    private companion object {
        const val SeasonList = "Season"
    }
}

/** Hands out every achievement that is reached and was not before. A new name or something to wear can be what was missing. */
fun Growth.rewarded(day: Long): Grown {
    val news = ArrayList<News>()
    val next = HashMap<BadgeId, List<Long>>()
    for (badge in Badges.all) {
        val have = badge.measure(this)
        val reached = earned[badge.id].orEmpty()
        val steps = badge.steps.count { have >= it }
        if (steps <= reached.size) continue
        next[badge.id] = reached + List(steps - reached.size) { day }
        for (step in reached.size + 1..steps) news += News.Earned(badge.id, step)
    }
    return Grown(if (next.isEmpty()) this else copy(earned = earned + next), 0, news)
}

/** The highest level that any pet has. */
internal fun Growth.highest(): Int = pets.values.maxOfOrNull { levelOf(it.total) } ?: 1

private fun Map<String, Int>.plusOne(key: String) = this + (key to (this[key] ?: 0) + 1)
