package dev.mako.vita.code.composer

import dev.mako.vita.protocol.homePath
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withStarted
import dev.mako.vita.code.data.AskedCard
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalLifted
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** The card for one thing a thread waits for, with the one way there is to answer it. */
@Composable
internal fun PendingRequest(
    connection: EnvironmentConnection,
    threadId: String,
    shown: Pending,
    approvals: Int,
    may: Boolean,
    answering: Answering,
    model: ModelSelection?,
    unsent: Boolean,
    pasted: PastedSecret? = null,
    onPasted: () -> Unit = {},
    denied: Boolean = !may,
) {
    val view = LocalView.current
    val open = may && answering.done == null
    when (shown.item.type) {
        "approval_request" -> ApprovalCard(shown.item, shown.request, approvals, may, answering, denied, requestTarget(connection, threadId)) { decision ->
            connection.dispatch("runtime-request.respond") { put("threadId", threadId); put("requestId", shown.item.requestId); put("decision", decision) }
            Haptics.commit(view)
        }
        "user_input_request" -> QuestionCard(connection, threadId, shown.item, shown.request, open, answering, model)
        "secret_request" -> SecretCard(connection, shown.item, open, answering, pasted, onPasted)
        "link_request" -> LinkCard(connection, shown.item, open, answering)
        "handoff_request" -> HandoffCard(connection, shown.item, open, unsent, answering)
        "feedback_request" -> ReportCard(connection, shown.item, open, answering)
    }
}

/** The computer a request is about, with the folder its thread works in where that is known. */
@Composable
private fun requestTarget(connection: EnvironmentConnection, threadId: String): String {
    val shell by connection.shell.collectAsStateWithLifecycle()
    val thread = shell.threads[threadId]
    val folder = thread?.worktreePath ?: shell.projects[thread?.projectId]?.workspaceRoot
    return if (folder == null) stringResource(R.string.composer_request_on, connection.saved.label) else stringResource(R.string.composer_request_on_in, connection.saved.label, homePath(folder))
}

/** What each card asks, and how many approvals wait with it. */
private val asked = LruCache<String, Pair<Pending, Int>>(24)

/**
 * What a thread asks and the way to answer it, for a card of another screen. It draws no frame. An
 * answered request stays as it was, with the answer on its button, until another takes its place or
 * the card is taken away.
 */
@Composable
fun RequestAnswer(environmentId: String, threadId: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val graph = LocalGraph.current
    val all by graph.environments.connections.collectAsStateWithLifecycle()
    val connection = remember(all, environmentId) { all?.find { it.id == environmentId } } ?: return
    val name = "$environmentId/$threadId"
    if (LocalLifted.current) {
        // A copy of a card that is on screen. What that one shows is there at once, so it has its height in its first frame.
        val seen = asked[name] ?: return
        CompositionLocalProvider(RequestInset provides 0.dp) {
            Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) { PendingRequest(connection, threadId, seen.first, seen.second, false, rememberAnswering(connection, seen.first.item.id), null, false) }
        }
        return
    }
    key(connection, threadId) {
        val scopes by connection.scopes.collectAsStateWithLifecycle()
        val link by connection.link.collectAsStateWithLifecycle()
        val owner = LocalLifecycleOwner.current
        // It ends once the computer has no such thread. Then nothing is asked any more, whatever was asked last.
        var gone by remember { mutableStateOf(false) }
        val facts by produceState<ThreadFacts?>(null, owner) {
            connection.thread(threadId).conflate().collect { state ->
                val read = withContext(Dispatchers.Default) { factsOf(state, connection.shell.value.threads[threadId], connection.config.value, System.currentTimeMillis()) }
                // It goes on listening while nobody sees the card, and tells the newest once somebody does.
                owner.lifecycle.withStarted { value = read }
            }
            graph.asked.keep(environmentId, threadId, null)
            owner.lifecycle.withStarted { gone = true }
        }
        // What was asked last, unless that has been answered elsewhere and the list names another request by now.
        val kept = remember { graph.asked.of(environmentId, threadId)?.takeIf { card -> connection.shell.value.threads[threadId]?.pendingRuntimeRequest?.id.let { it == null || it == card.request?.get("id").str() } } }
        var last by remember { mutableStateOf(kept?.pending()) }
        val place = remember { RequestPlace() }
        val next = facts?.pending?.firstOrNull()
        LaunchedEffect(next?.item?.id) { if (next != null) last = next }
        val shown = if (gone) null else next ?: last
        val approvals = facts?.approvals?.size ?: kept?.approvals ?: 1
        if (facts?.loaded == true) LaunchedEffect(next, approvals) { withContext(Dispatchers.Default) { graph.asked.keep(environmentId, threadId, next?.kept(environmentId, threadId, approvals)) } }
        // It has only just been opened. An answer then waits for the computer.
        var comes by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { delay(ComesMs); comes = false }
        val denied = scopes?.allow(Scope.OrchestrationOperate) == false
        SideEffect { if (shown != null) asked.put(name, shown to approvals) }
        val entries by graph.outbox.entries.collectAsStateWithLifecycle()
        CompositionLocalProvider(RequestInset provides 0.dp) {
            if (shown == null) {
                if (facts?.loaded != true && !gone) Waiting(modifier)
                return@CompositionLocalProvider
            }
            // The card's height follows at once, because the list around it moves everything below on one spring.
            AnimatedContent(
                shown.item.id, modifier.fillMaxWidth(), label = "request",
                transitionSpec = { fadeIn(Springs.settle()).togetherWith(fadeOut(Springs.quick())).using(SizeTransform(clip = false) { _, _ -> snap() }) },
            ) { id ->
                val one = remember(id) { shown }
                val now = if (shown.item.id == id) shown else one
                val answering = rememberAnswering(connection, id, place)
                LeavesAnswered(answering)
                Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PendingRequest(
                        connection, threadId, now, approvals, !denied && (link == Link.Online || comes && link !is Link.Blocked), answering, null,
                        entries.any { it.environmentId == environmentId && it.threadId == threadId }, denied = denied,
                    )
                    // Nobody waits for this answer any more, so what to do next is decided in the thread.
                    val gone = now.item.type == "approval_request" && now.request?.responseCapability?.get("type").str().let { it != null && it != "live" }
                    if (gone) Button(stringResource(R.string.composer_open_thread), Modifier.fillMaxWidth().padding(horizontal = 12.dp), Tone.Quiet, onClick = onOpen)
                }
            }
        }
    }
}

private fun Pending.kept(environmentId: String, threadId: String, approvals: Int) = AskedCard(
    environmentId, threadId, WireJson.encodeToJsonElement(TurnItem.serializer(), item).jsonObject, request?.let { WireJson.encodeToJsonElement(RuntimeRequest.serializer(), it).jsonObject }, approvals,
)

private fun AskedCard.pending(): Pending? = runCatching { Pending(WireJson.decodeFromJsonElement(TurnItem.serializer(), item), request?.let { WireJson.decodeFromJsonElement(RuntimeRequest.serializer(), it) }) }.getOrNull()

@Composable
private fun Waiting(modifier: Modifier) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(150); slow = true }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(0.5f to 20.dp, 1f to 44.dp, 1f to 48.dp).forEach { (width, height) ->
            if (slow) Skeleton(Modifier.fillMaxWidth(width).height(height)) else androidx.compose.foundation.layout.Spacer(Modifier.height(height))
        }
    }
}
