package dev.mako.vita.protocol

import java.util.IdentityHashMap

/**
 * Reuses unchanged rows when an answer grows. Keeps only the latest set of source rows and visible
 * groups. One per open conversation, used from one thread at a time.
 */
class FeedCache {
    internal class Built(val attemptId: String?, val parts: List<Part>)

    // Only the very same immutable row can reuse its presentation. An edit keeps its ID.
    internal var parts = IdentityHashMap<TimelineRow, Built>()
    internal var rows: Map<String, PresentedGroup> = emptyMap()

    internal class PresentedGroup(val key: Any, val rows: List<FeedEntry>)
}

/** A row before neighbours are put together: a finished entry, or a step that joins a group. */
internal sealed interface Part {
    class Whole(val entry: FeedEntry) : Part
    class Step(val activity: FeedActivity) : Part
}

/** Every entry of a conversation in order, with neighbouring steps grouped and nothing folded yet. */
fun buildThreadFeed(state: ThreadState, cache: FeedCache = FeedCache()): List<FeedEntry> {
    val answered = HashMap<String, String?>()
    val delegated = HashMap<String, HashSet<String>>()
    // A stopped compaction says so in its own row. One stopped before it began has none.
    val compactPrompts = HashSet<String>()
    val compacted = HashSet<String>()
    for (row in state.rows) {
        val item = row.item
        when (item.type) {
            "user_input_request" -> item.questionAnswer.obj()?.get("requestId").str()?.let { answered["async-answer:$it"] = item.runId }
            "subagent" -> if (item.origin == "app_owned" && item.runId != null) item.subagentId?.let { delegated.getOrPut(item.runId) { HashSet() } += it }
            "user_message" -> if (item.runId != null && item.attachments.isEmpty() && item.text.orEmpty().length < 32 && item.text.orEmpty().trim().equals(CompactCommand, true)) compactPrompts += item.runId
            "compaction" -> item.runId?.let { compacted += it }
        }
    }
    val attempts = Attempts(state)
    val current = state.activeRun
    val before = cache.parts
    val next = IdentityHashMap<TimelineRow, FeedCache.Built>(state.rows.size)
    val parts = ArrayList<Part>(state.rows.size)
    for (row in state.rows) {
        val item = row.item
        if (turnItemIsWorkspacePreparation(item) && item.deferredWork == null && row.workAnchorId == null) continue
        if (item.type == "todo_list" || item.type == "checkpoint" || item.type == "run_interrupt_request") continue
        if (turnItemIsWithdrawnReply(item)) continue
        if (item.type == "user_message") {
            if (item.inputIntent == "queued_turn" && item.status == "pending") continue
            if (item.messageId in answered && answered[item.messageId] == item.runId) continue
        }
        if (item.type == "run_interrupt_result" && item.runId in compactPrompts && item.runId in compacted) continue
        val attempt = attempts.of(item)
        // A replaced attempt can leave a waiting summary in the transcript.
        // Keep its place without treating it as progress on the new attempt.
        if (item.isCompactionActive() && item.runId == current?.id && current?.activeAttemptId != null &&
            attempt != null && attempt != current.activeAttemptId
        ) {
            parts += partsOf(row.copy(item = item.copy(status = "interrupted")), attempt)
            continue
        }
        val known = before[row]?.takeIf { it.attemptId == attempt }
            ?: FeedCache.Built(attempt, partsOf(row, attempt))
        next[row] = known
        if (known.parts.size == 1) parts += known.parts[0] else parts += known.parts
    }
    cache.parts = next
    val active = state.attempts.lastOrNull { it.status == "running" }?.id
    return grouped(parts, delegated, active)
}

/** Finds which attempt of its run an item belongs to, through the tree of steps. */
internal class Attempts(private val state: ThreadState) {
    private val byRoot by lazy(LazyThreadSafetyMode.NONE) { state.attempts.associateBy { it.rootNodeId } }
    private val nodes by lazy(LazyThreadSafetyMode.NONE) { state.nodes.associateBy { it.id } }

    fun of(item: TurnItem): String? {
        if (item.runId == null) return null
        // Some providers attach a summary to the turn with no execution node.
        if (item.type == "compaction" && item.providerTurnId != null) {
            state.attempts.firstOrNull { it.runId == item.runId && it.providerTurnId == item.providerTurnId }?.let { return it.id }
            state.providerTurns.firstOrNull { it["id"].str() == item.providerTurnId }?.get("runAttemptId").str()?.let { return it }
        }
        if (state.attempts.isEmpty() || item.nodeId == null) return null
        fun hit(nodeId: String) = byRoot[nodeId]?.takeIf { it.runId == item.runId }?.id
        var id: String? = item.nodeId
        val seen = HashSet<String>()
        while (id != null && seen.add(id)) {
            hit(id)?.let { return it }
            val node = nodes[id] ?: return null
            hit(node.rootNodeId)?.let { return it }
            id = node.parentNodeId
        }
        return null
    }
}

