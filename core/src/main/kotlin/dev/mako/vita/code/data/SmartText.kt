package dev.mako.vita.code.data

import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.ProgressLines
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.Transcripts
import dev.mako.vita.protocol.TurnRecaps
import dev.mako.vita.protocol.TurnSpan
import dev.mako.vita.protocol.UserPrompt
import dev.mako.vita.protocol.cleanMessage
import dev.mako.vita.protocol.str

// What goes into a helper's prompt, and what of its answer is used. The wording of the prompts is in WritingPrompts.

// Repeated work

private val logTime = Regex("^\\+\\d+:\\d\\d ")

/** Entries of a log without the time they began. */
private fun steps(entries: List<String>) = entries.map { it.replace(logTime, "") }

/** Says the same step once, where it happened last, and how often. A failed one reads differently, so it stays apart. */
internal fun repeatsOnce(entries: List<String>): List<String> {
    val times = steps(entries).groupingBy { it }.eachCount()
    if (times.size == entries.size) return entries
    val seen = HashSet<String>()
    return entries.asReversed().filter { seen.add(it.replace(logTime, "")) }.asReversed().map { entry ->
        val count = times.getValue(entry.replace(logTime, ""))
        if (count == 1) entry else "$entry ($count times)"
    }
}

/** Whether [entries] only repeat what was in [before], and end with the same step. A new thought is news, too. */
internal fun onlyRepeats(entries: List<String>, before: List<String>): Boolean {
    fun last(all: List<String>) = all.lastOrNull { !it.startsWith("thinking: ") }
    val now = steps(entries)
    val then = steps(before)
    return last(now) == last(then) && then.toSet().containsAll(now)
}

private const val RecapSteps = 30
private const val FirstSteps = 10

/** The steps of a turn for its recap. Of a long one the first and the last, because the end tells how it went. */
internal fun recapSteps(turn: TurnSpan): List<String> {
    // Formats a few hundred at most, however long the turn was.
    val all = if (turn.items.size <= 400) turn.steps(400)
    else TurnSpan(turn.runId, turn.items.take(100)).steps(100) + TurnSpan(turn.runId, turn.items.takeLast(300)).steps(300)
    val said = repeatsOnce(all)
    return if (said.size <= RecapSteps) said else said.take(FirstSteps) + "…more steps…" + said.takeLast(RecapSteps - FirstSteps - 1)
}

// What the user wants

/** What the user asked for in [runId], with what they added last while it ran. A turn that began by itself has the request before it. */
internal fun progressRequest(state: ThreadState, runId: String): String {
    val owner = state.thread["id"].str()
    val asked = state.items.filter { it.runId == runId && it.type == "user_message" && (owner == null || it.threadId == owner) && !it.text.isNullOrBlank() }.sortedBy { it.ordinal }
    val first = asked.firstOrNull()?.text?.trim()
        ?: return TurnRecaps.turns(state).find { it.runId == runId }?.prompt?.let { "(from an earlier turn) $it" }.orEmpty()
    val added = asked.drop(1).lastOrNull { it.createdBy != "agent" }?.text?.trim() ?: return first
    // Only the first 300 characters are read, so both have to fit.
    return "${ProgressLines.oneLine(first, 160)} Added later: ${ProgressLines.oneLine(added, 110)}"
}

/** Earlier prompts for their names and conventions: each once, none that is only a command or a yes, and not too many. */
internal fun promptsForNames(recent: List<UserPrompt>, raw: String): List<UserPrompt> {
    fun plain(text: String) = text.trim().lowercase().replace(blanks, " ")
    val seen = hashSetOf(plain(raw))
    var left = 4_000
    return recent.filter { prompt ->
        val text = prompt.text.trim()
        text.length >= 8 && !(text.startsWith("/") && ' ' !in text) && seen.add(plain(text))
    }.takeWhile { prompt -> (left > 0).also { left -= minOf(prompt.text.length, 900) } }
}

/** The end of a chat for rewording a reply. The last answer and request are whole, and older ones shorter than where the next step is decided. */
internal fun polishTranscript(messages: List<Message>): String {
    val said = messages.filter { (it.role == "user" || it.role == "assistant") && it.text.isNotBlank() }
    return Transcripts.build(said.map { it.role to it.text }, most = 10, older = 1_000, asked = said.indexOfLast { it.role == "user" && it.createdBy != "agent" })
}

// Answers

