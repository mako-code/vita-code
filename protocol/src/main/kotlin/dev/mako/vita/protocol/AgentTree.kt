package dev.mako.vita.protocol

/** How a stop reaches an agent. */
sealed interface AgentStop {
    /** Every agent of a workflow at once. */
    data class Workflow(val threadId: String, val subagentId: String) : AgentStop

    /** [childThreadId] is set for agents this server runs itself, whose thread has to stop too. */
    data class Task(val threadId: String, val subagentId: String, val runId: String?, val childThreadId: String?) : AgentStop

    data class Thread(val threadId: String) : AgentStop
}

/** One agent in the list of everything a thread handed out, parents before children. */
data class AgentLine(
    val key: String,
    val depth: Int,
    val parentThreadId: String,
    val childThreadId: String?,
    /** The task as it stands now. Null for a thread whose parent no longer lists it. */
    val subagent: Subagent?,
    val childShell: ThreadShell?,
    val group: SubagentWorkflowGroup?,
    val stop: AgentStop?,
    val status: String,
    /** This agent, or one below it, is at work. */
    val subtreeActive: Boolean,
    val startedAt: Long?,
    val completedAt: Long?,
    internal val sortedAt: Long,
) {
    /** Only an idle local child of this parent. A stale event alone must never expose a delete action. */
    val removable: ThreadShell? get() = childShell?.takeIf { shell ->
        !subtreeActive && group == null && subagent?.remoteChild == null &&
            shell.id == childThreadId && shell.id != parentThreadId &&
            shell.lineage.relationshipToParent == "subagent" && shell.lineage.parentThreadId == parentThreadId &&
            !shell.lineage.sideChat && shell.deletedAt == null && shell.archivedAt == null &&
            shell.activeRunId == null && shell.pendingRuntimeRequest == null && shell.runningSubagentCount == 0 &&
            shell.pendingBackgroundTasks.isEmpty() && !isWorkActive(shellStatus(shell))
    }
}

data class AgentTree(
    val lines: List<AgentLine> = emptyList(),
    /** Agents that members of a workflow started, by the member's thread. */
    val belowMembers: Map<String, List<AgentLine>> = emptyMap(),
    val running: Int = 0,
)

private fun shellStatus(shell: ThreadShell): String = subagentStatus(shell.activityRunStatus ?: shell.status)

private val knownStatuses = setOf("idle", "pending", "running", "waiting", "completed", "failed", "cancelled", "interrupted")

/** Runs, nodes and agents name their states differently. This is the agent's word for each. */
fun subagentStatus(status: String?): String = when (status) {
    "preparing", "starting", "queued" -> "pending"
    "in_progress" -> "running"
    "blocked" -> "waiting"
    "error" -> "failed"
    "rolled_back" -> "interrupted"
    in knownStatuses -> status!!
    else -> "idle"
}

private val Subagent.threads: List<String> get() = listOfNotNull(childThreadId) + workflow?.agents.orEmpty().mapNotNull { it.childThreadId }
private val Subagent.at: Long get() = startedAt ?: updatedAt ?: 0

private val SubagentWorkflowGroup.members: List<RuntimeSubagent> get() = phases.flatMap { it.members } + unphasedMembers

/** A follow-up is a new record for the same thread. The running one speaks for it, else the newest. */
fun latestByChildThread(subagents: List<Subagent>): Map<String, Subagent> {
    fun runs(agent: Subagent) = agent.status != "pending" && isWorkActive(agent.status)
    val latest = LinkedHashMap<String, Subagent>()
    for (agent in subagents) {
        val child = agent.childThreadId ?: continue
        val before = latest[child]
        if (before == null || (runs(agent) && !runs(before)) || (runs(agent) == runs(before) && agent.at >= before.at)) latest[child] = agent
    }
    return latest
}

