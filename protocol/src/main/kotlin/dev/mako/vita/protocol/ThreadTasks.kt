package dev.mako.vita.protocol

/** The exact work behind a live summary. A retry can reuse both the label and completed count. */
data class StepPosition(val done: Int, val text: String?, val updatedAt: Long, val ordinal: Long)

/** The agent's own list of what it is doing, from its latest update. */
data class TaskList(val runId: String?, val steps: List<PlanStep>, val explanation: String?, val updatedAt: Long, val ordinal: Long = 0) {
    val done = steps.count { it.status == "completed" }
    val current = steps.currentStep()
    val position = StepPosition(done, current?.text, updatedAt, ordinal)
    val finished: Boolean get() = done == steps.size

    /** A later turn can update an earlier list. An old list left open is not evidence that the new turn is working on it. */
    fun belongsTo(run: Run): Boolean = belongsToRun(runId, updatedAt, run)
}

private fun belongsToRun(source: String?, updatedAt: Long, run: Run): Boolean {
    if (source == run.id) return true
    val start = run.startedAt ?: run.requestedAt
    // A queued follow-up can start in the very millisecond its predecessor ended.
    // Only a later update can move an explicitly older plan into the new run.
    return updatedAt > start || source == null && updatedAt == start
}

val PlanStep.running: Boolean get() = status == "running" || status == "in_progress"
val PlanStep.failed: Boolean get() = status == "failed" || status == "error"
val PlanStep.endedEarly: Boolean get() = failed || status == "cancelled" || status == "canceled" || status == "interrupted" || status == "stopped"

fun List<PlanStep>.currentStep(): PlanStep? =
    firstOrNull { it.running } ?: firstOrNull { it.status != "completed" && !it.endedEarly }

/** Only what tells how far an agent is with its list. A conversation can be megabytes, and Home asks for ten of them. */
fun ThreadState.onlyPlans() = ThreadState(sequence = sequence, eventLogId = eventLogId, resumes = resumes, live = live, runs = runs, items = items.filter { it.type == TodoList })

private const val TodoList = "todo_list"

/** An empty update clears the list. Two updates in the same millisecond keep their order on the wire. */
fun ThreadState.taskList(): TaskList? = lastUpdate()?.asTasks()

private fun TurnItem.asTasks(): TaskList? = if (steps.isEmpty()) null else
    TaskList(runId, steps.map { it.copy(text = plainLine(it.text)) }, explanation, updatedAt, ordinal)

private fun TurnItem.after(old: TurnItem?): Boolean =
    old == null || updatedAt > old.updatedAt || updatedAt == old.updatedAt && ordinal >= old.ordinal

private fun ThreadState.lastUpdate(byRun: MutableMap<String, TurnItem>? = null): TurnItem? {
    var undone: MutableSet<String>? = null
    for (run in runs) if (run.status == "rolled_back") {
        if (undone == null) undone = HashSet()
        undone.add(run.id)
    }
    var latest: TurnItem? = null
    for (item in items) {
        if (item.type != TodoList || undone?.contains(item.runId) == true) continue
        if (item.after(latest)) latest = item
        val run = item.runId ?: continue
        if (byRun != null && item.after(byRun[run])) byRun[run] = item
    }
    return latest
}

/** One row per request, even if a provider sends the entire list again after each step.
 * The feed reuses the already formatted steps while the answer streams. */
class ThreadPlans private constructor(
    private val sources: Map<String, TurnItem>,
    private val last: TurnItem?,
    private val working: Boolean,
    previous: ThreadPlans?,
) {
    private val lists: Map<String, TaskList?> = sources.mapValues { (run, item) ->
        if (previous != null && previous.sources[run] === item) previous.lists[run] else item.asTasks()
    }
    val latest = if (last?.runId == null) last?.asTasks() else lists[last.runId]
    val active = latest?.takeIf { working }

    operator fun get(runId: String?): TaskList? = if (runId == null) null else lists[runId]

    companion object {
        private val Empty = ThreadPlans(emptyMap(), null, false, null)

        fun read(state: ThreadState, previous: ThreadPlans? = null): ThreadPlans {
            val sources = HashMap<String, TurnItem>()
            val last = state.lastUpdate(sources) ?: return Empty
            val run = state.newestRun { it.active }
            val working = when {
                run != null -> belongsToRun(last.runId, last.updatedAt, run)
                last.runId != null || state.runs.isNotEmpty() -> false
                else -> state.runlessWorkSince()?.let { last.updatedAt >= it } == true
            }
            if (previous != null && last === previous.last && working == previous.working &&
                sources.size == previous.sources.size && sources.all { (id, item) -> previous.sources[id] === item }
            ) return previous
            return ThreadPlans(sources, last, working, previous)
        }
    }
}

