package dev.mako.vita.protocol

import kotlinx.collections.immutable.toPersistentList
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The delta does not extend the text this device holds, so the thread has to be read again. */
class TextGapException : Exception("Streamed text does not line up")

/** Every kind of entry this app can show. Kinds from newer servers are left out of the conversation. */
val KnownItemTypes: Set<String> = setOf(
    "user_message", "assistant_message", "reasoning", "command_execution", "file_change", "file_search", "web_search",
    "dynamic_tool", "subagent", "approval_request", "user_input_request", "proposed_plan", "todo_list", "checkpoint",
    "run_interrupt_request", "run_interrupt_result", "system_notice", "error", "compaction", "handoff", "notification",
    "fork", "thread_created", "secret_request", "link_request", "handoff_request", "feedback_request",
)

/** Applies one item of a thread's stream. Pure, so a thread can be rebuilt from any saved point. */
fun ThreadState.reduce(item: JsonObject): ThreadState {
    val sequence = item["sequence"].long()
    if (sequence != null && sequence <= this.sequence) return this
    return when (item["kind"].str()) {
        "snapshot" -> threadStateOf(item)
        "synchronized" -> copy(live = true, eventLogId = item["eventLogId"].str() ?: eventLogId)
        "event" -> event(item["event"].obj() ?: return this).copy(sequence = sequence ?: this.sequence)
        "text-delta" -> textDelta(item).copy(sequence = sequence ?: this.sequence)
        else -> if (sequence == null) this else copy(sequence = sequence)
    }
}

/** Reads a snapshot, whether it came over the socket, over HTTP or from storage. */
fun threadStateOf(snapshot: JsonObject): ThreadState {
    val projection = snapshot["projection"].obj() ?: JsonObject(emptyMap())
    val thread = projection["thread"].obj() ?: JsonObject(emptyMap())
    val threadId = thread["id"].str()
    val messages = projection["messages"].decodeEach(Message.serializer()).once("messages") { it.id }
    val checkpoints = projection["checkpoints"].decodeEach(Checkpoint.serializer())
    val subagents = projection["subagents"].decodeEach(Subagent.serializer()).once("agents of a thread") { it.id }
    val bodies = bodiesOf(messages, checkpoints, subagents)
    val rows = projection["visibleTurnItems"].decodeRows().once("entries") { it.sourceThreadId to it.sourceItemId }.map { row ->
        // Rows of a parent thread belong to records this snapshot does not have.
        if (row.visibility != "local" && row.sourceThreadId != threadId) row else row.restored(bodies)
    }
    val rest = projection["turnItems"].decodeItems().map { it.restored(bodies) }
    val items = if (snapshot["turnItemsOmitLocalVisible"].bool() == true) {
        rows.filter { it.visibility == "local" || it.sourceThreadId == threadId }.map { it.item } + rest
    } else {
        rest
    }
    val cursor = snapshot["historyCursor"].str()
    val more = snapshot["hasMoreHistory"].bool() == true
    return ThreadState(
        sequence = snapshot["snapshotSequence"].long() ?: 0,
        thread = thread,
        runs = projection["runs"].decodeEach(Run.serializer()).once("turns") { it.id }.sortedBy { it.ordinal },
        attempts = projection["attempts"].decodeEach(RunAttempt.serializer()),
        requests = projection["runtimeRequests"].decodeEach(RuntimeRequest.serializer()),
        subagents = subagents,
        messages = messages,
        items = items,
        rows = rows,
        historyCursor = cursor.takeIf { more },
        partial = more || cursor != null,
        latestLocalOrdinal = snapshot["latestLocalTurnOrdinal"].long(),
        providerSessions = projection["providerSessions"].objects(),
        providerThreads = projection["providerThreads"].objects(),
        providerTurns = projection["providerTurns"].objects(),
        nodes = projection["nodes"].decodeEach(ExecutionNode.serializer()),
        checkpoints = checkpoints,
        checkpointScopes = projection["checkpointScopes"].objects(),
        plans = projection["plans"].objects(),
        transfers = projection["contextTransfers"].decodeEach(ContextTransfer.serializer()),
        gaps = listOfNotNull(snapshot["historyGapCursor"].str()?.let { gapBelowPrompt(rows, it) }),
        topSeam = if (cursor == null) null else oldestSeam(rows),
        eventLogId = snapshot["eventLogId"].str(),
    )
}