private fun partsOf(row: TimelineRow, attemptId: String?): List<Part> {
    val item = row.item
    val createdAt = item.startedAt ?: item.updatedAt
    val key = "${row.visibility}:${row.sourceThreadId}:${row.sourceItemId}"
    if (item.type == "dynamic_tool" && item.status == "completed") {
        htmlRenderFromToolItem(item)?.let { return listOf(Part.Whole(FeedEntry.Html("html-render:$key", createdAt, item.runId, item.ordinal, it))) }
        homeWidgetIdFromToolItem(item)?.let { return listOf(Part.Whole(FeedEntry.Widget("home-widget:$key", createdAt, item.runId, item.ordinal, it))) }
        sentMessageFromToolItem(item)?.let { return listOf(Part.Whole(FeedEntry.Sent("sent-message:$key", createdAt, item.runId, item.ordinal, item.id, it))) }
    }
    if (item.type == "user_message" || item.type == "assistant_message") {
        return listOf(
            Part.Whole(
                FeedEntry.Message(
                    id = item.messageId ?: item.id, createdAt = createdAt, runId = item.runId, role = if (item.type == "user_message") "user" else "assistant",
                    text = item.text.orEmpty(), attachments = item.attachments, streaming = item.type == "assistant_message" && item.streaming,
                    updatedAt = item.updatedAt, row = row,
                ),
            ),
        )
    }
    val step = Part.Step(activityOf(row, attemptId))
    val app = if (item.type == "dynamic_tool") mcpAppFromToolItem(item) else null
    return if (app == null) listOf(step) else listOf(step, Part.Whole(FeedEntry.App("mcp-app:$key", createdAt, item.runId, item.ordinal, row, app)))
}

/** A call that only started an agent which has a row of its own. */
private fun startsShownAgent(activity: FeedActivity, delegated: Map<String, Set<String>>): Boolean {
    val item = activity.item
    val children = delegated[item.runId] ?: return false
    if (item.type != "dynamic_tool" || (item.status != "running" && item.status != "completed")) return false
    if (resolveT3McpToolDefinition(item.toolName)?.summaryAction != "delegate" || workEntryDisplayIndicatesToolFailure(activity.entry)) return false
    val output = compactDynamicToolOutput(item.output) ?: return false
    return !output.isError && output.taskId != null && output.taskId in children
}

private fun grouped(parts: List<Part>, delegated: Map<String, Set<String>>, activeAttempt: String?): List<FeedEntry> {
    val feed = ArrayList<FeedEntry>()
    val steers = ArrayList<FeedEntry>()
    var open = ArrayList<FeedActivity>()
    fun flush() {
        if (open.isEmpty()) return
        val first = open[0]
        feed += FeedEntry.Group(first.id, first.createdAt, first.runId, open)
        open = ArrayList()
    }
    for (part in parts) {
        if (part is Part.Whole) {
            val entry = part.entry
            if (entry is FeedEntry.Message) {
                if (entry.text.isBlank() && entry.attachments.isEmpty()) continue
                // The agent has not read it yet, so it must not split the work still going on.
                if (entry.waitsToSteer) {
                    steers += entry
                    continue
                }
            }
            flush()
            if (entry is FeedEntry.Message && entry.startsTurn) {
                feed += steers
                steers.clear()
            }
            feed += entry
            continue
        }
        val activity = (part as Part.Step).activity
        if (startsShownAgent(activity, delegated)) continue
        val item = activity.item
        val alone = activity.prominent || activity.entry.questionAnswer != null || item.type == "compaction" || item.type == "handoff" ||
            (item.type == "notification" && (activity.attemptId != activeAttempt || !isCommandCompletion(item)))
        val first = open.firstOrNull()
        val agent = item.type == "subagent"
        val splits = first == null || alone || agent != (first.item.type == "subagent") || first.runId != activity.runId ||
            first.row.workAnchorId != activity.row.workAnchorId ||
            (if (agent) first.item.providerTurnId != item.providerTurnId else first.attemptId != activity.attemptId)
        if (splits) flush()
        open += activity
        if (alone) flush()
    }
    flush()
    feed += steers
    return feed
}

