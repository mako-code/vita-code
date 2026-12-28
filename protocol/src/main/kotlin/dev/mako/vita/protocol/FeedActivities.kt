package dev.mako.vita.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Rows show one line, so a label never needs more. Copied and opened text stays whole. */
private const val LabelMax = 200

private val space = Regex("\\s+")

internal fun shortLabel(text: String, collapse: Boolean = true): String {
    val line = if (collapse) text.take(LabelMax * 8).replace(space, " ").trim() else text
    return if (line.length <= LabelMax) line else line.substring(0, letterEnd(line, LabelMax - 1)).trimEnd() + "…"
}

internal fun thoughtPreview(markdown: String): String = shortLabel(liveThoughtLine(markdown))

private val toolLikeTypes = setOf(
    "reasoning", "command_execution", "file_change", "file_search", "web_search", "approval_request", "user_input_request", "dynamic_tool", "subagent",
)
private val prominentTypes = setOf(
    "fork", "thread_created", "system_notice", "proposed_plan", "secret_request", "feedback_request", "handoff_request", "link_request",
)
private val toolTones = setOf("command_execution", "file_change", "file_search", "web_search", "dynamic_tool", "subagent")

internal val TurnItem.isUsageLimit: Boolean get() = type == "error" && failure.obj()?.get("class").str() == "usage_limit"

private fun statusOf(item: TurnItem): FeedStatus? = when {
    item.type == "notification" -> FeedStatus.Failure.takeIf { item.outcome == "failed" }
    item.type == "error" -> when (item.status) {
        "failed" -> if (item.isUsageLimit) FeedStatus.Neutral else FeedStatus.Failure
        "completed" -> FeedStatus.Success
        else -> FeedStatus.Neutral
    }
    item.type !in toolLikeTypes -> null
    item.status == "failed" -> FeedStatus.Failure
    item.status == "completed" -> FeedStatus.Success
    else -> FeedStatus.Neutral
}

private fun lifecycleOf(item: TurnItem): WorkStatus = when (item.status) {
    "pending", "running", "waiting" -> WorkStatus.InProgress
    "idle" -> WorkStatus.Idle
    "failed" -> WorkStatus.Failed
    "cancelled", "interrupted" -> if (item.toolNonExecutionKind == "declined") WorkStatus.Declined else WorkStatus.Stopped
    else -> WorkStatus.Completed
}

private fun String.capitalized() = trim().let { if (it.isEmpty()) this else it.replaceFirstChar(Char::uppercaseChar) }

private fun toolCall(item: TurnItem): String = classifyToolActivity(
    itemType = "dynamic_tool_call",
    data = JsonObject(buildMap {
        item.toolName?.let { put("toolName", JsonPrimitive(it)) }
        item.input?.let { put("input", it) }
    }),
)

/** Claude's way to look for tools it has not loaded yet. Its name says little to somebody who reads along. */
private fun looksForTools(item: TurnItem) = item.type == "dynamic_tool" && item.toolName == "ToolSearch"

private fun inputOf(item: TurnItem): JsonObject = JsonObject(mapOf("input" to (item.input ?: JsonObject(emptyMap()))))

/** The name to call a machine by in a link request. */
fun linkTargetName(item: TurnItem): String =
    item.linkedLabel?.takeIf { it.isNotBlank() }
        ?: item.url?.let { url -> runCatching { java.net.URI(url).host }.getOrNull() ?: url }
        ?: item.label?.takeIf { it.isNotBlank() } ?: item.hint?.takeIf { it.isNotBlank() } ?: threadWords.anotherMachine()