/** The window leads with its newest turn's prompt. The rows after the gap start its seam. */
private fun gapBelowPrompt(rows: List<TimelineRow>, cursor: String): HistoryGap? {
    val prompt = rows.firstOrNull()?.item ?: return null
    val seam = rows.drop(1).firstOrNull { it.item.type != "run_interrupt_request" } ?: return null
    return HistoryGap(
        seam.sourceItemId, seam.item.ordinal, prompt.ordinal, cursor,
        prompt.runId?.takeIf { it == seam.item.runId },
    )
}

private fun ThreadState.event(event: JsonObject): ThreadState {
    val payload = event["payload"].obj() ?: return this
    return when (event["type"].str()) {
        "run.created", "run.updated" -> {
            val run = payload.decode(Run.serializer())
            val wasQueued = runs.lastOrNull { it.id == run.id }?.status == "queued"
            val next = copy(runs = runs.upsert(run) { it.id }).filterRows()
            if (wasQueued && run.status != "queued") next.restoreQueued(run.id) else next
        }
        "run-attempt.created", "run-attempt.updated" ->
            copy(attempts = attempts.upsert(payload.decode(RunAttempt.serializer())) { it.id }).filterRows()
        "node.updated" -> copy(nodes = nodes.upsert(payload.decode(ExecutionNode.serializer())) { it.id })
        "subagent.updated" -> {
            val agent = payload.decode(Subagent.serializer())
            copy(subagents = subagents.upsert(agent.restored(subagents.lastOrNull { it.id == agent.id })) { it.id })
        }
        "runtime-request.updated" -> copy(requests = requests.upsert(payload.decode(RuntimeRequest.serializer())) { it.id })
        "message.updated" -> copy(messages = messages.upsert(payload.decode(Message.serializer())) { it.id })
        "turn-item.updated" -> if (payload["type"].str() in KnownItemTypes) turnItem(payload.decode(TurnItem.serializer())) else this
        "plan.updated" -> copy(plans = plans.upsertObject(payload))
        "context-transfer.created", "context-transfer.updated" -> copy(transfers = transfers.upsert(payload.decode(ContextTransfer.serializer())) { it.id })
        "checkpoint-scope.created" -> copy(checkpointScopes = checkpointScopes.upsertObject(payload))
        "checkpoint.captured" -> copy(checkpoints = checkpoints.upsert(payload.decode(Checkpoint.serializer())) { it.id })
        "provider-session.attached", "provider-session.updated" -> copy(providerSessions = providerSessions.upsertObject(payload))
        "provider-session.detached" -> {
            val gone = payload["providerSessionId"].str() ?: payload["id"].str()
            copy(providerSessions = providerSessions.filter { it["id"].str() != gone })
        }
        "provider-thread.updated" -> {
            val waiting = payload["nativeThreadRef"].obj() == null && payload["status"].str() == "not_loaded"
            val mine = payload["appThreadId"].str() == thread["id"].str() && !waiting
            copy(
                thread = if (mine) JsonObject(thread + ("activeProviderThreadId" to payload.getValue("id"))) else thread,
                providerThreads = providerThreads.upsertObject(payload),
            )
        }
        "provider-turn.updated" -> {
            // An update that carries no usage does not mean the usage is gone.
            val usage = providerTurns.lastOrNull { it["id"] == payload["id"] }?.get("tokenUsage")
            val turn = if (usage != null && payload["tokenUsage"].obj() == null) JsonObject(payload + ("tokenUsage" to usage)) else payload
            copy(providerTurns = providerTurns.upsertObject(turn))
        }
        "thread.pull-request-link-updated" -> this
        "thread.visit-recorded" -> copy(thread = JsonObject(thread + payload.filterKeys { it == "lastVisitedAt" || it == "opens" }))
        null -> this
        else -> if (event["type"].str()!!.startsWith("thread.")) copy(thread = payload) else this
    }
}

