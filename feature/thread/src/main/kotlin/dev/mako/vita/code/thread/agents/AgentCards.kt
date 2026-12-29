package dev.mako.vita.code.thread

import androidx.compose.runtime.Immutable
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.AgentLine
import dev.mako.vita.protocol.AgentStop
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RemoteChild
import dev.mako.vita.protocol.RuntimeSubagent
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WorkflowPhase
import dev.mako.vita.protocol.effortLabel
import dev.mako.vita.protocol.resolveSubagentMetadata
import dev.mako.vita.protocol.subagentCardDetail
import dev.mako.vita.protocol.spokenProgress
import dev.mako.vita.protocol.subagentCardPreview
import dev.mako.vita.protocol.subagentStatusLabel
import dev.mako.vita.protocol.subagentTitle
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.waitingForWork
import dev.mako.vita.protocol.workflowMemberModelSelection
import dev.mako.vita.protocol.workflowPhases

/** Where an agent's conversation opens. [through] names the machine when only its link can read it. */
@Immutable
internal data class AgentPlace(val environmentId: String, val threadId: String, val machine: String? = null) {
    val key: String get() = threadKey(environmentId, threadId)
}

/** An agent in words, ready to draw. */
@Immutable
internal data class AgentCard(
    val key: String,
    val depth: Int,
    val title: String,
    val status: ThreadStatus,
    val word: String,
    /** Agent, model, effort and where it works. */
    val facts: String,
    val detail: String?,
    val startedAt: Long?,
    val completedAt: Long?,
    val running: Boolean,
    val place: AgentPlace?,
    val stop: AgentStop? = null,
    val phases: List<PhaseCard>? = null,
    val removal: AgentRemoval? = null,
    val completed: Boolean = false,
    val result: String? = null,
    val brief: String? = null,
) {
    // A worker waiting to be woken stays in Active without a running timer.
    val parked: Boolean get() = status == ThreadStatus.Waiting && !running

    /** Whether the whole result says more than the line of it that [detail] shows. A long one always does, so it is not read for this. */
    val tellsMore: Boolean get() = !running && !parked && !result.isNullOrBlank() && (result.length > 600 || subagentCardDetail(result) != detail)

    /** What a screen reader says in one go. */
    val spoken: String get() = listOfNotNull(title, word, facts.ifEmpty { null }, detail).joinToString(", ")
}

@Immutable
internal data class PhaseCard(val key: String, val title: String, val count: String?, val tone: WorkflowPhase.Tone, val members: List<AgentCard>, val phase: WorkflowPhase)

/** What the sheet of agents parts its rows by, in the order they stand there. */
internal enum class BoardPart { Asks, Running, Waiting, Ended }

@Immutable
internal data class BoardSection(
    val part: BoardPart, val cards: List<AgentCard>,
    /** How many are in this state. One that ended can stand above another that still works. */
    val count: Int,
    /** How many of those that ended here failed. */
    val failed: Int = 0,
    /** Who started a card, by its key, where the list no longer shows that by its place. */
    val origins: Map<String, String> = emptyMap(),
)

/** Everyone below an agent, each counted once. Those that ended well or were stopped are only in [total]. */
@Immutable
internal data class FamilyTally(val total: Int = 0, val asks: Int = 0, val running: Int = 0, val waiting: Int = 0, val failed: Int = 0) {
    operator fun plus(other: FamilyTally) = FamilyTally(total + other.total, asks + other.asks, running + other.running, waiting + other.waiting, failed + other.failed)
}

private fun AgentCard.tally(asking: Set<String>): FamilyTally {
    var tally = FamilyTally()
    eachAgent { person ->
        val part = person.part(asking)
        tally += FamilyTally(
            1, if (part == BoardPart.Asks) 1 else 0, if (part == BoardPart.Running) 1 else 0, if (part == BoardPart.Waiting) 1 else 0,
            if (part == BoardPart.Ended && person.status == ThreadStatus.Failed) 1 else 0,
        )
    }
    return tally
}

/** What stands below each parent of the section, by the parent's key. Taken from all its cards, so a folded parent keeps its control. */
internal fun BoardSection.families(asking: Set<String>): Map<String, FamilyTally> {
    class Open(val card: AgentCard, var below: FamilyTally = FamilyTally())
    val families = HashMap<String, FamilyTally>()
    val path = ArrayList<Open>()
    fun finish() {
        val ended = path.removeAt(path.lastIndex)
        if (ended.below.total > 0) families[ended.card.key] = ended.below
        path.lastOrNull()?.let { it.below += ended.card.tally(asking) + ended.below }
    }
    for (card in cards) {
        while (path.isNotEmpty() && path.last().card.depth >= card.depth) finish()
        path += Open(card)
    }
    while (path.isNotEmpty()) finish()
    return families
}

