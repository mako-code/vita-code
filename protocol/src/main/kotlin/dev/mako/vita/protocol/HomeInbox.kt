package dev.mako.vita.protocol

private const val ClockSkewMs = 60_000L
private const val ExitGraceMs = 2_000L
private const val StaleExitMs = 60_000L

/**
 * Remembers which threads are at work and when each came back, for a list with a Working section.
 *
 * A run can end moments before its continuation starts, so a thread counts as working for two more
 * seconds. One instance lives as long as the app, so places survive leaving the list.
 */
class InboxReturns {
    private class Track(
        var working: Boolean,
        var pendingUntil: Long?,
        var pendingAt: Long?,
        var place: Any?,
        var endedAt: Long?,
        var orderedAt: Long?,
    )

    /** What [observe] saw. [nextAt] is when to look again without news. */
    class View(private val working: Map<String, Boolean>, private val returns: Map<String, Long>, val nextAt: Long?, private val origins: (HomeThread, Long) -> Long) : ActiveOrder {
        fun isWorking(thread: HomeThread) = working[thread.key] ?: thread.shell.isWorking(thread.child, thread.remoteWorking)

        private fun returnedAt(shell: ThreadShell) = maxOf(shell.createdAt, shell.unsettledAt ?: 0, maxOf(shell.latestRunRequestedAt ?: 0, shell.latestRunCompletedAt ?: 0))

        /** The place the user gave it, as long as that holds. A return still remembered is newer than any move, whatever the two clocks say. */
        private fun given(thread: HomeThread) = if (returns[thread.key] == null) arranged(thread, returnedAt(thread.shell)) else null

        override fun key(thread: HomeThread): String = given(thread) ?: OrderKeys.at(maxOf(returnedAt(thread.shell), returns[thread.key] ?: 0))

        /** Whether it stands where the user has put it, and not where its time would put it. */
        fun isPlaced(thread: HomeThread) = given(thread) != null

        override fun arranged(thread: HomeThread, since: Long): String? {
            val key = thread.shell.activeOrderKey ?: return null
            val at = thread.shell.activeOrderAt ?: return null
            if (since > at) return null
            // A key above the first row can lie years ahead. A later return must still beat it.
            return maxOf(key, OrderKeys.at(at + ClockSkewMs))
        }

        override fun originAt(thread: HomeThread, formedAt: Long) = origins(thread, formedAt)
    }

    private val tracks = HashMap<String, Track>()
    private val returns = HashMap<String, Long>()
    private val origins = HashMap<String, Long>()

    /** A run after the group formed hides the return before it, so this phone keeps the one it saw. */
    private fun origin(thread: HomeThread, formedAt: Long): Long {
        val requested = thread.shell.latestRunRequestedAt ?: 0
        val completed = thread.shell.latestRunCompletedAt ?: 0
        val key = "${thread.key}:$formedAt"
        if (requested > formedAt || completed > formedAt) return origins[key] ?: formedAt
        return maxOf(requested, completed).also { if (formedAt != Long.MAX_VALUE) origins[key] = it }
    }

    fun observe(threads: List<HomeThread>, now: Long): View {
        var nextAt: Long? = null
        val present = HashSet<String>()
        for (thread in threads) {
            val shell = thread.shell
            present += thread.key
            val before = tracks[thread.key]
            val atWork = shell.isWorking(thread.child, thread.remoteWorking)
            val place = if (atWork || before?.working == true) {
                listOf(shell.pinnedAt, shell.settledOverride, shell.settledAt, shell.snoozedAt, shell.snoozedUntil, shell.activeOrderKey)
            } else {
                null
            }
            val endedAt = shell.latestRunCompletedAt
            var pendingUntil: Long? = null
            var completedAt: Long? = null
            if (!atWork && before?.working == true) {
                completedAt = if (endedAt != before.endedAt) endedAt else before.pendingAt
                val asks = shell.status(connected = true, connecting = false, child = thread.child).let {
                    it == ThreadStatus.Approval || it == ThreadStatus.Input || it == ThreadStatus.Action || it == ThreadStatus.Request
                } || shell.interactionMode == "plan" && shell.hasActionableProposedPlan || shell.lastError != null || shell.status == "failed"
                val elsewhere = shell.pinnedAt != null || shell.settledOverride == "settled" || shell.isSnoozed(now, thread.child)
                val longAgo = endedAt != null && endedAt <= now - StaleExitMs && before.endedAt != endedAt
                if (!asks && before.place == place && !elsewhere && !longAgo) pendingUntil = before.pendingUntil ?: (now + ExitGraceMs)
            }
            val working = atWork || (pendingUntil != null && pendingUntil > now)
            if (before?.working == true && !working) returns[thread.key] = completedAt ?: now
            // A move seen after the return replaces it.
            if (before != null && before.orderedAt != shell.activeOrderAt) returns -= thread.key
            if (!working) pendingUntil = null
            if (pendingUntil != null) nextAt = minOf(nextAt ?: pendingUntil, pendingUntil)
            tracks[thread.key] = Track(working, pendingUntil, completedAt.takeIf { pendingUntil != null }, place, endedAt, shell.activeOrderAt)
        }
        tracks.keys.retainAll(present)
        returns.keys.retainAll(present)
        if (origins.size > present.size) origins.keys.removeIf { it.substringBeforeLast(':') !in present }
        return View(tracks.mapValues { it.value.working }, HashMap(returns), nextAt, ::origin)
    }
}