/** The run to present as the latest, and what its agent program is up to. */
fun ThreadState.feedRun(
    providerNames: Map<String, Pair<String, String?>> = emptyMap(),
    plans: ThreadPlans? = null,
): FeedRun? {
    val run = newestRun { it.active } ?: limitedRun() ?: latestRun() ?: return null
    val turn = if (!run.active || run.activeAttemptId == null) null else {
        providerTurns.filter { it["runAttemptId"].str() == run.activeAttemptId }.maxByOrNull { it["ordinal"].long() ?: 0 }?.get("status").str()
    }
    val session = providerSessions.lastOrNull { it["providerInstanceId"].str() == run.providerInstanceId }
    val phase = session?.get("startupPhase").str()?.takeIf { session?.get("startupPhaseThreadId").str().let { it == null || it == thread["id"].str() } }
    val live = session?.get("status").str() in setOf("ready", "running", "waiting")
    val starts = when (turn) {
        null -> when {
            run.status != "starting" && run.status != "running" -> false
            phase != null -> true
            live -> false
            // Some computers omit the session. Don't guess "Starting" over work on this turn.
            run.status == "running" && session == null ->
                subagents.none { it.runId == run.id && isActiveSubagentStatus(it.status) } &&
                    (plans ?: ThreadPlans.read(this)).active == null
            else -> true
        }
        "pending", "running" -> phase != null && items.none {
            it.runId == run.id && it.providerTurnId != null && it.type != "user_message"
        }
        else -> false
    }
    val (driver, name) = providerNames[run.providerInstanceId] ?: (session?.get("driver").str().orEmpty() to null)
    return FeedRun(
        run.id, run.status, run.startedAt, run.completedAt,
        turnEnded = turn != null && turn != "pending" && turn != "running",
        starting = if (starts) startingLabel(phase, name?.trim()?.ifEmpty { null } ?: knownProviderName(driver)) else null,
        startingDriver = driver.takeIf { starts && it.isNotEmpty() },
    )
}

private fun startingLabel(phase: String?, provider: String?): String = when {
    provider == null -> threadWords.starting()
    phase == "plugins" -> threadWords.loadingPlugins(provider)
    phase == "mcp" -> threadWords.startingMcpServers(provider)
    phase == "hooks" -> threadWords.loadingHooks(provider)
    phase == "skills" -> threadWords.loadingSkills(provider)
    phase == "resume" -> threadWords.resumingSession(provider)
    phase == "connecting" -> threadWords.connectingTo(provider)
    else -> threadWords.startingAgent(provider)
}

/** Leaves out held queue entries, and a queued message whose words went to the run before it. */
private fun ThreadState.latestRun(): Run? = newestRun { run ->
    val outlived = run.status == "cancelled" && run.startedAt == null && run.completedAt != null &&
        runs.any { it.ordinal < run.ordinal && it.status != "queued" && (it.completedAt == null || it.completedAt >= run.completedAt) }
    !(run.status == "queued" && run.queueHeld) && !outlived
}

/** A run stopped by a usage limit stays the latest while everything after it never started. */
private fun ThreadState.limitedRun(): Run? {
    val executed = runs.filterNot { it.held }.maxWithOrNull(compareBy({ it.completedAt ?: Long.MAX_VALUE }, { it.ordinal })) ?: return null
    if (executed.status != "failed" || runs.none { it.ordinal > executed.ordinal }) return null
    val failure = items.lastOrNull { it.type == "error" && it.runId == executed.id && it.parentItemId == null && it.status == "failed" }
    return executed.takeIf { failure?.isUsageLimit == true }
}

/** When the work going on now began, or null when nothing runs. */
fun ThreadState.workingSince(): Long? = newestRun { it.active }?.let { it.workStartedAt ?: it.startedAt ?: it.requestedAt } ?: runlessWorkSince()

/** An agent's own subagent threads have no runs. Their work hangs on one root step. */
fun ThreadState.runlessRoot(): ExecutionNode? = nodes.lastOrNull { it.kind == "root_turn" && it.runId == null }

fun ThreadState.runlessWorkSince(): Long? {
    if (thread["lineage"].obj()?.get("relationshipToParent").str() != "subagent" || thread["creationSource"].str() != "provider") return null
    val root = runlessRoot() ?: return null
    return root.startedAt.takeIf { root.status == "pending" || root.status == "running" || root.status == "waiting" }
}
