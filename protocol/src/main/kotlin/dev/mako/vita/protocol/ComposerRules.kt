package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BackgroundRunning = "background_work_running"

val RpcException.backgroundWorkRefused: Boolean
    get() = errorTag == "OrchestrationV2DispatchCommandError" && error.obj()?.get("code").str() == BackgroundRunning

val ThreadShell.backgroundRefusal: String?
    get() = latestRunId?.takeIf { status == "failed" && lastErrorCode == BackgroundRunning }

private const val Wide = "(?=[\\u3000-\\u303f\\uff00-\\uffef\\u060c\\u061b\\u061f\\u06d4])[\\p{P}\\p{S}]"

/** The word before the caret that opens a menu, and the range a choice replaces. */
data class ComposerTrigger(val kind: Kind, val query: String, val start: Int, val end: Int) {
    enum class Kind { Command, Skill, SkillText, Path, PullRequest }
}

private const val Money = "[0-9][0-9,._]*(?:[kK]|[mMbBtT]n?|[eE][0-9]+)?"
private val price = Regex(
    "\\.?$Money(?:[-–]\\p{Sc}?(?:$Money)?)?(?:\\+[A-Za-z]*|%)?(?:/(?:[0-9]+(?:\\.[0-9]+)?)?[A-Za-z]*)*[.,;:!?\\p{Pe}*~\"'«“‘‹’”»›…]*",
)
private val lineReference = Regex("[^:]:\\d+(?:-\\d+)?[^\\w/\\\\]*$")
private val pullRequestTrigger = Regex("(?:^|\\p{Ps}|$Wide)#([\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}_-]*)?$")
private val skillTrigger = Regex("(?:^|$Wide)(\\p{Sc})((?:(?!$Wide)\\S)*)$")
private val skillTextTrigger = Regex("(?:^|$Wide)(:)(?=[\\p{L}\\p{N}_-]|$)((?:(?!$Wide)\\S)*)$")
private val pathTrigger = Regex("(?:^\\(?|$Wide)(@)((?:(?!$Wide@)\\S)*)$")

fun composerTrigger(text: String, caret: Int): ComposerTrigger? {
    val cursor = caret.coerceIn(0, text.length)
    var start = cursor
    // Bound the walk itself. A pasted blob can be one endless word.
    while (start > 0 && !text[start - 1].isWhitespace()) {
        if (cursor - start >= 512) return null
        start--
    }
    val word = text.substring(start, cursor)
    if (word.isEmpty()) return null
    val found = if (word[0] == '/') {
        var end = cursor
        while (end < text.length && !text[end].isWhitespace()) {
            if (end - start >= 512) return null
            end++
        }
        if (text.substring(start + 1, end).any { it == '/' || it == '\\' }) return null
        ComposerTrigger(ComposerTrigger.Kind.Command, word.drop(1), start, cursor)
    } else {
        val currency = Character.getType(word[0]) == Character.CURRENCY_SYMBOL.toInt()
        val pull = if (word[0] == '@' || currency) null else pullRequestTrigger.find(word)
        if (pull != null) {
            val query = pull.groupValues[1]
            ComposerTrigger(ComposerTrigger.Kind.PullRequest, query, cursor - query.length - 1, cursor)
        } else {
            val asText = skillTextTrigger.find(word)
            val skill = asText ?: skillTrigger.find(word)
            if (skill != null) {
                if (asText == null && price.matches(skill.groupValues[2])) return null
                val kind = if (asText != null) ComposerTrigger.Kind.SkillText else ComposerTrigger.Kind.Skill
                ComposerTrigger(kind, skill.groupValues[2], start + skill.groups[1]!!.range.first, cursor)
            } else {
                val path = pathTrigger.find(word) ?: return null
                val query = path.groupValues[2]
                val at = path.groups[1]!!.range.first
                if ('\uFFFC' in query || lineReference.containsMatchIn(query)) return null
                // The bracket that closes "(@src/a.ts)" ends the name. One that the name opened is part of it.
                if (at > 0 && word[at - 1] == '(' && query.count { it == ')' } > query.count { it == '(' }) return null
                ComposerTrigger(ComposerTrigger.Kind.Path, query, start + at, cursor)
            }
        }
    }
    return found.takeUnless { insideCode(text, cursor) }
}

/** An ongoing @ search can contain spaces. A caret move, an inserted chip or text pasted into
 * an unrelated sentence must never reopen a mention earlier on the line. */
fun editingTrigger(text: String, caret: Int, previous: String?, active: ComposerTrigger?): ComposerTrigger? {
    val cursor = caret.coerceIn(0, text.length)
    composerTrigger(text, cursor)?.let { return it }
    if (previous == null || active == null || active.kind != ComposerTrigger.Kind.Path) return null
    val start = active.start
    if (cursor - start !in 2..512 || text.getOrNull(start) != '@') return null
    if (text == previous) return active.takeIf { cursor == active.end }
    if (!text.regionMatches(0, previous, 0, start) ||
        text.length - cursor != previous.length - active.end ||
        !text.regionMatches(cursor, previous, active.end, text.length - cursor)
    ) return null
    val query = text.substring(start + 1, cursor)
    if (query.first().isWhitespace() || query.none { it == ' ' } ||
        query.any { it == '@' || it == '\uFFFC' || it != ' ' && it.isWhitespace() } ||
        lineReference.containsMatchIn(query) || insideCode(text, cursor)
    ) return null
    if (text.getOrNull(start - 1) == '(' && query.count { it == ')' } > query.count { it == '(' }) return null
    return active.copy(query = query, end = cursor)
}

