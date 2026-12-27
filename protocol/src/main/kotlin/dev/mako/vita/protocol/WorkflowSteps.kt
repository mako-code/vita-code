package dev.mako.vita.protocol

import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class WorkflowStep(
    val name: String,
    /** step, wait, agent, ask, sleep or queue. */
    val kind: String,
    /** running, completed or failed. */
    val status: String,
    val attempts: Int = 1,
    val detail: String? = null,
    /** The thread an agent worked in, on [environmentId] or on the run's own machine. */
    val threadId: String? = null,
    val environmentId: String? = null,
    val result: JsonElement? = null,
    /** What an agent said in closing, when its result is data. */
    val said: String? = null,
    /** For a step that waits for a place in a pool: how many asked before it. */
    val ahead: Int? = null,
    val startedAt: Millis,
    val endedAt: Millis? = null,
)

@Serializable
data class WorkflowRunDetail(
    val run: WorkflowRun,
    @Serializable(RunStepsOnce::class) val steps: List<WorkflowStep> = emptyList(),
    @Serializable(QuestionsOnce::class) val questions: List<WorkflowQuestion> = emptyList(),
    /** The runs it invoked, also those the list leaves out. */
    @Serializable(RunsOnce::class) val children: List<WorkflowRun> = emptyList(),
)

internal object RunStepsOnce : OnceEach<WorkflowStep>(WorkflowStep.serializer(), "steps of a run", { it.name })

/** The runs [node] invoked. The detail reaches past the list's window, and the list's copies are live. */
fun workflowChildren(node: WorkflowNode, detail: WorkflowRunDetail?): List<WorkflowRun> {
    val children = LinkedHashMap<String, WorkflowRun>()
    detail?.children?.forEach { children[it.runId] = it }
    node.children.forEach { children[it.run.runId] = it.run }
    return children.values.toList()
}

/** A row of a run's story. */
sealed interface WorkflowRow {
    val startMs: Long
    val endMs: Long

    /** Something that took time or involved someone. */
    data class Beat(
        val step: WorkflowStep,
        override val startMs: Long,
        override val endMs: Long,
        /** The run this step invoked and waited for. */
        val child: WorkflowRun? = null,
        /** Another beat was under way at the same time. */
        val parallel: Boolean = false,
    ) : WorkflowRow {
        val name: String get() = step.name
        val kind: String get() = if (child != null) "run" else step.kind
        val running: Boolean get() = step.status == "running"
        val failed: Boolean get() = step.status == "failed"
        val thread: WorkflowPlace? get() = step.threadId?.let { WorkflowPlace(it, step.environmentId) }

        /** When it stops overlapping what starts after it. One still under way never does. */
        internal val openEnd: Long get() = if (running) Long.MAX_VALUE else endMs
    }

    /** Bookkeeping between two beats. */
    data class Quick(val steps: List<WorkflowStep>, override val startMs: Long, override val endMs: Long) : WorkflowRow

    /** Beats that were under way at the same time. */
    data class Together(val beats: List<Beat>) : WorkflowRow {
        override val startMs: Long get() = beats.minOf { it.startMs }
        override val endMs: Long get() = beats.maxOf { it.endMs }
    }
}

private const val QuickStepMs = 1_000

/**
 * A run's steps as the story of the run: a beat for each that took time or involved someone, and one
 * row for the quick ones between two beats. An invoked run takes the place of the steps that started and awaited it.
 */
fun workflowTimeline(run: WorkflowRun, steps: List<WorkflowStep>, children: List<WorkflowRun>, nowMs: Long): List<WorkflowRow> {
    val childByStep = children.filter { it.parentRunId == run.runId && it.parentStep != null }.associateBy { it.parentStep }
    // The clock given can be a minute old. Now is never before anything the run has done.
    val now = maxOf(nowMs, run.startedAt, steps.maxOfOrNull { it.endedAt ?: it.startedAt } ?: 0)
    val rows = ArrayList<WorkflowRow>()
    val quick = ArrayList<WorkflowStep>()
    fun flush() {
        if (quick.isEmpty()) return
        rows += WorkflowRow.Quick(quick.toList(), quick.first().startedAt, quick.last().let { it.endedAt ?: it.startedAt })
        quick.clear()
    }
    for (step in steps) {
        // The step that started an invoked run is told by the wait that follows it.
        if (step.kind == "step" && step.name.endsWith("/start") && step.name.removeSuffix("/start") in childByStep) continue
        val end = step.endedAt ?: now
        // A place given at once is bookkeeping too. A wait for one is a beat.
        val beat = (step.kind != "step" && step.kind != "queue") || step.status != "completed" || step.attempts > 1 || end - step.startedAt >= QuickStepMs
        if (!beat) {
            quick += step
            continue
        }
        flush()
        rows += WorkflowRow.Beat(step, step.startedAt, maxOf(step.startedAt, end), if (step.kind == "wait") childByStep[step.name] else null)
    }
    flush()
    val beats = rows.filterIsInstance<WorkflowRow.Beat>()
    return rows.map { row ->
        if (row !is WorkflowRow.Beat) row
        else row.copy(parallel = beats.any { it !== row && row.startMs < it.openEnd && it.startMs < row.openEnd })
    }
}

