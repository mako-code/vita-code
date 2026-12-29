package dev.mako.vita.code.data

import dev.mako.vita.protocol.AgentQuestions
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.newestRun
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Follows what a thread asks, and gives typed answers back to its message box once their question is over without
 * one: dismissed, stopped or expired, here or on another device, also while the thread was not on screen. An answer
 * that arrived ends its drafts. Call it on the main thread, where drafts are written.
 */
suspend fun Drafts.followQuestions(environmentId: String, threadId: String, states: Flow<ThreadState>) {
    awaitLoaded()
    coroutineScope {
        var latest: ThreadState? = null
        // A notification can fail while this question is already on screen, with no further server events.
        val changes = launch(start = CoroutineStart.UNDISPATCHED) {
            notificationChanges.collect { latest?.let { recoverNotifications(environmentId, threadId, it) } }
        }
        var open = emptyMap<String, RuntimeRequest>()
        try {
            states.distinctUntilChanged { a, b -> a.requests === b.requests && (a.sequence < 0) == (b.sequence < 0) && a.live == b.live }.collect { state ->
                if (state.sequence < 0) return@collect
                latest = state
                recoverNotifications(environmentId, threadId, state)
                val asked = state.requests.filter { it.kind == "user_input" }
                val known = asked.mapTo(HashSet()) { it.id }
                // A computer can forget a question altogether once it is over.
                val forgotten = open.values.filter { it.id !in known }
                for (request in (asked.filter { it.status != "pending" } + forgotten).sortedBy { it.createdAt }) settle(environmentId, threadId, state, request)
                open = asked.filter { it.status == "pending" }.associateBy { it.id }
            }
        } finally {
            changes.cancel()
        }
    }
}

private fun Drafts.settle(environmentId: String, threadId: String, state: ThreadState, request: RuntimeRequest) {
    val left = answersTo(environmentId, threadId, request.id)
    if (left.isEmpty()) return
    val questions = (state.items.lastOrNull { it.requestId == request.id } ?: state.rows.lastOrNull { it.item.requestId == request.id }?.item)?.questions.orEmpty()
    val message = open(Drafts.thread(environmentId, threadId))
    for ((question, key) in left.sortedBy { (id, _) -> questions.indexOfFirst { it.id == id } }) {
        val answer = open(key)
        // What the agent had filled in by itself is nobody's words.
        val typed = !answer.blank && answer.string != questions.find { it.id == question }?.initialAnswer.orEmpty()
        // An answer from another device can differ from an unsent local edit.
        if (typed && request.answers?.get(question).str() != answer.string) returnAnswer(answer, message)
        else release(key)
    }
}

/** The agent's last answer, while the conversation rests on it. */
fun ThreadState.restsOn(): Message? {
    if (runs.any { it.unfinished } || newestRun { it.status != "rolled_back" }?.status != "completed") return null
    return messages.lastOrNull { it.text.isNotBlank() }?.takeIf { it.role == "assistant" && !it.streaming }
}

/**
 * The same for questions in the agent's own words, each answered by itself. They are over once the conversation goes on,
 * which it can do without the user. [spoken] waits until nobody speaks into a draft whose key begins like this. Call it on
 * the main thread as well.
 */
suspend fun Drafts.followAsked(environmentId: String, threadId: String, states: Flow<ThreadState>, spoken: suspend (String) -> Unit = {}) {
    awaitLoaded()
    var before: Message? = null
    states.filter { it.sequence >= 0 }.distinctUntilChanged { a, b -> a.live == b.live && a.restsOn()?.id == b.restsOn()?.id }.collect { state ->
        val rests = state.restsOn()
        // What was saved last can be older than the answers.
        if (state.live || before != null) spoken(Drafts.answers(environmentId, threadId))
        if (state.live || before != null) for (id in answered(environmentId, threadId)) {
            if (id == rests?.id) continue
            // Until the phone has caught up, the end of the run that asked can still be missing.
            val asked = before?.takeIf { it.id == id } ?: state.messages.find { it.id == id }?.takeIf { said -> state.runs.none { it.id == said.runId && it.unfinished } }
            asked?.let { settle(environmentId, threadId, it) }
        }
        before = rests
    }
}

/** Notes that the user is done with these [words] for [messageId]. What is typed there afterwards still counts as new. */
fun Drafts.handedOver(environmentId: String, threadId: String, messageId: String, words: String) = open(Drafts.question(environmentId, threadId, messageId, Handed)).setText(words)

private const val Handed = "handed"

private fun Drafts.settle(environmentId: String, threadId: String, asked: Message) {
    val left = answersTo(environmentId, threadId, asked.id).associate { (id, key) -> id to open(key).string }
    val questions = AgentQuestions.find(asked.text)
    val words = AgentQuestions.message(questions, questions.indices.map { left["$it"].orEmpty() })
    if (words.isNotEmpty() && words != left[Handed]) open(Drafts.thread(environmentId, threadId)).run { setText(listOf(string.trimEnd(), words).filter { it.isNotEmpty() }.joinToString("\n\n")) }
    left.keys.forEach { discard(Drafts.question(environmentId, threadId, asked.id, it)) }
}
