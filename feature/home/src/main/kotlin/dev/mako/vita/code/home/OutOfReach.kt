package dev.mako.vita.code.home

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkProblem

/** Connecting is news for this long. After that the computer counts as out of reach. */
internal const val Patience = 5_000L

/** Longer than the list ever goes without a look at the connections while it is on screen. */
private const val Forgotten = 45_000L

/**
 * Which computers cannot be reached. A connection that keeps failing swings between trying and waiting,
 * so what was found stays until the computer answers, or the headline would swing with it.
 */
internal class OutOfReach {
    /** [found] holds the last known reason for each computer. */
    class View(val found: Map<String, LinkProblem?>, val nextAt: Long?)

    private val since = HashMap<String, Long>()
    private val found = HashMap<String, LinkProblem?>()
    private var looked = 0L

    fun observe(links: Map<String, Link>, now: Long): View {
        if (now - looked > Forgotten) {
            since.clear()
            found.clear()
        }
        looked = now
        since.keys.retainAll(links.keys)
        found.keys.retainAll(links.keys)
        for ((id, link) in links) {
            when (link) {
                is Link.Retrying -> found[id] = link.problem
                Link.Connecting -> if (id !in found && now - since.getOrPut(id) { now } >= Patience) found[id] = null
                else -> {
                    since -= id
                    found -= id
                }
            }
        }
        return View(HashMap(found), since.filterKeys { it !in found }.values.minOrNull()?.plus(Patience))
    }
}