private fun latestByRemoteThread(subagents: List<Subagent>): Map<String, Subagent> {
    fun rank(agent: Subagent) = subagentStatus(agent.status).let { if (!isWorkActive(it)) 0 else if (it == "pending") 1 else 2 }
    val order = compareBy<Subagent>(::rank).thenBy { it.at }.thenBy { it.updatedAt ?: 0 }.thenBy { it.id }
    return subagents.filter { it.childThreadId == null && it.remoteChild != null }
        .groupBy { "${it.remoteChild!!.environmentId}:${it.remoteChild.threadId}" }.mapValues { (_, tasks) -> tasks.maxWith(order) }
}

private fun stopOf(agent: Subagent?, childThreadId: String?, shell: ThreadShell?, active: Boolean): AgentStop? {
    if (!active) return null
    if (agent != null) {
        val native = agent.nativeTaskRef?.get("nativeId").str()
        val claude = agent.origin == "provider_native" && agent.driver == "claudeAgent"
        val stoppable = claude || (agent.origin == "provider_native" && agent.driver == "githubCopilot")
        val thread = agent.threadId
        if (isWorkActive(agent.status) && thread != null) when {
            agent.workflow != null -> if (agent.status == "running" && claude && !native.isNullOrEmpty()) return AgentStop.Workflow(thread, agent.id)
            agent.origin == "app_owned" && agent.childThreadId != null -> return AgentStop.Task(thread, agent.id, agent.runId, agent.childThreadId)
            stoppable && agent.runId != null && !native.isNullOrEmpty() && agent.nativeTaskRef?.get("strength").str() == "strong" ->
                return AgentStop.Task(thread, agent.id, agent.runId, null)
        }
        if (agent.origin == "provider_native") return null
    }
    val ownsThread = shell?.lineage?.let { it.relationshipToParent == "subagent" && !it.sideChat } == true && shell.creationSource != "provider"
    return if (childThreadId != null && ownsThread) AgentStop.Thread(childThreadId) else null
}

/** A provider may finish its read-only child before it refreshes the parent's task. */
private fun Subagent.childOutcome(parent: String, shell: ThreadShell, root: ExecutionNode?): Subagent {
    if (origin != "provider_native" || remoteChild != null || !shell.isProviderSubagent ||
        shell.lineage.parentThreadId != parent || shell.lineage.sideChat || shell.latestRunId != null ||
        shell.activeRunId != null || shell.pendingRuntimeRequest != null || isWorkActive(shellStatus(shell))) return this
    val changed = maxOf(startedAt ?: 0, updatedAt ?: 0)
    if (changed <= 0) return this
    // Runless children can return to idle. Only an observed finish can settle an idle one.
    val ended = root?.completedAt
    if (ended != null && ended > changed && isTerminalSubagentStatus(subagentStatus(root.status))) {
        return copy(status = subagentStatus(root.status), updatedAt = ended, completedAt = ended, progress = null, parked = false)
    }
    val outcome = subagentStatus(shell.status)
    if (!isTerminalSubagentStatus(outcome) || shell.updatedAt <= changed) return this
    // updatedAt orders the reports, but may be later than the actual finish.
    return copy(status = outcome, updatedAt = shell.updatedAt, progress = null, parked = false)
}

/** A child can be sent on by the user after its task ended. Its own thread then knows better than the task. */
private fun Subagent.reconciled(parent: String, shell: ThreadShell?, root: ExecutionNode?): Subagent {
    if (shell == null || workflow != null) return this
    if (isWorkActive(status)) return childOutcome(parent, shell, root)
    val live = shell.activityRunStatus ?: "queued".takeIf { shell.status == "queued" }
    val ran = maxOf(shell.latestRunRequestedAt ?: 0, shell.latestRunStartedAt ?: 0)
    if (live == null && (ran == 0L || ran <= (completedAt ?: updatedAt ?: startedAt ?: 0))) return this
    val started = if (live != null) shell.activityRunStartedAt else shell.latestRunStartedAt
    val ended = if (live != null) null else shell.latestRunCompletedAt
    return copy(
        status = subagentStatus(live ?: shell.status), startedAt = started, completedAt = ended,
        updatedAt = ended ?: started ?: shell.updatedAt, result = null, progress = null,
    )
}