/** The timeline as it is read: beats that overlapped become one row. */
fun workflowFeed(timeline: List<WorkflowRow>): List<WorkflowRow> {
    val rows = ArrayList<WorkflowRow>()
    val together = ArrayList<WorkflowRow.Beat>()
    var until = 0L
    fun flush() {
        if (together.size == 1) rows += together[0] else if (together.size > 1) rows += WorkflowRow.Together(together.toList())
        together.clear()
    }
    for (row in timeline) {
        if (row !is WorkflowRow.Beat) {
            flush()
            rows += row
        } else if (together.isNotEmpty() && row.parallel && row.startMs < until) {
            together += row
            until = maxOf(until, row.openEnd)
        } else {
            flush()
            together += row
            until = row.openEnd
        }
    }
    flush()
    return rows
}

/** A step under way ends at the run's last change, which is exact enough to put the steps in order. */
fun workflowFeedOf(node: WorkflowNode, detail: WorkflowRunDetail): List<WorkflowRow> =
    workflowFeed(workflowTimeline(node.run, detail.steps, workflowChildren(node, detail), node.run.updatedAt))

fun List<WorkflowRow>.beats(): List<WorkflowRow.Beat> = flatMap {
    when (it) {
        is WorkflowRow.Beat -> listOf(it)
        is WorkflowRow.Together -> it.beats
        is WorkflowRow.Quick -> emptyList()
    }
}

/** Where a paused run stopped: the last step that failed, unless the run went on after it. */
fun List<WorkflowRow>.pausedAt(status: String): WorkflowRow.Beat? {
    if (status != "paused") return null
    val failed = beats().lastOrNull { it.failed } ?: return null
    val wentOn = any { row ->
        if (row is WorkflowRow.Together) row.beats.any { it !== failed && it.startMs >= failed.endMs } else row !== failed && row.startMs >= failed.endMs
    }
    return if (wentOn) null else failed
}

/** [by] is null on an answer kept before servers said. [session] is the client session that gave it. */
data class WorkflowAnswer(val choice: String, val reason: String?, val by: String?, val session: String?, val at: Long?)

val WorkflowStep.answer: WorkflowAnswer?
    get() {
        val given = result.obj() ?: return null
        fun text(key: String) = given[key].str()?.takeIf { it.isNotBlank() }
        return WorkflowAnswer(
            given["choice"].str() ?: return null, text("reason"), text("answeredBy"), text("answeredBySession"),
            text("answeredAt")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() },
        )
    }

data class WorkflowWithdrawal(val by: String, val reason: String?)

/** Who withdrew a question unanswered. */
val WorkflowStep.withdrawal: WorkflowWithdrawal?
    get() = result.obj()?.get("withdrawn").obj()?.let { gone ->
        WorkflowWithdrawal(gone["by"].str() ?: return null, gone["reason"].str()?.takeIf { it.isNotBlank() })
    }

private const val FactLength = 48
private const val FactsShown = 6

/** A string this long is the agent talking, not a fact about its work. */
private const val ProseLength = 80

data class WorkflowSummaryText(val said: String?, val facts: List<WorkflowFact>)

private fun factValue(value: JsonElement): String? = when (value) {
    is JsonPrimitive -> when {
        value.isString -> value.content.trim().takeIf { it.isNotEmpty() && it.length <= FactLength && '\n' !in it }
        value.bool() != null -> if (value.bool() == true) threadWords.answerYes() else threadWords.answerNo()
        value.content == "null" -> null
        else -> value.content
    }
    is JsonArray -> if (value.size !in 1..4) null else {
        val parts = value.map(::factValue)
        if (parts.any { it == null }) null else parts.joinToString(", ").takeIf { it.length <= FactLength }
    }
    is JsonObject -> null
}

private val humps = Regex("([a-z0-9])([A-Z])")
private val joints = Regex("[_-]+")

private fun factLabel(key: String) = key.replace(humps, "$1 $2").replace(joints, " ").lowercase()

/** An agent's words and the short facts of its result. The longest prose in the result stands in for missing words. */
fun WorkflowStep.summary(): WorkflowSummaryText {
    val kept = said?.trim()?.ifEmpty { null }
    result.str()?.let { return WorkflowSummaryText(kept ?: it.trim().ifEmpty { null }, emptyList()) }
    val data = result.obj() ?: return WorkflowSummaryText(kept, emptyList())
    val prose = if (kept != null) null else data.values.mapNotNull { it.str()?.trim() }.filter { it.length >= ProseLength }.maxByOrNull { it.length }
    return WorkflowSummaryText(
        kept ?: prose,
        data.mapNotNull { (key, value) -> factValue(value)?.let { WorkflowFact(factLabel(key), it) } }.take(FactsShown),
    )
}

