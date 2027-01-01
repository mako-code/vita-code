package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
import dev.mako.vita.code.data.withoutSecrets
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.actions
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.WorkflowStep
import dev.mako.vita.protocol.issue
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadId
import java.util.UUID
import kotlinx.coroutines.launch

// Drop an entire suspect line, including quoted values, shell assignments and opaque credentials.
private val privateLine = Regex(
    """(?i)password|passwd|passphrase|secret|token|credential|authorization|cookie|bearer|private[ _-]?key|api[ _-]?key|""" +
        """\b(?:gh[pousr]_|github_pat_|sk-|xox[bp]-|AKIA|ssh-|dpop|ticket)|[\w+./-]{32,}|\b[A-Z_][A-Z_0-9]*\s*=|^\s*[\[{]""",
)
private val controls = Regex("""\x1b\[[0-9;]*m|[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]""")

/** Keep the start of errors, where the reason precedes the stack, and the end of command output. */
private fun excerpt(text: String?, count: Int, tail: Boolean = false): List<String> {
    if (text.isNullOrEmpty()) return emptyList()
    // Drop a partial line before inspecting it, so a cut cannot separate a key from its value.
    val skip = if (text.length > 4096) 1 else 0
    val lines = if (tail) text.takeLast(4096).lines().drop(skip).asReversed() else text.take(4096).lines().dropLast(skip)
    val safe = lines.asSequence()
        .filter { it.length <= 384 }
        .map { it.replace(controls, "").trim() }
        .filter { it.isNotEmpty() && !privateLine.containsMatchIn(it) }
        .map(::withoutSecrets)
        .take(count).toList()
    return if (tail) safe.asReversed() else safe
}

/** Include the failure and selected output only. Answers, other steps and the run payload stay out. */
internal fun investigationText(run: WorkflowRun, step: WorkflowStep): String {
    require(step.status == "failed")
    fun name(value: String) = excerpt(value, 1).firstOrNull()?.take(100) ?: "…"
    val result = step.result.takeUnless { step.kind == "ask" }
    val fields = result.obj()
    val error = fields?.get("error")
    val errors = excerpt(step.detail, 2) + excerpt(error.str() ?: error.obj()?.get("message").str(), 1)
    val output = listOf(
        fields?.get("stderr").str(), fields?.get("message").str(), result.str(), fields?.get("output").str(),
        fields?.get("stdout").str(), fields?.get("summary").str(), step.said.takeUnless { step.kind == "ask" },
    )
    val lines = errors + output.flatMap { excerpt(it, 4, tail = true) }
    return buildString {
        append(say(R.string.thread_workflow_prompt, name(step.name), name(run.workflow)))
        for (line in lines.distinct().take(6)) append("\n> ").append(line)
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
internal fun Investigate(run: WorkflowRun, step: WorkflowStep, connection: EnvironmentConnection, access: ChatAccess, close: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val shell by connection.shell.collectAsStateWithLifecycle()
    if (!isOnline(connection) || !scopes.canInvestigate() || !shell.live) return
    val projects = remember(shell.projects) { shell.projects.values.filter { it.archivedAt == null && it.id.isNotBlank() } }
    if (projects.isEmpty()) return
    // A project picker can outlive a failure. Cancel its continuation if this step gets retried.
    key(run.runId, step) {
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
                draft.setText(investigationText(run, step))
                close()
                navigator.open(Route.NewThread(connection.id, project.id, draftId = id))
            }
        }
        Button(say(R.string.thread_workflow_investigate), Modifier.fillMaxWidth().padding(top = 12.dp)) {
            val linked = shell.investigationProject(connection.id, run, step)
            val chosen = projects.find { it.id == linked } ?: projects.singleOrNull()?.takeIf { linked == null && step.environmentId == null && step.threadId == null && run.subject == null }
            if (chosen != null) open(chosen) else navigator.actions(say(R.string.thread_workflow_project), projects.map {
                Action(it.title, detail = it.workspaceRoot) { open(it) }
            })
        }
    }
}
