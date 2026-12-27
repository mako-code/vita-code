package dev.mako.vita.protocol

/** A thread in a list that mixes several machines. */
data class HomeThread(
    val environmentId: String,
    val shell: ThreadShell,
    val child: ChildRequest? = null,
    /** A task it handed to another machine is at work. */
    val remoteWorking: Boolean = false,
) {
    val id: String get() = shell.id
    val key: String = threadKey(environmentId, shell.id)
    val projectKey: String = "$environmentId:${shell.projectId}"
}

fun threadKey(environmentId: String, threadId: String): String = "$environmentId:$threadId"

/** The short menu of recently visited chats. Preserve input order for equal timestamps. */
fun recentChats(threads: List<HomeThread>, limit: Int, except: HomeThread? = null): List<HomeThread> {
    if (limit <= 0) return emptyList()
    fun HomeThread.visit() = shell.lastVisitedAt ?: shell.updatedAt
    val rows = ArrayList<HomeThread>(minOf(threads.size, limit))
    for (chat in threads) {
        if (chat.key == except?.key) continue
        val time = chat.visit()
        if (rows.size == limit && rows.last().visit() >= time) continue
        if (rows.size == limit) rows.removeAt(rows.lastIndex)
        var at = rows.size
        while (at > 0 && rows[at - 1].visit() < time) at--
        rows.add(at, chat)
    }
    return rows
}

private val liveStates = setOf("preparing", "starting", "running", "waiting")

private fun ThreadShell.ask(): ChildRequest? = when (pendingRuntimeRequest?.kind) {
    null, "auth_refresh" -> null
    "user_input" -> if (pendingRuntimeRequest.userOnly == true) ChildRequest.UserOnlyInput else ChildRequest.Input
    else -> ChildRequest.Approval
}

private val ThreadShell.waitsOnUser: Boolean get() = pendingBackgroundTasks.any { it.needsUserAction }

/** What a child whose parent may answer first asks of the user. Null too when nobody waits for the answer any more. */
fun ThreadShell.subagentAsk(): ChildRequest? {
    val subagent = lineage.relationshipToParent == "subagent"
    if (!subagent && delegatedFrom == null) return null
    // The provider's own subagents ask through their parent.
    if (subagent && creationSource == "provider") return null
    // Once the child's run is over its parent no longer waits for the answer, except on a card only a person can answer.
    // Agents it left in the background can still wait for an approval.
    val counts = (activityRunStatus ?: status) in liveStates || pendingRuntimeRequest?.userOnly == true || (runningSubagentCount > 0 && ask() == ChildRequest.Approval)
    return (if (counts) ask() else null) ?: if (waitsOnUser) ChildRequest.UserOnlyInput else null
}

/** What a child asks of the user, whether or not its parent could answer first. */
internal fun ThreadShell.childAsk(): ChildRequest? =
    if (lineage.sideChat) ask() ?: ChildRequest.UserOnlyInput.takeIf { waitsOnUser } else subagentAsk()

/** Whether the parent is still about to answer its child's question by itself. */
private fun ThreadShell.willAnswer(askedAt: Long): Boolean {
    if (status == "queued") return true
    if ((latestRunRequestedAt ?: 0) >= askedAt) return false
    return !((status == "interrupted" || status == "cancelled") && (latestRunCompletedAt ?: 0) >= askedAt)
}

/** What subagents, side chats and tasks delegated from here want, on the thread whose row shows it. */
fun childRequests(threads: Map<String, ThreadShell>, delegated: List<Pair<String, ChildRequest>> = emptyList()): Map<String, ChildRequest> {
    val result = HashMap<String, ChildRequest>()
    fun mark(id: String, request: ChildRequest) {
        result[id] = maxOf(request, result[id] ?: request)
    }
    fun flag(first: String?, request: ChildRequest, seen: MutableSet<String>) {
        var id = first
        while (id != null && seen.add(id)) {
            val parent = threads[id]
            // A coordinator that is running can answer its child. An idle one needs the user.
            if (request == ChildRequest.Input && (parent == null || (parent.activityRunStatus ?: parent.status) in liveStates)) return
            mark(id, request)
            id = parent?.lineage?.takeIf { it.relationshipToParent == "subagent" || it.sideChat }?.parentThreadId
        }
    }
    for (thread in threads.values) {
        val parentId = thread.lineage.parentThreadId ?: continue
        if (thread.lineage.sideChat) {
            (thread.ask() ?: ChildRequest.UserOnlyInput.takeIf { thread.waitsOnUser })?.let { mark(parentId, it) }
            continue
        }
        if (thread.lineage.relationshipToParent != "subagent") continue
        val request = thread.subagentAsk() ?: continue
        val askedAt = thread.pendingRuntimeRequest?.createdAt
        if (request == ChildRequest.Input && askedAt != null && threads[parentId]?.willAnswer(askedAt) == true) continue
        flag(parentId, request, hashSetOf(thread.id))
    }
    delegated.forEach { (parent, request) -> flag(parent, request, HashSet()) }
    return result
}

