package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SubagentUsage(val totalTokens: Long, val toolUses: Int? = null, val durationMs: Long? = null)

/** An agent as the screens show it: a subagent, a workflow, or one member of a workflow. */
data class RuntimeSubagent(
    val id: String,
    val kind: Kind,
    val title: String,
    val model: String?,
    val status: String,
    val firstSeenAt: Long,
    val updatedAt: Long,
    val effort: String? = null,
    val speed: String? = null,
    val activationCount: Int = 1,
    val usage: SubagentUsage? = null,
    val progress: String? = null,
    val result: String? = null,
    val error: String? = null,
    val parentAgentId: String? = null,
    val agentIndex: Int? = null,
    val phaseIndex: Int? = null,
    val phaseTitle: String? = null,
    val attempt: Int? = null,
    /** A resumed workflow reused this member's recorded answer. It did not run again. */
    val cached: Boolean = false,
    val workflowName: String? = null,
    val phases: List<SubagentWorkflow.Phase> = emptyList(),
    val runHandles: SubagentWorkflow.Handles? = null,
    val childThreadId: String? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
) {
    enum class Kind { Subagent, Workflow, WorkflowAgent }
}

private val TerminalStatuses = setOf("completed", "failed", "cancelled", "interrupted")

fun isTerminalSubagentStatus(status: String): Boolean = status in TerminalStatuses

fun isActiveSubagentStatus(status: String): Boolean = isWorkActive(status)

fun isLiveSubagentTurnItem(item: TurnItem): Boolean = item.type == "subagent" && isWorkActive(item.status)

/** Count workflow members in place of their coordinator. Repeated assignments on a remote
 * thread represent a single agent, even when only the later assignment is still running. */
internal fun countSubagentTurnItems(
    items: Iterable<TurnItem>,
    workflows: Map<String, FeedEntry.AgentCount> = emptyMap(),
): FeedEntry.AgentCount {
    var active = 0
    var total = 0
    var remotes: MutableMap<Pair<String, String>, Boolean>? = null
    for (item in items) {
        if (item.type != "subagent") continue
        val workflow = workflows[item.subagentId]
        val remote = item.remoteChild
        when {
            workflow != null -> {
                total += workflow.total
                active += workflow.active
            }
            remote != null -> {
                val key = remote.environmentId to remote.threadId
                val seen = remotes ?: HashMap<Pair<String, String>, Boolean>().also { remotes = it }
                val earlier = seen[key]
                if (earlier == null) total++
                if (earlier == true) continue
                val live = isLiveSubagentTurnItem(item)
                if (live) active++
                seen[key] = live
            }
            else -> {
                total++
                if (isLiveSubagentTurnItem(item)) active++
            }
        }
    }
    return FeedEntry.AgentCount(active, total)
}

/** Tells whether a notice that woke the agent comes from a subagent a known turn launched. */
class SubagentWakeMatcher {
    private val tasks = HashMap<String, String>()
    private val threads = HashMap<String, String>()

    fun record(item: TurnItem, runId: String) {
        if (item.type != "subagent") return
        item.subagentId?.let { tasks[it] = runId }
        item.childThreadId?.let { threads[it] = runId }
    }

    /** A child can finish after another prompt, so only a known launching turn counts. */
    fun matches(item: TurnItem?, runId: String): Boolean {
        if (item?.type != "notification" || item.outcome == "updated" || item.outcome == "unknown") return false
        val source = item.source.obj() ?: return false
        return when (source["kind"].str()) {
            "delegated_task" -> source["taskIds"].arr().orEmpty().let { ids -> ids.isNotEmpty() && ids.all { tasks[it.str()] == runId } }
            "subagent" -> (item.sourceRunId ?: threads[source["childThreadId"].str()]) == runId
            else -> false
        }
    }
}

fun createSubagentWakeMatcher(): SubagentWakeMatcher = SubagentWakeMatcher()

fun waitingOnSubagentsLabel(count: Int): String = if (count == 1) threadWords.waitingOnAgent() else threadWords.waitingOnAgents(count)

/** Shown in place of a duration for a member whose answer was reused. */
fun workflowMemberCachedLabel(): String = threadWords.cached()

private fun usageOf(totalTokens: Long?, toolCalls: Int?, durationMs: Long?): SubagentUsage? =
    totalTokens?.let { SubagentUsage(it, toolCalls, durationMs) }

