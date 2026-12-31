package dev.mako.vita.code.thread

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.may
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.HoldSheet
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.actions
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WorkflowEdit
import dev.mako.vita.protocol.WorkflowFile
import dev.mako.vita.protocol.WorkflowFileStore
import dev.mako.vita.protocol.WorkflowFiles
import dev.mako.vita.protocol.WorkflowProblem
import dev.mako.vita.protocol.workflowExample
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Each file can declare several workflows. Broken files might not have a run or a name in the list yet. */
internal fun Navigator.workflowFiles(computers: List<EnvironmentConnection>) {
    fun open(computer: EnvironmentConnection) {
        sheet { close -> WorkflowFilesSheet(computer, close) }
    }
    when (computers.size) {
        0 -> return
        1 -> open(computers.single())
        else -> actions(say(R.string.thread_workflow_files), computers.map { computer ->
            Action(computer.saved.label) { open(computer) }
        })
    }
}

private fun failed(error: Exception): String = when (error) {
    is CancellationException -> throw error
    is RpcException -> error.message ?: say(R.string.thread_workflow_unavailable)
    else -> say(R.string.thread_workflow_unavailable)
}

@Composable
private fun WorkflowFilesSheet(computer: EnvironmentConnection, close: () -> Unit) {
    val graph = LocalGraph.current
    val owner = remember(computer) { computer.chatAccess.value }
    val session by computer.chatAccess.collectAsStateWithLifecycle()
    val scopes by computer.scopes.collectAsStateWithLifecycle()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val label = computer.saved.label
    if (session !== owner || connections?.none { it === computer } == true) {
        LaunchedEffect(Unit) { close() }
        return
    }
    if (owner == null || !scopes.allow(Scope.FilesystemRead)) {
        SheetBody(say(R.string.thread_workflow_files), scrolls = true) {
            Text(say(R.string.thread_workflow_cannot_read, label), Vita.type.body)
            Button(say(R.string.thread_close), Modifier.fillMaxWidth().padding(top = 16.dp), onClick = close)
        }
        return
    }
    val store = remember(computer, owner) {
        WorkflowFileStore { method, payload ->
            if (graph.environments.find(computer.id) !== computer || computer.chatAccess.value !== owner ||
                computer.link.value != Link.Online || !computer.may(Scope.FilesystemRead) ||
                method == "workflows.saveDefinition" && !computer.may(Scope.TerminalOperate)
            ) throw IOException()
            computer.call(method, payload)
        }
    }
    var folder by remember { mutableStateOf<WorkflowFiles?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<WorkflowEdit?>(null) }
    val (tries, retry) = rememberTries()
    val online = isOnline(computer)
    val writes = scopes.allow(Scope.TerminalOperate)
    val draft = editing
    val known = folder
    if (draft != null && known != null) {
        WorkflowEditor(label, known, draft, store, online, writes) { editing = null }
        return
    }
    // Returning from an edit always reads the list again, including after a conflict.
    LaunchedEffect(online, tries) {
        if (!online) return@LaunchedEffect
        error = null
        try {
            folder = store.read()
        } catch (failure: Exception) {
            error = failed(failure)
        }
    }
    SheetBody(say(R.string.thread_workflow_files), scrolls = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(listOfNotNull(label, known?.directory).joinToString(" · "), Vita.type.small, color = Vita.colors.muted)
            when {
                !online -> Text(say(R.string.thread_is_offline_2, label), Vita.type.body, color = Vita.colors.muted)
                error != null -> {
                    Problem(error!!)
                    Button(say(R.string.thread_try_again), Modifier.fillMaxWidth(), tone = Tone.Quiet) { retry() }
                }
                known == null -> Text(say(R.string.thread_loading), Vita.type.body, color = Vita.colors.muted)
            }
            if (known == null) return@Column
            Problems(known.problems, known.problem)
            if (!writes) Text(say(R.string.thread_workflow_read_only), Vita.type.small, color = Vita.colors.muted)
            if (known.single) Text(say(R.string.thread_workflow_single), Vita.type.small, color = Vita.colors.muted)
            if (writes && known.mayAdd) Button(say(R.string.thread_workflow_new), Modifier.fillMaxWidth()) {
                val name = known.newName()
                editing = WorkflowEdit(known.directory, null, name, workflowExample(name))
            }
            if (known.files.isNotEmpty()) Rows(Modifier.layoutWider(32.dp)) {
                for (file in known.files) ThingRow(
                    file.name, file.problems.firstOrNull()?.message ?: file.workflows.joinToString().ifBlank { null },
                ) { editing = WorkflowEdit(known.directory, file, file.name, file.source) }
            }
        }
    }
}