private fun summaryOf(item: TurnItem, presentation: T3McpToolPresentation?): String {
    when (item.type) {
        "notification" -> return plainLine(item.summary.orEmpty())
        "system_notice" -> return plainLine(item.message.orEmpty())
        "compaction" -> return contextCompactionLabel(item)
        "error" -> return providerErrorPresentation(item).label
    }
    if (looksForTools(item)) return if (isWorkActive(item.status)) threadWords.lookingForTools() else threadWords.lookedForTools()
    val title = (if (item.type == "dynamic_tool") dynamicToolTitle(item.toolName, item.input, item.title) else null) ?: item.title?.trim()?.ifEmpty { null }
    if (item.type == "subagent") return formatSubagentDisplayTitle(title ?: threadWords.agent())
    if (title != null) return presentation?.displayName ?: plainLine(title).capitalized()
    return when (item.type) {
        "reasoning" -> threadWords.thinking()
        "command_execution" -> threadWords.command()
        "file_change" -> if (item.changes.size > 1) threadWords.changedFileCount(item.changes.size) else threadWords.changedFile(item.fileName.orEmpty())
        "file_search" -> formatSearchToolLabel(JsonObject(buildMap { item.pattern?.let { put("pattern", JsonPrimitive(it)) } })) ?: threadWords.searchedFiles()
        "web_search" -> threadWords.searchedTheWeb()
        "approval_request" -> threadWords.approvalRequested()
        "user_input_request" -> threadWords.inputRequested()
        "run_interrupt_result" -> threadWords.runInterrupted()
        "handoff" -> threadWords.contextHandedOff()
        "fork" -> threadWords.threadForked()
        "thread_created" -> threadWords.threadCreated()
        "secret_request" -> item.label.orEmpty()
        "feedback_request" -> threadWords.feedbackForT3()
        "handoff_request" -> threadWords.moveThisThread()
        "link_request" -> threadWords.linkMachine(linkTargetName(item))
        "proposed_plan" -> threadWords.proposedPlan()
        "dynamic_tool" -> when (toolCall(item)) {
            "read" -> formatReadToolLabel(collectToolFilePaths(inputOf(item)).firstOrNull().orEmpty())
            "search" -> formatSearchToolLabel(inputOf(item)) ?: item.toolName ?: threadWords.toolCall()
            else -> presentation?.displayName ?: item.toolName ?: threadWords.toolCall()
        }
        else -> item.type.replace('_', ' ').capitalized()
    }
}

private fun previewOf(item: TurnItem): String? = when (item.type) {
    "reasoning" -> item.text
    "command_execution" -> item.input.str()
    "file_change" -> item.fileName
    "file_search" -> item.pattern
    "web_search" -> item.patterns.joinToString(", ")
    "approval_request" -> item.prompt
    "user_input_request" -> item.questions.joinToString(" · ") { it.question }
    "run_interrupt_result" -> item.message?.ifEmpty { null }?.let(::runStopReasonLabel)
    "system_notice" -> item.message
    "error" -> providerErrorPresentation(item).detail
    "compaction", "handoff" -> item.summary
    "secret_request", "link_request" -> item.reason
    "feedback_request" -> item.preview.obj()?.get("subject").str()
    "handoff_request" -> item.acceptedLabel ?: item.label
    "subagent" -> item.result ?: item.progress ?: item.prompt
    "proposed_plan" -> item.markdown
    else -> null
}?.ifEmpty { null }

/** What has a detail in the words of an agent. That of any other step is a command, a path or a pattern. */
private val spokenTypes = setOf("subagent", "user_input_request", "notification", "system_notice", "compaction", "handoff", "secret_request", "link_request", "feedback_request")

/** The [detail] of a step in its line, where only a thought is cut to what it is about. */
private fun WorkEntry.lineOf(detail: String?): String? = when {
    detail == null -> null
    itemType == "reasoning" -> thoughtPreview(detail).ifEmpty { null }
    itemType in spokenTypes -> plainLine(detail)
    else -> detail
}

