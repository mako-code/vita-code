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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.WorkflowDraft
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.pairing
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
import java.util.UUID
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
fun WorkflowDraftSheet(pairing: String, draftId: String, close: () -> Unit) {
    val graph = LocalGraph.current
    val computers = graph.environments.connections.collectAsStateWithLifecycle().value ?: return
    val computer = remember(pairing) { computers.singleOrNull { it.saved.pairing == pairing } }
    if (computer == null || computer.saved.pairing != pairing) {
        LaunchedEffect(Unit) { close() }
        return
    }
    key(pairing, draftId) { WorkflowFilesSheet(computer, close, draftId) }
}

@Composable
private fun WorkflowFilesSheet(computer: EnvironmentConnection, close: () -> Unit, resumeId: String? = null) {
    val graph = LocalGraph.current
    val owner = remember(computer) { computer.chatAccess.value }
    val pairing = remember(computer) { computer.saved.pairing }
    val session by computer.chatAccess.collectAsStateWithLifecycle()
    val scopes by computer.scopes.collectAsStateWithLifecycle()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val label = computer.saved.label
    if (session !== owner || computer.saved.pairing != pairing || connections?.none { it === computer } == true) {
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
            if (graph.environments.find(computer.id) !== computer || computer.chatAccess.value !== owner || computer.saved.pairing != pairing ||
                computer.link.value != Link.Online || !computer.may(Scope.FilesystemRead) ||
                method == "workflows.saveDefinition" && !computer.may(Scope.TerminalOperate)
            ) throw IOException()
            computer.call(method, payload)
        }
    }
    var folder by remember { mutableStateOf<WorkflowFiles?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val records by graph.workflowDrafts.all.collectAsStateWithLifecycle()
    if (resumeId != null && records == null) return
    // Pin the starting edit only while access lasts. Typing the original text removes the saved draft.
    var editing by remember {
        mutableStateOf(records?.find { it.pairing == pairing && it.draftId == resumeId })
    }
    if (resumeId != null && editing == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val (tries, retry) = rememberTries()
    val online = isOnline(computer)
    val writes = scopes.allow(Scope.TerminalOperate)
    // Keep reading on reconnect, including when a draft was opened offline. Never replace its original.
    LaunchedEffect(online, tries) {
        error = null
        folder = null
        if (!online) return@LaunchedEffect
        try {
            folder = store.read()
        } catch (failure: Exception) {
            error = failed(failure)
        }
    }
    val draft = editing
    val known = folder
    if (draft != null) {
        WorkflowEditor(label, known, draft, store, online, writes, error, retry, { folder = it }) {
            if (resumeId != null) close() else {
                editing = null
                folder = null
                retry()
            }
        }
        return
    }
    val drafts = records.orEmpty().filter { it.pairing == pairing }
    fun open(edit: WorkflowEdit) {
        editing = WorkflowDraft(pairing, UUID.randomUUID().toString(), edit)
    }
    SheetBody(say(R.string.thread_workflow_files), scrolls = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(listOfNotNull(label, known?.directory).joinToString(" · "), Vita.type.small, color = Vita.colors.muted)
            DraftStorage()
            when {
                !online -> Text(say(R.string.thread_is_offline_2, label), Vita.type.body, color = Vita.colors.muted)
                error != null -> {
                    Problem(error!!)
                    Button(say(R.string.thread_try_again), Modifier.fillMaxWidth(), tone = Tone.Quiet) { retry() }
                }
                known == null || records == null -> Text(say(R.string.thread_loading), Vita.type.body, color = Vita.colors.muted)
            }
            if (drafts.isNotEmpty()) {
                Text(say(R.string.thread_workflow_drafts), Vita.type.label)
                Rows(Modifier.layoutWider(32.dp)) {
                    for (local in drafts) ThingRow(
                        local.edit.name.ifBlank { say(R.string.thread_workflow_new) }, local.edit.directory, path = true,
                    ) { editing = local }
                }
            }
            if (known == null || records == null) return@Column
            val here = drafts.map { it.edit }.filter { it.directory == known.directory }
            Problems(known.problems, known.problem)
            if (!writes) Text(say(R.string.thread_workflow_read_only), Vita.type.small, color = Vita.colors.muted)
            if (known.single) Text(say(R.string.thread_workflow_single), Vita.type.small, color = Vita.colors.muted)
            if (writes && known.mayAdd) Button(say(R.string.thread_workflow_new), Modifier.fillMaxWidth()) {
                val name = known.newName(here.map { it.name })
                open(WorkflowEdit(known.directory, null, name, workflowExample(name)))
            }
            // A file with an edit is opened from its draft, including when it changed on the computer.
            val rest = known.files.filterNot { file -> here.any { it.original?.name == file.name } }
            if (rest.isNotEmpty()) Rows(Modifier.layoutWider(32.dp)) {
                for (file in rest) ThingRow(
                    file.name, file.problems.firstOrNull()?.message ?: file.workflows.joinToString().ifBlank { null },
                ) { open(WorkflowEdit(known.directory, file, file.name, file.source)) }
            }
        }
    }
}