/** Revalidate the replacement range at the instant a result is picked, after IME edits. */
fun ComposerTrigger.stillAt(text: String, caret: Int): Boolean =
    caret == end && end <= text.length && start >= 0 &&
        if (kind == ComposerTrigger.Kind.Path) text.getOrNull(start) == '@' &&
            text.regionMatches(start + 1, query, 0, query.length) && !insideCode(text, end)
        else composerTrigger(text, caret) == this

fun ComposerTrigger.startsMessage(text: String): Boolean = text.substring(0, start).isBlank()

private val slashCommand = Regex("/[\\w:-]+(?:\\s.*|$)", RegexOption.DOT_MATCHES_ALL)

fun isSlashCommand(text: String, attachments: Int): Boolean = attachments == 0 && slashCommand.matches(text.trim())
fun isClearCommand(text: String): Boolean = text.trim().equals("/clear", true)
fun isForkCommand(text: String): Boolean = text.trim().equals("/fork", true)
private val compactMessage = Regex("/compact(?:\\s.*|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

fun isCompactCommand(text: String): Boolean = compactMessage.matches(text.trim())
fun isUsageCommand(text: String): Boolean = text.trim().equals("/usage-limits", true)
fun isSkillReload(text: String): Boolean = text.trim().lowercase() in setOf("/reload-skills", "/reload-plugins")

private val feedbackCommand = Regex("/feedback(?:\\s+(.*))?", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

/** The text of `/feedback`, empty without one, or null when it is another message. */
fun feedbackReason(text: String): String? =
    feedbackCommand.matchEntire(text.trim())?.let { it.groupValues[1].trim() }

private val sideCommand = Regex("/(?:side|btw(?:[^\\S\\n]+/btw)*)(?=\\s|$)[^\\S\\n]*(.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

/** What `/side` or `/btw` should ask, or null when the message is neither. */
fun sideChatPrompt(text: String): String? {
    val match = sideCommand.matchEntire(text.trim())
    return match?.let { trimMessage(it.groupValues[1]) }
}

private val emptyStart = Regex("^\\s*\\n")
private val anyCommand = Regex("/[^\\s/]+(?:\\s.*|$)", RegexOption.DOT_MATCHES_ALL)

/** Sending drops empty lines around a message but keeps the indent of a first line that opens a list or code. */
fun trimMessage(text: String): String {
    val trimmed = text.replace(emptyStart, "").trimEnd()
    val body = trimmed.trimStart()
    return if ('\n' in trimmed && !anyCommand.matches(body)) trimmed else body
}

// Sending

@kotlinx.serialization.Serializable
enum class SendMode { Steer, Queue }

/** Null starts the message as an ordinary turn. */
fun dispatchMode(running: Boolean, canSteer: Boolean, starting: Boolean, default: SendMode, opposite: Boolean): SendMode? = when {
    starting -> SendMode.Queue
    !running -> null
    !canSteer -> SendMode.Queue
    opposite -> if (default == SendMode.Steer) SendMode.Queue else SendMode.Steer
    else -> default
}

/** The fields of `message.dispatch`, apart from its type and ids. */
fun messageFields(
    messageId: String,
    text: String,
    attachments: List<JsonElement>,
    records: List<JsonObject>,
    model: ModelSelection?,
    followUp: SendMode?,
    titleSeed: String? = null,
    freshContext: Boolean = false,
    idleCompaction: String? = null,
    continuationOf: String? = null,
): JsonObject = buildJsonObject {
    put("createdBy", "user")
    put("creationSource", "mobile")
    put("messageId", messageId)
    if (continuationOf != null) put("manualContinuationOfRunId", continuationOf)
    put("text", text)
    if (records.isNotEmpty()) put("context", contextOf(records))
    if (idleCompaction != null) put("idleCompaction", idleCompaction)
    put("attachments", JsonArray(attachments))
    if (titleSeed != null) put("titleSeed", titleSeed)
    if (model != null) put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), model))
    if (freshContext) put("freshContext", true)
    if (followUp == SendMode.Steer) put("deliveryIntent", "steer")
    put("dispatchMode", buildJsonObject { put("type", if (followUp == SendMode.Queue) "queue_after_active" else "start_immediately") })
}

fun contextOf(records: List<JsonObject>): JsonObject = buildJsonObject {
    put("version", 1)
    put("records", JsonArray(records))
}

// What a thread can do right now