@Immutable
internal data class AgentBoard(val sections: List<BoardSection>, val done: Int, val total: Int, val ended: Int)

internal enum class AgentFilter { Active, History, All }

private class AgentFamily(val card: AgentCard, var part: BoardPart, val below: MutableList<AgentFamily> = ArrayList())

private fun AgentCard.part(asking: Set<String>) = when {
    asks(asking) -> BoardPart.Asks
    running -> BoardPart.Running
    parked -> BoardPart.Waiting
    else -> BoardPart.Ended
}

/** Search and status filters show matching individuals, even inside a previously closed workflow. */
internal fun AgentBoard.visible(filter: AgentFilter, query: String, asking: Set<String>): List<BoardSection> {
    val term = query.trim()
    if (filter == AgentFilter.All && term.isEmpty()) return sections
    val groups = linkedMapOf<BoardPart, MutableList<AgentCard>>()
    val origins = HashMap<String, String>()
    fun add(card: AgentCard, parent: AgentCard?) {
        val part = card.part(asking)
        if (filter == AgentFilter.Active && part == BoardPart.Ended || filter == AgentFilter.History && part != BoardPart.Ended) return
        if (term.isNotEmpty() && !card.matches(term)) return
        groups.getOrPut(part) { ArrayList() }.add(if (card.depth == 0) card else card.copy(depth = 0))
        if (parent != null) origins[card.key] = agentHeading(parent.title)
    }
    for (section in sections) section.cards.withParents(null) { card, parent ->
        if (card.phases == null || card.phases.all { it.members.isEmpty() }) add(card, parent)
        else {
            for (phase in card.phases) phase.members.withParents(card, ::add)
        }
    }
    return groups.toSortedMap().map { (part, cards) ->
        if (part == BoardPart.Ended) cards.sortByDescending { it.completedAt ?: it.startedAt ?: 0L }
        BoardSection(
            part, cards, cards.size, if (part == BoardPart.Ended) cards.count { it.status == ThreadStatus.Failed } else 0,
            cards.mapNotNull { card -> origins[card.key]?.let { card.key to it } }.toMap(),
        )
    }
}

/** Visits cards that stand parents first with whoever started each, or with [root] where nobody above did. */
private fun List<AgentCard>.withParents(root: AgentCard?, visit: (AgentCard, AgentCard?) -> Unit) {
    val path = ArrayList<AgentCard>()
    for (card in this) {
        while (path.isNotEmpty() && path.last().depth >= card.depth) path.removeAt(path.lastIndex)
        visit(card, path.lastOrNull() ?: root)
        path += card
    }
}

private fun AgentCard.matches(term: String): Boolean =
    title.contains(term, ignoreCase = true) || facts.contains(term, ignoreCase = true) ||
        detail?.contains(term, ignoreCase = true) == true || word.contains(term, ignoreCase = true) ||
        result?.contains(term, ignoreCase = true) == true

internal fun BoardSection.folded(closed: Set<String>): List<AgentCard> {
    if (closed.isEmpty()) return cards
    var hiddenBelow = Int.MAX_VALUE
    return cards.filter { card ->
        if (card.depth > hiddenBelow) false else {
            hiddenBelow = if (card.key in closed) card.depth else Int.MAX_VALUE
            true
        }
    }
}

/** Before the first member is announced, a workflow is still visible as one active agent. */
internal inline fun AgentCard.eachAgent(visit: (AgentCard) -> Unit) {
    if (phases == null || phases.all { it.members.isEmpty() }) visit(this)
    else for (phase in phases) phase.members.forEach(visit)
}

/** The threads of an agent, or of everyone in its workflow. */
internal fun AgentCard.asks(asking: Set<String>): Boolean =
    asking.isNotEmpty() && (place?.key in asking || phases?.any { phase -> phase.members.any { it.asks(asking) } } == true)

/**
 * Parts agents by what they need, and keeps whoever started another right above it. Those at work stand by when they
 * started and not by their last news, so a step that one of them takes moves no row.
 */
internal fun activeAgents(cards: List<AgentCard>, asking: Set<String>): List<AgentCard> =
    cards.filter { it.part(asking) != BoardPart.Ended }.sortedBy { it.part(asking) }