/**
 * Every agent under a thread, busy ones first. [complete] says that [shells] holds the whole
 * family, so a finished child that is missing from it was archived or deleted.
 */
fun agentTree(
    threadId: String, runs: List<Run>, subagents: List<Subagent>, shells: Collection<ThreadShell>,
    complete: Boolean, removed: Set<String> = emptySet(), childOutcomes: Map<String, ExecutionNode> = emptyMap(),
): AgentTree {
    val undone = runs.filter { it.status == "rolled_back" }.mapTo(HashSet()) { it.id }
    val (dropped, eligible) = subagents.partition { it.runId in undone }
    val keptThreads = eligible.flatMapTo(HashSet()) { it.threads }
    val undoneThreads = dropped.flatMap { it.threads }.filterTo(HashSet()) { it !in keptThreads }
    val byChild = latestByChildThread(eligible)
    val shellsById = shells.associateBy { it.id }
    val gone = buildSet {
        addAll(removed)
        for (shell in shellsById.values) if (shell.deletedAt != null || shell.archivedAt != null) add(shell.id)
        if (complete) for ((id, agent) in byChild) {
            if (id !in shellsById && !isWorkActive(subagentStatus(agent.status))) add(id)
        }
    }
    val children = shellsById.values.filter { shell ->
        val lineage = shell.lineage
        lineage.relationshipToParent == "subagent" && !lineage.sideChat && lineage.parentThreadId != null && lineage.parentThreadId != shell.id && shell.id !in gone
    }.groupBy { it.lineage.parentThreadId!! }

    val visible = byChild.filterKeys { it !in gone }
    val remote = latestByRemoteThread(eligible)
    val threadless = eligible.filter { it.childThreadId == null && it.remoteChild == null }
    val coordinators = (visible.values + remote.values + threadless).filter { it.workflow != null }
    val groups = if (coordinators.isEmpty()) emptyMap() else
        deriveWorkflowGroups(projectedSubagentsToRuntime(coordinators).filter { it.childThreadId !in gone }).associateBy { it.workflow.id }
    val memberThreads = groups.values.flatMapTo(HashSet()) { group -> group.members.mapNotNull { it.childThreadId } }
    val visited = HashSet(memberThreads).apply { add(threadId) }

    // A native agent that another agent launched still belongs to this thread, so it nests by its launcher.
    class Local(val key: String, val child: String?, val agent: Subagent?, val launcher: String?)
    val locals = ArrayList<Local>()
    visible.forEach { (child, agent) -> if (child !in visited) locals += Local("thread:$child", child, agent, agent.id) }
    children[threadId].orEmpty().forEach { shell ->
        if (shell.id in visited || shell.id in byChild || shell.id in undoneThreads) return@forEach
        locals += Local("thread:${shell.id}", shell.id, null, shell.forkedFrom?.takeIf { it["type"].str() == "node" }?.get("nodeId").str())
    }
    threadless.forEach { locals += Local("subagent:${it.id}", null, it, it.id) }
    val launchers = locals.mapNotNullTo(HashSet()) { it.launcher }
    fun parentOf(local: Local) = local.agent?.takeIf { it.origin == "provider_native" }?.parentNodeId?.takeIf { it in launchers && it != local.launcher }
    val nested = locals.filter { parentOf(it) != null }.groupBy { parentOf(it)!! }
    val placed = HashSet<Local>()

    class Node(val line: AgentLine, val below: List<Node>)
    val order = compareByDescending<Node> { it.line.subtreeActive }.thenByDescending { it.line.sortedAt }.thenBy { it.line.key }

    fun node(key: String, depth: Int, parent: String, child: String?, agent: Subagent?, launcher: String?): Node {
        if (child != null) visited += child
        val shell = child?.let(shellsById::get)
        val group = agent?.let { groups[it.id] }
        val now = agent?.reconciled(parent, shell, childOutcomes[child])
        val status = subagentStatus(group?.workflow?.status ?: now?.status ?: shell?.let(::shellStatus))
        val active = isWorkActive(status)
        val started = if (now != null) now.startedAt else if (active) shell?.activityRunStartedAt else shell?.latestRunStartedAt ?: shell?.createdAt
        val ended = if (active) null else if (now != null) now.completedAt else shell?.latestRunCompletedAt
        val below = ArrayList<Node>()
        nested[launcher].orEmpty().forEach { local ->
            if (local in placed || (local.child != null && local.child in visited)) return@forEach
            placed += local
            below += node(local.key, depth + 1, threadId, local.child, local.agent, local.launcher)
        }
        children[child].orEmpty().forEach { if (it.id !in visited) below += node("thread:${it.id}", depth + 1, child!!, it.id, null, null) }
        below.sortWith(order)
        val busyMember = group?.members.orEmpty().any { member ->
            val own = member.childThreadId?.let(shellsById::get)?.let(::shellStatus)
            (own != null && isWorkActive(own)) || children[member.childThreadId].orEmpty().any { isWorkActive(shellStatus(it)) }
        }
        return Node(
            AgentLine(
                key, depth, parent, child, now, shell, group, stopOf(agent, child, shell, active), status,
                subtreeActive = active || busyMember || below.any { it.line.subtreeActive }, startedAt = started, completedAt = ended,
                sortedAt = maxOf(started ?: 0, ended ?: 0, now?.updatedAt ?: 0, maxOf(shell?.updatedAt ?: 0, shell?.createdAt ?: 0)),
            ),
            below,
        )
    }

    fun flatten(nodes: List<Node>, into: ArrayList<AgentLine> = ArrayList()): List<AgentLine> {
        nodes.forEach { into += it.line; flatten(it.below, into) }
        return into
    }

    val roots = ArrayList<Node>()
    // A broken circle of launchers has no root, so whatever is left over becomes one.
    for (local in locals.filter { parentOf(it) == null } + locals.filter { parentOf(it) != null }) {
        if (local in placed || (local.child != null && local.child in visited)) continue
        placed += local
        roots += node(local.key, 0, threadId, local.child, local.agent, local.launcher)
    }
    remote.forEach { (key, agent) -> roots += node("remote:$key", 0, threadId, null, agent, null) }
    roots.sortWith(order)
    val below = memberThreads.associateWith { member ->
        flatten(children[member].orEmpty().filter { it.id !in visited }.map { node("thread:${it.id}", 1, member, it.id, null, null) }.sortedWith(order))
    }.filterValues { it.isNotEmpty() }
    val lines = flatten(roots)
    // Count each workflow member once, in place of its coordinator. Children it started are in below.
    fun runningIn(line: AgentLine): Int {
        val group = line.group
        if (group != null && (group.unphasedMembers.isNotEmpty() || group.phases.any { it.members.isNotEmpty() })) {
            return group.unphasedMembers.count { isWorkActive(it.status) } +
                group.phases.sumOf { phase -> phase.members.count { isWorkActive(it.status) } }
        }
        return if (isWorkActive(line.status)) 1 else 0
    }
    val running = lines.sumOf(::runningIn) + below.values.sumOf { it.sumOf(::runningIn) }
    return AgentTree(lines, below, running)
}

