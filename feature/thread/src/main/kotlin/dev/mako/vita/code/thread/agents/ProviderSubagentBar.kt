package dev.mako.vita.code.thread

import dev.mako.vita.protocol.Shell
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.effortLabel
import dev.mako.vita.protocol.formatModelSlugName
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.runlessRoot
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.subagentStatusLabel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Stands where the composer would, in the thread of an agent that its provider runs by itself. */
@Composable
fun ProviderSubagentBar(host: ThreadHost, modifier: Modifier = Modifier) {
    val shell by host.parts.shell.collectAsStateWithLifecycle()
    val config by host.connection.config.collectAsStateWithLifecycle()
    val root by remember(host) {
        host.states.map { state -> state.runlessRoot() }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val thread = shell ?: return
    val catalog = remember(config, thread.projectId) { ModelCatalog.of(config, thread.projectId, host.cwd) }
    val selection = thread.modelSelection
    val model = catalog.model(selection)?.name ?: formatModelSlugName(selection.model)
    val about = listOfNotNull(model, catalog.effortLabel(selection)).joinToString(" · ")
    val word = root?.let { subagentStatusLabel(if (it.status == "rolled_back") "cancelled" else it.status) } ?: ThreadWords.current.starting()
    val parent = thread.lineage.parentThreadId
    val parentTitle by remember(host, parent) {
        host.connection.shell.map { it.parentTitle(parent) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(host.connection.shell.value.parentTitle(parent))
    val started = parentTitle?.let { say(R.string.thread_panel_started_by, it) }
    val failed = root?.status == "failed"
    // Keep the status and elapsed time readable before fitting the parent and work actions.
    FlowRow(
        modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).background(Vita.colors.raised, Shapes.card)
            .heightIn(min = 64.dp).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.semantics(mergeDescendants = true) { contentDescription = listOfNotNull(say(R.string.thread_subagent_it_runs_on_its_own, about, word), started).joinToString(" ") },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(about, Vita.type.label, maxLines = 2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(word, Vita.type.small, color = if (failed) Vita.colors.rose else Vita.colors.muted, maxLines = 1)
                root?.let { node: ExecutionNode -> if (isRunning(node.status) || node.status == "completed" || failed) Elapsed(host, node.startedAt, node.completedAt, isRunning(node.status)) }
            }
            // Narrow enough to leave the way back beside it.
            if (started != null) Text(started, Vita.type.small, Modifier.widthIn(max = 200.dp), color = Vita.colors.faint, maxLines = 1)
        }
        if (catalog.provider(selection.instanceId)?.driver == "antigravity") Word(say(R.string.thread_work), onClick = host::openNativeWork)
        if (parent != null) Word(
            say(R.string.thread_open_parent),
            Modifier.semantics { contentDescription = listOfNotNull(say(R.string.thread_open_parent), parentTitle).joinToString(", ") },
        ) {
            host.navigator.openParent(Route.Thread(host.environmentId, parent, parentTitle.orEmpty()))
        }
    }
}

private fun Shell.parentTitle(id: String?): String? = id?.let { threads[it] }?.title?.takeIf { it.isNotBlank() }

internal suspend fun EnvironmentConnection.nativeChildWork(threadId: String): List<JsonObject> =
    call("orchestration.getNativeChildWork", buildJsonObject { put("threadId", threadId) }).obj()?.get("children").arr().orEmpty().mapNotNull { it.obj() }.once("agents of an agent") { it["conversationId"].str().orEmpty() }

private fun words(type: String) = type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

/** What the children of a provider's own agent did, read once and again on request. */
internal fun ThreadHost.openNativeWork() = navigator.sheet {
    var children by remember { mutableStateOf<List<JsonObject>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var reads by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf(true) }
    LaunchedEffect(reads) {
        reading = true
        problem = null
        try {
            children = connection.nativeChildWork(threadId)
        } catch (_: IOException) {
            problem = say(R.string.thread_isnt_connected, machine)
        } catch (error: RpcException) {
            problem = if (error.errorTag == "OrchestrationV2GetNativeChildWorkError") say(R.string.thread_could_not_read_what_this_agents, machine) else error.message
        }
        reading = false
    }
    Panel(say(R.string.thread_subagent_work), say(R.string.thread_read_only_these_agents_take_no)) {
        val all = children
        val error = problem
        // A failed reload must show its error even when the previous transcript was scrolled down.
        key(error) {
            SelectionContainer(Modifier.weight(1f, fill = false)) {
                LazyColumn(contentPadding = PaddingValues(vertical = if (all.isNullOrEmpty()) 0.dp else 4.dp)) {
                    if (error != null) item { Text(error, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.rose) }
                    when {
                        all == null -> if (error == null) item { LoadingRows() }
                        all.isEmpty() -> item { Note(say(R.string.thread_the_provider_has_no_record_of)) }
                        else -> items(all, key = { it["conversationId"].str().orEmpty() }) { NativeChild(it) }
                    }
                }
            }
        }
        Button(say(R.string.thread_refresh), Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), Tone.Quiet, enabled = !reading) { reads++ }
    }
}

@Composable
private fun NativeChild(child: JsonObject) {
    val colors = Vita.colors
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(child["role"].str()?.ifBlank { null } ?: say(R.string.thread_subagent), Vita.type.row)
        Text(child["prompt"].str().orEmpty(), Vita.type.small, color = colors.muted)
        if (child["truncated"].bool() == true) Text(say(R.string.thread_earlier_steps_are_not_shown), Vita.type.small, color = colors.faint)
        val steps = child["steps"].arr() ?: return@Column Text(say(R.string.thread_no_transcript_yet), Vita.type.small, color = colors.faint)
        steps.mapNotNull { it.obj() }.forEach { step ->
            val status = step["status"].str()?.takeIf { it != "DONE" }?.let { " · ${words(it)}" }.orEmpty()
            Text(words(step["type"].str().orEmpty()) + status, Vita.type.label, Modifier.padding(top = 4.dp))
            step["toolCalls"].arr().orEmpty().mapNotNull { it.obj() }.forEach { call ->
                Text("${call["name"].str().orEmpty()} ${call["input"].str().orEmpty()}", Vita.type.code, Modifier.fillMaxWidth().background(colors.lifted, Shapes.tile).padding(12.dp))
            }
            step["text"].str()?.ifBlank { null }?.let { Text(it, Vita.type.small, color = colors.muted) }
        }
    }
}