private fun workflowMember(coordinator: RuntimeSubagent, agent: SubagentWorkflow.Agent): RuntimeSubagent {
    val unfinished = agent.state == "queued" || agent.state == "running"
    val status = when {
        unfinished && isTerminalSubagentStatus(coordinator.status) -> coordinator.status
        agent.state == "queued" -> "pending"
        agent.stopped -> "cancelled"
        else -> agent.state
    }
    val failed = status == "failed"
    val completedAt = if (!isTerminalSubagentStatus(status)) null else {
        agent.completedAt
            ?: if (agent.startedAt != null && agent.durationMs != null) agent.startedAt + agent.durationMs else coordinator.completedAt
    }
    return RuntimeSubagent(
        id = "${coordinator.id}:agent:${agent.index}",
        kind = RuntimeSubagent.Kind.WorkflowAgent,
        title = agent.label,
        model = agent.model,
        status = status,
        firstSeenAt = agent.queuedAt ?: agent.startedAt ?: coordinator.firstSeenAt,
        updatedAt = completedAt ?: agent.startedAt ?: coordinator.firstSeenAt,
        effort = agent.effort,
        speed = agent.speed,
        activationCount = agent.attempt ?: 1,
        usage = usageOf(agent.totalTokens, agent.toolCalls, agent.durationMs),
        progress = agent.prompt,
        result = agent.result.takeUnless { failed },
        error = agent.result.takeIf { failed },
        parentAgentId = coordinator.id,
        agentIndex = agent.index,
        phaseIndex = agent.phaseIndex,
        phaseTitle = agent.phaseTitle,
        attempt = agent.attempt,
        cached = agent.cached,
        workflowName = coordinator.workflowName,
        runHandles = coordinator.runHandles,
        childThreadId = agent.childThreadId,
        startedAt = agent.startedAt,
        completedAt = completedAt,
    )
}

/** Up to 80 characters of a prompt, for an agent nobody named. */
fun promptTitle(prompt: String): String {
    if (prompt.length <= 80) return prompt
    return prompt.substring(0, graphemeCut(prompt.take(79), 77)) + "..."
}

fun workflowMemberModelSelection(member: RuntimeSubagent, instanceId: String): ModelSelection? {
    if (member.model.isNullOrEmpty()) return null
    val options = ArrayList<JsonObject>()
    if (!member.effort.isNullOrEmpty()) options += buildJsonObject { put("id", "effort"); put("value", member.effort) }
    if (!member.speed.isNullOrEmpty()) options += buildJsonObject { put("id", "fastMode"); put("value", member.speed == "fast") }
    return ModelSelection(instanceId, member.model, JsonArray(options))
}

/** Every agent of a thread, with the members of a workflow after it. */
fun projectedSubagentsToRuntime(subagents: List<Subagent>): List<RuntimeSubagent> = subagents.flatMap { subagent ->
    val updatedAt = subagent.updatedAt ?: subagent.completedAt ?: subagent.startedAt ?: 0
    val workflow = subagent.workflow
    val coordinator = RuntimeSubagent(
        id = subagent.id,
        kind = if (workflow == null) RuntimeSubagent.Kind.Subagent else RuntimeSubagent.Kind.Workflow,
        title = subagent.title ?: promptTitle(subagent.prompt),
        model = subagent.model,
        status = subagent.status,
        firstSeenAt = subagent.startedAt ?: updatedAt,
        updatedAt = updatedAt,
        usage = workflow?.let { usageOf(it.totalTokens, it.toolCalls, it.durationMs) },
        progress = subagent.progress,
        result = subagent.result,
        error = subagent.result.takeIf { subagent.status == "failed" },
        workflowName = workflow?.name,
        phases = workflow?.phases.orEmpty(),
        runHandles = workflow?.runHandles,
        childThreadId = subagent.childThreadId,
        startedAt = subagent.startedAt,
        completedAt = subagent.completedAt,
    )
    listOf(coordinator) + workflow?.agents.orEmpty().map { workflowMember(coordinator, it) }
}

data class SubagentWorkflowGroup(
    val workflow: RuntimeSubagent,
    val phases: List<Phase>,
    val unphasedMembers: List<RuntimeSubagent>,
) {
    enum class PhaseState { Pending, Running, Done }

    data class Phase(
        val index: Int,
        val title: String,
        val members: List<RuntimeSubagent>,
        val state: PhaseState,
        val settledCount: Int,
    )
}

fun deriveWorkflowGroups(agents: List<RuntimeSubagent>): List<SubagentWorkflowGroup> {
    val members = agents.filter { it.kind != RuntimeSubagent.Kind.Workflow && it.parentAgentId != null }.groupBy { it.parentAgentId }
    val workflows = agents.filter { it.kind == RuntimeSubagent.Kind.Workflow }.sortedWith(compareBy({ it.firstSeenAt }, { it.id }))
    return workflows.map { workflow ->
        val byPhase = members[workflow.id].orEmpty().sortedBy { it.agentIndex ?: 0 }.groupBy { it.phaseIndex }
        // A phase is only declared once something in it starts, so the members can be ahead of the plan.
        val titles = java.util.TreeMap<Int, String>()
        for ((index, inPhase) in byPhase) {
            if (index != null) titles[index] = members[workflow.id].orEmpty().lastOrNull { it.phaseIndex == index && it.phaseTitle != null }?.phaseTitle
                ?: threadWords.phase(inPhase.first().phaseIndex!! + 1)
        }
        for (phase in workflow.phases) titles[phase.index] = phase.title
        val phases = titles.map { (index, title) ->
            val inPhase = byPhase[index].orEmpty()
            val state = when {
                inPhase.isEmpty() -> SubagentWorkflowGroup.PhaseState.Pending
                // An idle member can be resumed, so its phase is not over.
                inPhase.any { isActiveSubagentStatus(it.status) || it.status == "idle" } -> SubagentWorkflowGroup.PhaseState.Running
                else -> SubagentWorkflowGroup.PhaseState.Done
            }
            SubagentWorkflowGroup.Phase(index, title, inPhase, state, inPhase.count { isTerminalSubagentStatus(it.status) })
        }
        SubagentWorkflowGroup(workflow, phases, byPhase[null].orEmpty())
    }
}

