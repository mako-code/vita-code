package dev.mako.vita.code.composer

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.data.restsOn
import dev.mako.vita.protocol.AgentQuestions
import dev.mako.vita.protocol.Checkpoint
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ThreadControl
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TokenHistory
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.compactFirst
import dev.mako.vita.protocol.control
import dev.mako.vita.protocol.forkableRun
import dev.mako.vita.protocol.isCompactCommand
import dev.mako.vita.protocol.newestRun
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str

/** Something that waits for the user, with the request behind it when there is one. */
@Immutable
internal data class Pending(val item: TurnItem, val request: RuntimeRequest? = null)

/** What the composer has to know about a conversation. It changes far less often than the conversation does. */
@Immutable
internal data class ThreadFacts(
    val control: ThreadControl = ThreadControl(),
    val pending: List<Pending> = emptyList(),
    val shell: ThreadShell? = null,
    val live: Boolean = false,
    val loaded: Boolean = false,
    val hasRuns: Boolean = false,
    /** Where `/fork` starts: the newest run the agent finished, while no newer one works. */
    val forkRunId: String? = null,
    val latestRunId: String? = null,
    val latestCompleted: Boolean = false,
    val history: List<String> = emptyList(),
    val canCompact: Boolean = false,
    private val compactTokens: Long? = null,
    val limit: UsageLimit? = null,
    val workspaceMissing: Boolean = false,
    val movedAway: Boolean = false,
    val openRequests: Set<String> = emptySet(),
    /** Every file the agent has changed here, as far as it is known. */
    val changed: List<String> = emptyList(),
    /** What the agent's last answer asks, while nobody has answered it. T3's own questions have a card of their own. */
    val asked: Asked? = null,
) {
    val approvals: List<Pending> get() = pending.filter { it.item.type == "approval_request" }

    /** The idle context belongs to the saved account, even if another account offers the same model. */
    fun compactTokensFor(selection: ModelSelection?): Long? =
        compactTokens.takeIf { selection != null && selection.instanceId == shell?.modelSelection?.instanceId }
}

@Immutable
internal data class UsageLimit(
    val runId: String, val resetAt: String?, val autoResume: Boolean, val snooze: Boolean,
    val instanceId: String? = null,
)

private val waiting = mapOf("secret_request" to TurnItem::secretStatus, "link_request" to TurnItem::linkStatus, "handoff_request" to TurnItem::handoffStatus, "feedback_request" to TurnItem::feedbackStatus)
private val order = listOf("approval_request", "user_input_request", "secret_request", "link_request", "handoff_request", "feedback_request")

/** Local to one conversation's sequential collector. Streaming assistant text does not change
 * the set of messages or what the user wrote. Keep just the latest immutable inputs and results. */
internal class ComposerHistory {
    val tokens = TokenHistory()
    private var previous: List<Message> = emptyList()
    private var checkpoints: List<Checkpoint> = emptyList()
    private var answer: Message? = null
    private var questions: Asked? = null
    var history: List<String> = emptyList()
        private set
    private var firstRead = 0
    var canCompact = false
        private set
    var changed: List<String> = emptyList()
        private set

    private fun sameHistory(next: List<Message>): Boolean {
        if (previous === next) return true
        if (previous.size != next.size) return false
        for (index in firstRead until next.size) {
            val a = previous[index]
            val b = next[index]
            if (a !== b && (a.role == "user" || b.role == "user")) return false
        }
        return true
    }

    fun read(state: ThreadState) {
        val messages = state.messages
        if (!sameHistory(messages)) {
            val recent = linkedSetOf<String>()
            firstRead = 0
            var compact = false
            for (index in messages.indices.reversed()) {
                val message = messages[index]
                if (message.role != "user" || message.notification != null || message.delegatedCompletion != null ||
                    message.senderThreadId != null) continue
                if (recent.size < 30 && message.text.isNotBlank()) recent.add(message.text)
                if (!compact && (message.attachments.isNotEmpty() || !isCompactCommand(message.text))) compact = true
                // Earlier messages can no longer affect either result, even if they are edited.
                if (compact && recent.size == 30) {
                    firstRead = index
                    break
                }
            }
            history = recent.toList()
            canCompact = compact
        }
        previous = messages
        if (checkpoints !== state.checkpoints) {
            checkpoints = state.checkpoints
            changed = buildSet { for (point in checkpoints) for (file in point.files) add(file.path) }.toList()
        }
    }

