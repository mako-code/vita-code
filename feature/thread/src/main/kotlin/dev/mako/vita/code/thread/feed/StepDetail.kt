package dev.mako.vita.code.thread

import dev.mako.vita.protocol.review.peekFiles
import dev.mako.vita.protocol.FileChange
import dev.mako.vita.code.ui.DiffCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.commandDisplayText
import dev.mako.vita.protocol.commandHighlightLanguage
import dev.mako.vita.protocol.isJsonToolText
import dev.mako.vita.protocol.isRead
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.rawDetail
import dev.mako.vita.protocol.readPaths
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadReadTarget
import dev.mako.vita.protocol.toolArgumentLanguage
import dev.mako.vita.protocol.toolCallLines
import dev.mako.vita.protocol.turnItemOutputText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An entry with what the wire left out, on its way here. */
@Immutable
internal data class Whole(val item: TurnItem, val loading: Boolean = false, val problem: String? = null, /** The computer has no more of it than this. */ val gone: Boolean = false)

@Composable
internal fun rememberWhole(host: ThreadHost, step: FeedActivity): Pair<Whole, () -> Unit> {
    var round by remember { mutableIntStateOf(0) }
    val whole by produceState(Whole(step.item, loading = step.fetchesDetail), step.item, round) {
        if (!step.fetchesDetail) {
            value = Whole(step.item)
            return@produceState
        }
        // What is shown stays while a newer version loads.
        value = value.copy(loading = true, problem = null)
        value = try {
            val full = host.session.detail(step.row.sourceThreadId, step.item)
            if (full == null) Whole(step.item, gone = true) else Whole(full)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Whole(step.item, problem = error.message?.let { say(R.string.thread_couldnt_load_output, it) } ?: say(R.string.thread_couldnt_load_output_there_is_no))
        }
    }
    return whole to { round++ }
}

/** Everything about a step, right below its line. */
@Composable
internal fun StepDetail(host: ThreadHost, step: FeedActivity, modifier: Modifier) {
    val item = step.item
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            item.type == "command_execution" -> CommandDetail(host, step)
            step.isRead -> {
                val (whole, retry) = rememberWhole(host, step)
                CodeTile(remember(whole.item) { readPaths(whole.item).joinToString("\n") }.ifEmpty { say(R.string.thread_no_files_named) }, null, color = Vita.colors.muted)
                ToolImages(host, whole.item, step.row.sourceThreadId, Modifier.fillMaxWidth())
                State(whole, retry)
            }
            item.type == "reasoning" -> {
                val (whole, retry) = rememberWhole(host, step)
                Prose(whole.item.text.orEmpty())
                State(whole, retry)
            }
            item.type == "dynamic_tool" -> ToolDetail(host, step)
            item.type == "file_search" || item.type == "web_search" -> {
                val found = remember(item) { turnItemOutputText(item) }
                item.pattern?.takeIf { it.isNotBlank() }?.let { CodeTile(it, null, color = Vita.colors.muted) }
                if (item.type == "web_search" && item.patterns.isNotEmpty()) CodeTile(item.patterns.joinToString("\n"), null, color = Vita.colors.muted)
                if (found != null) CodeTile(found, null) else Words(say(R.string.thread_no_results))
            }
            item.type == "file_change" -> FileChangeDetail(host, step)
            item.type == "notification" -> {
                val (whole, retry) = rememberWhole(host, step)
                turnItemOutputText(whole.item)?.let { CodeTile(it, null) }
                State(whole, retry)
            }
            item.type == "error" -> Words(step.detail ?: step.summary)
            item.type == "approval_request" -> CodeTile(item.prompt.orEmpty(), null)
            item.type == "run_interrupt_result" || item.type == "system_notice" -> Words(step.detail ?: step.summary)
            else -> CodeTile(remember(step) { rawDetail(step.row) }, "json")
        }
    }
}

@Composable
private fun Words(text: String) = Text(text, Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)

@Composable
private fun State(whole: Whole, retry: () -> Unit) {
    if (whole.gone) {
        // Computers clean up after themselves, so this is no failure and asking again brings nothing.
        Words(say(if (whole.item.outputExpired) R.string.thread_result_deleted else R.string.thread_output_is_no_longer_available))
    } else if (whole.problem != null) {
        Words(whole.problem)
        Word(say(R.string.thread_try_again), color = Vita.colors.muted, onClick = retry)
    } else if (whole.loading) {
        Words(say(R.string.thread_loading_output))
    }
}

