package dev.mako.vita.protocol

/** What a row says about its thread. Order is not priority; see [status]. */
enum class ThreadStatus { Approval, Input, Action, Request, Connecting, Offline, Preparing, Working, Waiting, Failed, Limited, Done, Ready }

enum class ThreadSection { Pinned, Active, Snoozed, Settled }

/** What a subagent, side chat or delegated task wants from the user. Its parent's row shows it. */
enum class ChildRequest { Input, UserOnlyInput, Approval }

private val activeStates = setOf("preparing", "queued", "starting", "running", "waiting")
private const val QueuedStartGraceMs = 2 * 60 * 1000L

/** Work the agent waits for. A command it left running, such as a dev server, does not count. */
private val BackgroundTask.holdsCompletion: Boolean get() = awaited || kind == "subagent" || kind == "background_task"

/** What the run is doing, or null for a thread that never ran. "idle" is waiting for background work. */
val ThreadShell.runtimeStatus: String?
    get() {
        val parked = status != "failed" && pendingBackgroundTasks.any { it.holdsCompletion }
        if (latestRunId == null && !parked && activityRunStatus == null) return null
        return if (parked) "idle" else activityRunStatus ?: status
    }

private val ThreadShell.runStatus: String? get() = if (latestRunId == null) null else if (status == "idle") "completed" else status

/** A sign-in the app renews by itself is no question for the user. */
private val ThreadShell.question: PendingRequest? get() = pendingRuntimeRequest?.takeIf { it.kind == "user_input" }
private val ThreadShell.approval: PendingRequest? get() = pendingRuntimeRequest?.takeIf { it.kind != "user_input" && it.kind != "auth_refresh" }
private val ThreadShell.waitsOnUser: Boolean get() = pendingBackgroundTasks.any { it.needsUserAction }

/** Requests for the user come first, then whether the machine answers, then what the run is doing. */
fun ThreadShell.status(
    connected: Boolean,
    connecting: Boolean,
    child: ChildRequest? = null,
    remoteWorking: Boolean = false,
): ThreadStatus {
    request(child)?.let { return it }
    val runtime = runtimeStatus
    // An idle thread reads the same whether or not its machine answers.
    if (!connected && (runtime in activeStates || runtime == "idle")) {
        return if (connecting) ThreadStatus.Connecting else ThreadStatus.Offline
    }
    return when {
        runtime == "running" && blockedOnThreadWait -> ThreadStatus.Waiting
        runtime == "preparing" -> ThreadStatus.Preparing
        runtime in activeStates -> ThreadStatus.Working
        runtime == "idle" -> ThreadStatus.Waiting
        remoteWorking -> ThreadStatus.Working
        runtime == "failed" && lastErrorClass == "usage_limit" -> ThreadStatus.Limited
        runtime == "failed" && (runStatus != "failed" || hasUnseenFailure) -> ThreadStatus.Failed
        hasUnseenCompletion -> ThreadStatus.Done
        else -> ThreadStatus.Ready
    }
}

private fun ThreadShell.request(child: ChildRequest?): ThreadStatus? = when {
    approval != null || child == ChildRequest.Approval -> ThreadStatus.Approval
    question != null || child != null -> ThreadStatus.Input
    waitsOnUser -> ThreadStatus.Action
    pendingGuestMessageCount > 0 -> ThreadStatus.Request
    else -> null
}

/** News only counts for a thread that was opened before; otherwise every old thread would light up. */
val ThreadShell.hasUnseenCompletion: Boolean
    get() {
        val at = latestRunCompletedAt ?: return false
        val seen = lastVisitedAt ?: return false
        return runStatus != "interrupted" && runStatus != "cancelled" && !latestRunQuiet && at > seen
    }

private val ThreadShell.hasUnseenFailure: Boolean
    get() {
        val seen = lastVisitedAt ?: return true
        val at = latestRunCompletedAt ?: latestRunStartedAt ?: latestRunRequestedAt ?: return true
        return at > seen
    }

fun ThreadShell.isWorking(child: ChildRequest? = null, remoteWorking: Boolean = false): Boolean {
    if (request(child) != null) return false
    if (remoteWorking) return true
    val runtime = runtimeStatus
    if (runtime !in activeStates && runtime != "idle") return false
    val runEnded = latestRunId != null && status !in activeStates && activeRunId != latestRunId
    return !(interactionMode == "plan" && hasActionableProposedPlan && runEnded)
}

val ThreadShell.isWorking: Boolean get() = isWorking(null)

/** Like [isWorking], but a guest who waits for an answer does not pause the run itself. */
private val ThreadShell.runWorks: Boolean get() = question == null && approval == null && (if (pendingGuestMessageCount == 0) this else copy(pendingGuestMessageCount = 0)).isWorking

/** What was last known of a thread's run, to notice when it ends. */
data class SeenRun(val working: Boolean, val runId: String?, val finished: Boolean)

/**
 * Notices threads of one machine that stopped working, so that their latest page can be saved before anybody opens
 * them. The first list it sees tells nothing, since every thread is new then. One that joins later and is finished
 * began and ended in between, and one that leaves the list keeps what was known of it.
 */
class FinishedThreads {
    private var seen: Map<String, SeenRun>? = null

