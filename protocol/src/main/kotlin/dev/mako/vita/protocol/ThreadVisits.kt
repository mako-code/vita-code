package dev.mako.vita.protocol

/** What a visit is measured against. Every time in it was written by the machine. */
data class VisitedThread(
    val updatedAt: Long,
    val lastVisitedAt: Long?,
    val openedAt: Double?,
    val completedAt: Long?,
    /** When a wake from snooze that the user looks at took effect. */
    val wokeAt: Long?,
)

fun ThreadShell.visited(serverNow: Long): VisitedThread = VisitedThread(updatedAt, lastVisitedAt, opens?.openedAt, latestRunCompletedAt, wokeAt(serverNow))

/**
 * Tells the machine what the user has seen of one open thread.
 *
 * A visit names the newest change that was on screen, in the machine's own time, so a phone whose
 * clock is off neither hides news nor keeps a thread unread. Starting to track is one open. While
 * an answer streams, visits are sent at most once a minute; a finished run or a wake goes at once.
 *
 * Call [update] whenever the thread, the connection or the visibility changes, always on one thread.
 */
class VisitTracker(
    /** A clock that only moves forward, in milliseconds. */
    private val now: () -> Long,
    /** Runs something later. What it returns calls that off. */
    private val schedule: (delayMs: Long, run: () -> Unit) -> () -> Unit,
    private val thread: () -> VisitedThread?,
    /** Goes up with every new connection. */
    private val session: () -> Int,
    /** Whether the user can see the thread right now. */
    private val viewing: () -> Boolean,
    private val send: (visitedAt: Long, opened: Boolean, done: (accepted: Boolean) -> Unit) -> Unit,
) {
    /** How the thread looked when an open was sent whose answer got lost. */
    private class Unconfirmed(val openedAt: Double?, val alreadySeen: Boolean)

    private var openPending = true
    private var unconfirmed: Unconfirmed? = null
    private var retryPending = false

    // Remembering what was sent keeps "Mark unread" on the open thread: it moves the visit back, not the change.
    private var sent: Long? = null
    private var accepted: Long? = null
    private var sentAt: Long? = null
    private var sentIn = session()
    private var cancelTimer: (() -> Unit)? = null
    private var active = true

    fun stop() {
        active = false
        clearTimer()
    }

    fun update() {
        clearTimer()
        if (!active || !viewing()) return
        val thread = thread() ?: return
        val woke = thread.wokeAt
        val target = maxOf(thread.updatedAt, woke ?: Long.MIN_VALUE)
        thread.lastVisitedAt?.let(::accept)
        settleLostAnswers(thread)

        // What the machine turned down waits for a new connection, however much streams in meanwhile.
        if (retryPending && session() == sentIn) return
        val elapsed = sentAt?.let { now() - it } ?: Long.MAX_VALUE
        if (retryPending && elapsed < RetryMs) {
            cancelTimer = schedule(RetryMs - elapsed, ::update)
            return
        }
        if (openPending) {
            openPending = false
            unconfirmed = null
            val known = accepted?.takeIf { it >= target }
            // An open that is sent again must not undo a "Mark unread" that came after it.
            dispatch(thread, known ?: target, opened = true, visitedAt = if (known != null) thread.lastVisitedAt ?: target else target)
            return
        }
        val seen = thread.lastVisitedAt
        if (seen != null && seen >= target) {
            sent = maxOf(sent ?: target, target)
            return
        }
        if (!retryPending && isSent(target)) return

        val unseenResult = thread.completedAt != null && (seen == null || thread.completedAt > seen)
        val unseenWake = woke != null && listOfNotNull(seen, accepted, sent).all { it < woke }
        if (retryPending || unseenResult || unseenWake || elapsed >= StreamingMs) {
            dispatch(thread, target)
        } else {
            cancelTimer = schedule(StreamingMs - elapsed) { dispatch(thread, target) }
        }
    }

    private fun isSent(at: Long) = sent.let { it != null && it >= at }
    private fun isAccepted(at: Long) = accepted.let { it != null && it >= at }

    private fun accept(at: Long) {
        accepted = maxOf(accepted ?: at, at)
    }

    private fun clearTimer() {
        cancelTimer?.invoke()
        cancelTimer = null
    }

    /** The thread itself can show that a visit arrived whose answer never did. */
    private fun settleLostAnswers(thread: VisitedThread) {
        unconfirmed?.takeIf { openPending && thread.openedSince(it.openedAt) }?.let {
            openPending = false
            unconfirmed = null
            if (thread.markedUnread) retryPending = false
        }
        val last = sent ?: return
        if (!retryPending || !isAccepted(last)) return
        val open = unconfirmed
        if (!openPending || (open != null && thread.confirms(open, last))) {
            openPending = false
            unconfirmed = null
            retryPending = false
        }
    }

    private fun VisitedThread.openedSince(before: Double?) = openedAt != null && (before == null || openedAt > before)

    /** The machine marks a thread unread by moving the visit to just before the result. */
    private val VisitedThread.markedUnread get() = completedAt != null && lastVisitedAt == completedAt - 1

    private fun VisitedThread?.confirms(open: Unconfirmed, target: Long) =
        this?.openedSince(open.openedAt) == true || (!open.alreadySeen && isAccepted(target))

    private fun dispatch(thread: VisitedThread, target: Long, opened: Boolean = false, visitedAt: Long = target) {
        clearTimer()
        retryPending = false
        if (opened) unconfirmed = null
        val before = Unconfirmed(thread.openedAt, isAccepted(target) || (thread.lastVisitedAt ?: Long.MIN_VALUE) >= target)
        sent = target
        sentAt = now()
        sentIn = session()
        send(visitedAt, opened) { ok -> if (active) answered(ok, before, target, opened, visitedAt) }
    }

    private fun answered(ok: Boolean, before: Unconfirmed, target: Long, opened: Boolean, visitedAt: Long) {
        if (ok) return accept(visitedAt)
        val current = thread()
        val openConfirmed = !opened || current.confirms(before, target)
        if (openConfirmed && isAccepted(target)) return
        if (opened && current?.openedSince(before.openedAt) == true && current.markedUnread) return
        if (sent != target) return
        if (opened && !openConfirmed) {
            openPending = true
            unconfirmed = before
        }
        retryPending = true
        update()
    }

    companion object {
        /** Every visit is told to all devices, so a streaming answer reports itself rarely. */
        const val StreamingMs = 60_000L
        const val RetryMs = 10_000L
    }
}