/** How the agents of the turn at hand stand, or null when there is nothing to say about them. */
fun turnAgentsLabel(runs: List<Run>, subagents: List<Subagent>, gone: Set<String> = emptySet()): String? {
    val undone = runs.filter { it.status == "rolled_back" }.mapTo(HashSet()) { it.id }
    val eligible = subagents.filter { it.runId !in undone && !(it.childThreadId in gone && !isWorkActive(subagentStatus(it.status))) }
    if (eligible.isEmpty()) return null
    val active = runs.lastOrNull { it.active }
    val started = runs.filter { it.startedAt != null && it.id !in undone }.maxByOrNull { it.ordinal }
    val runId = active?.id ?: started?.id?.takeIf { id -> eligible.any { it.runId == id } } ?: eligible.maxBy { it.updatedAt ?: 0 }.runId
    val mine = eligible.filter { it.runId == runId || isWorkActive(it.status) || it.workflow != null }
    val shown = latestByChildThread(mine).values + latestByRemoteThread(mine).values + mine.filter { it.childThreadId == null && it.remoteChild == null }
    if (shown.isEmpty()) return null
    val live = shown.count { isWorkActive(it.status) }
    val latestTurn = runId == null || started == null || runId == started.id
    if (active == null && !latestTurn && live == 0 && shown.none { it.workflow != null }) return null
    if (live > 0) return threadWords.agentsWorking(shown.size, live)
    return threadWords.agentsDone(shown.count { isTerminalSubagentStatus(it.status) })
}