internal fun agentBoard(cards: List<AgentCard>, asking: Set<String>): AgentBoard {
    val roots = ArrayList<AgentFamily>()
    val path = ArrayList<AgentFamily>()
    var total = 0
    var completed = 0
    var history = 0
    fun finish() {
        val child = path.removeAt(path.lastIndex)
        path.lastOrNull()?.let { it.part = minOf(it.part, child.part) }
    }
    for (card in cards) {
        while (path.isNotEmpty() && path.last().card.depth >= card.depth) finish()
        val family = AgentFamily(card, BoardPart.Ended)
        card.eachAgent { person ->
            val part = person.part(asking)
            family.part = minOf(family.part, part)
            total++
            if (person.completed) completed++
            if (part == BoardPart.Ended) history++
        }
        (path.lastOrNull()?.below ?: roots) += family
        path += family
    }
    while (path.isNotEmpty()) finish()
    val order = compareBy<AgentFamily> { it.part }.thenByDescending {
        with(it.card) { if (it.part == BoardPart.Ended) completedAt ?: startedAt ?: 0L else startedAt ?: Long.MAX_VALUE }
    }.thenBy { it.card.key }
    val sections = roots.groupBy { it.part }.toSortedMap().map { (part, families) ->
        val rows = ArrayList<AgentCard>()
        var count = 0
        var failed = 0
        val pending = ArrayDeque(families.sortedWith(order))
        while (pending.isNotEmpty()) {
            val family = pending.removeFirst()
            rows.add(family.card)
            family.card.eachAgent {
                if (it.part(asking) == part) {
                    count++
                    if (part == BoardPart.Ended && it.status == ThreadStatus.Failed) failed++
                }
            }
            val children = family.below
            if (children.size > 1) children.sortWith(order)
            for (index in children.indices.reversed()) pending.addFirst(children[index])
        }
        BoardSection(part, rows, count, failed)
    }
    return AgentBoard(sections, completed, total, history)
}

internal fun pulseOf(status: String): ThreadStatus = when (status) {
    "pending", "running" -> ThreadStatus.Working
    "waiting" -> ThreadStatus.Waiting
    "failed" -> ThreadStatus.Failed
    else -> ThreadStatus.Ready
}

/** [pulseOf] for a row that also tells work that finished from work that was stopped. */
private fun cardPulse(status: String): ThreadStatus = when (status) {
    "completed" -> ThreadStatus.Done
    "cancelled", "interrupted" -> ThreadStatus.Offline
    else -> pulseOf(status)
}

internal fun isRunning(status: String): Boolean = status == "pending" || status == "running" || status == "waiting"

internal fun placeOf(environmentId: String, childThreadId: String?, remote: RemoteChild?): AgentPlace? =
    childThreadId?.let { AgentPlace(environmentId, it) } ?: remote?.let { AgentPlace(it.environmentId, it.threadId, it.label.ifEmpty { say(R.string.thread_another_computer) }) }

/** Turns agents into words. One per open conversation, since it keeps what each machine offers. */
internal class AgentWriter(private val environmentId: String, private val projects: Map<String, ProjectShell>, private val catalogOf: (environmentId: String) -> ModelCatalog?) {
    fun cards(now: AgentsNow, own: ThreadShell?): List<AgentCard> {
        val cards = now.tree.lines.mapTo(ArrayList()) { card(it, now, own) }
        if (now.core.notices.isEmpty()) return cards
        val known = cards.mapNotNullTo(HashSet()) { it.place?.key }
        for (card in cards) card.phases?.forEach { phase ->
            phase.members.mapNotNullTo(known) { it.place?.key }
        }
        for ((id, item) in now.core.notices) {
            val place = AgentPlace(environmentId, id)
            if (id == own?.id || id in now.gone || place.key in known) continue
            val status = noticeStatus(item.outcome)
            val title = now.threads[id]?.title?.takeIf { it.isNotBlank() }
                ?: item.summary?.takeIf { it.isNotBlank() }?.let(::agentNoticeTitle) ?: say(R.string.thread_subagent)
            cards += AgentCard("notice:${place.key}", 0, agentHeading(title), status, noticeWord(status),
                "", item.detail?.let(::subagentCardDetail), null, item.completedAt, false, place, completed = status == ThreadStatus.Done, result = item.detail)
        }
        return cards
    }