private fun ThreadState.provider(run: Run?): JsonObject? {
    val conversation = run?.providerThreadId ?: thread["activeProviderThreadId"].str()
    val attached = providerThreads.firstOrNull { it["id"].str() == conversation }
        ?: providerThreads.firstOrNull { it["appThreadId"].str() == thread["id"].str() && it["providerSessionId"].str() != null }
    val session = attached?.get("providerSessionId").str()
    return if (session != null) providerSessions.firstOrNull { it["id"].str() == session }
    else providerSessions.lastOrNull { it["status"].str() != "stopped" && it["status"].str() != "error" }
}

private fun JsonObject?.turns(): JsonObject? = this?.get("capabilities").obj()?.get("turns").obj()

private fun steers(turns: JsonObject): Boolean = turns["supportsActiveSteering"].bool() == true ||
    (turns["supportsInterrupt"].bool() == true && turns["supportsSteeringByInterruptRestart"].bool() == true)

fun ThreadState.stopRequested(runId: String?): Boolean =
    runId != null && items.any { it.runId == runId && it.type == "run_interrupt_request" && it.status != "cancelled" }

/** A message of the user's own that waits its turn. */
data class QueuedMessage(val run: Run, val message: Message?, val text: String, val sendable: Boolean)

data class ThreadControl(
    val activeRun: Run? = null,
    val starting: Boolean = false,
    val canSteer: Boolean = false,
    val compacting: Boolean = false,
    val queue: List<QueuedMessage> = emptyList(),
    val held: Boolean = false,
    /** The stopped run that Resume continues before it releases the queue. */
    val resumableRunId: String? = null,
    val canResume: Boolean = false,
    val stop: Stop? = null,
    val canSwitchProvider: Boolean = false,
    val context: ContextWindow? = null,
    val goal: JsonObject? = null,
    val stopTarget: String? = null,
) {
    enum class Stop { Stopping, Unresponsive }

    val running: Boolean get() = activeRun != null
}

data class ContextWindow(val used: Long, val max: Long?) {
    val fraction: Float? get() = max?.takeIf { it > 0 }?.let { (used.toFloat() / it).coerceIn(0f, 1f) }
}

private fun ThreadState.isCompacting(active: Run, manual: Boolean): Boolean {
    var seen = false
    var owners: Attempts? = null
    for (item in items) {
        if (item.type != "compaction" || item.runId != active.id) continue
        if (!manual && !item.isCompactionActive()) continue
        if (active.activeAttemptId != null) {
            val attempt = (owners ?: Attempts(this).also { owners = it }).of(item)
            if (attempt != null && attempt != active.activeAttemptId) continue
        }
        seen = true
        if (item.isCompactionActive()) return true
    }
    // A manual command is busy even before its first summary item arrives.
    return manual && !seen
}

fun ThreadState.control(history: TokenHistory? = null): ThreadControl {
    val active = activeRun
    val turns = provider(active).turns()
    val activeMessage = active?.userMessageId?.let { id -> messages.lastOrNull { it.id == id } }
    val compactCommand = activeMessage != null && activeMessage.attachments.isEmpty() && isCompactCommand(activeMessage.text)
    val compacting = active != null && isCompacting(active, compactCommand)
    val blocked = compacting && (compactCommand || turns?.get("activeSteeringDuringCompaction").bool() != true)
    val starting = active?.status == "preparing" || active?.status == "starting"
    val turnRunning = active?.status == "running" && active.activeAttemptId != null &&
        providerTurns.any { it["runAttemptId"].str() == active.activeAttemptId && it["status"].str() == "running" }
    val stopping = stopRequested(active?.id)
    val able = turns != null && steers(turns)
    val canSteer = ((starting && (turns == null || able)) || (turnRunning && able)) && !blocked && !stopping
    val queued = runs.filter { it.status == "queued" }
    val queue = if (queued.isEmpty()) emptyList() else {
        val automatic = messages.filter { it.delegatedCompletion != null || it.notification != null }.mapTo(HashSet()) { it.id }
        queued.filter { it.userMessageId !in automatic }
            .sortedWith(compareBy({ (it.queuePosition ?: it.ordinal.toInt()).toLong() }, { it.ordinal }))
            .map { run ->
                val message = messages.lastOrNull { it.id == run.userMessageId }
                val slash = message != null && isSlashCommand(message.text, message.attachments.size)
                val ownTurn = run.freshContext || run.outputSchema != null
                QueuedMessage(
                    run, message, message?.context?.get("guest").obj()?.get("text").str() ?: message?.text ?: ComposerWords.current.queuedMessage(),
                    sendable = if (active == null) true else (compactCommand || (((starting && (turns == null || able)) || (turnRunning && able)) && !slash && !ownTurn)) && !(stopping && !slash && !compactCommand),
                )
            }
    }
    val held = queued.any { it.queueHeld }
    val resumable = resumableRun(turns)
    val pending = requests.any { it.status == "pending" }
    return ThreadControl(
        activeRun = active,
        starting = starting,
        canSteer = canSteer,
        compacting = compacting,
        queue = queue,
        held = held,
        resumableRunId = resumable,
        canResume = if (resumable == null) held else !pending,
        stop = stopState(),
        canSwitchProvider = canSwitchProvider(active),
        context = contextWindow(history),
        goal = providerThreads.firstOrNull { it["id"].str() == thread["activeProviderThreadId"].str() }?.get("goal").obj(),
        stopTarget = (active ?: runs.lastOrNull { it.status != "queued" })?.id,
    )
}