private val ScriptOpening = Regex("export[$ToolSpace]+const[$ToolSpace]+meta$WorkWordEnd")

private fun isLineEnd(char: Char) = char == '\n' || char == '\r' || char == '\u2028' || char == '\u2029'

/** Workflow scripts open with their `meta` export, after any comments. */
private fun looksLikeWorkflowScript(text: String): Boolean {
    var at = 0
    while (at < text.length) {
        when {
            text[at].isWorkSpace() -> at++
            text.startsWith("//", at) -> while (at < text.length && !isLineEnd(text[at])) at++
            text.startsWith("/*", at) -> {
                val end = text.indexOf("*/", at + 2)
                if (end < 0) return false
                at = end + 2
            }
            else -> return ScriptOpening.matchAt(text, at) != null
        }
    }
    return false
}

/** Null [workflowScript] means the server never said, as in threads from before it marked them. */
fun isWorkflowScriptMessage(role: String, text: String, workflowScript: Boolean? = null): Boolean =
    role == "user" && (workflowScript ?: looksLikeWorkflowScript(text))

/** The first messages of a thread, as far as they can open a workflow. */
data class WorkflowMessage(val id: String, val role: String, val text: String, val workflowScript: Boolean? = null)

data class WorkflowOpening(
    val messageId: String,
    val script: String,
    val name: String?,
    val description: String?,
    val driver: String?,
    val providerInstanceId: String?,
    /** Null until the parent thread's own row for the workflow is loaded. */
    val group: SubagentWorkflowGroup?,
)

private fun isProviderNativeSubagentThread(thread: JsonObject): Boolean =
    thread["creationSource"].str() == "provider" && thread["lineage"].obj()?.get("relationshipToParent").str() == "subagent"

/**
 * What a workflow's own thread opens with: its first message is the script, shown as the plan.
 * [parentSubagents] are those of the parent thread, or null while that is not loaded.
 */
fun resolveWorkflowOpening(thread: JsonObject, messages: List<WorkflowMessage>, parentSubagents: List<Subagent>?): WorkflowOpening? {
    if (!isProviderNativeSubagentThread(thread)) return null
    val first = messages.firstOrNull { it.role == "user" }?.takeIf { it.workflowScript != false } ?: return null
    val threadId = thread["id"].str()
    val coordinator = parentSubagents?.find { it.childThreadId != null && it.childThreadId == threadId }
    if (coordinator?.workflow == null && !isWorkflowScriptMessage(first.role, first.text, first.workflowScript)) return null
    return WorkflowOpening(
        messageId = first.id,
        script = first.text,
        name = coordinator?.workflow?.name,
        description = coordinator?.title,
        driver = coordinator?.driver,
        providerInstanceId = coordinator?.providerInstanceId,
        group = coordinator?.takeIf { it.workflow != null }?.let { deriveWorkflowGroups(projectedSubagentsToRuntime(listOf(it))).firstOrNull() },
    )
}

/** The parent whose rows describe this thread's workflow. Null for other threads, so they never load their parent. */
fun workflowOpeningParentThreadId(thread: JsonObject, messages: List<WorkflowMessage>): String? {
    if (!isProviderNativeSubagentThread(thread)) return null
    val first = messages.firstOrNull { it.role == "user" } ?: return null
    if (!isWorkflowScriptMessage(first.role, first.text, first.workflowScript)) return null
    return thread["lineage"].obj()?.get("parentThreadId").str()
}

data class WorkflowOpeningHeadline(val title: String, val description: String?, val agents: String?)

/** The workflow, what it does, and how its agents stand. */
fun workflowOpeningHeadline(opening: WorkflowOpening): WorkflowOpeningHeadline {
    val title = opening.name ?: opening.description ?: threadWords.workflow()
    val members = opening.group?.let { group -> group.phases.flatMap { it.members } + group.unphasedMembers }.orEmpty()
    // Unlike other agent counts, an idle member of a workflow still counts as working.
    val statuses = members.map { if (it.status == "idle") "running" else it.status }
    return WorkflowOpeningHeadline(
        title,
        opening.description?.takeIf { it != title },
        if (members.isEmpty()) null else "${threadWords.agentCount(members.size)} · ${summarizeSubagentStatuses(statuses)}",
    )
}