private fun ThreadState.turnItem(incoming: TurnItem): ThreadState {
    val index = items.indexOfLast { it.id == incoming.id }
    val previous = items.getOrNull(index)
    var item = incoming.restored(bodies())
    if (previous?.deferredWork != null) item = item.copy(deferredWork = previous.deferredWork)
    // The text already on screen stays while the mark still asks for the full one.
    if (item.type == "reasoning" && item.textOmitted && previous?.type == "reasoning" && !previous.textOmitted &&
        previous.text.orEmpty().length > item.text.orEmpty().length && previewMatches(item.text.orEmpty(), previous.text.orEmpty())
    ) {
        item = item.copy(text = previous.text)
    }
    if (partial && index == -1 && isOutsideWindow(item)) return this
    var next = copy(
        items = if (index == -1) items + item else items.replaced(index, item),
        latestLocalOrdinal = if (partial) maxOf(latestLocalOrdinal ?: -1, item.ordinal) else latestLocalOrdinal,
    )
    if (item.type == "run_interrupt_request" || previous?.type == "run_interrupt_request") next = next.filterRows()
    return if (next.shows(item)) next.showItem(item) else next.hideItem(item.id)
}

private fun ThreadState.hideItem(id: String): ThreadState =
    if (rows.any { it.sourceItemId == id }) copy(rows = rows.filter { it.sourceItemId != id }) else this

/** An update to an entry older than the loaded part is dropped; that part arrives with its page. */
private fun ThreadState.isOutsideWindow(item: TurnItem): Boolean {
    if (item.runId != null && runs.any { it.id == item.runId && it.unfinished }) return false
    if (rows.any { it.sourceItemId == item.id }) return false
    val local = rows.filter { it.visibility == "local" }
    if (item.runId != null && local.any { it.item.runId == item.runId && it.item.ordinal <= item.ordinal }) return false
    if (latestLocalOrdinal != null && item.ordinal <= latestLocalOrdinal) return true
    val oldest = local.minOfOrNull { it.item.ordinal }
    return oldest != null && item.ordinal < oldest
}

internal fun ThreadState.shows(item: TurnItem): Boolean {
    val run = item.runId?.let { id -> runs.lastOrNull { it.id == id } }
    if (run?.status == "rolled_back") return false
    if (item.type == "user_message" && item.inputIntent == "queued_turn" && run?.held == true) return false
    // A stop the user asked for shows its result. One that only made way for a steer does not.
    return !(
        item.type == "run_interrupt_result" && item.nodeId != null &&
            attempts.any { it.runId == item.runId && it.rootNodeId == item.nodeId && it.status == "superseded" } &&
            items.none { it.type == "run_interrupt_request" && it.status != "cancelled" && it.runId == item.runId }
        )
}

/** Only these runs, or a replaced attempt, can hide a row, so most updates need no look at the rows. */
private fun ThreadState.filterRows(): ThreadState {
    if (runs.none { it.status == "rolled_back" || it.held } && attempts.none { it.status == "superseded" }) return this
    val kept = rows.filter { it.visibility != "local" || shows(it.item) }
    return if (kept.size == rows.size) this else copy(rows = kept)
}

private fun ThreadState.restoreQueued(runId: String): ThreadState =
    items.filter { it.runId == runId && it.type == "user_message" && it.inputIntent == "queued_turn" && shows(it) }
        .fold(this) { state, item -> state.showItem(item) }

private fun ThreadState.showItem(item: TurnItem): ThreadState {
    val index = rows.indexOfLast { it.sourceItemId == item.id }
    val before = rows.getOrNull(index)
    val row = TimelineRow(visibility = "local", sourceThreadId = item.threadId, sourceItemId = item.id, item = item, workAnchorId = before?.workAnchorId)
    if (before != null && before.visibility == "local" && before.item.ordinal == item.ordinal) {
        return copy(rows = rows.replaced(index, row))
    }
    val others = if (index == -1) rows else rows.filterIndexed { at, _ -> at != index }
    val at = others.indexOfFirst {
        it.visibility == "local" &&
            (it.item.ordinal > item.ordinal || (it.item.ordinal == item.ordinal && it.item.id > item.id))
    }
    return copy(rows = if (at == -1) others + row else others.subList(0, at) + row + others.subList(at, others.size))
}