/** The word a row shows for its agent's state. */
fun subagentStatusLabel(status: String, parked: Boolean = false): String = when (status) {
    "pending", "running" -> threadWords.statusWorking()
    "waiting" -> threadWords.statusWaiting()
    "completed" -> threadWords.statusCompleted()
    "failed" -> threadWords.statusFailed()
    "cancelled" -> threadWords.statusCancelled()
    "interrupted" -> threadWords.statusInterrupted()
    else -> if (parked) threadWords.statusWaiting() else threadWords.statusIdle()
}

fun subagentTitle(title: String?, prompt: String): String =
    title.toolText()?.let(::formatSubagentDisplayTitle) ?: prompt.toolText()?.let(::promptTitle) ?: threadWords.agent()

private val effortIds = listOf("reasoningEffort", "effort", "reasoning", "variant", "reasoning_effort", "thinking_level", "thought_level", "thinking")

/** The effort a model was told to use. Null when nobody chose one. */
fun ModelCatalog.effortLabel(selection: ModelSelection?): String? {
    val stated = optionValues(selection?.options).filterValues { !it.str().isNullOrEmpty() && it.str() != "default" }
    if (stated.isEmpty()) return null
    if (model(selection) != null) return options(selection).firstOrNull { it.reasoning && it.id in stated }?.chosen?.label
    return effortIds.firstNotNullOfOrNull { stated[it].str() }
}

/** One phase of a workflow as its chip shows it. */
data class WorkflowPhase(val key: String, val title: String, val members: List<RuntimeSubagent>, val done: Int, val tone: Tone) {
    enum class Tone { Queued, Working, Failed, Completed, Stopped }
}

fun workflowPhases(group: SubagentWorkflowGroup): List<WorkflowPhase> {
    fun tone(members: List<RuntimeSubagent>) = when {
        members.all { it.status == "pending" } -> WorkflowPhase.Tone.Queued
        members.any { isWorkActive(it.status) || it.status == "idle" } -> WorkflowPhase.Tone.Working
        members.any { it.status == "failed" } -> WorkflowPhase.Tone.Failed
        members.all { it.status == "completed" } -> WorkflowPhase.Tone.Completed
        else -> WorkflowPhase.Tone.Stopped
    }
    fun phase(key: String, title: String, members: List<RuntimeSubagent>) =
        WorkflowPhase(key, title, members, members.count { it.status == "completed" }, tone(members))
    val phases = group.phases.map { phase(it.index.toString(), it.title, it.members) }
    if (group.unphasedMembers.isEmpty()) return phases
    return phases + phase("unphased", if (phases.isEmpty()) threadWords.agents() else threadWords.otherAgents(), group.unphasedMembers)
}

/** Which phase is open after a tap on a chip, or on the workflow itself when [tapped] is null. */
fun nextWorkflowPhase(phases: List<WorkflowPhase>, selected: String?, tapped: String? = null): String? {
    val open = selected?.takeIf { key -> phases.any { it.key == key } }
    if (tapped != null) return tapped.takeIf { it != open }
    if (open != null) return null
    val filled = phases.filter { it.members.isNotEmpty() }
    return (filled.find { it.tone == WorkflowPhase.Tone.Working } ?: filled.find { it.tone == WorkflowPhase.Tone.Failed } ?: filled.lastOrNull())?.key
}