private fun entryOf(item: TurnItem, createdAt: Long, summary: String, detail: String?): WorkEntry {
    val shown = extractToolActivityPresentation(item)
    val title = item.title?.trim()?.ifEmpty { null }
    fun entry(
        detail: String? = null, command: String? = null, toolTitle: String? = null, toolData: JsonElement? = null, changedFiles: List<String>? = null,
        requestKind: String? = null,
    ) = WorkEntry(
        id = item.id, createdAt = createdAt, label = summary, detail = detail,
        tone = if (item.type == "reasoning") WorkTone.Thinking else if (item.type in toolTones) WorkTone.Tool else WorkTone.Info,
        itemType = item.type, toolLifecycleStatus = lifecycleOf(item), command = command, rawCommand = command, toolTitle = toolTitle, toolData = toolData,
        changedFiles = changedFiles, requestKind = requestKind, questionAnswer = if (item.type == "user_input_request") item.questionAnswer.obj() else null,
        toolSurface = shown.toolSurface, toolIcon = shown.toolIcon, toolSource = shown.toolSource, viewedImagePath = shown.viewedImagePath, item = item,
    )
    return when (item.type) {
        "reasoning" -> entry(detail = item.text?.ifEmpty { null })
        "command_execution" -> entry(command = item.input.str(), toolTitle = title ?: "Command")
        "file_change" -> entry(changedFiles = item.changes.map { it.path }.ifEmpty { listOfNotNull(item.fileName) }, toolTitle = title ?: "File change")
        "file_search" -> entry(
            detail = item.pattern?.ifEmpty { null }, toolTitle = title ?: "File search",
            toolData = JsonObject(buildMap { item.pattern?.let { put("pattern", JsonPrimitive(it)) }; item.title?.let { put("title", JsonPrimitive(it)) } }),
        )
        "web_search" -> entry(detail = item.patterns.joinToString(", ").ifEmpty { null }, toolTitle = title ?: "Web search")
        "approval_request" -> entry(detail = item.prompt?.ifEmpty { null }, requestKind = item.requestKind)
        "dynamic_tool" -> entry(
            toolTitle = title ?: item.toolName ?: "Tool",
            toolData = JsonObject(buildMap { item.input?.let { put("input", it) }; item.output?.let { put("output", it) } }),
        )
        else -> entry(detail = detail)
    }
}

internal fun activityOf(row: TimelineRow, attemptId: String?): FeedActivity {
    val item = row.item
    val presentation = if (item.type != "dynamic_tool") null else {
        resolveT3McpToolPresentation(item.toolName, item.input) ?: resolveT3McpToolPresentation(item.title, item.input)
    }
    val summary = summaryOf(item, presentation)
    val detail = previewOf(item)
    val createdAt = item.startedAt ?: item.updatedAt
    val entry = entryOf(item, createdAt, summary, detail)
    val fetches = turnItemNeedsDetailFetch(item)
    val failedError = item.type == "error" && item.status == "failed"
    return FeedActivity(
        id = "${row.visibility}:${row.sourceThreadId}:${row.sourceItemId}",
        createdAt = createdAt,
        runId = item.runId,
        attemptId = attemptId,
        summary = summary,
        detail = detail,
        canExpand = !failedError && (
            if (entry.isRead) fetches || readPaths(item).isNotEmpty() else turnItemHasDetail(item) || entry.questionAnswer != null
            ),
        fetchesDetail = fetches,
        toolLike = item.type in toolLikeTypes,
        prominent = item.type in prominentTypes || failedError,
        status = if (item.isUsageLimit) statusOf(item) else if (workEntryDisplayIndicatesToolFailure(entry)) FeedStatus.Failure else statusOf(item),
        lifecycle = lifecycleOf(item),
        entry = entry,
        row = row,
    )
}

internal val WorkEntry.isRead: Boolean get() = itemType == "dynamic_tool" && toolGroupAction(this) == ToolGroupAction.Read

/** The files a read looked at. */
fun readPaths(item: TurnItem): List<String> = collectToolFilePaths(
    JsonObject(buildMap { item.input?.let { put("input", it) }; item.output?.let { put("output", it) } }),
)

val FeedActivity.isRead: Boolean get() = entry.isRead

private val pretty = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

/** The entry as JSON, for kinds that have no better way to show everything. */
fun rawDetail(row: TimelineRow, item: TurnItem = row.item): String {
    item.questionAnswer.obj()?.takeIf { item.type == "user_input_request" }?.let { answer ->
        return getQuestionAnswerHistory(answer, item.questions).entries
            .map { entry -> (listOf(entry.question, entry.text) + entry.attachments.map { it.name }).filterNot { it.isNullOrEmpty() }.joinToString("\n") }
            .filter { it.isNotEmpty() }.joinToString("\n\n")
    }
    return pretty.encodeToString(TimelineRow.serializer(), row.copy(item = toolItemForDisplay(item)))
}

