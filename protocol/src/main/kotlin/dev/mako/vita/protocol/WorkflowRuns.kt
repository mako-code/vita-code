package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.IssueRef
import dev.mako.vita.protocol.review.PullRef
import java.text.Collator
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a run is about: an issue, a pull request, a thread or a web address. */
@Serializable
data class WorkflowSubject(
    val kind: String,
    val key: String = "",
    val address: JsonElement? = null,
    val title: String = "",
    val url: String? = null,
)

@Serializable
data class WorkflowRun(
    val runId: String,
    val workflow: String,
    val version: Int = 1,
    val title: String,
    /** running, waiting, paused, completed, stopped, skipped or cancelled. */
    val status: String,
    /** Why it is paused, what it waits on, or how it ended. */
    val detail: String? = null,
    val result: JsonElement? = null,
    val pauses: Int = 0,
    /** Its version is no longer registered, so it cannot go on until that version is back. */
    val retired: Boolean = false,
    /** When a paused run is resumed without anyone asking. */
    val resumesAt: Millis? = null,
    val parentRunId: String? = null,
    val parentStep: String? = null,
    val tags: List<String> = emptyList(),
    val subject: WorkflowSubject? = null,
    val startedAt: Millis,
    val updatedAt: Millis,
    val endedAt: Millis? = null,
)

@Serializable
data class WorkflowPlace(val threadId: String, val environmentId: String? = null)

/** A question a run asked. [request] is whatever the workflow gave, so it is read with [view]. */
@Serializable
data class WorkflowQuestion(
    val runId: String,
    val name: String,
    val request: JsonElement? = null,
    val kind: String? = null,
    val askedAt: Millis,
    /** The run's latest agent thread, for talking it through before answering. */
    val thread: WorkflowPlace? = null,
) {
    val view: WorkflowQuestionView by lazy(LazyThreadSafetyMode.PUBLICATION) { questionView(this) }
}

@Serializable
data class WorkflowAsk(val kind: String, val label: String)

@Serializable
data class WorkflowSummary(val name: String, val version: Int = 1, val triggers: List<String> = emptyList(), val asks: List<WorkflowAsk> = emptyList())

@Serializable
data class WorkflowUnlisted(val runs: Int = 0, val questions: Int = 0)

internal object RunsOnce : OnceEach<WorkflowRun>(WorkflowRun.serializer(), "runs of workflows", { it.runId })
internal object QuestionsOnce : OnceEach<WorkflowQuestion>(WorkflowQuestion.serializer(), "questions of workflows", { it.runId to it.name })

@Serializable
data class WorkflowSnapshot(
    val workflows: List<WorkflowSummary> = emptyList(),
    /** Newest first. */
    @Serializable(RunsOnce::class) val runs: List<WorkflowRun> = emptyList(),
    @Serializable(QuestionsOnce::class) val questions: List<WorkflowQuestion> = emptyList(),
    val unlisted: WorkflowUnlisted? = null,
)

@Serializable
private data class WorkflowClosed(val runId: String, val name: String)

@Serializable
private data class WorkflowChange(
    val runs: List<WorkflowRun> = emptyList(),
    val removed: List<String> = emptyList(),
    val questions: List<WorkflowQuestion> = emptyList(),
    val closed: List<WorkflowClosed> = emptyList(),
    val unlisted: WorkflowUnlisted? = null,
)

/** The list after one frame of `workflows.subscribe`: a whole list, or what changed in it. */
fun WorkflowSnapshot?.applying(frame: JsonObject): WorkflowSnapshot {
    if (frame["_tag"] == null) return WireJson.decodeFromJsonElement(WorkflowSnapshot.serializer(), frame)
    val change = WireJson.decodeFromJsonElement(WorkflowChange.serializer(), frame)
    val base = this ?: WorkflowSnapshot()
    // Stable sorts, so entries of the same moment keep the order they were sent in.
    return base.copy(
        runs = merged(base.runs, change.runs, change.removed.toSet()) { it.runId }.sortedByDescending { it.startedAt },
        questions = merged(base.questions, change.questions, change.closed.mapTo(HashSet()) { it.runId to it.name }) { it.runId to it.name }
            .sortedWith(compareBy({ it.askedAt }, { it.runId }, { it.name })),
        unlisted = change.unlisted,
    )
}