/** A place the conversation can go back to: the moment before one of the user's messages. */
data class RewindPoint(
    val checkpointId: String,
    val scopeId: String,
    /** Whether the files can go back as well. */
    val files: Boolean,
    /** Files changed since, by path. */
    val changed: List<CheckpointFile>,
    /** How many of the user's messages go away with it. */
    val messages: Int,
    /** The first turn that goes. */
    val run: String,
)

/**
 * Finds the saved state right before [messageId] was answered. Null for a message that joined a
 * running turn, for one that never ran, and where nothing was saved.
 */
fun ThreadState.rewindBefore(messageId: String): RewindPoint? {
    val item = rows.lastOrNull { it.visibility == "local" && it.item.type == "user_message" && it.item.messageId == messageId }?.item ?: return null
    if (item.inputIntent == "steer" || item.inputIntent == "promoted_queued_to_steer") return null
    val run = runs.lastOrNull { it.id == item.runId } ?: return null
    if (run.held || runs.any { it.active }) return null
    val target = run.ordinal - 1
    val repositories = checkpointScopes.filter { !it["repositoryPath"].str().isNullOrEmpty() }.mapNotNullTo(HashSet()) { it["id"].str() }
    val checkpoint = checkpoints.lastOrNull { point ->
        point.scopeId !in repositories && point.status != "stale" && (
            point.appRunOrdinal?.toLong() == target ||
                (point.appRunOrdinal == null && point.ordinalWithinScope.toLong() == target && (target == 0L || point.conversationOnly))
            )
    } ?: return null
    val later = runs.filter { it.ordinal >= run.ordinal && it.status != "rolled_back" }.mapTo(HashSet()) { it.id }
    val files = checkpoints.filter { it.runId in later && it.status == "ready" && it.scopeId !in repositories }.flatMap { it.files }
        .groupBy { it.path }.map { (path, same) -> CheckpointFile(path, same.last().kind, same.sumOf { it.additions }, same.sumOf { it.deletions }) }
    return RewindPoint(
        checkpoint.id, checkpoint.scopeId, files = checkpoint.status == "ready" && !checkpoint.conversationOnly, changed = files,
        messages = rows.count { it.item.type == "user_message" && it.item.runId in later },
        run = run.id,
    )
}

/** Whether the conversation is back at [point], and everything from there on is gone. */
fun ThreadState.isBackAt(point: RewindPoint): Boolean = runs.none { it.id == point.run && it.status != "rolled_back" }

/** Whether a fork was merged into this thread and waits for the next message, which takes it along. One with an error never goes. */
val ThreadState.mergeWaits: Boolean
    get() = transfers.any { it.type == "merge_back" && it.status == "pending" && it.targetThreadId == thread["id"].str() && it.error == null }

/** Run order on the wire is not guaranteed. Avoid a filtered list for every streamed update. */
inline fun ThreadState.newestRun(accept: (Run) -> Boolean): Run? {
    var newest: Run? = null
    for (run in runs) if (accept(run) && (newest == null || run.ordinal > newest.ordinal)) newest = run
    return newest
}

/**
 * The newest run a fork can start from. None while the agent works, since what it does now would be missing. A run
 * that only waits for its files to be saved has ended for the agent.
 */
fun ThreadState.forkableRun(): Run? {
    if (activeRun?.let { it.status != "waiting" } == true) return null
    return newestRun { it.status == "completed" || it.status == "waiting" || (it.status in endedEarly && it.startedAt != null) }
}

private val endedEarly = setOf("interrupted", "failed", "cancelled")

/** Whether a new thread can start from this answer. Only a provider known to be unable says no. */
fun ThreadState.canForkFrom(item: TurnItem): Boolean {
    if (item.type != "assistant_message" || item.runId == null || item.status != "completed") return false
    val sessionId = providerThreads.lastOrNull { it["id"].str() == item.providerThreadId }?.get("providerSessionId").str() ?: return true
    val can = providerSessions.lastOrNull { it["id"].str() == sessionId }?.get("capabilities").obj() ?: return true
    val threads = can["threads"].obj()
    val native = threads?.get("canForkThread").bool() == true && threads?.get("canForkFromTurn").bool() == true &&
        can["identity"].obj()?.get("nativeThreadIds").str() == "strong"
    return native || can["context"].obj()?.get("supportsFullThreadHandoff").bool() == true
}
