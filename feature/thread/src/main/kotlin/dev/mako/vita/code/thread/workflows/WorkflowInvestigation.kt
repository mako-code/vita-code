package dev.mako.vita.code.thread

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.data.diagnosticLines
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.actions
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.WorkflowStep
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.issue
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadId
import java.util.UUID
import kotlinx.coroutines.launch

internal const val InvestigationLimit = 6

/** The picker and the draft share one filtered snapshot. Only indices into that snapshot are accepted. */
internal class WorkflowEvidence(run: WorkflowRun, step: WorkflowStep) {
    val lines: List<String>
    val suggested: Set<Int>
    private val prompt: String

    init {
        require(step.status == "failed")
        fun name(value: String) = diagnosticLines(value, 1).firstOrNull()?.take(100) ?: "…"
        prompt = say(R.string.thread_workflow_prompt, name(step.name), name(run.workflow))
        if (step.kind == "ask" || step.answer != null) {
            lines = emptyList()
            suggested = emptySet()
        } else {
            val result = step.result
            val fields = result.obj()
            val error = fields?.get("error")
            val detail = diagnosticLines(step.detail, 6)
            val cause = diagnosticLines(error.str() ?: error.obj()?.get("message").str(), 4)
            val output = listOf(
                fields?.get("stderr").str(), fields?.get("message").str(), result.str(), fields?.get("output").str(),
                fields?.get("stdout").str(), fields?.get("summary").str(), step.said,
            ).map { diagnosticLines(it, 24, tail = true) }
            // Keep the earlier short suggestion, with more surrounding lines to choose from.
            val preferred = (detail.take(2) + cause.take(1) + output.flatMap { it.takeLast(4) }).distinct().take(InvestigationLimit)
            val all = (detail + cause + output.flatten()).distinct()
            val visible = (preferred + all).distinct().take(24)
            lines = all.filter { it in visible }
            suggested = lines.indices.filterTo(HashSet()) { lines[it] in preferred }
        }
    }

    fun draft(selected: Set<Int> = suggested) = buildString {
        append(prompt)
        for (index in lines.indices.filter { it in selected }.take(InvestigationLimit)) append("\n> ").append(lines[index])
    }
}

/** A foreign thread ID must never resolve to the chat with that ID on this computer. */
internal fun Shell.investigationProject(machine: String, run: WorkflowRun, step: WorkflowStep): String? {
    fun project(thread: String?) = threads[thread]?.takeIf { it.archivedAt == null }?.projectId
    val here = step.environmentId == null || step.environmentId == machine
    val subject = run.subject
    return (if (here) project(step.threadId) else null)
        ?: subject?.issue?.projectId ?: subject?.pull?.projectId ?: project(subject?.threadId)
}

private fun Set<String>?.canInvestigate() = allow(Scope.OrchestrationRead) && allow(Scope.OrchestrationOperate)

@Composable
internal fun ColumnScope.Investigate(
    run: WorkflowRun, step: WorkflowStep, connection: EnvironmentConnection, access: ChatAccess,
    close: () -> Unit, details: @Composable () -> Unit,
) {
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val shell by connection.shell.collectAsStateWithLifecycle()
    val projects = remember(shell.projects) { shell.projects.values.filter { it.archivedAt == null && it.id.isNotBlank() } }
    if (!isOnline(connection) || !scopes.canInvestigate() || !shell.live || projects.isEmpty()) {
        details()
        return
    }
    // A project picker can outlive a failure. Cancel its continuation if this step gets retried.
    key(run.runId, step) {
        var choosing by remember { mutableStateOf(false) }
        if (!choosing) {
            details()
            Button(say(R.string.thread_workflow_investigate), Modifier.fillMaxWidth().padding(top = 12.dp)) { choosing = true }
        } else {
            EvidencePicker(run, step, connection, access, projects, { choosing = false }, close)
        }
    }
}

@Composable
private fun ColumnScope.EvidencePicker(
    run: WorkflowRun, step: WorkflowStep, connection: EnvironmentConnection, access: ChatAccess,
    projects: List<ProjectShell>, back: () -> Unit, close: () -> Unit,
) {
    BackHandler(onBack = back)
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val evidence = remember { WorkflowEvidence(run, step) }
    var selected by remember { mutableStateOf(evidence.suggested) }
    val scope = rememberCoroutineScope()
    val pairing = remember { connection.saved.pairing }
    fun open(project: ProjectShell) {
        scope.launch {
            graph.drafts.awaitLoaded()
            val current = connection.shell.value
            if (graph.environments.find(connection.id) !== connection || connection.saved.pairing != pairing ||
                connection.chatAccess.value !== access || !connection.scopes.value.canInvestigate() ||
                connection.link.value != Link.Online || !current.live || current.projects[project.id] != project || !graph.drafts.whole
            ) {
                navigator.toast(say(R.string.thread_workflow_cannot_draft))
                return@launch
            }
            val id = UUID.randomUUID().toString()
            val draft = graph.drafts.open(Drafts.task(id))
            draft.place = TaskPlace(connection.id, project.id)
            draft.setText(evidence.draft(selected))
            close()
            navigator.open(Route.NewThread(connection.id, project.id, draftId = id))
        }
    }
    if (evidence.lines.isEmpty()) {
        Text(say(R.string.thread_no_output), Vita.type.small, color = Vita.colors.muted)
    } else {
        Text(say(R.string.thread_workflow_include, selected.size, InvestigationLimit), Vita.type.label)
        LazyColumn(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
            itemsIndexed(evidence.lines) { index, line ->
                val on = index in selected
                ToggleRow(line, on, enabled = on || selected.size < InvestigationLimit) { include ->
                    selected = if (include) selected + index else selected - index
                }
            }
        }
    }
    ButtonPair(Modifier.padding(top = 12.dp),
        back = { Button(say(R.string.thread_back), it, tone = Tone.Quiet, onClick = back) },
        ahead = { Button(say(R.string.thread_workflow_open_draft), it) {
            val linked = connection.shell.value.investigationProject(connection.id, run, step)
            val chosen = projects.find { it.id == linked } ?: projects.singleOrNull()?.takeIf { linked == null && step.environmentId == null && step.threadId == null && run.subject == null }
            if (chosen != null) open(chosen) else navigator.actions(say(R.string.thread_workflow_project), projects.map {
                Action(it.title, detail = it.workspaceRoot) { open(it) }
            })
        } },
    )
}