    /** Those that ended since the last call, newest first. After a long absence that can be many, so only some count. */
    fun next(threads: Collection<ThreadShell>, now: Long): List<String> {
        val before = seen
        val after = HashMap(before.orEmpty())
        val ended = ArrayList<ThreadShell>()
        for (thread in threads) {
            val run = SeenRun(thread.runWorks, thread.latestRunId, thread.latestRunCompletedAt != null)
            val last = after.put(thread.id, run)
            if (before == null || run.working || run == last || last == null && !run.finished) continue
            if (thread.settledOverride != "settled" && !thread.isSnoozed(now)) ended += thread
        }
        // What left the list is kept in case it comes back, but not for ever.
        if (after.size > threads.size + MostGone) after.keys.retainAll(threads.mapTo(HashSet()) { it.id })
        seen = after
        return ended.sortedByDescending { it.latestRunCompletedAt ?: 0 }.take(Most).map { it.id }
    }

    private companion object {
        const val Most = 8
        const val MostGone = 500
    }
}

/** Whether nothing runs that archiving, moving or marking unread would pull the floor from under. */
val ThreadShell.canArchive: Boolean
    get() = when (runtimeStatus) {
        "queued" -> activeRunId == null
        "preparing", "starting", "running" -> false
        else -> true
    }

val ThreadShell.canMarkUnread: Boolean
    get() = latestRunCompletedAt != null && runStatus != null && runStatus != "interrupted" && runStatus != "cancelled" && !latestRunQuiet && canArchive

/** Visiting clears unseen completions and expired snoozes without opening the conversation. */
fun ThreadShell.canMarkRead(now: Long, child: ChildRequest?): Boolean =
    hasUnseenCompletion || showsWoke(now, child)

/** The newest thing asked of the user, so any fresh question ends a snooze. */
private val ThreadShell.questionAt: Long?
    get() = (pendingBackgroundTasks.filter { it.needsUserAction }.mapNotNull { it.needsUserActionAt } + listOfNotNull(question?.createdAt)).maxOrNull()

private val ThreadShell.failedAt: Long?
    get() = if (runtimeStatus != "failed") null else if (runStatus == "failed") latestRunCompletedAt else updatedAt

/** A new question, an approval or a new failure ends a snooze early. A finished run does not. */
private fun ThreadShell.raisedHand(child: ChildRequest?): Boolean {
    if (approval != null || child != null || pendingGuestMessageCount > 0) return true
    val since = snoozedAt
    if (question != null || waitsOnUser) {
        // Snoozing a question that was already there means "ask me later".
        val asked = questionAt
        if (since == null || asked == null || asked > since) return true
    }
    if (runtimeStatus != "failed") return false
    val failed = failedAt
    return since == null || (failed != null && failed > since)
}

fun ThreadShell.isSnoozed(now: Long, child: ChildRequest? = null): Boolean {
    val until = snoozedUntil ?: return false
    return until > now && !raisedHand(child)
}

/** When a snoozed thread came back, or null while it sleeps or never slept. */
fun ThreadShell.wokeAt(now: Long, child: ChildRequest? = null): Long? {
    val until = snoozedUntil ?: return null
    // An early wake stays the answer after the planned time passes, or a cleared "Woke" would return.
    if (!raisedHand(child)) return until.takeIf { it <= now }
    val since = snoozedAt
    val failed = failedAt?.takeIf { since == null || it > since }
    val asked = questionAt?.takeIf { since != null && it > since }
    return when {
        failed != null && (asked == null || failed >= asked) -> failed
        asked != null -> asked
        runtimeStatus != null -> updatedAt
        else -> since
    }
}

/** Whether the row still says "Woke". Opening the thread on any device ends it. */
fun ThreadShell.showsWoke(now: Long, child: ChildRequest? = null): Boolean {
    if (settledOverride == "settled") return false
    val woke = wokeAt(now, child) ?: return false
    return (lastVisitedAt ?: Long.MIN_VALUE) < woke
}

enum class SnoozeRefusal(private val say: (HomeWords) -> String) {
    WaitsOnUser(HomeWords::snoozeWaitsOnUser), Guest(HomeWords::snoozeGuest), Starting(HomeWords::snoozeStarting);

    val reason: String get() = say(HomeWords.current)
}

fun ThreadShell.snoozeRefusal(now: Long, child: ChildRequest? = null): SnoozeRefusal? = when {
    approval != null || child != null -> SnoozeRefusal.WaitsOnUser
    pendingGuestMessageCount > 0 -> SnoozeRefusal.Guest
    isStarting(now) -> SnoozeRefusal.Starting
    else -> null
}

fun ThreadShell.canSnooze(now: Long): Boolean = snoozeRefusal(now) == null

/** A message was sent and no run has picked it up yet. Bounded, because clocks differ and starts fail. */
private fun ThreadShell.isStarting(now: Long): Boolean {
    if (runtimeStatus in setOf("preparing", "queued", "starting")) return true
    val sent = latestUserMessageAt ?: return false
    if (kotlin.math.abs(now - sent) > QueuedStartGraceMs) return false
    return listOf(latestRunRequestedAt, latestRunStartedAt, latestRunCompletedAt).all { it == null || it < sent }
}

/** [queued] says a message for this thread still waits on this phone, which keeps it out of Settled. */
fun ThreadShell.section(now: Long, child: ChildRequest? = null, queued: Boolean = false): ThreadSection = when {
    isSnoozed(now, child) -> ThreadSection.Snoozed
    settledOverride == "settled" && !queued -> ThreadSection.Settled
    pinnedAt != null -> ThreadSection.Pinned
    else -> ThreadSection.Active
}

val ThreadShell.lastActivityAt: Long
    get() = listOfNotNull(latestUserMessageAt, latestRunRequestedAt, latestRunStartedAt, latestRunCompletedAt).maxOrNull()
        ?: updatedAt

/** When the work a row counts from began. */
val ThreadShell.workingSince: Long?
    get() = activityRunStartedAt ?: (latestRunStartedAt ?: latestRunRequestedAt)?.takeIf { latestRunCompletedAt == null && latestRunId == activeRunId }