@Composable
private fun Problem(words: String) {
    Text(words, Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
}

@Composable
private fun Problems(problems: List<WorkflowProblem>, fallback: String? = null) {
    if (problems.isEmpty() && fallback != null) Problem(fallback)
    for (problem in problems) {
        val at = listOfNotNull(problem.file, problem.line?.toString()).joinToString(":")
        Problem(if (at.isEmpty()) problem.message else "$at · ${problem.message}")
    }
}

@Composable
private fun WorkflowEditor(
    label: String, opened: WorkflowFiles, initial: WorkflowEdit, store: WorkflowFileStore,
    online: Boolean, writes: Boolean, leave: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(opened) }
    var edit by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(initial.original?.problems.orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    var compare by remember { mutableStateOf(false) }
    val problem = edit.problem(folder)
    val dirty = edit.dirty
    val canWrite by rememberUpdatedState(online && writes)
    val keyboard = KeyboardOptions(autoCorrectEnabled = false)

    fun change(next: WorkflowEdit) {
        if (busy) return
        edit = next
        errors = emptyList()
        status = null
    }
    fun back() {
        if (!edit.dirty) leave()
        else navigator.confirm(say(R.string.thread_workflow_discard_title), say(R.string.thread_workflow_discard_detail), say(R.string.thread_workflow_discard)) { leave() }
    }
    // A swipe, a tap outside or opening another page must not throw away typed source.
    HoldSheet(dirty || busy)
    BackHandler(enabled = dirty && !busy) { back() }

    fun save(asked: WorkflowEdit) {
        if (busy || !canWrite || asked != edit || !asked.dirty || asked.problem(folder) != null) return
        busy = true
        errors = emptyList()
        status = null
        scope.launch {
            try {
                val (latest, result) = store.save(asked)
                folder = latest
                if (result == null) return@launch
                errors = result.problems
                if (result.changed) {
                    if (result.problems.isEmpty()) {
                        navigator.toast(say(R.string.thread_saved_2, asked.name))
                        leave()
                    } else {
                        // This file was written. Do not retry the same contents as if the save had failed.
                        val file = WorkflowFile(asked.name, asked.source, problems = result.problems)
                        edit = asked.copy(original = file)
                        folder = latest.copy(files = latest.files.filterNot { it.name == asked.name } + file)
                        status = say(R.string.thread_workflow_inactive)
                    }
                } else status = say(R.string.thread_workflow_refused)
            } catch (failure: Exception) {
                status = if (failure is IOException) say(R.string.thread_workflow_uncertain) else failed(failure)
            } finally {
                busy = false
            }
        }
    }

    SheetBody(if (edit.original == null) say(R.string.thread_workflow_new) else edit.name, scrolls = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (online) label else say(R.string.thread_is_offline_2, label), Vita.type.small, color = Vita.colors.muted)
            if (edit.original == null) TextBox(edit.name, { change(edit.named(it)) }, say(R.string.thread_workflow_name), keyboard = keyboard)
            val source = say(R.string.thread_workflow_source)
            BasicTextField(
                edit.source, { change(edit.copy(source = it)) },
                Modifier.fillMaxWidth().heightIn(min = 132.dp, max = 316.dp).background(Vita.colors.lifted, Shapes.field)
                    .padding(12.dp).semantics { contentDescription = source },
                readOnly = !writes || busy,
                keyboardOptions = keyboard, textStyle = Vita.type.code.copy(color = Vita.colors.ink),
                cursorBrush = SolidColor(Vita.colors.accent),
            )
            if (!writes) Text(say(R.string.thread_workflow_read_only), Vita.type.small, color = Vita.colors.muted)
            status?.let { Problem(it) }
            Problems(errors)
            when (problem) {
                WorkflowEdit.Problem.Name -> Problem(say(R.string.thread_workflow_bad_name))
                WorkflowEdit.Problem.Empty -> Problem(say(R.string.thread_workflow_empty))
                WorkflowEdit.Problem.Taken -> Problem(say(R.string.thread_workflow_taken))
                WorkflowEdit.Problem.Folder -> Problem(say(R.string.thread_workflow_moved))
                WorkflowEdit.Problem.Changed -> {
                    Problem(say(R.string.thread_workflow_conflict))
                    val latest = folder.file(edit.name)
                    if (latest != null) {
                        Button(say(R.string.thread_workflow_compare), Modifier.fillMaxWidth(), tone = Tone.Quiet) { compare = !compare }
                        if (compare) {
                            SelectionContainer { Text(latest.source, Vita.type.code) }
                            Button(say(R.string.thread_workflow_replace), Modifier.fillMaxWidth(), tone = Tone.Quiet) {
                                // This exact version was shown. Save will still check for a subsequent change.
                                change(edit.copy(original = latest))
                                compare = false
                            }
                        }
                    }
                    if (folder.mayAdd) Button(say(R.string.thread_workflow_copy), Modifier.fillMaxWidth(), tone = Tone.Quiet) {
                        change(edit.copy(original = null, name = folder.newName()))
                        compare = false
                    }
                }
                null -> Unit
            }
            ButtonPair(
                back = { Button(say(if (dirty) R.string.thread_cancel else R.string.thread_back), it, tone = Tone.Quiet, enabled = !busy) { back() } },
                ahead = {
                    Button(say(if (busy) R.string.thread_loading else R.string.thread_save), it, enabled = online && writes && dirty && !busy && problem == null) {
                        val asked = edit
                        navigator.confirm(
                            say(R.string.thread_save_2, asked.name), say(R.string.thread_workflow_effect, label), say(R.string.thread_save), danger = false,
                        ) { save(asked) }
                    }
                },
            )
        }
    }
}
