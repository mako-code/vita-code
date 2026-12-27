package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.data.pref
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.get
import kotlinx.serialization.Serializable

/** Treats that are [left], and how many wishes of [day] and of [all] days have brought theirs. An earlier version kept only those of the day. */
@Serializable
data class Treats(val day: Long = 0, val counted: Int = 0, val left: Int = 0, val all: Int? = null)

/** What this phone keeps of treats, growth and walks. */
object CarePrefs {
    val treats = pref("playTreats", Treats())

    /** The day, since 1970, on which a pet last came home from a walk. */
    val walked = pref("playWalked", 0L)

    /** When a pet was last seen on an edge, and when it was seen again after a while. */
    val visit = pref("playVisit", Visit())

    /** The form in which each pet was last seen on an edge, by its key. It grows into the next one there. */
    val forms = pref("playForms", emptyMap<String, Int>())

    /** Which levels, forms and achievements the user was told about. */
    val told = pref("playTold", emptyMap<String, Int>())
}

/** A treat for each wish that was fulfilled. Counting the same wishes again brings none. */
fun Treats.earned(growth: Growth): Treats {
    val today = growth.today ?: return this
    val granted = today.granted.size
    val wishes = growth[Count.Wishes]
    // Without a count of all days, or with one of a growth that had to begin anew, only today's wishes are known to be new.
    val before = all?.takeIf { it <= wishes }
        // Nothing was ever counted here, so none has brought its treat yet.
        ?: if (this == Treats()) 0 else wishes - (granted - if (today.day == day) counted else 0).coerceAtLeast(0)
    return Treats(today.day, granted, (left + wishes - before).coerceAtMost(MostTreats), wishes)
}

const val MostTreats = 9

/** What was found on [day] and not carried home yet. A pet that was there all the time has not been for a walk: it comes home only once somebody is [back] that day after some hours. */
fun Growth.carriedHome(day: Long, walked: Long, back: Long): FindId? = if (walked >= day || back != day) null else finds.entries.firstOrNull { it.value == day }?.key

/** When a pet was last [seen], in ms, and the last day on which somebody came [back] to it after [AwayMs]. */
@Serializable
data class Visit(val seen: Long = 0, val back: Long = 0) {
    fun comes(now: Long, day: Long) = Visit(now, if (now - seen >= AwayMs) day else back)
    fun leaves(now: Long) = copy(seen = now)
}

/** Time enough for a walk. */
const val AwayMs = 4 * 60 * 60_000L