private fun <T, K> merged(held: List<T>, changed: List<T>, gone: Set<K>, key: (T) -> K): List<T> {
    val fresh = LinkedHashMap<K, T>()
    changed.forEach { fresh[key(it)] = it }
    val kept = held.mapNotNull { entry ->
        val id = key(entry)
        if (id in gone) null else fresh.remove(id) ?: entry
    }
    return fresh.values + kept
}

// Questions

/** [description] is what picking it does. Without a reason the server refuses one that needs it. */
data class WorkflowChoice(val value: String, val description: String? = null, val requireReason: Boolean = false)

data class WorkflowLink(val label: String, val url: String)

data class WorkflowQuestionView(val title: String, val choices: List<WorkflowChoice>, val body: String?, val links: List<WorkflowLink>)

private fun JsonElement?.words(): String? = str()?.takeIf { it.isNotBlank() }

private val webAddress = Regex("^https?://[^\\s/?#]+", RegexOption.IGNORE_CASE)

/** A part that is missing or of another shape is left out instead of failing the whole list. */
private fun questionView(question: WorkflowQuestion): WorkflowQuestionView {
    val request = question.request.obj()
    val details = request?.get("choiceDetails").arr().orEmpty().mapNotNull { it.obj() }
    return WorkflowQuestionView(
        title = request?.get("title").words() ?: question.name,
        choices = request?.get("choices").arr().orEmpty().mapNotNull { it.str() }.map { value ->
            val detail = details.find { it["value"].str() == value }
            WorkflowChoice(value, detail?.get("description").words(), detail?.get("requireReason").bool() == true)
        },
        body = request?.get("data").obj()?.get("body").words(),
        links = request?.get("links").arr().orEmpty().mapNotNull { link ->
            val label = link.obj()?.get("label").words() ?: return@mapNotNull null
            val url = link.obj()?.get("url").str()?.takeIf(webAddress::containsMatchIn) ?: return@mapNotNull null
            WorkflowLink(label, url)
        },
    )
}

// Runs and the runs they invoked

data class WorkflowNode(
    val run: WorkflowRun,
    /** The runs it invoked, in the order they started. */
    val children: List<WorkflowNode> = emptyList(),
    val questions: List<WorkflowQuestion> = emptyList(),
) {
    /** Someone has to act on it, or on a run below it. */
    val needsPerson: Boolean get() = asks || children.any { it.needsPerson }
    val asks: Boolean get() = questions.isNotEmpty() || run.status == "paused"

    fun flat(): List<WorkflowNode> = listOf(this) + children.flatMap { it.flat() }
}

/** One workflow and the runs of it that nobody has to act on. */
data class WorkflowSection(
    val name: String,
    /** Null for a workflow this server no longer has registered. */
    val triggers: List<String>?,
    val active: List<WorkflowNode>,
    val finished: List<WorkflowNode>,
)

data class WorkflowGroups(val needsYou: List<WorkflowNode>, val workflows: List<WorkflowSection>) {
    /** Every run in the order it is listed, parents before the runs they invoked. */
    fun all(): List<WorkflowNode> = (needsYou + workflows.flatMap { it.active + it.finished }).flatMap { it.flat() }

    fun find(runId: String): WorkflowNode? = all().find { it.run.runId == runId }
}

/** The list with a run it leaves out, so a link to an old run still opens on it and can be answered. */
fun WorkflowSnapshot.with(detail: WorkflowRunDetail?): WorkflowSnapshot =
    if (detail == null || runs.any { it.runId == detail.run.runId }) this
    else copy(runs = runs + detail.run, questions = questions + detail.questions)

