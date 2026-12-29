package dev.mako.vita.protocol

import java.lang.ref.WeakReference

/** What a working agent does now. */
data class ProgressLine(
    val current: String,
    /** [current] in a few words, for a single narrow line. */
    val short: String? = null,
    val position: StepPosition? = null,
) {
    fun at(step: StepPosition?): ProgressLine? = takeIf { position == step }
}

/** A tool call in English, for a model to read. Null when it is not one of T3's own tools. */
internal fun toolWords(item: TurnItem): String? {
    val (action, running, completed, detail) = resolveT3McpToolDefinition(item.toolName ?: item.title, item.input)?.labels?.takeIf { it.size == 4 } ?: return null
    return when (item.status) {
        "completed" -> completed
        "failed", "error" -> "Failed to ${action.lowercase()}"
        "declined" -> "Declined to ${action.lowercase()}"
        "stopped", "cancelled", "interrupted" -> "Stopped ${running.lowercase()}"
        else -> running
    } + " " + detail
}

/** The first line of the command an entry ran, without the shell around it. */
internal fun commandLine(item: TurnItem): String? = item.input.str()?.let(::withoutShellLaunch)?.lineSequence()?.firstOrNull()

/** Live progress: the log of a running turn a model reads, and the lines it writes. */
object ProgressLines {
    /** A turn shorter than this never costs anything. */
    const val FirstAfterMs = 6_000L

    /** Seconds between lines while no screen shows them: rarer the longer a turn goes on. */
    fun backgroundEvery(seconds: Int, ageMs: Long): Int = when {
        seconds <= 0 -> 0
        ageMs >= 2 * 3_600_000L -> maxOf(seconds, 600)
        ageMs >= 30 * 60_000L -> maxOf(seconds, 300)
        else -> maxOf(seconds, 120)
    }

    private const val PromptLimit = 3_000

    /** Stop at the first non-space beyond the limit. Tool output and replies can be many pages long. */
    fun oneLine(text: String, max: Int): String {
        if (max <= 0) return ""
        val line = StringBuilder(minOf(text.length, max, 128))
        var space = false
        for (c in text) {
            if (c <= ' ' || c == '\u007f' || c.isWhitespace()) {
                space = line.isNotEmpty()
                continue
            }
            if (space) line.append(' ')
            line.append(c)
            if (line.length > max) {
                var end = max - 1
                if (end > 0 && line[end - 1].isHighSurrogate()) end--
                return line.substring(0, end).trimEnd() + "…"
            }
            space = false
        }
        return line.toString()
    }