/** One machine's rows, and the tags its settings hide (null while hiding is off). */
class HomeMachine(val environmentId: String, val threads: Map<String, ThreadShell>, val hiddenTags: Set<String>? = null)

/** The threads as they were listed last. One that did not change stays the same object, with its keys. */
class HomeThreads {
    private var last = java.util.IdentityHashMap<ThreadShell, HomeThread>()

    internal fun of(environmentId: String, shell: ThreadShell, child: ChildRequest?, remoteWorking: Boolean): HomeThread =
        last[shell]?.takeIf { it.child == child && it.remoteWorking == remoteWorking && it.environmentId == environmentId } ?: HomeThread(environmentId, shell, child, remoteWorking)

    internal fun keep(rows: List<HomeThread>) {
        last = java.util.IdentityHashMap<ThreadShell, HomeThread>(rows.size).also { next -> rows.forEach { next[it.shell] = it } }
    }
}

/** The threads a list may show, from every machine: no subagents, side chats, hidden tags or copies of moved threads. */
fun homeThreads(machines: List<HomeMachine>, known: HomeThreads = HomeThreads()): List<HomeThread> {
    val byId = machines.associateBy { it.environmentId }
    fun find(ref: ThreadRef) = byId[ref.environmentId]?.threads?.get(ref.threadId)
    val delegated = machines.flatMap { machine ->
        machine.threads.values.mapNotNull { thread -> thread.delegatedFrom?.let { Triple(it, thread, thread.subagentAsk()) } }
    }
    val hidden = hiddenThreads(machines)
    val rows = ArrayList<HomeThread>()
    for (machine in machines) {
        val asks = childRequests(
            machine.threads,
            delegated.filter { it.first.environmentId == machine.environmentId }.mapNotNull { (parent, _, ask) -> ask?.let { parent.threadId to it } },
        )
        val remote = delegated.filter { (parent, task) -> parent.environmentId == machine.environmentId && task.isWorking && !task.blockedOnThreadWait }
            .mapTo(HashSet()) { it.first.threadId }
        for (thread in machine.threads.values) {
            if (thread.archivedAt != null || thread.deletedAt != null || !thread.lineage.listed) continue
            if (thread.delegatedFrom?.let(::find)?.let { it.archivedAt == null } == true) continue
            if (hidden.isNotEmpty() && threadKey(machine.environmentId, thread.id) in hidden) continue
            rows += known.of(machine.environmentId, thread, asks[thread.id], thread.id in remote)
        }
    }
    known.keep(rows)
    return rows
}

/** A moved thread and its continuation are one conversation. Only a continuation that is listed hides the old copy. */
fun withoutMovedCopies(threads: List<HomeThread>): List<HomeThread> {
    if (threads.none { it.shell.handoff?.state == "departed" }) return threads
    val listed = threads.mapTo(HashSet()) { it.key }
    return threads.filterNot { row ->
        val to = row.shell.handoff
        to?.state == "departed" && threadKey(to.environmentId, to.threadId.orEmpty()) in listed
    }
}

/** A child follows its parent. While anything is hidden, a child whose parent is unknown stays hidden too. */
fun hiddenThreads(machines: List<HomeMachine>): Set<String> {
    if (machines.none { it.hiddenTags != null }) return emptySet()
    val byKey = HashMap<String, Pair<HomeMachine, ThreadShell>>()
    machines.forEach { machine -> machine.threads.values.forEach { byKey[threadKey(machine.environmentId, it.id)] = machine to it } }
    val known = HashMap<String, Boolean>()
    fun isHidden(key: String): Boolean {
        known[key]?.let { return it }
        val (machine, thread) = byKey[key] ?: return false
        val parent = if (!thread.lineage.listed && thread.lineage.parentThreadId != null) {
            threadKey(machine.environmentId, thread.lineage.parentThreadId)
        } else {
            thread.delegatedFrom?.let { threadKey(it.environmentId, it.threadId) }
        }
        // Set before following the parent, so a broken cycle ends visible.
        known[key] = false
        val result = when {
            parent == null -> machine.hiddenTags?.any { it in thread.tags } == true
            parent in byKey -> isHidden(parent)
            else -> true
        }
        known[key] = result
        return result
    }
    return byKey.keys.filterTo(HashSet(), ::isHidden)
}
