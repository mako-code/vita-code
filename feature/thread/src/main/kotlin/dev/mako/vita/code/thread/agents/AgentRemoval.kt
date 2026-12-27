package dev.mako.vita.code.thread

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.protocol.AgentTree
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.agentTree
import dev.mako.vita.protocol.status
import kotlinx.serialization.json.put

/** Re-check the same local child and the same run after the user has read the confirmation. */
@Immutable
internal data class AgentRemoval(val id: String, val parent: String?, val created: Long, val run: String?) {
    constructor(child: ThreadShell) : this(child.id, child.lineage.parentThreadId, child.createdAt, child.latestRunId)

    /** The server deletes the child's own side chats and all its nested agents in one operation. */
    fun affected(rows: Collection<ThreadShell>): Set<String>? {
        val byParent = rows.filter { it.deletedAt == null && (it.lineage.sideChat || it.lineage.relationshipToParent == "subagent") }
            .groupBy { it.lineage.parentThreadId }
        val ids = mutableSetOf(id)
        val pending = ArrayDeque<String>().apply { add(id) }
        while (pending.isNotEmpty()) {
            for (child in byParent[pending.removeFirst()].orEmpty()) {
                if (!ids.add(child.id) || child.id == parent) return null
                if (child.activeRunId != null || child.pendingRuntimeRequest != null || child.pendingBackgroundTasks.isNotEmpty() ||
                    child.runningSubagentCount > 0) return null
                when (child.status(connected = true, connecting = false)) {
                    ThreadStatus.Ready, ThreadStatus.Done, ThreadStatus.Failed -> pending.add(child.id)
                    else -> return null
                }
            }
        }
        return ids
    }

    fun allowed(tree: AgentTree): Boolean {
        val lines = tree.lines.asSequence() + tree.belowMembers.values.asSequence().flatten()
        return lines.any { line -> line.childThreadId == id && line.removable?.let(::AgentRemoval) == this }
    }
}

internal fun ThreadHost.askToRemove(target: AgentRemoval, title: String) {
    navigator.confirm(
        say(R.string.thread_child_delete),
        say(R.string.thread_child_confirm, title),
        say(CoreR.string.core_menu_delete),
    ) {
        act {
            val affected = removableThreads(target)
            if (affected == null) {
                navigator.toast(say(R.string.thread_child_changed))
                return@act
            }
            connection.dispatch("thread.delete") { put("threadId", target.id) }
            parts.removed(affected)
            for (id in affected) graph.drafts.discard(Drafts.thread(environmentId, id))
        }
    }
}

private suspend fun ThreadHost.removableThreads(target: AgentRemoval): Set<String>? {
    if (threadId == target.id || connection.link.value != Link.Online ||
        !connection.scopes.value.allow(Scope.OrchestrationOperate)) return null
    val current = parts.agents.value ?: return null
    if (!target.allowed(current.tree)) return null

    // A compact shell can omit the child entirely, including news of work that started since the sheet opened.
    val family = if (connection.descriptor.value?.has("shellThreadFamilies") == true) {
        connection.threadFamily(threadId).threads.associateBy { it.id }
    } else emptyMap()
    val shell = connection.shell.value
    if (!shell.live || connection.link.value != Link.Online || !connection.scopes.value.allow(Scope.OrchestrationOperate)) return null
    val children = shell.threads.filterValues { it.lineage.relationshipToParent == "subagent" || it.lineage.sideChat }
    val rows = (family + children).values
    val state = states.value
    if (!target.allowed(agentTree(threadId, state.runs, state.subagents, rows, complete = true))) return null
    return target.affected(rows)?.takeUnless { threadId in it }
}