    fun clock(ms: Long): String = (ms / 1000).coerceAtLeast(0).let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }

    /** What the user asked for in [runId]. Empty when the server left it out. */
    fun request(state: ThreadState, runId: String): String {
        val owner = state.thread["id"].str()
        return state.items.asSequence().filter { it.runId == runId && it.type == "user_message" && (owner == null || it.threadId == owner) }
            .minByOrNull { it.ordinal }?.text?.trim().orEmpty()
    }

    /** The part of this turn that can reach the helper. Reserve the tail for its newest thought. */
    fun log(state: ThreadState, runId: String): List<String> {
        val start = state.runs.find { it.id == runId }?.startedAt
        val items = inOrder(state.items, runId, state.thread["id"].str())
        val lines = ArrayDeque<String>()
        val thought = items.lastOrNull { it.runId == runId && it.type == "reasoning" && !it.text.isNullOrBlank() }?.text
        if (thought != null) lines.addFirst("thinking: \"${oneLine(thought.helperTail(320), 320)}\"")
        // The request and the previous line can only reduce the final allowance in prompt().
        var left = PromptLimit - lines.sumOf { it.length + 1 }
        for (i in items.indices.reversed()) {
            val item = items[i]
            if (item.runId != runId || item.type == "reasoning") continue
            val entry = entry(item) ?: continue
            val line = if (start != null && item.startedAt != null) "+${clock(item.startedAt - start)} $entry" else entry
            left -= line.length + 1
            if (left < 0) break
            lines.addFirst(line)
        }
        return lines
    }

    /** Borrow the existing list in the common case. A replay can deliver older items out of order. */
    private fun inOrder(items: List<TurnItem>, runId: String, owner: String?): List<TurnItem> {
        var last = Long.MIN_VALUE
        for (item in items) {
            if (item.runId != runId) continue
            // A snapshot can include inherited activity. A run ID alone does not establish ownership.
            if (item.ordinal < last || owner != null && item.threadId != owner) {
                return items.filter { it.runId == runId && (owner == null || it.threadId == owner) }.sortedBy { it.ordinal }
            }
            last = item.ordinal
        }
        return items
    }

    internal fun entry(item: TurnItem): String? {
        if (item.isWorkspacePreparation) return null
        val running = item.status == "running" || item.status == "pending"
        val failed = item.status == "failed"
        val state = if (failed) " (failed)" else if (item.status == "cancelled" || item.status == "interrupted") " (stopped)" else if (running) " (running)" else ""
        fun about(words: String?) = words?.takeIf { it.isNotBlank() }?.let { ": " + oneLine(it, 90) }.orEmpty()
        // A step that runs says so in its verb.
        val ended = if (running) "" else state
        return when (item.type) {
            "command_execution" -> {
                val exit = item.exitCode?.takeIf { it != 0 && !failed }?.let { " (exit $it)" }.orEmpty()
                (if (running) "running: " else "ran: ") + oneLine(commandLine(item) ?: item.title ?: "a command", 90) + exit + ended
            }
            "file_change" -> {
                val counts = listOfNotNull(item.additions?.let { "+$it" }, item.deletions?.let { "-$it" }).joinToString(" ")
                (if (running) "editing: " else "edited: ") + oneLine(item.fileName ?: item.title ?: "a file", 90) + (if (counts.isEmpty()) "" else " ($counts)") + ended
            }
            "dynamic_tool" -> "tool: " + oneLine(toolWords(item) ?: item.title?.takeIf { it.isNotBlank() } ?: item.toolName?.substringAfterLast("__")?.replace('_', ' ') ?: "a tool", 90) + state
            "web_search" -> "searched the web" + about(item.title ?: item.patterns.firstOrNull()) + state
            "file_search" -> "searched files" + about(item.title ?: item.pattern) + state
            "subagent" -> "subagent: " + oneLine(item.title ?: "a task", 90) + state
            "proposed_plan" -> "proposed a plan"
            "todo_list" -> item.steps.takeIf { it.isNotEmpty() }?.let { steps ->
                val doing = steps.find { it.status == "running" }?.text
                "plan: ${steps.count { it.status == "completed" }} of ${steps.size} done" + doing?.let { ", on: " + oneLine(it, 90) }.orEmpty()
            }
            "approval_request" -> "asked for approval" + about(item.prompt ?: item.reason)
            "user_input_request" -> "asked the user a question"
            "error" -> "error: " + oneLine(item.failure.obj()?.get("message").str() ?: "failed", 110)
            "assistant_message" -> item.text?.takeIf { it.isNotBlank() }?.let { "said: \"${oneLine(it, 110)}\"" }
            else -> null
        }
    }

    /** The newest entries that fit into [budget] characters, oldest first. */
    fun fit(entries: List<String>, budget: Int): List<String> {
        var used = 0
        return entries.asReversed().takeWhile { entry -> (used + entry.length + 1 <= budget).also { used += entry.length + 1 } }.asReversed()
    }

    fun prompt(request: String, entries: List<String>, previous: ProgressLine?, most: Int = PromptLimit): String {
        val head = listOfNotNull(
            "Request: ${oneLine(request, 300).ifEmpty { "(not shown)" }}",
            previous?.let { line -> "Your line now: ${line.current}" },
            "Activity so far (oldest first):",
        ).joinToString("\n")
        val log = fit(entries, maxOf(200, most - head.length - 30))
        return "$head\n${if (log.isEmpty()) "(nothing yet)" else log.joinToString("\n")}\nWrite the two lines${if (previous == null) "" else ", or SAME"}."
    }

    private val currentLine = Regex("^(currently|current|now|doing)\\s*[:\\-–—]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val nextLine = Regex("^(next|then|up next|next up)\\s*[:\\-–—]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val shortLine = Regex("^(short|in short|brief)\\s*[:\\-–—]\\s*(.+)$", RegexOption.IGNORE_CASE)

    /** Longer than this it would be cut in the line it is for. */
    private const val ShortMax = 32
    private val nextInside = Regex("[;|/]\\s*next\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val listMark = Regex("^([-*>•]|\\d+[.)])\\s+")
    private val emphasis = Regex("\\*\\*|__|`")
    private val same = Regex("^\\W*(same|unchanged|no change)\\W*$", RegexOption.IGNORE_CASE)
    private val word = Regex("[\\p{L}\\p{N}]{4,}")
    private val quotes = Regex("^[\"'`*_“”‘’]+|[\"'`*_“”‘’]+$")

    private fun clean(text: String) = oneLine(text.trim().replace(quotes, "").trim(), 140)

    /** Reads a reply in any shape a model gives it. A single plain sentence is what happens now, and what it says about later is left out. */
    fun parse(reply: String): ProgressLine? {
        val lines = reply.replace("\r", "").split('\n').map { it.trim().replace(listMark, "").replace(emphasis, "").trim() }.filter { it.isNotEmpty() && !it.startsWith("```") }
        var current = ""
        var short: String? = null
        fun take(text: String) { current = clean(nextInside.find(text)?.let { text.substring(0, it.range.first) } ?: text) }
        for (line in lines) {
            val brief = shortLine.find(line)
            if (brief != null) short = short ?: clean(brief.groupValues[2]).trimEnd('.').takeIf { it.length in 1..ShortMax }
            else if (current.isEmpty()) currentLine.find(line)?.let { take(it.groupValues[2]) }
        }
        if (current.isEmpty()) lines.firstOrNull()?.takeIf { nextLine.find(it) == null && shortLine.find(it) == null }?.let(::take)
        return if (current.isEmpty()) null else ProgressLine(current, short)
    }

    /**
     * The line that stands from now on. The one before stays while it still holds: when the reply says so, and when it
     * only says the same in other words. Somebody reads it, so it changes when the work does and not with every answer.
     */
    fun after(reply: String, previous: ProgressLine?): ProgressLine? {
        if (reply.lineSequence().firstOrNull { it.isNotBlank() }?.let(same::matches) == true) return previous
        val line = parse(reply) ?: return previous
        return if (previous != null && alike(previous.current, line.current)) previous else line
    }

    private fun alike(one: String, other: String): Boolean {
        fun words(text: String) = word.findAll(text.lowercase()).map { it.value }.toSet()
        val a = words(one)
        val b = words(other)
        return a.isNotEmpty() && b.isNotEmpty() && (a intersect b).size >= 0.7f * maxOf(a.size, b.size)
    }
}