/** What copying a step gives: its line, what it acted on, and everything it returned. */
fun copyTextOf(row: TimelineRow, item: TurnItem, isRead: Boolean): String {
    if (item.type == "proposed_plan") return item.markdown.orEmpty().trimEnd() + "\n"
    if (item.type == "user_input_request" && item.questionAnswer != null) return rawDetail(row, item)
    val presentation = if (item.type == "dynamic_tool") resolveT3McpToolPresentation(item.toolName, item.input) ?: resolveT3McpToolPresentation(item.title, item.input) else null
    val notice = item.type == "notification"
    val full = when {
        isRead -> readPaths(item).joinToString("\n")
        notice -> item.detail?.trim()
        item.type == "command_execution" || item.type == "dynamic_tool" || item.type == "file_search" || item.type == "web_search" -> turnItemOutputText(item)
        else -> rawDetail(row, item)
    }
    return listOf(summaryOf(item, presentation), if (notice) null else previewOf(item), full).filterNot { it.isNullOrEmpty() }.distinct().joinToString("\n")
}

/** The words of one step's row. */
fun rowLabel(activity: FeedActivity, expanded: Boolean = false): String {
    val entry = activity.entry
    val item = entry.item
    if (entry.itemType == "fork") return entry.label
    // The message of a retry outlives how it ended, so the closed row says that instead.
    if (item.type == "error" && item.retry != null) return if (expanded) entry.detail?.ifEmpty { null } ?: entry.label else entry.label
    entry.questionAnswer?.let(::getQuestionTextPreview)?.ifEmpty { null }?.let { return shortLabel(plainLine(it)) }
    if (expanded && entry.itemType == "reasoning") return if (entry.toolLifecycleStatus == WorkStatus.InProgress) threadWords.thinking() else threadWords.thought()
    resolveWorkEntryToolPresentation(entry)?.let { return it.displayName }
    workEntryCommandDescription(entry)?.let { return shortLabel(it) }
    entry.command?.trim()?.ifEmpty { null }?.let { return shortLabel(commandPreviewText(it)) }
    commandlessCommandLabel(entry, liveActivityToolStatus(entry.toolLifecycleStatus, false))?.let { return it }
    workEntryFileLabel(entry)?.let { return shortLabel(it) }
    val action = toolGroupAction(entry)
    val searches = action == ToolGroupAction.FileSearch || action == ToolGroupAction.CodeSearch || action == ToolGroupAction.Search
    if (searches) (if (entry.itemType == "file_search") entry.label else formatSearchToolLabel(entry.toolData))?.let { return it }
    if (entry.isRead) {
        (entry.changedFiles ?: collectToolFilePaths(entry.toolData)).firstOrNull()
            ?.let { return formatReadToolLabel(it, ((entry.changedFiles?.size ?: 1) - 1).coerceAtLeast(0)) }
        if (!expanded) return threadWords.readFile()
    }
    val files = entry.changedFiles.orEmpty()
    val preview = (if (entry.isRead || (!expanded && searches)) null else entry.lineOf(entry.detail))
        ?: files.firstOrNull()?.let { if (files.size == 1) it else threadWords.pathAndMore(it, files.size - 1) }
    return preview?.let { shortLabel(it, collapse = !expanded) }?.ifBlank { null } ?: entry.label
}

/** The line a lone call shows in place of its group's header. */
internal fun loneCallLabel(activity: FeedActivity, expanded: Boolean): String {
    val entry = activity.entry
    if (entry.itemType == "reasoning") return if (expanded) threadWords.thought() else entry.lineOf(entry.detail) ?: threadWords.thought()
    workEntryFileLabel(entry)?.let { return shortLabel(it) }
    resolveWorkEntryToolPresentation(entry, WorkStatus.Completed)?.let { return it.displayName }
    workEntryCommandDescription(entry)?.let { return shortLabel(it) }
    return entry.command?.trim()?.ifEmpty { null }?.let { shortLabel(commandPreviewText(it), collapse = false) } ?: activity.summary
}