private fun ThreadState.stopState(): ThreadControl.Stop? {
    val active = newestRun { it.active }
    val run = active ?: newestRun { it.status != "queued" } ?: return null
    var request: TurnItem? = null
    for (item in items) {
        if (item.runId != run.id || item.status == "cancelled") continue
        if (item.type == "run_interrupt_result") return null
        if (item.type == "run_interrupt_request") request = item
    }
    if (request == null || (active == null && request.unresponsiveAt == null)) return null
    return if (request.unresponsiveAt == null) ThreadControl.Stop.Stopping else ThreadControl.Stop.Unresponsive
}

private fun ThreadState.resumableRun(turns: JsonObject?): String? {
    val run = newestRun { it.status != "queued" && it.status != "rolled_back" && !(it.status == "cancelled" && it.startedAt == null) } ?: return null
    if (run.status == "failed") {
        val failure = items.lastOrNull { it.runId == run.id && it.type == "error" }?.failure.obj()
        if (failure?.get("class").str() != "usage_limit" && failure?.get("code").str() != "t3_workspace_missing") return null
    } else if (run.status != "interrupted") return null
    // Without native resume the server can only resend a message the agent never received.
    if (turns?.get("supportsNativeResume").bool() == false && run.startedAt != null) return null
    return run.id
}

private fun ThreadState.canSwitchProvider(active: Run?): Boolean {
    provider(active)?.let { return it["capabilities"].obj()?.get("sessions").obj()?.get("supportsProviderSwitchingViaHandoff").bool() == true }
    if (active != null) return false
    if (runs.isEmpty() || thread["historyOrigin"].str() == "v1_import") return true
    return providerThreads.any { it["id"].str() == thread["activeProviderThreadId"].str() && it["appThreadId"].str() == thread["id"].str() }
}

/** One collector owns this cache. A text delta does not change usage reports, but a rollback,
 * restored attempt or switch of provider conversation can invalidate the most recent report. */
class TokenHistory {
    private var conversation: String? = null
    private var turns: List<JsonObject>? = null
    private var turnsById: Map<String?, JsonObject>? = null
    private var runs: List<Run>? = null
    private var runsById: Map<String, Run>? = null
    private var attempts: List<RunAttempt>? = null
    private var latest: JsonObject? = null

    internal fun read(state: ThreadState): JsonObject? {
        val active = state.thread["activeProviderThreadId"].str()
        if (turns !== state.providerTurns || runs !== state.runs || attempts !== state.attempts || conversation != active) {
            if (turns !== state.providerTurns) turnsById = null
            if (runs !== state.runs) runsById = null
            latest = state.latestTokenUsage(active)
            conversation = active
            runs = state.runs
            turns = state.providerTurns
            attempts = state.attempts
        }
        return latest
    }

    internal fun window(state: ThreadState): ContextWindow? {
        val usage = read(state)
        val providerThread = if (usage != null) null else state.providerThreads.firstOrNull { it["id"].str() == conversation }
        val reported = usage ?: providerThread?.get("contextUsage").obj()
        val reportedAt = if (reported == null) null else (usage ?: providerThread)?.updatedMillis() ?: 0
        val used = compactedTokens(state.items, reportedAt) ?: reported?.get("usedTokens").long()?.coerceAtLeast(0) ?: return null
        return ContextWindow(used, reported?.get("maxTokens").long())
    }

    // Older pages append to items. Only look up runs and turns for summaries that could beat the report.
    private fun compactedTokens(items: List<TurnItem>, reportedAt: Long?): Long? {
        var best = reportedAt ?: Long.MIN_VALUE
        var latest: TurnItem? = null
        for (item in items) {
            val after = item.afterTokenCount ?: continue
            if (item.type != "compaction" || item.status != "completed" || after < 0 || (item.beforeTokenCount ?: 0) < 0) continue
            val at = item.completedAt ?: item.updatedAt
            if (at < best || (at == best && (latest == null || item.ordinal <= latest.ordinal))) continue
            val run = item.runId?.let { id ->
                val index = runsById ?: runs.orEmpty().associateBy { it.id }.also { runsById = it }
                index[id]
            }
            if (run?.status == "rolled_back") continue
            if (conversation != null) {
                val owner = item.providerThreadId ?: item.providerTurnId?.let { id ->
                    val index = turnsById ?: turns.orEmpty().associateBy { it["id"].str() }.also { turnsById = it }
                    index[id]?.get("providerThreadId").str()
                } ?: run?.providerThreadId
                if (owner != null && owner != conversation) continue
            }
            best = at
            latest = item
        }
        return latest?.afterTokenCount
    }
}

private fun JsonObject.updatedMillis(): Long? = this["updatedAt"].str()?.let { runCatching { isoMillis(it) }.getOrNull() }