@Composable
internal fun Prose(text: String, linked: Boolean = false) {
    val blocks by produceState(emptyList<MdBlock>(), text, linked) {
        value = withContext(Dispatchers.Default) {
            // As with linked answers, the files and pictures belong to another computer.
            if (linked) parseMarkdown(text, MdOptions(files = false)).filterNot { it is MdBlock.Media } else parseMarkdown(text)
        }
    }
    Column(Modifier.padding(horizontal = 12.dp)) { blocks.take(200).forEach { MarkdownBlock(it) } }
}

@Composable
private fun CommandDetail(host: ThreadHost, step: FeedActivity) {
    val item = step.item
    val command = item.input.str().orEmpty()
    val shown = remember(command) { commandDisplayText(command) }
    if (shown.isNotBlank()) CodeTile(shown, remember(command) { if (commandHighlightLanguage(command) == "powershell") "powershell" else "bash" }, maxHeight = 200.dp)
    CommandOutput(host, item, step.row.sourceThreadId)
    val exit = item.exitCode
    if (exit != null && exit != 0) Text(say(R.string.thread_exit, exit), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.rose)
}

@Composable
private fun ToolDetail(host: ThreadHost, step: FeedActivity) {
    val (whole, retry) = rememberWhole(host, step)
    val item = whole.item
    val target = remember(item) { threadReadTarget(item, host.environmentId) }
    if (target != null) {
        Word(target.title?.let { say(R.string.thread_open_2, it) } ?: say(R.string.thread_open_thread), Modifier) {
            if (host.graph.environments.find(target.environmentId) != null) host.navigator.open(Route.Thread(target.environmentId, target.threadId, target.title.orEmpty()))
            else host.openLinkedThread(host.environmentId, target.environmentId, target.threadId, target.title.orEmpty())
        }
    }
    val call = remember(item.input) { toolCallLines(null, item.input) }
    val arguments = call.args.orEmpty()
    arguments.forEach { argument ->
        val language = toolArgumentLanguage(argument, item)
        if (language == null && argument.text.length < 160 && '\n' !in argument.text) {
            Text("${argument.key}  ${argument.text}", Vita.type.code, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
        } else {
            Text(argument.key, Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.faint)
            CodeTile(argument.text, language, maxHeight = 220.dp)
        }
    }
    if (arguments.isEmpty()) call.argsText?.let { CodeTile(it, "json", maxHeight = 220.dp) }
    val output = remember(item) { turnItemOutputText(item) }
    if (output != null) CodeTile(output, if (remember(output) { isJsonToolText(output) }) "json" else null)
    else if (!whole.loading && whole.problem == null && !whole.gone && item.status == "completed") Words(say(if (item.outputExpired) R.string.thread_result_deleted else R.string.thread_no_output))
    ToolImages(host, item, step.row.sourceThreadId, Modifier.fillMaxWidth())
    State(whole, retry)
}

@Composable
private fun FileChangeDetail(host: ThreadHost, step: FeedActivity) {
    val item = step.item
    val colors = Vita.colors
    val diff = item.diffStr?.takeIf { it.isNotBlank() }
    val changed = remember(item) { item.changes.ifEmpty { listOf(FileChange(item.operation ?: "edit", item.fileName.orEmpty())) } }
    val files = remember(item) { if (diff == null || item.status == "failed") emptyList() else peekFiles(diff, changed.first().path) }
    // The card names a file that was only edited. Anything else is said in words.
    val said = changed.filter { change -> files.none { it.path == change.path || change.path.endsWith("/" + it.path) } || change.operation !in setOf("edit", "update", "modify") }
    if (said.isNotEmpty()) Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.Start) {
        said.forEach { change ->
            val old = change.oldPath
            Text(
                when (change.operation) {
                    "create", "add" -> say(R.string.thread_created, change.path)
                    "delete", "remove" -> say(R.string.thread_deleted, change.path)
                    "move", "rename" -> if (old == null) say(R.string.thread_moved_2, change.path) else say(R.string.thread_moved_to, old, change.path)
                    else -> say(R.string.thread_edited, change.path)
                }, Vita.type.small, color = colors.muted,
            )
        }
    }
    val cwd = host.cwd
    files.forEach { file -> DiffCard(file, onOpen = if (cwd == null) null else ({ host.navigator.open(Route.Review(host.environmentId, host.threadId, file.path.removePrefix(cwd.trimEnd('/') + "/"), runId = step.runId)) })) }
    if (files.isEmpty()) {
        if (diff != null) CodeTile(diff, null, color = if (item.status == "failed") colors.rose else colors.ink)
        else CodeTile(remember(step) { rawDetail(step.row) }, "json")
    }
}