data class ListedRuns(val runs: List<WorkflowRun>, val skipped: Int)

/** Leaves out runs a workflow skipped as not its to do. One that another run invoked stays, as a step of that one. */
fun listedWorkflowRuns(runs: List<WorkflowRun>, showSkipped: Boolean): ListedRuns {
    val (hidden, shown) = runs.partition { it.status == "skipped" && it.parentRunId == null }
    return ListedRuns(if (showSkipped) runs else shown, hidden.size)
}

fun WorkflowSnapshot.groups(showSkipped: Boolean = true): WorkflowGroups =
    groupWorkflowRuns(workflows, if (showSkipped) runs else listedWorkflowRuns(runs, false).runs, questions)

/** What waits on a person first, then each workflow with its runs. A run that another invoked sits under that one. */
fun groupWorkflowRuns(workflows: List<WorkflowSummary>, runs: List<WorkflowRun>, questions: List<WorkflowQuestion>): WorkflowGroups {
    val listed = runs.mapTo(HashSet()) { it.runId }
    val (roots, invoked) = runs.partition { it.parentRunId == null || it.parentRunId !in listed }
    val below = invoked.groupBy { it.parentRunId }
    val asked = questions.groupBy { it.runId }
    fun node(run: WorkflowRun): WorkflowNode =
        WorkflowNode(run, below[run.runId].orEmpty().sortedBy { it.startedAt }.map(::node), asked[run.runId].orEmpty())
    val (needsYou, rest) = roots.map(::node).partition { it.needsPerson }
    val byName = rest.groupBy { it.run.workflow }
    val registered = workflows.associateBy { it.name }
    val names = LinkedHashSet<String>().apply { addAll(byName.keys); addAll(registered.keys); runs.mapTo(this) { it.workflow } }
    val collator = Collator.getInstance()
    return WorkflowGroups(
        needsYou,
        names.map { name ->
            val (active, finished) = byName[name].orEmpty().partition { it.run.endedAt == null }
            WorkflowSection(name, registered[name]?.triggers, active, finished)
        }.sortedWith(
            compareBy<WorkflowSection> { if (it.active.isNotEmpty()) 0 else if (it.finished.isNotEmpty()) 1 else 2 }
                .thenComparing({ it.name }, collator),
        ),
    )
}

enum class WorkflowTab { NeedsYou, Running, All }

/** The three lists a person switches between, newest change first. */
fun WorkflowGroups.lists(): Map<WorkflowTab, List<WorkflowNode>> {
    fun List<WorkflowNode>.byChange() = sortedByDescending { it.run.updatedAt }
    val running = workflows.flatMap { it.active }.byChange()
    val waiting = needsYou.byChange()
    return mapOf(
        WorkflowTab.NeedsYou to waiting,
        WorkflowTab.Running to running,
        WorkflowTab.All to waiting + running + workflows.flatMap { it.finished }.byChange(),
    )
}

/** The list to open on: what waits on a person, else what is under way, else everything. */
fun WorkflowGroups.openingTab(): WorkflowTab = when {
    needsYou.isNotEmpty() -> WorkflowTab.NeedsYou
    workflows.any { it.active.isNotEmpty() } -> WorkflowTab.Running
    else -> WorkflowTab.All
}

/** Stands for questions asked with no kind, or with one their workflow does not declare. */
const val WORKFLOW_OTHER_KIND = ""

/** [label] is null for the other kind. */
data class WorkflowKind(val kind: String, val label: String?, val count: Int)

private fun kindOf(workflows: List<WorkflowSummary>, node: WorkflowNode, question: WorkflowQuestion): String =
    question.kind?.takeIf { kind -> workflows.find { it.name == node.run.workflow }?.asks.orEmpty().any { it.kind == kind } } ?: WORKFLOW_OTHER_KIND