@Composable
private fun DraftStorage() {
    val graph = LocalGraph.current
    val name = graph.workflowDrafts.name
    val trouble by graph.vault.trouble.collectAsStateWithLifecycle()
    if (name in trouble.waiting || name in trouble.unsaved) {
        Problem(say(if (graph.workflowDrafts.all.value == null) R.string.thread_workflow_drafts_locked else R.string.thread_workflow_draft_unsaved))
        Button(say(R.string.thread_try_again), Modifier.fillMaxWidth(), tone = Tone.Quiet) { graph.vault.retry() }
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
    label: String, folder: WorkflowFiles?, initial: WorkflowDraft, store: WorkflowFileStore,
    online: Boolean, writes: Boolean, readError: String?, retry: () -> Unit,
    received: (WorkflowFiles) -> Unit, leave: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val drafts = LocalGraph.current.workflowDrafts
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(initial.edit) }
    var busy by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(if (edit.dirty) emptyList() else edit.original?.problems.orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    var compare by remember(folder) { mutableStateOf(false) }
    var review by remember { mutableStateOf(false) }
    var beforeMerge by remember { mutableStateOf<WorkflowEdit?>(null) }
    // An earlier save may have succeeded without a reply. The save path rechecks before writing.
    val problem = folder?.let { if (edit.matches(it)) null else edit.problem(it) }
    val dirty = edit.dirty
    val canWrite by rememberUpdatedState(online && writes && folder != null && problem == null)
    val keyboard = KeyboardOptions(autoCorrectEnabled = false)

    fun clear() = drafts.remove(initial.pairing, initial.draftId)
    fun keep() {
        if (edit.dirty) drafts.keep(initial.copy(edit = edit)) else clear()
    }
    fun change(next: WorkflowEdit) {
        if (busy || !writes) return
        edit = next
        beforeMerge = null
        review = false
        compare = false
        keep()
        errors = emptyList()
        status = null
    }
    LifecycleStartEffect(drafts) {
        onStopOrDispose { drafts.finishWriting() }
    }
    HoldSheet(busy)
    BackHandler(enabled = !busy) { leave() }

    fun save(asked: WorkflowEdit) {
        if (busy || !canWrite || asked != edit || !asked.dirty) return
        busy = true
        keep()
        drafts.finishWriting()
        errors = emptyList()
        status = null
        scope.launch {
            try {
                val (latest, result) = store.save(asked)
                received(latest)
                if (result == null) return@launch
                errors = result.problems
                if (result.changed) {
                    beforeMerge = null
                    clear()
                    if (result.problems.isEmpty()) {
                        navigator.toast(say(R.string.thread_saved_2, asked.name))
                        leave()
                    } else {
                        // This file was written. Do not retry the same contents as if the save had failed.
                        val file = WorkflowFile(asked.name, asked.source, problems = result.problems)
                        edit = asked.copy(original = file)
                        received(latest.copy(files = latest.files.filterNot { it.name == asked.name } + file))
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
            DraftStorage()
            if (readError != null) {
                Problem(readError)
                Button(say(R.string.thread_try_again), Modifier.fillMaxWidth(), tone = Tone.Quiet, onClick = retry)
            }
            if (edit.original == null) {
                if (writes && !busy) TextBox(edit.name, { change(edit.named(it)) }, say(R.string.thread_workflow_name), keyboard = keyboard)
                else Text(edit.name, Vita.type.body)
            }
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
            val original = edit.original?.source.orEmpty()
            beforeMerge?.let { previous ->
                if (writes && !busy) Button(say(R.string.thread_undo), Modifier.fillMaxWidth(), tone = Tone.Quiet) {
                    change(previous)
                    compare = true
                }
            }
            if (dirty && problem != WorkflowEdit.Problem.Changed && original != edit.source) {
                Button(say(if (review) R.string.thread_hide_details else R.string.thread_workflow_review), Modifier.fillMaxWidth(), tone = Tone.Quiet) {
                    review = !review
                }
                if (review) WorkflowDiff(say(R.string.thread_workflow_local), original, edit.source)
            }
            when (problem) {
                WorkflowEdit.Problem.Name -> Problem(say(R.string.thread_workflow_bad_name))
                WorkflowEdit.Problem.Empty -> Problem(say(R.string.thread_workflow_empty))
                WorkflowEdit.Problem.Taken -> Problem(say(R.string.thread_workflow_taken))
                WorkflowEdit.Problem.Folder -> Problem(say(R.string.thread_workflow_moved))
                WorkflowEdit.Problem.Changed -> {
                    Problem(say(R.string.thread_workflow_conflict))
                    val latest = folder.file(edit.name)
                    Button(say(if (compare) R.string.thread_hide_details else R.string.thread_workflow_compare), Modifier.fillMaxWidth(), tone = Tone.Quiet) { compare = !compare }
                    if (compare && latest == null) {
                        if (dirty) WorkflowDiff(say(R.string.thread_workflow_local), original, edit.source)
                        WorkflowDiff(say(R.string.thread_workflow_remote), original, "")
                    } else if (compare && latest != null) {
                        WorkflowComparison(original, edit.source, latest.source, writes && !busy) { merged ->
                            // Rebase only after an explicit choice. Save re-reads this exact version.
                            val previous = edit
                            change(edit.copy(original = latest, source = merged))
                            beforeMerge = previous
                            review = true
                        }
                    }
                    if (writes && folder.mayAdd) Button(say(R.string.thread_workflow_copy), Modifier.fillMaxWidth(), tone = Tone.Quiet) {
                        val taken = drafts.all.value.orEmpty().filter {
                            it.pairing == initial.pairing && it.edit.directory == edit.directory
                        }.map { it.edit.name }
                        change(edit.copy(original = null, name = folder.newName(taken)))
                        compare = false
                    }
                }
                null -> Unit
            }
            ButtonPair(
                back = {
                    Button(say(if (dirty) R.string.thread_workflow_keep else R.string.thread_back), it, tone = Tone.Quiet, enabled = !busy) {
                        if (dirty) keep()
                        leave()
                    }
                },
                ahead = {
                    Button(say(if (busy) R.string.thread_loading else R.string.thread_save), it, enabled = canWrite && dirty && !busy) {
                        val asked = edit
                        navigator.confirm(
                            say(R.string.thread_save_2, asked.name), say(R.string.thread_workflow_effect, label), say(R.string.thread_save), danger = false,
                        ) { save(asked) }
                    }
                },
            )
            if (dirty) Button(say(R.string.thread_workflow_discard), Modifier.fillMaxWidth(), tone = Tone.Quiet, enabled = !busy) {
                navigator.confirm(say(R.string.thread_workflow_discard_title), say(R.string.thread_workflow_discard_detail), say(R.string.thread_workflow_discard)) {
                    clear()
                    leave()
                }
            }
        }
    }
}