/**
 * When one thread gets its next line: the first [ProgressLines.FirstAfterMs] into a turn, then one every so many
 * seconds, and only when the log changed. A failed line waits like a good one. For use from one place at a time.
 */
class ProgressPacer {
    private var runId: String? = null
    private var firstSeen = 0L
    /** A busy helper can decline the work before any request goes out. Only that reservation
     * can be returned. Replies that fail after dispatch still count towards the interval. */
    class Offer internal constructor(val entries: List<String>, val position: StepPosition?, private val undo: () -> Unit) {
        fun notSent() = undo()
    }

    private class Asked(val at: Long, val log: List<String>)
    private var last: Asked? = null

    // The timer can fire repeatedly without a new snapshot, for example while a command runs.
    // Keep only the bounded log alive. The previous chat may have been paged out.
    private var source: WeakReference<ThreadState>? = null
    private var entries: List<String>? = null

    /** A current log once an update is due and the work has changed. */
    fun reserve(now: Long, state: ThreadState, every: Int): Offer? {
        val run = state.activeRun ?: return null
        if (!due(now, run.id, run.startedAt, every)) return null
        if (source?.get() !== state) {
            // While the agent waits for the user, the row says so in its own words.
            entries = if (run.id in TurnRecaps.waiting(state)) null else ProgressLines.log(state, run.id)
            source = WeakReference(state)
        }
        val previous = last.takeIf { run.id == runId }
        val log = entries ?: return null
        if (!ask(now, run.id, run.startedAt, log, every)) return null
        val reserved = last
        // Capture the step when asking. A slow reply may arrive after the checklist moves on.
        val position = state.taskList()?.takeIf { it.belongsTo(run) }?.position
        return Offer(log, position) { if (last === reserved) last = previous }
    }

    private fun waited(now: Long, startedAt: Long?, every: Int) =
        last?.let { now - it.at >= every * 1000L } ?: (now - (startedAt ?: firstSeen) >= ProgressLines.FirstAfterMs)

    /** Whether a line could be due, before its log is built. */
    fun due(now: Long, runId: String, startedAt: Long?, every: Int): Boolean = every > 0 &&
        if (runId == this.runId) waited(now, startedAt, every) else startedAt == null || now - startedAt >= ProgressLines.FirstAfterMs

    /** Whether to ask now. A yes is remembered. */
    fun ask(now: Long, runId: String, startedAt: Long?, log: List<String>, every: Int): Boolean {
        if (every <= 0) return false
        if (runId != this.runId) {
            this.runId = runId
            firstSeen = now
            last = null
        }
        if (!waited(now, startedAt, every) || log.isEmpty() || log == last?.log) return false
        last = Asked(now, log)
        return true
    }
}