private fun ThreadState.latestTokenUsage(conversation: String?): JsonObject? {
    if (providerTurns.isEmpty()) return null
    var discardedAttempts = emptySet<String>()
    var discardedTurns = emptySet<String>()
    if (attempts.isNotEmpty() && runs.any { it.status == "rolled_back" }) {
        val rewound = runs.filter { it.status == "rolled_back" }.mapTo(HashSet()) { it.id }
        val discarded = attempts.filter { it.runId in rewound }
        // Either side of the attempt-turn link can arrive on its own.
        discardedAttempts = discarded.mapTo(HashSet()) { it.id }
        discardedTurns = discarded.mapNotNullTo(HashSet()) { it.providerTurnId }
    }
    var latest: JsonObject? = null
    var best = Long.MIN_VALUE
    for (turn in providerTurns) {
        if (conversation != null && turn["providerThreadId"].str() != conversation) continue
        if (discardedAttempts.isNotEmpty() && turn["runAttemptId"].str() in discardedAttempts) continue
        if (discardedTurns.isNotEmpty() && turn["id"].str() in discardedTurns) continue
        val usage = turn["tokenUsage"].obj() ?: continue
        val at = usage.updatedMillis() ?: 0
        if (latest == null || at > best) {
            latest = usage
            best = at
        }
    }
    return latest
}

/** How full the agent's memory of this conversation is, from the newest report that still counts. */
fun ThreadState.contextWindow(history: TokenHistory? = null): ContextWindow? = (history ?: TokenHistory()).window(this)

fun formatTokens(tokens: Long): String {
    if (tokens < 1_000) return tokens.toString()
    val thousands = Math.round(tokens / 1_000.0)
    if (thousands < 1_000) return "${thousands}k"
    val tenths = Math.round(tokens / 100_000.0)
    return if (tenths % 10 == 0L) "${tenths / 10}m" else "${tenths / 10}.${tenths % 10}m"
}

/** Older servers used first a Boolean, then a mode in compactIdleThreads. */
fun JsonObject.idleCompactionMode(): String? =
    this["idleCompaction"].str() ?: this["compactIdleThreads"].str()
        ?: this["compactIdleThreads"].bool()?.let { if (it) "beforeCacheExpires" else "onReturn" }

private const val CompactFrom = 200_000L

/**
 * The tokens an idle conversation would load again if it went on as it is, when compacting first is
 * worth it. Null sends the message as written.
 */
fun ThreadState.compactFirst(config: ServerConfig?, instanceId: String, now: Long, history: TokenHistory = TokenHistory()): Long? {
    val provider = config?.providers?.find { it.instanceId == instanceId } ?: return null
    if (provider.driver != "claudeAgent" || activeRun != null || runs.any { it.status == "queued" }) return null
    if (provider.commands.none { it.name == "compact" }) return null
    if (requests.any { it.status == "pending" } || thread["providerInstanceId"].str().let { it != null && it != instanceId }) return null
    val settings = config.settings
    val instance = settings["providerInstances"].obj()?.get(instanceId).obj()
    val policy = instance?.get("idleCompaction").str()?.takeUnless { it == "default" } ?: settings.idleCompactionMode()
    if (policy != "beforeCacheExpires" && policy != "onReturn") return null
    val turn = history.read(this) ?: return null
    val at = turn.updatedMillis() ?: return null
    val used = contextWindow(history)?.used ?: return null
    return used.takeIf { it >= CompactFrom && now >= at + (turn["promptCacheTtlMs"].long() ?: (70 * 60_000L)) }
}

// Questions

/** What the user has chosen or typed for one question so far. */
data class DraftAnswer(val chosen: List<String> = emptyList(), val typed: String = "", val files: Int = 0) {
    val empty get() = chosen.isEmpty() && typed.isBlank() && files == 0
}

/** Without a minimum, choosing none is a valid reply to a multiple choice question unless required. */
val Question.canSkip: Boolean get() = required == false || required == null && multiSelect && (minSelections ?: 0) == 0

fun Question.Option.answer(): String = value ?: label

fun Question.toggle(draft: DraftAnswer, value: String): DraftAnswer = when {
    options.none { it.answer() == value } -> draft
    !multiSelect -> draft.copy(chosen = listOf(value), typed = "")
    else -> draft.copy(chosen = if (value in draft.chosen) draft.chosen - value else draft.chosen + value, typed = "")
}

fun Question.type(draft: DraftAnswer, text: String): DraftAnswer = when {
    !allowCustomAnswer -> draft
    initialAnswer != null || text.isNotBlank() -> draft.copy(typed = text, chosen = emptyList())
    else -> draft.copy(typed = text)
}

