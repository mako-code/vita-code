package dev.mako.vita.code.review.file

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.comparablePath
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.review.ContentMatch
import dev.mako.vita.protocol.review.asFileSelection
import dev.mako.vita.protocol.review.reviewCommentRecord
import java.util.UUID

/** Search paths are relative to the open folder. The agent sees paths relative to its working copy. */
internal data class SearchDestination(val projectId: String, val prefix: String)

internal fun Route.Files.destination(shell: Shell, place: TaskPlace?): SearchDestination? {
    if (!shell.live || cwd.isBlank()) return null
    val folder = comparablePath(cwd).replace('\\', '/')
    val thread = threadId?.let { shell.threads[it] ?: return null }
    val task = taskDraftKey
    val projectId = when {
        thread != null -> {
            if (task != null || thread.archivedAt != null || thread.deletedAt != null || thread.isProviderSubagent ||
                thread.handoff?.state == "departing" || thread.handoff?.state == "departed"
            ) return null
            thread.projectId
        }
        task != null -> {
            if (!task.startsWith("task:") || place == null || place.environmentId != environmentId) return null
            place.projectId
        }
        else -> shell.projects.values.singleOrNull { it.archivedAt == null && comparablePath(it.workspaceRoot) == comparablePath(cwd) }?.id ?: return null
    }
    val project = shell.projects[projectId]?.takeIf { it.archivedAt == null } ?: return null
    val checkout = if (task != null) place?.worktreePath else thread?.worktreePath
    val root = comparablePath(checkout ?: project.workspaceRoot).replace('\\', '/')
    if (root.isBlank()) return null
    if (folder == root) return SearchDestination(projectId, "")
    val parent = root.trimEnd('/') + "/"
    if (thread == null || !folder.startsWith(parent)) return null
    return SearchDestination(projectId, folder.removePrefix(parent) + "/")
}

/** Recheck the live destination at the tap, then return to the original composer without sending. */
internal fun Route.Files.askAbout(
    graph: Graph,
    machine: EnvironmentConnection,
    navigator: Navigator,
    target: SearchDestination,
    matches: Set<ContentMatch>,
): Boolean {
    fun changed(): Boolean {
        navigator.toast(say(R.string.review_changed_meanwhile))
        return false
    }
    val drafts = graph.drafts
    val scopes = machine.scopes.value
    if (graph.environments.find(environmentId) !== machine || machine.link.value != Link.Online ||
        !scopes.allow(Scope.FilesystemRead) || !scopes.allow(Scope.OrchestrationRead) || !scopes.allow(Scope.OrchestrationOperate) ||
        threadId?.let { !machine.mayKeep(it) } == true || !drafts.whole
    ) return changed()
    val chat = threadId
    val key = chat?.let { Drafts.thread(environmentId, it) } ?: taskDraftKey ?: Drafts.task(UUID.randomUUID().toString())
    val draft = drafts.open(key)
    if (draft.underway != null || destination(machine.shell.value, draft.place) != target) return changed()
    val records = matches.map { match ->
        val line = match.asFileSelection(target.prefix) ?: return changed()
        reviewCommentRecord(line, "", UUID.randomUUID().toString())
    }
    if (!draft.appendExcerpts(records, say(R.string.review_investigate_matches))) {
        navigator.toast(say(R.string.review_message_full))
        return false
    }
    when {
        chat != null -> navigator.openParent(Route.Thread(environmentId, chat))
        taskDraftKey != null -> navigator.back()
        else -> {
            draft.place = TaskPlace(environmentId, target.projectId)
            navigator.open(Route.NewThread(environmentId, target.projectId, draftId = key))
        }
    }
    return true
}
