package dev.mako.vita.code.composer.play

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Moment
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.ThreadShell

/** Something that has happened just now. The [key] is the same whenever the same thing is seen again. */
internal data class Happened(val moment: Moment, val key: String)

private const val LongRunMs = 20 * 60_000L

private val ThreadShell.pulls: List<PullRequestLink>
    get() = (listOfNotNull(linkedPullRequest, branchPullRequest) + pullRequests.orEmpty()).distinctBy { it.url }

/**
 * Watches one thread for what deserves to be celebrated. Only a change that is seen counts: what was merged or done
 * before the thread was opened is no news.
 */
internal class Moments {
    private var last: ThreadShell? = null

    /** Pull requests whose checks have failed while they were watched. */
    private val red = HashSet<String>()

    /** [alone] tells whether this is the only thread that has ever finished, and [open] how many threads are still open. */
    fun next(now: ThreadShell, day: Long, alone: () -> Boolean, open: () -> Int): Happened? {
        val before = last
        last = now
        val was = before?.pulls.orEmpty().associate { it.url to it.snapshot }
        var found: Happened? = null
        for (pull in now.pulls) {
            val then = was[pull.url]
            val here = pull.snapshot ?: continue
            if (then != null && then.state != "merged" && here.state == "merged") found = Happened(Moment.Merged, "merged/${pull.url}")
            if (here.checksState == "failing") red += pull.url
            else if (here.checksState == "passing" && red.remove(pull.url) && found == null) found = Happened(Moment.Green, "green/${pull.url}/${now.latestRunId}")
        }
        if (before == null || found != null) return found
        val ended = now.latestRunCompletedAt
        if (ended != null && ended != before.latestRunCompletedAt && now.status != "failed" && !now.latestRunStopRequested) {
            if (alone()) return Happened(Moment.Merged, "first")
            val began = now.latestRunStartedAt ?: now.latestRunRequestedAt
            if (began != null && ended - began >= LongRunMs) return Happened(Moment.Long, "long/${now.latestRunId}")
        }
        if (now.settledOverride == "settled" && before.settledOverride != "settled" && open() == 0) return Happened(Moment.Clear, "clear/$day")
        return null
    }
}

private const val HourMs = 60 * 60_000L

/** How much of [happened] is shown: null for nothing, because it was celebrated before. One in full is followed by none like it for an hour. */
internal fun Prefs.celebrate(happened: Happened, now: Long): Celebrations? {
    val wants = this[PlayPrefs.celebrations]
    if (wants == Celebrations.Off || happened.key in this[PlayPrefs.celebrated]) return null
    this[PlayPrefs.celebrated] = (this[PlayPrefs.celebrated] + happened.key).takeLast(100)
    if (wants == Celebrations.Subtle || now - this[PlayPrefs.lastFull] < HourMs) return Celebrations.Subtle
    this[PlayPrefs.lastFull] = now
    return Celebrations.Full
}

/** One more task done on [day]. */
internal fun Prefs.countDone(day: Long) {
    this[PlayPrefs.doneToday] = "$day/${doneOn(day) + 1}"
}

internal fun Prefs.doneOn(day: Long): Int = this[PlayPrefs.doneToday].split('/').takeIf { it.size == 2 && it[0] == "$day" }?.get(1)?.toIntOrNull() ?: 0
