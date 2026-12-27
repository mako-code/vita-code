package dev.mako.vita.protocol

/** One entry of a finished turn, reduced to what decides which replies its fold keeps visible. */
sealed interface TurnFoldReplyEntry {
    data class Assistant(val id: String, val text: String, val phase: String? = null, val delivery: String? = null) : TurnFoldReplyEntry
    data object Steer : TurnFoldReplyEntry

    /** The turn a finished subagent started, folded into this one, begins here. */
    data object Wake : TurnFoldReplyEntry
    data object QuestionAnswer : TurnFoldReplyEntry
    data object InteractivePause : TurnFoldReplyEntry
    data object Reasoning : TurnFoldReplyEntry

    /**
     * [unread] means the caller has not looked at the tool's name yet. The rules report such an entry
     * when it could change their result, and the caller reads it and asks again.
     */
    data class Work(val toolName: String? = null, val unread: Boolean = false) : TurnFoldReplyEntry
}

private val TurnFoldReplyEntry.isAsync: Boolean get() = this is TurnFoldReplyEntry.Assistant && delivery == "async"

private const val Whitespace = "[$ToolSpace]"
private const val NotSpace = "[^$ToolSpace]"
private val RichStructure =
    Regex("$WorkLineStart(?:#{1,6}$Whitespace+$NotSpace|```|\\|$ToolAnyChar+\\|$Whitespace*$WorkLineEnd)")
private val ListItem = Regex("$WorkLineStart$Whitespace*(?:[-*+]|[0-9]+\\.)$Whitespace+$NotSpace")

private val QuestionTool = Regex("(?:^|[$ToolSpace._:/-])(?:askuserquestion|ask_question)\\z", RegexOption.IGNORE_CASE)
private val InteractivePauseTool =
    Regex("(?:^|[$ToolSpace._:/-])(?:askuserquestion|ask_question|request_secret)\\z", RegexOption.IGNORE_CASE)

/** Tools an agent calls to wait or tidy up after it has already answered. */
private val HousekeepingTool = Regex(
    "(?:^|[._:/-])(?:watch_pull_request|unwatch_pull_request|link_pull_requests?|link_issue|t3_background_wait|taskstop|" +
        "manage_task|t3_preview_close|preview_close|device_close|t3_thread_organize)\\z",
    RegexOption.IGNORE_CASE,
)
private const val MaxHousekeepingTools = 4

/** A long answer stays visible across one real tool call before the sign-off. */
private const val MaxWorkAfterLongAnswer = 1
private const val MinAnswerLength = 180

/** The server cuts longer replies to this length, so both sides agree on what a long answer is. */
const val TURN_FOLD_CLASSIFICATION_TEXT_MAX_CHARS = 400

private val InterimNarrationStart = Regex(
    "(?:now )?(?:let me|i(?:['’]ll| will| am|['’]m) (?:now |going to )?" +
        "(?:check|read|look|inspect|run|search|edit|update|fix|test|verify|start|open|create|write|build|investigate|fetch|pull|push|commit|" +
        "wait|watch|review|compare|trace|find|grep|scan|query|continue|proceed|try|clean|kill|stop)|" +
        "i(?:['’]m| am) (?:now |still |currently )?" +
        "(?:checking|reading|looking|inspecting|running|searching|editing|updating|fixing|testing|verifying|starting|opening|creating|" +
        "writing|building|investigating|fetching|pulling|pushing|committing|waiting|watching|reviewing|comparing|tracing|finding|" +
        "grepping|scanning|querying|continuing|proceeding|trying|cleaning|killing|stopping))$WorkWordEnd",
    RegexOption.IGNORE_CASE,
)

/** "Let me" also opens answers and sign-offs, such as "Let me be clear" or "Let me know". */
private val AnswerOpener = Regex(
    "(?:now )?let me$Whitespace+(?:just |briefly )?(?:take a (?:moment|second) to )?" +
        "(?:know|be (?:clear|honest|direct|upfront|explicit)|summari[sz]e|explain|clarify|recap|answer|restate|reiterate)$WorkWordEnd",
    RegexOption.IGNORE_CASE,
)

/** First-person progress notes such as "Let me check" or "I'm running". English only. */
fun looksLikeInterimNarration(text: String): Boolean {
    val trimmed = text.toolTrim()
    return InterimNarrationStart.matchAt(trimmed, 0) != null && AnswerOpener.matchAt(trimmed, 0) == null
}

private fun isShortInterimNarration(text: String): Boolean =
    text.length < 320 && "\n\n" !in text && !RichStructure.containsMatchIn(text) && !ListItem.containsMatchIn(text) &&
        looksLikeInterimNarration(text)

/** A short sign-off with no headings, code, tables or real list. */
private fun isThinReply(text: String): Boolean =
    text.length <= 260 && !RichStructure.containsMatchIn(text) && ListItem.findAll(text).take(2).count() < 2

private val InteractiveRequestTypes =
    setOf("user_input_request", "approval_request", "secret_request", "link_request", "feedback_request", "handoff_request")

/** How an entry that is no reply counts between two replies. Anything not named here is work. */
fun turnItemFoldReplyEntry(item: TurnItem?): TurnFoldReplyEntry = when (item?.type) {
    "reasoning" -> TurnFoldReplyEntry.Reasoning
    in InteractiveRequestTypes -> TurnFoldReplyEntry.InteractivePause
    "dynamic_tool" -> TurnFoldReplyEntry.Work(item?.toolName)
    else -> TurnFoldReplyEntry.Work()
}

