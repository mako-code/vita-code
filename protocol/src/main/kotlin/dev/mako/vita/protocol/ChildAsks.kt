package dev.mako.vita.protocol

/** A subagent, side chat or task on another machine that waits for the user. */
data class ChildAsk(val environmentId: String, val thread: ThreadShell, val approval: Boolean) {
    val key: String get() = threadKey(environmentId, thread.id)
}

/** Everything below a thread that waits for the user, across machines, nearest first. */
fun childAsks(machines: Map<String, Map<String, ThreadShell>>, environmentId: String, threadId: String): List<ChildAsk> {
    if (machines.values.none { threads -> threads.values.any { it.childAsk() != null } }) return emptyList()
    val children = HashMap<String, ArrayList<Pair<String, ThreadShell>>>()
    for ((machine, threads) in machines) for (thread in threads.values) {
        val parent = thread.lineage.parentThreadId
        val key = when {
            parent != null && (thread.lineage.relationshipToParent == "subagent" || thread.lineage.sideChat) -> threadKey(machine, parent)
            else -> thread.delegatedFrom?.let { threadKey(it.environmentId, it.threadId) } ?: continue
        }
        children.getOrPut(key) { ArrayList() } += machine to thread
    }
    val pending = ArrayDeque(listOf(threadKey(environmentId, threadId)))
    val seen = pending.toHashSet()
    val asks = ArrayList<ChildAsk>()
    while (pending.isNotEmpty()) for ((machine, thread) in children[pending.removeFirst()].orEmpty()) {
        val key = threadKey(machine, thread.id)
        if (!seen.add(key)) continue
        pending += key
        if (thread.childAsk() != null) asks += ChildAsk(machine, thread, thread.asksApproval)
    }
    return asks
}

private val ThreadShell.asksApproval: Boolean get() = pendingRuntimeRequest?.kind.let { it != null && it != "user_input" && it != "auth_refresh" }

/** "Subagent needs approval", "2 side chats need input". */
fun childAsksTitle(asks: List<ChildAsk>): String {
    val approvals = asks.count { it.approval }
    val sideChats = asks.count { it.thread.lineage.sideChat }
    val count = asks.size
    val approve = approvals == count
    val answer = approvals == 0
    return when (sideChats) {
        count -> when {
            approve -> if (count == 1) threadWords.sideChatNeedsApproval() else threadWords.sideChatsNeedApproval(count)
            answer -> if (count == 1) threadWords.sideChatNeedsInput() else threadWords.sideChatsNeedInput(count)
            else -> threadWords.sideChatsNeedYou(count)
        }
        0 -> when {
            approve -> if (count == 1) threadWords.agentNeedsApproval() else threadWords.agentsNeedApproval(count)
            answer -> if (count == 1) threadWords.agentNeedsInput() else threadWords.agentsNeedInput(count)
            else -> threadWords.agentsNeedYou(count)
        }
        else -> if (approve) threadWords.threadsNeedApproval(count) else if (answer) threadWords.threadsNeedInput(count) else threadWords.threadsNeedYou(count)
    }
}

data class SideChat(val id: String, val title: String, val need: String?)

fun sideChats(threads: Map<String, ThreadShell>, parentId: String): List<SideChat> {
    val own = threads.values.filter { it.lineage.sideChat && it.lineage.parentThreadId == parentId && it.archivedAt == null && it.deletedAt == null }
    if (own.isEmpty()) return emptyList()
    val below = childRequests(threads)
    return own.sortedBy { it.createdAt }.map { chat ->
        val need = when (chat.status(connected = true, connecting = false, child = below[chat.id])) {
            ThreadStatus.Approval -> threadWords.needsApproval()
            ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> threadWords.needsInput()
            else -> null
        }
        SideChat(chat.id, chat.title, need)
    }
}

/** A thread that arrived over a limited link stays limited until someone here takes it over. */
val ThreadShell.awaitsAdoption: Boolean
    get() = id.startsWith("thread:import:") && linkOrigin != null && linkOrigin["access"].str() != "full-access" && linkOrigin["adopted"].bool() != true

/** Turns that belong to a provider's own subagent, whose thread takes no messages. */
val ThreadShell.isProviderSubagent: Boolean get() = lineage.relationshipToParent == "subagent" && creationSource == "provider"