    private fun card(line: AgentLine, now: AgentsNow, own: ThreadShell?): AgentCard {
        val agent = line.subagent
        val shell = line.childShell
        val selection = agent?.modelSelection ?: shell?.modelSelection
        val instance = agent?.providerInstanceId ?: shell?.providerInstanceId
        val catalog = catalogOf(agent?.remoteChild?.environmentId ?: environmentId)
        val provider = catalog?.provider(instance)
        val parent = now.threads[line.parentThreadId] ?: own
        val about = resolveSubagentMetadata(
            if (agent != null) agent.model else shell?.modelSelection?.model, selection, provider, parent, shell,
            parent?.let { projects[it.projectId] }, shell?.let { projects[it.projectId] },
        )
        val group = line.group
        val title = group?.workflow?.workflowName ?: subagentTitle(agent?.title ?: shell?.title, agent?.prompt.orEmpty())
        val phases = group?.let { workflowPhases(it) }
        val members = phases?.flatMap { it.members }.orEmpty()
        val facts = if (group != null) {
            listOfNotNull(provider?.name, if (members.isEmpty()) null else many(R.plurals.thread_agents_done_of, members.size, members.count { it.status == "completed" }))
        } else {
            listOfNotNull(provider?.name, about.modelLabel.takeIf { it != ThreadWords.current.modelNotReported() }, catalog?.effortLabel(selection)) + about.workspace.map { it.value }
        }
        return AgentCard(
            line.key, line.depth, agentHeading(title), if (agent?.waitingForWork == true) ThreadStatus.Waiting else cardPulse(line.status),
            subagentStatusLabel(line.status, agent?.parked == true).let { state -> agent?.remoteChild?.label?.ifEmpty { null }?.let { say(R.string.thread_on_2, state, it) } ?: state },
            facts.joinToString(" · "), agent?.takeIf { group == null && !it.waitingForWork }?.let { subagentCardPreview(it.status, it.result, it.progress)?.let { words -> if (it.status == "running") spokenProgress(words) else words } },
            line.startedAt, line.completedAt, isRunning(line.status), placeOf(environmentId, line.childThreadId, agent?.remoteChild).takeIf { group == null }, line.stop,
            phases?.map { phase ->
                PhaseCard(
                    phase.key, phase.title, "${phase.done}/${phase.members.size}".takeIf { phase.tone == WorkflowPhase.Tone.Working || phase.tone == WorkflowPhase.Tone.Failed }, phase.tone,
                    phase.members.flatMap { member ->
                        listOf(member(member, now, catalog, instance, provider?.name)) + now.tree.belowMembers[member.childThreadId].orEmpty().map { helper ->
                            // Their depth starts at one again, the same as the member that started them.
                            card(helper, now, own).let { it.copy(depth = it.depth + 1) }
                        }
                    },
                    phase,
                )
            },
            removal = line.removable?.let(::AgentRemoval), completed = line.status == "completed", result = agent?.result,
            brief = agent?.prompt?.takeIf { it.isNotBlank() && it != agentHeading(title) }
                ?: title.takeIf { it != agentHeading(it) },
        )
    }

    private fun member(member: RuntimeSubagent, now: AgentsNow, catalog: ModelCatalog?, instance: String?, provider: String?): AgentCard {
        val selection = workflowMemberModelSelection(member, instance.orEmpty())
        val model = member.model?.takeIf { it.isNotBlank() }?.let { resolveSubagentMetadata(it, null, catalog?.provider(instance)).modelLabel }
        val effort = member.effort?.ifEmpty { null }?.let { catalog?.effortLabel(selection) ?: it.replaceFirstChar(Char::uppercaseChar) }
        val failed = member.status == "failed"
        return AgentCard(
            member.id, 1, subagentTitle(member.title, ""), cardPulse(member.status), subagentStatusLabel(member.status).let { if (member.cached) say(R.string.thread_from_before, it) else it },
            listOfNotNull(provider, model, effort, member.speed?.ifEmpty { null }?.replaceFirstChar(Char::uppercaseChar)).joinToString(" · "),
            if (failed) subagentCardDetail(member.error) ?: subagentCardDetail(member.result) else subagentCardPreview(member.status, member.result, member.progress)?.let { if (member.status == "running") spokenProgress(it) else it },
            member.startedAt, member.completedAt, isRunning(member.status), member.childThreadId?.takeIf { it in now.threads }?.let { AgentPlace(environmentId, it) },
            completed = member.status == "completed", result = if (failed) member.error?.takeIf { it.isNotBlank() } ?: member.result else member.result,
        )
    }
}