    fun askedIn(state: ThreadState): Asked? {
        val last = state.restsOn()
        if (answer !== last) {
            answer = last
            val found = last?.let { AgentQuestions.find(it.text) }
            questions = if (last == null || found.isNullOrEmpty()) null else Asked(last.id, found)
        }
        return questions
    }
}

/**
 * The conversation stream already brings the text, tasks and requests. During a live run
 * the sidebar's copy of those words doesn't change the composer. Retain the time when a
 * snooze is set, as the time of a wake can depend on it.
 */
internal fun sameWritingState(before: ThreadShell?, after: ThreadShell?): Boolean {
    if (before === after) return true
    if (before == null || after == null) return false
    if (before.activeRunId == null || before.snoozedUntil != null) return before == after
    return before.copy(
        latestVisibleMessage = after.latestVisibleMessage, itemCount = after.itemCount, updatedAt = after.updatedAt,
    ) == after
}

/** Runs off the main thread for every change of a conversation. */
internal fun factsOf(
    state: ThreadState, listed: ThreadShell?, config: ServerConfig?, now: Long, history: ComposerHistory = ComposerHistory(),
): ThreadFacts {
    history.read(state)
    val open = if (state.requests.isEmpty()) emptyMap() else state.requests.filter { it.status == "pending" }.associateBy { it.id }
    val pending = ArrayList<Pending>()
    for (request in open.values) {
        if (request.kind == "auth_refresh" || request.kind == "dynamic_tool_call") continue
        val item = state.items.lastOrNull { it.requestId == request.id } ?: state.rows.lastOrNull { it.item.requestId == request.id }?.item
        if (item != null) pending += Pending(item, request)
    }
    for (row in state.rows) {
        val status = waiting[row.item.type] ?: continue
        if (row.visibility == "local" && status.get(row.item) == "pending") pending += Pending(row.item)
    }
    val shell = listed ?: runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), state.thread) }.getOrNull()
    val latest = state.newestRun { it.status != "queued" && it.status != "rolled_back" }
    val failure = latest?.takeIf { it.status == "failed" }?.let { run -> state.items.lastOrNull { it.runId == run.id && it.type == "error" }?.failure.obj() }
    val recovery = state.thread["limitRecovery"].obj()?.takeIf { it["runId"].str() == latest?.id }
    val limit = if (failure?.get("class").str() == "usage_limit" && latest != null) UsageLimit(
        latest.id, recovery?.get("resetAt").str() ?: shell?.usageLimitResetAt ?: failure?.get("resetAt").str(),
        recovery?.get("autoResume").toString() == "true", recovery?.get("snooze").toString() == "true",
        latest.providerInstanceId ?: latest.modelSelection?.instanceId ?: shell?.modelSelection?.instanceId,
    ) else null
    val instance = shell?.modelSelection?.instanceId
    return ThreadFacts(
        control = state.control(history.tokens),
        pending = pending.sortedBy { order.indexOf(it.item.type) },
        shell = shell,
        live = state.live,
        loaded = state.sequence >= 0,
        hasRuns = state.runs.isNotEmpty(),
        forkRunId = state.forkableRun()?.id,
        latestRunId = latest?.id,
        latestCompleted = latest?.status == "completed",
        history = history.history,
        canCompact = history.canCompact,
        compactTokens = instance?.let { state.compactFirst(config, it, now, history.tokens) },
        limit = limit,
        workspaceMissing = failure?.get("code").str() == "t3_workspace_missing",
        movedAway = state.thread["handoff"].obj()?.get("status").str() == "completed",
        openRequests = open.keys,
        asked = if (pending.isEmpty()) history.askedIn(state) else null,
        changed = history.changed,
    )
}