fun WorkflowNode.asksKind(workflows: List<WorkflowSummary>, kind: String): Boolean =
    flat().any { node -> node.questions.any { kindOf(workflows, node, it) == kind } }

/**
 * The declared kinds of the open questions, in declared order, then the others. [picked] stays listed
 * at zero, so a filter with nothing left can be undone. Empty when there is nothing to choose between.
 */
fun workflowKinds(sources: List<Pair<List<WorkflowSummary>, List<WorkflowNode>>>, picked: String? = null): List<WorkflowKind> {
    val counts = LinkedHashMap<String, Int>()
    val labels = LinkedHashMap<String, String>()
    for ((workflows, nodes) in sources) {
        for (node in nodes.flatMap { it.flat() }) for (question in node.questions) counts.merge(kindOf(workflows, node, question), 1, Int::plus)
        for (workflow in workflows) for (ask in workflow.asks) labels.putIfAbsent(ask.kind, ask.label)
    }
    if (picked != null) counts.putIfAbsent(picked, 0)
    val other = counts.remove(WORKFLOW_OTHER_KIND)
    if (counts.isEmpty() && picked == null) return emptyList()
    return (labels.keys + counts.keys).mapNotNull { kind -> counts[kind]?.let { WorkflowKind(kind, labels[kind] ?: kind, it) } } +
        listOfNotNull(other?.let { WorkflowKind(WORKFLOW_OTHER_KIND, null, it) })
}

private const val MarkTones = 5
private const val MarkScan = 32
private val markWords = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*")

data class WorkflowMark(val letters: String, val tone: Int)

/** A workflow's mark in a list: two letters and one of a few tones, the same every time. */
fun workflowMark(name: String): WorkflowMark {
    val words = markWords.findAll(name).take(2).map { it.value }.toList()
    val letters = if (words.size > 1) firstCharacters(words[0], 1) + firstCharacters(words[1], 1) else firstCharacters(words.firstOrNull() ?: name, 2)
    val hash = name.codePoints().toArray().fold(0) { hash, char -> (hash * 31 + char) % 9973 }
    return WorkflowMark(letters.uppercase(), hash % MarkTones)
}

private val wholeLetters = Regex("\\X")

/** Reads only a bounded start: a letter with thousands of marks on it is still one character. */
private fun firstCharacters(text: String, count: Int): String {
    val start = text.substring(0, text.offsetByCodePoints(0, minOf(MarkScan, text.codePointCount(0, text.length))))
    return wholeLetters.findAll(start).take(count).joinToString("") { it.value }
}

// How a run stands, in words

enum class WorkflowTone { Input, Failed, Working, Quiet, Done }

data class WorkflowStanding(val word: String, val tone: WorkflowTone)

fun WorkflowNode.standing(): WorkflowStanding {
    val input = WorkflowStanding(threadWords.runNeedsYou(), WorkflowTone.Input)
    if (questions.isNotEmpty()) return input
    val detail = run.detail.orEmpty()
    return when (run.status) {
        "paused" -> WorkflowStanding(threadWords.runPaused(), WorkflowTone.Failed)
        "running", "waiting" -> when {
            // Something below it holds it up. That matters more than what it does meanwhile.
            children.any { it.needsPerson } -> input
            run.status == "running" || detail.startsWith("agent ") -> WorkflowStanding(threadWords.runWorking(), WorkflowTone.Working)
            detail.startsWith("sleep ") -> WorkflowStanding(threadWords.runSleeping(), WorkflowTone.Quiet)
            detail.startsWith("queue ") -> WorkflowStanding(threadWords.runQueued(), WorkflowTone.Quiet)
            else -> WorkflowStanding(threadWords.runWaiting(), WorkflowTone.Quiet)
        }
        "completed" -> WorkflowStanding(threadWords.runDone(), WorkflowTone.Done)
        "stopped" -> WorkflowStanding(threadWords.runStopped(), WorkflowTone.Quiet)
        "skipped" -> WorkflowStanding(threadWords.runSkipped(), WorkflowTone.Quiet)
        "cancelled" -> WorkflowStanding(threadWords.runCancelled(), WorkflowTone.Quiet)
        else -> WorkflowStanding(run.status.replaceFirstChar { it.uppercase() }, WorkflowTone.Quiet)
    }
}