/** What a call that goes on does. Next to a mark that says "running", the words need not say it again. */
fun goingLabel(activity: FeedActivity, windowsHost: Boolean = false): String {
    val said = activity.item.saidOfCommand?.takeIf { activity.item.type == "command_execution" && activity.lifecycle == WorkStatus.InProgress }
    return if (said != null) shortLabel(said) else liveCallLabel(activity, windowsHost)
}

/** [label] for a step that may still go on: a file that is being read has not been read. */
fun goingWords(activity: FeedActivity, label: String, going: Boolean): String {
    if (!going || !activity.isRead) return label
    return activity.entry.changedFiles?.firstOrNull()?.let(threadWords::readingFile) ?: readPaths(activity.item).firstOrNull()?.let(threadWords::readingFile) ?: label
}

/** A command by the program it runs, "Running git", however long its own words are. Null for anything else. */
fun programLabel(activity: FeedActivity, windowsHost: Boolean = false): String? = activity.entry.command?.let { runningWords(it, windowsHost) }

private fun runningWords(command: String, windowsHost: Boolean = false): String = commandProgramName(command.trim(), windowsHost)?.let(threadWords::runningProgram) ?: threadWords.runningCommand()

private val folders = Regex("(?<![\\w:/.~-])(?:(?:~|\\.{1,2})?/(?:[^\\s/\"'`:]+/)+(?=[^\\s/])|(?:[^\\s/\"'`:]+/)+(?=[^\\s/]*\\.\\w))")

/** A sentence with its files called by their names alone. Addresses stay whole. */
fun withoutFolders(text: String): String = folders.replace(text, "")

/** The current call as one sentence: "Running git". */
internal fun liveCallLabel(activity: FeedActivity, windowsHost: Boolean): String {
    val entry = activity.entry
    val status = liveActivityToolStatus(activity.lifecycle, true)
    if (entry.itemType == "reasoning") return entry.lineOf(entry.detail) ?: if (status == WorkStatus.InProgress) threadWords.thinking() else threadWords.thought()
    workEntryFileLabel(entry)?.let { return shortLabel(it) }
    resolveWorkEntryToolPresentation(entry.copy(toolLifecycleStatus = status))?.let { return it.displayName }
    workEntryCommandDescription(entry)?.let { return shortLabel(it) }
    entry.command?.trim()?.ifEmpty { null }?.let { command ->
        val program = commandProgramName(command, windowsHost) ?: return genericCommandStatusLabel(status)
        return when (status) {
            WorkStatus.InProgress -> threadWords.runningProgram(program)
            WorkStatus.Failed -> threadWords.failedProgram(program)
            WorkStatus.Declined -> threadWords.declinedProgram(program)
            WorkStatus.Stopped -> threadWords.stoppedProgram(program)
            else -> threadWords.ranProgram(program)
        }
    }
    return commandlessCommandLabel(entry, status) ?: shortLabel(entry.lineOf(activity.detail) ?: activity.summary)
}

/** The next message will transfer context to [selection] unless the two agents share sessions. */
fun ThreadState.handoffTo(selection: ModelSelection, providers: List<ServerProvider>): ModelSwitch? {
    if (items.isEmpty()) return null
    val latest = runs.lastOrNull { it.status != "rolled_back" }
    // A session that starts from nothing gets nothing handed over. A scheduled one leaves the thread's own in place.
    if (latest != null && latest.freshContext && latest.startedAt == null && latest.status in setOf("preparing", "queued", "starting") &&
        items.none { it.type == "user_message" && it.runId == latest.id && it.scheduledTaskId != null }
    ) return null
    val from = runs.lastOrNull {
        it.status != "rolled_back" && (it.startedAt != null || it.status == "starting" && it.contextHandoffId != null)
    }?.modelSelection ?: return null
    if (from.instanceId == selection.instanceId) return null
    val source = providers.find { it.instanceId == from.instanceId }
    val target = providers.find { it.instanceId == selection.instanceId } ?: return null
    // The composer offers recovery instead of a handoff while this account can't receive messages.
    if (!target.enabled || !target.installed || target.auth.status == "unauthenticated") return null
    if (source?.continuation != null && source.driver == target.driver && source.continuation == target.continuation) return null
    return ModelSwitch(from, selection)
}
