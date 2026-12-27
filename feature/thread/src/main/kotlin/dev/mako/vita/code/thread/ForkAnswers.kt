package dev.mako.vita.code.thread

import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.buildThreadFeed
import dev.mako.vita.protocol.feedRun
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.turnsOf

internal val ThreadShell.forkParent: String?
    get() = lineage.takeIf { it.listed && it.relationshipToParent == "fork" }?.parentThreadId?.takeUnless { it == id }

internal data class Fork(val parent: String, val child: String, val point: String?) {
    fun other(thread: String) = if (thread == parent) child else parent
}

internal fun Shell.forksOf(chat: ThreadShell): List<Fork> = buildList {
    fun addFork(child: ThreadShell, parent: String) {
        if (child.deletedAt == null && threads[parent]?.deletedAt == null)
            add(Fork(parent, child.id, child.forkedFrom?.get("runId").str()))
    }
    chat.forkParent?.let { addFork(chat, it) }
    for (child in threads.values) if (child.forkParent == chat.id) addFork(child, chat.id)
}

internal class BranchAnswer(val chat: String, val turn: FeedTurn, val result: TurnResults?, val model: ModelSelection? = null) {
    val question = turn.prompt!!.text.trim()
    val files = result?.checkpoint?.files.orEmpty()
    val complete = result?.checkpoint?.let { it.status == "ready" && (it.filesTotal?.count ?: files.size) == files.size } == true
}

internal class Alternatives(val original: BranchAnswer, val fork: BranchAnswer, val shared: Boolean) {
    val id = original.turn.id to fork.turn.id
    fun side(index: Int) = if (index == 0) original else fork
}

private fun ThreadState.localAnswers(chat: String, visibility: ToolCallVisibility): List<BranchAnswer> {
    val feed = buildThreadFeed(this)
    val replies = feed.filterIsInstance<FeedEntry.Message>().associateBy { it.id }
    val results = turnResults(this, feed, visibility)
    return turnsOf(feed, this, feedRun()).mapNotNull { turn ->
        if (!turn.byUser || !turn.over || turn.reply.isNullOrBlank()) return@mapNotNull null
        // An inherited question may have a local answer. An inherited answer is never a new alternative.
        val row = replies[turn.answer]?.row ?: return@mapNotNull null
        if (row.sourceThreadId != chat || row.visibility != "local") return@mapNotNull null
        BranchAnswer(chat, turn, results[turn.id], runs.find { it.id == turn.id }?.modelSelection)
    }
}

/** A rerun may have a new message ID. Match exact questions one to one, newest first,
 * within the common turn and its descendants. Distinct follow-ups retain both labels. */
internal fun alternatives(
    fork: Fork, original: ThreadState, child: ThreadState, visibility: ToolCallVisibility,
): List<Alternatives> {
    val parents = original.localAnswers(fork.parent, visibility)
    val children = child.localAnswers(fork.child, visibility)
    if (parents.isEmpty() || children.isEmpty()) return emptyList()
    val point = fork.point ?: child.thread["forkedFrom"].obj()?.get("runId").str()
        ?: child.rows.lastOrNull { it.sourceThreadId == fork.parent }?.item?.runId
    val start = parents.indexOfFirst { it.turn.id == point }.coerceAtLeast(0)
    val candidates = parents.drop(start)
    fun key(answer: BranchAnswer): String? {
        val prompt = answer.turn.prompt!!
        if (prompt.attachments.isNotEmpty() || prompt.context != null || answer.question.isEmpty()) return null
        return answer.question
    }
    val questions = HashMap<String, ArrayDeque<BranchAnswer>>()
    for (answer in candidates) key(answer)?.let { questions.getOrPut(it) { ArrayDeque() }.addLast(answer) }
    val matches = children.asReversed().mapNotNull { next ->
        val previous = questions[key(next)]?.removeLastOrNull() ?: return@mapNotNull null
        Alternatives(previous, next, true)
    }
    if (matches.isNotEmpty()) return matches
    return listOf(Alternatives(parents.last(), children.last(), false))
}