/** The answer to send, or null while the question still needs one. */
fun Question.answer(draft: DraftAnswer): JsonElement? {
    if (required == true && draft.empty) return null
    val needsChoice = multiSelect && !canSkip && (minSelections ?: 0) > 0
    val typed = if (!allowCustomAnswer) null else if (initialAnswer != null) draft.typed else draft.typed.trim().ifEmpty { null }
    if (!typed.isNullOrEmpty() && !needsChoice) return JsonPrimitive(typed)
    if (required == false && options.isEmpty()) return JsonPrimitive("")
    val chosen = draft.chosen.filter { value -> options.any { it.answer() == value } }.distinct()
    val fallback = typed?.let(::JsonPrimitive) ?: if (allowCustomAnswer && draft.files > 0) JsonPrimitive("") else null
    if (multiSelect) {
        if (chosen.isEmpty()) return if (needsChoice) null else fallback ?: if (canSkip) JsonArray(emptyList()) else null
        return if (chosen.size >= (minSelections ?: 1)) JsonArray(chosen.map(::JsonPrimitive)) else null
    }
    return chosen.firstOrNull()?.let(::JsonPrimitive) ?: fallback
}

/** All answers by question, or null while one is missing. A skipped optional question has no entry. */
fun answers(questions: List<Question>, drafts: Map<String, DraftAnswer>): JsonObject? {
    val all = LinkedHashMap<String, JsonElement>()
    for (question in questions) {
        val draft = drafts[question.id] ?: DraftAnswer(typed = question.initialAnswer.orEmpty())
        val answer = question.answer(draft)
        if (answer == null) {
            if (question.canSkip && draft.empty) continue
            return null
        }
        all[question.id] = answer
    }
    return JsonObject(all)
}

// Pasted keys

private class KeyShape(val name: String, pattern: String, val body: Body) {
    enum class Body { Any, Letters, Plain }

    val pattern = Regex(pattern)
}

private val keyShapes = listOf(
    KeyShape("OPENROUTER_API_KEY", "(sk-or-v1-)[0-9a-f]{64}", KeyShape.Body.Plain),
    KeyShape("ANTHROPIC_API_KEY", "(sk-ant-(?:api03|admin01)-)([A-Za-z0-9_-]{93})AA", KeyShape.Body.Any),
    KeyShape("CLAUDE_CODE_OAUTH_TOKEN", "(sk-ant-oat01-)[A-Za-z0-9_-]{80,120}", KeyShape.Body.Any),
    KeyShape("OPENAI_API_KEY", "(sk-(?:proj|svcacct|admin)-)(?:[A-Za-z0-9_-]{74}|[A-Za-z0-9_-]{58})T3BlbkFJ(?:[A-Za-z0-9_-]{74}|[A-Za-z0-9_-]{58})", KeyShape.Body.Any),
    KeyShape("OPENAI_API_KEY", "(sk-)[A-Za-z0-9]{20}T3BlbkFJ[A-Za-z0-9]{20}", KeyShape.Body.Any),
    KeyShape("GITHUB_TOKEN", "(gh[pousr]_)[A-Za-z0-9]{36}", KeyShape.Body.Any),
    KeyShape("GITHUB_TOKEN", "(github_pat_)[A-Za-z0-9]{22}_[A-Za-z0-9]{59}", KeyShape.Body.Any),
    KeyShape("GOOGLE_API_KEY", "(AIza)[0-9A-Za-z_-]{35}", KeyShape.Body.Any),
    KeyShape("GROQ_API_KEY", "(gsk_)[A-Za-z0-9]{52}", KeyShape.Body.Any),
    KeyShape("XAI_API_KEY", "(xai-)[A-Za-z0-9]{80}", KeyShape.Body.Any),
    KeyShape("HF_TOKEN", "(hf_)[A-Za-z]{34}", KeyShape.Body.Letters),
    KeyShape("PERPLEXITY_API_KEY", "(pplx-)[A-Za-z0-9]{48}", KeyShape.Body.Any),
    KeyShape("REPLICATE_API_TOKEN", "(r8_)[A-Za-z0-9]{37}", KeyShape.Body.Any),
    KeyShape("STRIPE_SECRET_KEY", "((?:sk|rk)_(?:live|test)_)[A-Za-z0-9]{24,247}", KeyShape.Body.Any),
    KeyShape("NPM_TOKEN", "(npm_)[A-Za-z0-9]{36}", KeyShape.Body.Any),
    KeyShape("LINEAR_API_KEY", "(lin_api_)[A-Za-z0-9]{40}", KeyShape.Body.Any),
    KeyShape("SENDGRID_API_KEY", "(SG\\.)[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}", KeyShape.Body.Any),
    KeyShape("SLACK_TOKEN", "(xox[bp]-)\\d{6,}-\\d{6,}(?:-\\d{6,})?-[A-Za-z0-9]{24,64}", KeyShape.Body.Plain),
)
private val publicPrefixes = listOf("NEXT_PUBLIC_", "NUXT_PUBLIC_", "EXPO_PUBLIC_", "PUBLIC_", "VITE_", "REACT_APP_", "VUE_APP_", "GATSBY_", "STORYBOOK_")
private val assignment = Regex("(?:export[ \\t]+)?([A-Za-z_][A-Za-z0-9_]{0,63})[ \\t]*=[ \\t]*([\"']?)([^\\s\"'#]+)\\2(?:[ \\t]*#.*)?")