private fun firstLine(text: String) = text.trim().substringBefore('\n').trim()

/** What a run is at right now, as the line under its title. */
fun WorkflowNode.now(): String {
    val detail = run.detail?.trim().orEmpty()
    questions.firstOrNull()?.let { asked ->
        return if (questions.size > 1) threadWords.runAsksMore(asked.view.title, questions.size - 1) else threadWords.runAsks(asked.view.title)
    }
    val below = children.flatMap { it.flat() }
    return when (run.status) {
        "paused" -> if (detail.isEmpty()) threadWords.runStepFailed() else firstLine(detail)
        "running", "waiting" -> {
            val holding = below.find { it.asks }
            val open = below.filter { it.run.endedAt == null }
            when {
                holding != null -> "${holding.run.title}: ${holding.now()}"
                run.status == "running" -> threadWords.runOwnSteps()
                detail.startsWith("agent ") -> threadWords.runStepWorking(detail.substring(6))
                detail.startsWith("sleep ") -> threadWords.runSleepingAt(detail.substring(6))
                detail.startsWith("queue ") -> threadWords.runQueuedFor(detail.substring(6))
                open.size == 1 -> threadWords.runRuns(open[0].run.title)
                open.isNotEmpty() -> threadWords.runsUnderWay(open.size)
                detail.isEmpty() -> threadWords.runWaiting()
                else -> threadWords.runWaitingFor(detail)
            }
        }
        "completed" -> workflowResultLines(run.result).firstOrNull()?.let { firstLine(it.text) } ?: threadWords.runFinished()
        else -> if (detail.isEmpty()) threadWords.runEndedEarly() else firstLine(detail)
    }
}

data class WorkflowFact(val label: String?, val value: String) {
    val text: String get() = if (label == null) value else "$label: $value"
}

/** A result as lines a person can read: a sentence, or the fields of an object. */
fun workflowResultLines(result: JsonElement?): List<WorkflowFact> = when (result) {
    null, JsonNull -> emptyList()
    is JsonPrimitive -> listOf(WorkflowFact(null, result.content))
    is JsonArray -> listOf(WorkflowFact(null, result.toString()))
    is JsonObject -> result.map { (label, value) -> WorkflowFact(label, value.str() ?: value.toString()) }
}

// What a run is about

val WorkflowSubject.issue: IssueRef?
    get() = address.takeIf { kind == "issue" }?.let { runCatching { WireJson.decodeFromJsonElement(IssueRef.serializer(), it) }.getOrNull() }

val WorkflowSubject.pull: PullRef?
    get() = address.takeIf { kind == "pullRequest" }?.let { runCatching { WireJson.decodeFromJsonElement(PullRef.serializer(), it) }.getOrNull() }

/** A thread in the run's own environment. */
val WorkflowSubject.threadId: String? get() = if (kind == "thread") address.obj()?.get("threadId").str() else null

private val urlHost = Regex("^[A-Za-z][A-Za-z0-9+.-]*://(?:[^/?#@]*@)?([^/?#]+)")

/** `#412` for something on a git host, a tracker's own key such as `ENG-12`, else the title or the web host. */
val WorkflowSubject.label: String
    get() {
        pull?.let { return "#${it.number}" }
        issue?.let { return if (it.key.isNotEmpty() && it.key.all { digit -> digit in '0'..'9' }) "#${it.key}" else it.key }
        return title.ifEmpty { url?.let { urlHost.find(it)?.groupValues?.get(1) } ?: kind }
    }

/** The label, then the title when that says more. */
val WorkflowSubject.line: String get() = label.let { if (title.isEmpty() || title == it) it else "$it $title" }
