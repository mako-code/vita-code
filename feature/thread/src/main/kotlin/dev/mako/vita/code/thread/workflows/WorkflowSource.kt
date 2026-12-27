package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowGroups
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.WorkflowRunDetail
import dev.mako.vita.protocol.WorkflowSnapshot
import dev.mako.vita.protocol.applying
import dev.mako.vita.protocol.groups
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.with
import dev.mako.vita.protocol.workflowFeedOf
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The runs of one machine as last heard, or why they can't be read. */
@Immutable
data class WorkflowLive(val snapshot: WorkflowSnapshot? = null, val error: String? = null)

/** Drop the previous view before asking for the new session's list. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
fun EnvironmentConnection.workflows(): Flow<WorkflowLive> = chatAccess.flatMapLatest { access ->
    if (access == null) flowOf(WorkflowLive(error = say(R.string.thread_workflow_read_access, saved.label)))
    else workflows(access)
}

private fun EnvironmentConnection.workflows(access: ChatAccess): Flow<WorkflowLive> = flow {
    var now = access.workflows
    emit(WorkflowLive(now))
    follow("workflows.subscribe", buildJsonObject { put("changes", true) }).collect { frame ->
        val next = now.applying(frame.obj() ?: return@collect)
        now = next
        access.workflows = next
        emit(WorkflowLive(next))
    }
}.catch { error ->
    if (error !is RpcException) throw error
    emit(WorkflowLive(access.workflows, error.message ?: say(R.string.thread_did_not_say_why, saved.label)))
}.conflate().flowOn(Dispatchers.Default)

/** One run with its story. */
@Immutable
data class WorkflowRunView(
    val node: WorkflowNode? = null,
    /** Null until the steps have been read. */
    val rows: List<WorkflowRow>? = null,
    /** Lists cut a large result short. The run by itself has all of it. */
    val detail: WorkflowRunDetail? = null,
    val error: String? = null,
    /** There was an answer, also when it says there is no such run. */
    val settled: Boolean = false,
)

/**
 * A run and its steps. Steps do not move a run's own time, so one under way is read again on any change of the
 * list, and one that has ended only when it changes itself.
 */
internal fun EnvironmentConnection.workflowRun(runId: String, access: ChatAccess): Flow<WorkflowRunView> = channelFlow {
    val wants = Channel<Unit>(Channel.CONFLATED)
    val lock = Any()
    var live: WorkflowLive? = null
    var detail = access.runs[runId]
    var problem: String? = null
    var readFor: Any? = null
    var asked = false

    suspend fun publish() {
        val view = synchronized(lock) {
            val snapshot = live?.snapshot
            val groups: WorkflowGroups? = (snapshot ?: detail?.let { WorkflowSnapshot() })?.with(detail)?.groups()
            val node = groups?.find(runId)
            val listed = snapshot?.runs?.any { it.runId == runId } == true
            WorkflowRunView(
                node, node?.let { found -> detail?.let { workflowFeedOf(found, it) } }, detail, problem ?: live?.error.takeIf { node == null },
                settled = listed || detail != null || asked,
            )
        }
        send(view)
    }

    if (detail != null) publish()
    launch {
        workflows(access).collect { next ->
            val run = next.snapshot?.runs?.find { it.runId == runId }
            val moment: Any? = if (run?.endedAt == null) next.snapshot else run.updatedAt
            val stale = synchronized(lock) {
                live = next
                (readFor != moment).also { readFor = moment }
            }
            publish()
            if (stale || next.error != null) wants.trySend(Unit)
        }
    }
    for (want in wants) {
        try {
            val answer = WireJson.decodeFromJsonElement(WorkflowRunDetail.serializer(), call("workflows.get", buildJsonObject { put("runId", runId) }))
            access.runs[runId] = answer
            synchronized(lock) { detail = answer; problem = null; asked = true }
        } catch (error: RpcException) {
            synchronized(lock) { problem = error.message; asked = true }
        } catch (_: IOException) {
            // The list starts again with the connection, and then this is read again too.
            synchronized(lock) { readFor = null }
        }
        publish()
    }
}.conflate().flowOn(Dispatchers.Default)

/** Whether the session may answer, resume and cancel. While offline or unknown the machine has the last word. */
@Composable
internal fun mayOperate(connection: EnvironmentConnection): Boolean {
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    return scopes == null || scopes.allow(Scope.OrchestrationOperate)
}

@Composable
internal fun isOnline(connection: EnvironmentConnection): Boolean {
    val link by connection.link.collectAsStateWithLifecycle()
    return link == Link.Online
}

/** The time, moving often enough for "3m ago". */
@Composable
internal fun rememberMinute(clock: () -> Long = System::currentTimeMillis): Long {
    val owner = LocalLifecycleOwner.current
    val now by produceState(clock(), owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = clock()
                delay(20_000)
            }
        }
    }
    return now
}

/** Goes up with every try, so that what is keyed on it starts again. */
@Composable
internal fun rememberTries(): Pair<Int, () -> Unit> {
    var tries by remember { mutableIntStateOf(0) }
    return tries to { tries++ }
}