data class PastedSecret(val name: String, val value: String)

private val twoCapitals = Regex("[A-Z]{2}")

/** The key when [text] is nothing but one well-known API key, alone or as `NAME=value`. */
fun detectSecret(text: String): PastedSecret? {
    val line = text.trim()
    if (line.length !in 20..512) return null
    val assigned = assignment.matchEntire(line)
    if (assigned != null && publicPrefixes.any { assigned.groupValues[1].uppercase().startsWith(it) }) return null
    val value = assigned?.groupValues?.get(3) ?: line
    for (shape in keyShapes) {
        val match = shape.pattern.matchEntire(value) ?: continue
        val body = match.groupValues.getOrNull(2)?.ifEmpty { null } ?: value.drop(match.groupValues[1].length)
        val random = body.any { it in 'a'..'z' } && twoCapitals.containsMatchIn(body) && (shape.body == KeyShape.Body.Letters || body.any { it in '0'..'9' })
        if (shape.body != KeyShape.Body.Plain && !random) return null
        return PastedSecret(assigned?.groupValues?.get(1) ?: shape.name, value)
    }
    return null
}

data class SecretPaste(val secrets: List<PastedSecret>, val rest: String)

/** Takes keys out of a paste line by line, so the text around them survives. */
fun detectSecrets(text: String): SecretPaste? {
    if (text.length < 20) return null
    val secrets = ArrayList<PastedSecret>()
    val kept = text.lines().filter { line -> detectSecret(line)?.also { secrets += it } == null }
    return if (secrets.isEmpty()) null else SecretPaste(secrets, kept.joinToString("\n").takeIf { it.isNotBlank() }.orEmpty())
}

/** `NAME=value` as someone would paste it into a secret field, whatever the value looks like. */
fun splitAssignment(text: String): Pair<String, String>? =
    assignment.matchEntire(text.trim())?.let { it.groupValues[1] to it.groupValues[3] }

private val secretName = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")

fun isSecretName(name: String): Boolean = secretName.matches(name) && detectSecret(name) == null

fun uniqueSecretName(name: String, taken: Set<String>): String {
    if (name !in taken) return name
    return generateSequence(2) { it + 1 }.map { "_$it" }.map { name.take(64 - it.length) + it }.first { it !in taken }
}

// Pastes

const val LargePasteBytes = 32 * 1024

fun isLargePaste(text: String): Boolean = text.length >= LargePasteBytes || text.toByteArray().size >= LargePasteBytes

fun pastedTextName(existing: Collection<String>): String {
    val names = existing.mapTo(HashSet()) { it.lowercase() }
    return generateSequence(1) { it + 1 }.map { if (it == 1) "pasted-text.txt" else "pasted-text-$it.txt" }.first { it !in names }
}

// Clipboard

const val ComposerClipMime = "web application/x-t3-context-fragment+json"
private const val ClipMaxChars = 16_000_000

data class ComposerClip(val environmentId: String, val threadId: String?, val records: List<JsonObject>)

fun encodeClip(clip: ComposerClip): String? = buildJsonObject {
    put("version", 1)
    put("source", buildJsonObject {
        put("environmentId", clip.environmentId)
        clip.threadId?.let { put("threadId", it) }
    })
    put("records", JsonArray(clip.records))
}.toString().takeIf { it.length <= ClipMaxChars }

fun decodeClip(raw: String?): ComposerClip? {
    if (raw.isNullOrEmpty() || raw.length > ClipMaxChars) return null
    val json = runCatching { WireJson.parseToJsonElement(raw).obj() }.getOrNull() ?: return null
    val environment = json["source"].obj()?.get("environmentId").str() ?: return null
    if (json["version"].long() != 1L) return null
    val records = json["records"].arr()?.takeIf { it.size <= ContextMaxRecords } ?: return null
    return ComposerClip(environment, json["source"].obj()?.get("threadId").str(), records.mapNotNull { it.obj() }.filter(::isRecord))
}

private val contextId = Regex("[a-zA-Z0-9_-]{1,128}")
private val contextKind = Regex("[a-z][a-z0-9-]{0,39}")

fun isRecord(record: JsonObject): Boolean =
    record["version"].long() == 1L && record["contextId"].str()?.let { contextId.matches(it) } == true &&
        record["kind"].str()?.let { contextKind.matches(it) } == true && record["label"].str().let { it != null && it.length <= ContextLabelMax }

/** Clipboards that only carry HTML hold the fragment in an attribute of the copied text. */
fun clipHtml(text: String, fragment: String): String {
    val escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return "<pre data-t3-context-fragment=\"${encodeUriComponent(fragment)}\">$escaped</pre>"
}

fun decodeClipHtml(html: String?): ComposerClip? {
    if (html == null || "data-t3-context-fragment=" !in html) return null
    val raw = html.substringAfter("data-t3-context-fragment=")
    val quote = raw.firstOrNull()?.takeIf { it == '"' || it == '\'' } ?: return null
    return decodeClip(decodeUriComponent(raw.drop(1).substringBefore(quote)))
}