/** A step's time in one shape down a column: 0.3s, 9.7s, 12s, then minutes. */
fun workflowStepTime(ms: Long): String {
    if (ms < 9_950 && ms % 1_000 != 0L) {
        // 1.45 has always read 1.4 in this column, so a half is not rounded up.
        return threadWords.seconds(BigDecimal.valueOf(maxOf(ms, 100), 3).setScale(1, RoundingMode.HALF_DOWN).toDouble(), 1)
    }
    val seconds = (ms + 500) / 1_000
    return if (seconds < 60) threadWords.time(null, null, seconds) else formatWorkDuration(ms)
}

// The first sentence of a reply

private val quoteMarks = Regex("^(?: {0,3}>[ \t]?)+")
private val fenceLine = Regex("^ {0,3}(`{3,}|~{3,})([^\n]*)$")
private val headingLine = Regex("^ {0,3}#{1,6}(?:[ \t]|$)")
private val tableLine = Regex("^[ \t]*\\|")
private val indentedLine = Regex("^(?: {4}| {0,3}\t)")
private val codeSpan = Regex("(`+)(.+?)\\1(?!`)")
private const val WordChar = "\\p{L}\\p{M}\\p{N}_"
private val underscores = Regex("(?<![$WordChar/])(__|_)(\\S(?:.*?\\S)?)\\1(?![$WordChar/])")

/** No emphasis opens beside a path separator or as `*.ext`, and none closes after a separator, so globs stay as written. */
private val stars = Regex("(?<![/\\\\*])(?!\\*\\.[\\p{L}\\p{N}_{*])(\\*{1,3})(?![*/])(\\S(?:.*?\\S)??)(?<![/\\\\*])\\1(?!\\*)")
private val sentenceStop = Regex("(?<!(?:^|\\s)[\"'“‘])[.!?][\"'”’]?(?=\\s|$)|[。！？][\"'”’）」』]?")
private val itemMark = Regex("^([-*]|\\d+\\.)\\s+")
private val heldCode = Regex("\u0000(\\d+)\u0000")
private val quoteStart = Regex("^(?:>\\s*)+")

/**
 * The first prose sentence of a reply as one line of plain text. Headings, tables and fenced code are
 * skipped, and indented text is a last resort.
 */
fun workflowOneLine(text: String): String {
    var fence: String? = null
    var fenceDepth = 0
    var indented: String? = null
    var found: String? = null
    for (line in text.split("\r\n", "\r", "\n")) {
        val quote = quoteMarks.find(line)?.value.orEmpty()
        val depth = quote.count { it == '>' }
        val content = line.substring(quote.length)
        val (marker, rest) = fenceLine.find(content)?.destructured ?: Regex("()()").find("")!!.destructured
        if (depth < fenceDepth) fence = null
        val open = fence
        if (open != null) {
            if (depth == fenceDepth && marker.startsWith(open) && rest.isBlank()) fence = null
            continue
        }
        if (marker.isNotEmpty() && !(marker[0] == '`' && '`' in rest)) {
            fence = marker
            fenceDepth = depth
            continue
        }
        if (content.isBlank() || headingLine.containsMatchIn(content) || tableLine.containsMatchIn(line)) continue
        if (!indentedLine.containsMatchIn(content)) {
            found = line
            break
        }
        if (indented == null) indented = line
    }
    val code = ArrayList<String>()
    val line = (found ?: indented).orEmpty().trim()
        .replace(quoteStart, "").replace(itemMark, "")
        // Code is a placeholder until the end, so its punctuation never ends the sentence.
        .replace(codeSpan) { code += it.groupValues[2]; "\u0000${code.size - 1}\u0000" }
    val plain = labelsOnly(line).replace(underscores, "$2").replace(stars, "$2")
    val sentence = sentenceStop.find(plain)?.let { plain.substring(0, it.range.last + 1) } ?: plain
    return sentence.replace(heldCode) { code.getOrNull(it.groupValues[1].toInt()) ?: it.value }
}

private class Opener(val at: Int, val image: Boolean, val links: Int)

/** Links and images as their labels. Brackets that are no link stay. */
private fun labelsOnly(text: String): String {
    if ("](" !in text) return text
    val openers = ArrayList<Opener>()
    val cuts = java.util.TreeMap<Int, Int>()
    var links = 0
    var at = 0
    while (at < text.length) {
        when (text[at]) {
            '\\' -> at++
            '!' -> if (text.getOrNull(at + 1) == '[') openers += Opener(at++, true, links)
            '[' -> openers += Opener(at, false, links)
            ']' -> {
                val opener = openers.removeLastOrNull()
                // A link cannot hold another, so one that closed turns off every bracket before it.
                val end = if (opener == null || !opener.image && opener.links != links || text.getOrNull(at + 1) != '(') null else target(text, at + 2)?.end
                if (opener != null && end != null) {
                    if (!opener.image) links++
                    cuts[opener.at] = opener.at + if (opener.image) 2 else 1
                    cuts[at] = end
                    at = end - 1
                }
            }
        }
        at++
    }
    val out = StringBuilder(text.length)
    var cursor = 0
    for ((from, to) in cuts) {
        if (from < cursor) continue
        out.append(text, cursor, from)
        cursor = to
    }
    return out.append(text, cursor, text.length).toString()
}