private fun ThreadState.textDelta(delta: JsonObject): ThreadState {
    val id = delta["id"].str() ?: return this
    val offset = delta["offset"].long()?.toInt() ?: return this
    val chunk = delta["chunk"].str() ?: return this
    val done = delta["done"].bool() == true
    val mirror = delta["mirrorItemId"].str()
    val at = (delta["mirrorUpdatedAt"] ?: delta["updatedAt"] ?: delta["occurredAt"]).str()?.let { runCatching { isoMillis(it) }.getOrNull() }
    return when (delta["target"].str()) {
        "message" -> {
            val index = messages.indexOfLast { it.id == id }
            val message = messages.getOrNull(index) ?: throw TextGapException()
            if (!message.streaming || message.text.length != offset) throw TextGapException()
            val text = message.text + chunk
            val next = copy(messages = messages.replaced(index, message.copy(text = text, streaming = !done, updatedAt = at ?: message.updatedAt)))
            if (mirror == null) next else next.extendItem(mirror, offset, done, at) { before ->
                // The two views of a streamed answer normally share a prefix. Keep one copy of the growing string.
                if (before == message.text) text else before + chunk
            }
        }
        "turn-item" -> extendItem(id, offset, done, at) { it + chunk }
        "plan" -> if (mirror == null) this else extendItem(mirror, offset, done, at) { it + chunk }
        else -> this
    }
}

private inline fun ThreadState.extendItem(id: String, offset: Int, done: Boolean, at: Long?, append: (String) -> String): ThreadState {
    val index = items.indexOfLast { it.id == id }
    val item = items.getOrNull(index) ?: throw TextGapException()
    val isPlan = item.type == "proposed_plan"
    val before = (if (isPlan) item.markdown else item.text).orEmpty()
    if (!item.streaming || before.length != offset) throw TextGapException()
    val extended = item.copy(
        text = if (isPlan) item.text else append(before),
        markdown = if (isPlan) append(before) else item.markdown,
        streaming = !done,
        status = if (done) "completed" else item.status,
        completedAt = if (done) at ?: item.completedAt else item.completedAt,
        updatedAt = at ?: item.updatedAt,
    )
    val next = copy(items = items.replaced(index, extended))
    return if (next.shows(extended)) next.showItem(extended) else next
}

internal fun TimelineRow.restored(from: BodySource): TimelineRow = item.restored(from).let { if (it === item) this else copy(item = it) }

/** A streamed answer can replace the same message, item and row hundreds of times.
 * Keep small lists flat and share the untouched parts of a long history between frames. */
internal fun <T> List<T>.replaced(index: Int, value: T): List<T> =
    if (size >= 96) toPersistentList().replacingAt(index, value)
    else toMutableList().also { it[index] = value }

private inline fun <T> List<T>.upsert(value: T, key: (T) -> String): List<T> {
    val id = key(value)
    val index = indexOfLast { key(it) == id }
    return if (index == -1) this + value else replaced(index, value)
}

private fun List<JsonObject>.upsertObject(value: JsonObject) = upsert(value) { it["id"].str().orEmpty() }

internal fun <T> JsonObject.decode(serializer: DeserializationStrategy<T>): T = WireJson.decodeFromJsonElement(serializer, this)

internal fun <T> JsonElement?.decodeEach(serializer: DeserializationStrategy<T>): List<T> =
    (this as? JsonArray).orEmpty().map { WireJson.decodeFromJsonElement(serializer, it) }

private fun JsonElement?.decodeItems(): List<TurnItem> =
    (this as? JsonArray).orEmpty().filter { it.obj()?.get("type").str() in KnownItemTypes }.map { WireJson.decodeFromJsonElement(TurnItem.serializer(), it) }

internal fun JsonElement?.decodeRows(): List<TimelineRow> = (this as? JsonArray).orEmpty()
    .filter { it.obj()?.get("item").obj()?.get("type").str() in KnownItemTypes }
    .map { WireJson.decodeFromJsonElement(TimelineRow.serializer(), it) }

private fun JsonElement?.objects(): List<JsonObject> = arr().orEmpty().mapNotNull { it.obj() }