/** JSON null and an absent field both mean "none", but only null clears a stored value. */
fun orNull(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

// New threads

/** Where a new thread works: the project folder, a worktree that exists, or a new one. */
@kotlinx.serialization.Serializable
data class TaskPlace(
    val environmentId: String,
    val projectId: String,
    val newWorktree: Boolean = false,
    /** The branch checked out for a local task, or the one a new worktree starts from. */
    val branch: String? = null,
    /** The branch somebody chose for the project's folder. That is switched to it when the task starts, and not before. */
    val switchTo: String? = null,
    val worktreePath: String? = null,
    val fromRemote: Boolean = false,
    /** Null leaves the choice of repositories to the server. */
    val repositories: List<String>? = null,
    val pullRequest: String? = null,
    /** True once the user chose a branch. Until then the task follows the default one. */
    val branchChosen: Boolean = false,
    /** Explicitly chosen when starting this draft. Never saved as the next task's default. */
    val group: ThreadGroup? = null,
)

/** Use the name and icon people see now, even when the draft was queued before a rename. */
fun ThreadGroup.current(members: Collection<ThreadShell>): ThreadGroup {
    var first: ThreadGroup? = null
    for (member in members) {
        val copy = member.group ?: continue
        if (copy.id != id) continue
        if (copy.icon != null) return copy
        if (first == null) first = copy
    }
    return first ?: this
}

val ServerConfig.threadGroupsEnabled: Boolean get() = settings["threadGroupsEnabled"].bool() == true

fun workspaceStrategy(place: TaskPlace): JsonObject = buildJsonObject {
    when {
        place.newWorktree -> {
            put("type", "worktree")
            put("baseRef", place.branch ?: "HEAD")
            if (place.fromRemote) put("startFromOrigin", true)
            place.repositories?.let { all -> put("repositories", JsonArray(all.map { path -> buildJsonObject { put("path", path) } })) }
        }
        place.worktreePath != null -> {
            put("type", "existing_worktree")
            put("worktreePath", place.worktreePath)
            place.branch?.let { put("branch", it) }
        }
        else -> {
            put("type", "root")
            place.branch?.let { put("branch", it) }
        }
    }
}

fun launchFields(
    commandId: String,
    threadId: String,
    messageId: String,
    place: TaskPlace,
    title: String,
    text: String,
    attachments: List<JsonElement>,
    records: List<JsonObject>,
    model: ModelSelection,
    runtimeMode: String,
    interactionMode: String,
): JsonObject = buildJsonObject {
    put("commandId", commandId)
    put("creationSource", "mobile")
    put("threadId", threadId)
    put("projectId", place.projectId)
    put("title", title)
    put("generateTitle", true)
    put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), model))
    put("runtimeMode", runtimeMode)
    put("interactionMode", interactionMode)
    put("workspaceStrategy", workspaceStrategy(place))
    place.group?.let { put("group", WireJson.encodeToJsonElement(ThreadGroup.serializer(), it)) }
    put("initialMessage", buildJsonObject {
        put("messageId", messageId)
        put("text", text)
        if (records.isNotEmpty()) put("context", contextOf(records))
        put("attachments", JsonArray(attachments))
    })
}

private val homeFolder = Regex("""^(/Users/[^/]+|/home/[^/]+|/root|[A-Za-z]:\\Users\\[^\\]+)(?=[/\\]|$)""")

/** A path on a computer as people say it, with ~ for the home folder. */
fun homePath(path: String): String = path.replaceFirst(homeFolder, "~")

/** The thread a fork came from and the run whose work can go back there. Null while there is nothing to give back. */
fun ThreadState.mergeBack(): Pair<String, String>? {
    val lineage = thread["lineage"].obj()
    if (lineage?.get("relationshipToParent").str() != "fork") return null
    val origin = thread["forkedFrom"].obj()
    val target = (if (origin?.get("type").str() == "run") origin?.get("threadId") else lineage?.get("parentThreadId")).str() ?: return null
    val finished = newestRun { it.status == "waiting" || it.status == "completed" } ?: return null
    if (runs.any { it.ordinal > finished.ordinal && it.status in setOf("preparing", "starting", "running") }) return null
    return target to finished.id
}

/** One kind of saved reset that clears an account's usage limits. */
data class ResetCredit(
    val id: String?,
    /** What the server calls this kind, or null when it knows only one. */
    val kind: String?,
    val warning: String,
    val count: Int,
    val expiresAt: String?,
) {
    /** The kind and how many are left. */
    val summary: String get() = with(ComposerWords.current) { if (kind == null) savedResets(count) else savedResetsOf(kind, count) }
}

fun resetCredits(limits: LimitReport?): List<ResetCredit> {
    val credits = limits?.resetCredits ?: return emptyList()
    return credits.options?.map { ResetCredit(it.creditId, it.label, it.description, it.availableCount, it.expiresAt) }
        ?: listOf(ResetCredit(null, null, ComposerWords.current.savedResetDetail(), credits.availableCount, credits.nextExpiresAt))
}