private val blanks = Regex("\\s+")
private const val Work = "(?:(?:the|your|its|this|all) )?(?:requested |current )?(?:tasks?|requests?|work|job|turn|changes|code|project)"
private val filler = listOf(
    Regex("(?:the agent )?(?:is |has )?(?:(?:still|currently|now|just|all|successfully) )*(?:working|processing|thinking|continuing|making progress|in progress|busy|finished|completed|done)(?: on| with)?(?: (?:it|this|that|everything|$Work))?(?: successfully)?"),
    Regex("$Work(?: (?:is|are|was|were|has been|have been))?(?: now)?(?: successfully)? (?:completed?|done|finished|in progress)(?: successfully)?"),
)

/** Whether [text] would be true of any turn at all, such as "Working on the task." */
internal fun saysNothing(text: String): Boolean {
    val plain = text.lowercase().replace(blanks, " ").trim { !it.isLetterOrDigit() }
    return filler.any { it.matches(plain) }
}

/** Null for a line that names no work. */
internal fun ProgressLine.telling(): ProgressLine? = when {
    saysNothing(current) -> null
    short?.let(::saysNothing) == true -> copy(short = null)
    else -> this
}

/** Lines [from] to [to] with the fences, and what stands between them. */
private class CodeBlock(val from: Int, val to: Int, val lines: List<String>) {
    val body get() = lines.subList(1, lines.size - 1)
    val plain = body.joinToString("").replace(blanks, "")
    val words = word.findAll(body.joinToString("\n")).mapTo(HashSet()) { it.value }

    fun alike(other: CodeBlock) = plain == other.plain || words.isNotEmpty() && (words intersect other.words).size * 2 >= maxOf(words.size, other.words.size)

    private companion object { val word = Regex("[\\p{L}\\p{N}_]+") }
}

private val fenceLine = Regex("^ {0,3}(`{3,}|~{3,})(.*)$")

private fun codeBlocks(lines: List<String>): List<CodeBlock> {
    val found = ArrayList<CodeBlock>()
    var from = -1
    var mark = ""
    lines.forEachIndexed { at, line ->
        val (fence, info) = fenceLine.matchEntire(line)?.destructured ?: return@forEachIndexed
        if (from < 0) {
            // A backtick after it makes it code within a line.
            if (fence[0] == '~' || '`' !in info) { from = at; mark = fence }
        } else if (fence.startsWith(mark) && info.isBlank()) {
            found += CodeBlock(from, at, lines.subList(from, at + 1))
            from = -1
        }
    }
    return found
}

/**
 * The polished message in [answer]. Code blocks the user put into [raw] stay as they were: one that was altered gets
 * the user's lines back, and one that was left out follows at the end.
 */
internal fun polished(raw: String, answer: String): String {
    val own = codeBlocks(raw.lines())
    if (own.isEmpty()) return cleanMessage(answer)
    // A message that begins and ends with the user's code is not one that was put into a fence.
    val bare = answer.trim().removeSurrounding("<message>", "</message>").trim()
    val text = if (codeBlocks(bare.lines()).any { block -> own.any { it.plain == block.plain } }) unfenced(bare) else cleanMessage(answer)
    if (text.isBlank()) return text
    val lines = text.lines()
    val there = codeBlocks(lines).toMutableList()
    val given = ArrayList<Pair<CodeBlock, CodeBlock>>()
    // Exact ones first, so that none is taken for an altered other.
    val left = own.filter { block -> there.find { it.plain == block.plain }?.let { there -= it; given += it to block } == null }
        .filter { block -> there.find { it.alike(block) }?.let { there -= it; given += it to block } == null }
    // Build the message once, keeping the language tag and the original fence length too.
    // Repeatedly removing a line near the start of a large paste would copy its entire tail.
    val restored = ArrayList<String>(lines.size)
    var next = 0
    for ((old, block) in given.sortedBy { it.first.from }) {
        restored.addAll(lines.subList(next, old.from))
        restored.addAll(block.lines)
        next = old.to + 1
    }
    restored.addAll(lines.subList(next, lines.size))
    for (block in left) {
        restored.add("")
        restored.addAll(block.lines)
    }
    return restored.joinToString("\n")
}

/** [cleanMessage] for a message with code of its own, which would lose its outer fences there. */
private fun unfenced(text: String): String = if (text.startsWith("```") && text.endsWith("```")) text else cleanMessage(text)