/** Index of the turn's last reply, leaving out what was sent apart from the answer, or -1. */
fun findTerminalTurnFoldAssistantIndex(entries: List<TurnFoldReplyEntry>): Int =
    entries.indexOfLast { it is TurnFoldReplyEntry.Assistant && !it.isAsync }

/** Replies that directly answered a message sent mid-turn and were followed by another reply. */
fun selectTurnFoldSteerAnswerIds(
    entries: List<TurnFoldReplyEntry>,
    includeConfirmingReply: Boolean = false,
    onUnread: ((TurnFoldReplyEntry) -> Unit)? = null,
): Set<String> {
    val ids = LinkedHashSet<String>()
    var awaitingReply = false
    var candidate: String? = null
    for (entry in entries) {
        if (entry is TurnFoldReplyEntry.Reasoning || entry.isAsync) continue
        val reply = entry as? TurnFoldReplyEntry.Assistant
        if (candidate != null) {
            if (entry is TurnFoldReplyEntry.Work && entry.unread) onUnread?.invoke(entry)
            if (reply != null) {
                ids += candidate
                if (includeConfirmingReply) ids += reply.id
            }
        }
        candidate = null
        if (entry is TurnFoldReplyEntry.Steer) {
            awaitingReply = true
        } else if (reply != null && awaitingReply) {
            candidate = reply.id
            awaitingReply = false
        }
    }
    return ids
}

private fun toolMatches(entry: TurnFoldReplyEntry, pattern: Regex, onUnread: ((TurnFoldReplyEntry) -> Unit)?): Boolean {
    if (entry !is TurnFoldReplyEntry.Work) return false
    if (entry.unread) {
        onUnread?.invoke(entry)
        return false
    }
    return entry.toolName != null && pattern.containsMatchIn(entry.toolName)
}

/** The reply reached by walking back from [index] past reasoning and whatever [skip] accepts. */
private inline fun replyBefore(
    entries: List<TurnFoldReplyEntry>,
    index: Int,
    skip: (TurnFoldReplyEntry) -> Boolean,
): TurnFoldReplyEntry.Assistant? {
    for (cursor in index - 1 downTo 0) {
        val entry = entries[cursor]
        if (entry is TurnFoldReplyEntry.Reasoning || skip(entry)) continue
        return entry as? TurnFoldReplyEntry.Assistant
    }
    return null
}

/** Long enough to be an answer rather than narration between tool calls. */
fun isSubstantiveReply(text: String): Boolean = text.toolTrim().let { it.length >= 120 && !isShortInterimNarration(it) }

/**
 * Replies a folded turn keeps visible besides its last one: those sent apart from the answer, the
 * one before an answered question, the one a mid-turn message responded to, the answer a subagent's
 * return followed, and the answer a short sign-off followed.
 */
fun selectRetainedTurnFoldAssistantIds(
    entries: List<TurnFoldReplyEntry>,
    onUnread: ((TurnFoldReplyEntry) -> Unit)? = null,
): Set<String> {
    val retained = LinkedHashSet<String>()
    for ((index, entry) in entries.withIndex()) {
        when {
            entry is TurnFoldReplyEntry.Assistant -> if (entry.isAsync) retained += entry.id
            entry is TurnFoldReplyEntry.QuestionAnswer -> {
                val reply = replyBefore(entries, index) { it.isAsync || toolMatches(it, QuestionTool, onUnread) }
                if (reply != null && reply.phase != "commentary") retained += reply.id
            }
            entry is TurnFoldReplyEntry.Steer -> {
                var crossedPause = false
                val reply = replyBefore(entries, index) { skipped ->
                    if (skipped.isAsync) return@replyBefore true
                    val pause = skipped is TurnFoldReplyEntry.InteractivePause || skipped is TurnFoldReplyEntry.QuestionAnswer ||
                        toolMatches(skipped, InteractivePauseTool, onUnread)
                    crossedPause = crossedPause || pause
                    pause
                }
                if (reply != null && reply.phase != "commentary" && (crossedPause || isSubstantiveReply(reply.text))) retained += reply.id
            }
            entry is TurnFoldReplyEntry.Wake -> {
                val reply = replyBefore(entries, index) { it.isAsync }
                if (reply != null && reply.phase != "commentary" && isSubstantiveReply(reply.text)) retained += reply.id
            }
        }
    }

    val terminalIndex = findTerminalTurnFoldAssistantIndex(entries)
    val terminalText = (entries.getOrNull(terminalIndex) as? TurnFoldReplyEntry.Assistant)?.text?.toolTrim() ?: return retained
    if (!isThinReply(terminalText)) return retained
    var housekeepingTools = 0
    var workItems = 0
    val reply = replyBefore(entries, terminalIndex) { skipped ->
        when {
            skipped is TurnFoldReplyEntry.Wake -> true
            skipped is TurnFoldReplyEntry.Assistant -> skipped.isAsync || skipped.text.toolTrim().length < MinAnswerLength
            toolMatches(skipped, HousekeepingTool, onUnread) -> ++housekeepingTools <= MaxHousekeepingTools
            skipped !is TurnFoldReplyEntry.Work -> false
            else -> ++workItems <= MaxWorkAfterLongAnswer
        }
    }
    if (reply == null || reply.phase != null) return retained
    val text = reply.text.toolTrim()
    if (workItems > 0 && text.length < TURN_FOLD_CLASSIFICATION_TEXT_MAX_CHARS) return retained
    if (text.length >= terminalText.length * 1.5 && !isShortInterimNarration(text)) retained += reply.id
    return retained
}
