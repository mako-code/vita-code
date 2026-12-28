package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.parsePullLink
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a step did, as far as a group of steps counts it. */
enum class ToolGroupAction {
    LinkPr, UnlinkPr, ListPrs, WatchPr, UnwatchPr, Read, Edit, Command, ThreadCreate, Browser, Device,
    FileSearch, CodeSearch, Search, Other, Update,
}

private val ActionsBySummary = mapOf(
    "link-pr" to ToolGroupAction.LinkPr, "unlink-pr" to ToolGroupAction.UnlinkPr, "list-prs" to ToolGroupAction.ListPrs,
    "watch-pr" to ToolGroupAction.WatchPr, "unwatch-pr" to ToolGroupAction.UnwatchPr,
)

/** How a call of the server's own tools reads. [icon] is `t3-code`, `browser`, `device` or `pull-request`. */
data class WorkToolPresentation(val displayName: String, val icon: String, val action: ToolGroupAction? = null)

internal fun isWorkActive(status: String): Boolean = status == "pending" || status == "running" || status == "waiting"

/** The item without the output and file contents a row does not show. */
fun toolItemForDisplay(item: TurnItem): TurnItem = when (item.type) {
    "command_execution", "dynamic_tool" -> item.copy(output = null)
    // A failed edit's diff holds the provider's error, not a diff.
    "file_change" -> item.copy(
        oldStr = null, newStr = null,
        diffStr = item.diffStr?.takeIf { item.status == "failed" && it.toolText() != null },
    )
    else -> item
}

data class CompactionTokenCounts(val before: String, val after: String)

fun TurnItem.isCompactionActive(): Boolean = type == "compaction" && isWorkActive(status)

fun contextCompactionTokenCounts(item: TurnItem): CompactionTokenCounts? {
    if (item.type != "compaction" || item.status != "completed") return null
    val before = item.beforeTokenCount?.takeIf { it >= 0 } ?: return null
    val after = item.afterTokenCount?.takeIf { it >= 0 } ?: return null
    return CompactionTokenCounts(formatWorkTokens(before), formatWorkTokens(after))
}

fun contextCompactionLabel(item: TurnItem): String = when {
    item.status == "failed" -> threadWords.compactionFailed()
    item.status == "cancelled" || item.status == "interrupted" -> threadWords.compactionStopped()
    item.isCompactionActive() -> threadWords.compacting()
    else -> contextCompactionTokenCounts(item)?.let { threadWords.compactedTokens(it.before, it.after) } ?: threadWords.compacted()
}

data class ProviderErrorPresentation(val label: String, val detail: String)

fun providerErrorPresentation(item: TurnItem): ProviderErrorPresentation {
    val failure = item.failure.obj()
    val message = failure?.get("message").str().orEmpty()
    val limited = failure?.get("class").str() == "usage_limit"
    val retry = item.retry
        ?: return ProviderErrorPresentation(if (limited) threadWords.usageLimitReached() else item.title.toolText() ?: threadWords.providerError(), message)
    val attempt = retry["attempt"].safeInteger() ?: 0
    val progress = retry["maxAttempts"].safeInteger()?.let { "$attempt/$it" } ?: "$attempt"
    val tries = attempt.toInt()
    val label = when (item.status) {
        "running" -> threadWords.retryingProvider(progress)
        "completed" -> threadWords.providerRecovered(tries, progress)
        "failed" -> if (limited) threadWords.usageLimitAfterRetries(tries, progress) else threadWords.providerErrorAfterRetries(tries, progress)
        else -> threadWords.providerRetryStopped(progress)
    }
    val delay = retry["retryDelayMs"].number()?.takeIf { item.status == "running" && it > 0 }
    val wait = when {
        delay == null -> null
        delay < 1_000 -> threadWords.milliseconds(delay.toLong())
        else -> threadWords.seconds(delay / 1_000, if (Math.round(delay / 100) % 10 == 0L) 0 else 1)
    }
    return ProviderErrorPresentation(label, if (wait == null) message else if (message.isEmpty()) threadWords.retryingSoon(wait) else threadWords.retryingIn(message, wait))
}

fun normalizeCompactToolLabel(value: String): String = value.toolWithoutLastWord("completed", "complete")

private fun toolNameOf(entry: WorkEntry): String {
    val item = entry.item
    if (item.type == "dynamic_tool" && !item.toolName.isNullOrEmpty()) return item.toolName
    val data = entry.toolData.obj()
    val server = data?.get("server").str()
    val tool = data?.get("tool").str()
    if (server != null && tool != null) return "$server.$tool"
    return data?.get("toolName").str() ?: entry.toolTitle?.takeIf { resolveT3McpToolDefinition(it) != null } ?: entry.label
}

private fun toolInputOf(entry: WorkEntry): JsonElement? {
    if (entry.item.type == "dynamic_tool") return entry.item.input
    val data = entry.toolData.obj() ?: return null
    return data.present("arguments") ?: data.present("input") ?: data.present("rawInput")
}

private fun toolOutputOf(entry: WorkEntry): JsonElement? {
    if (entry.item.type == "dynamic_tool") return entry.item.output
    val data = entry.toolData.obj() ?: return null
    return data.present("output") ?: data.present("result") ?: data.present("rawOutput") ?: data.present("content")
}

private fun statusKey(status: WorkStatus?): String = when (status) {
    WorkStatus.InProgress -> "inProgress"
    WorkStatus.Completed -> "completed"
    WorkStatus.Failed -> "failed"
    WorkStatus.Declined -> "declined"
    WorkStatus.Stopped -> "stopped"
    WorkStatus.Idle, null -> "other"
}

private fun toolPresentation(definition: T3McpToolDefinition, status: WorkStatus?, data: JsonElement?): WorkToolPresentation {
    val action = ActionsBySummary[definition.summaryAction]
    val key = statusKey(status)
    val changeRequest = if (action == null || action == ToolGroupAction.ListPrs) null else {
        val payload = data.obj()
        val input = payload?.get("arguments").obj() ?: payload?.get("input").obj() ?: payload?.get("rawInput").obj()
        val link = input?.get("url").str()?.let(::parsePullLink)
        val number = link?.number?.toLong() ?: input?.get("number").safeInteger()
        number?.takeIf { it > 0 }?.let { threadWords.toolCallOn(definition.tool, key, link?.forge?.short ?: "PR", it.toString()) }
    }
    return WorkToolPresentation(changeRequest ?: threadWords.toolCall(definition.tool, key) ?: definition.displayName, definition.icon, action)
}

fun liveActivityToolStatus(status: WorkStatus?, presentTense: Boolean): WorkStatus = when {
    status != null && status != WorkStatus.InProgress -> status
    presentTense || status == WorkStatus.InProgress -> WorkStatus.InProgress
    else -> WorkStatus.Completed
}

/** The agent's own words for a command, with how it went. */
/** What an agent says that its command does. */
internal val TurnItem.saidOfCommand: String? get() = description.toolText()?.let(::plainLine).toolText()

fun workEntryCommandDescription(entry: WorkEntry): String? {
    if (entry.item.type != "command_execution") return null
    val label = entry.item.saidOfCommand ?: return null
    return when (entry.toolLifecycleStatus) {
        WorkStatus.Declined -> threadWords.declinedStep(label)
        WorkStatus.Stopped -> threadWords.stoppedStep(label)
        WorkStatus.InProgress -> threadWords.runningStep(label)
        else -> if (workEntryDisplayIndicatesToolFailure(entry)) threadWords.failedStep(label) else label
    }
}

fun genericCommandStatusLabel(status: WorkStatus): String = when (status) {
    WorkStatus.InProgress -> threadWords.runningCommand()
    WorkStatus.Failed -> threadWords.failedCommand()
    WorkStatus.Declined -> threadWords.declinedCommand()
    WorkStatus.Stopped -> threadWords.stoppedCommand()
    WorkStatus.Completed, WorkStatus.Idle -> threadWords.ranCommand()
}

private val GenericCommandTitles = setOf("Ran command", "Run command", "Command")

/** What a command's row says when the provider did not tell which command it was. */
fun commandlessCommandLabel(entry: WorkEntry, status: WorkStatus): String? {
    if (entry.itemType != "command_execution" || entry.command.toolText() != null) return null
    val title = entry.item.title.toolText()
    return if (title == null || normalizeCompactToolLabel(title) in GenericCommandTitles) genericCommandStatusLabel(status) else null
}

fun resolveWorkEntryToolPresentation(entry: WorkEntry, fallbackStatus: WorkStatus? = null): WorkToolPresentation? {
    val input = toolInputOf(entry)
    val definition = resolveT3McpToolDefinition(toolNameOf(entry), input) ?: return null
    val output = toolOutputOf(entry)
    val failed = t3ToolResultIndicatesFailure(output)
    val status = entry.toolLifecycleStatus ?: fallbackStatus
    val presentation = toolPresentation(definition, if (failed) WorkStatus.Failed else status, entry.toolData)
    if (failed || status != WorkStatus.Completed) return presentation
    val outcome = t3ToolOutcomeLabel(definition.summaryAction, T3ToolSummaryCall(input, output, "completed"))
    return if (outcome == null) presentation else presentation.copy(displayName = outcome)
}

private val ToolLifecycleItemTypes = setOf(
    "command_execution", "file_change", "mcp_tool_call", "dynamic_tool_call", "collab_agent_tool_call", "web_search", "image_view",
)

private fun isToolLike(entry: WorkEntry): Boolean =
    entry.tone != WorkTone.Info || entry.command.toolText() != null || entry.requestKind != null || entry.itemType in ToolLifecycleItemTypes

private const val FailureScanLength = 32_768

/** What has a detail that is a question or somebody's own words, and never the output of a tool. */
private val ProseTypes = setOf("reasoning", "file_search", "web_search", "approval_request", "subagent")

internal fun indicatesToolFailure(entry: WorkEntry, includeCommand: Boolean): Boolean {
    val status = entry.toolLifecycleStatus
    if (entry.tone == WorkTone.Error || status == WorkStatus.Failed || status == WorkStatus.Declined) return true
    // Scanning a thought is slow, and "that exit code 2 is expected" is no failure. Nor is a search for "ENOENT".
    if (!isToolLike(entry) || entry.itemType in ProseTypes) return false
    if (resolveT3McpToolDefinition(toolNameOf(entry)) != null && t3ToolResultIndicatesFailure(toolOutputOf(entry))) return true
    val item = entry.item
    if (item.type == "command_execution") {
        // The exit code outranks text in the output or the command itself.
        if (item.exitCode != null) return item.exitCode != 0
        if (item.outputIndicatesFailure) return true
        val output = item.output.str()
        if (!output.isNullOrEmpty() && toolOutputIndicatesFailure(output.take(FailureScanLength))) return true
    }
    val shown = if (includeCommand) listOf(entry.detail, entry.command).filterNot { it.isNullOrEmpty() }.joinToString("\n") else entry.detail
    return !shown.isNullOrEmpty() && toolOutputIndicatesFailure(shown)
}

fun workEntryIndicatesToolFailure(entry: WorkEntry): Boolean = entry.failure

/** Like [workEntryIndicatesToolFailure], without reading the command's own text. */
fun workEntryDisplayIndicatesToolFailure(entry: WorkEntry): Boolean = entry.displayFailure

fun isCommandCompletion(item: TurnItem?): Boolean =
    item?.type == "notification" && item.outcome == "completed" && item.source.obj()?.get("kind").str() == "command"

fun workEntryIsFoldableTrailingActivity(entry: WorkEntry): Boolean =
    entry.toolLifecycleStatus != WorkStatus.InProgress && !workEntryDisplayIndicatesToolFailure(entry)

private val HideableItemTypes = setOf("command_execution", "file_change", "file_search", "web_search", "dynamic_tool")

fun workEntryHiddenByToolCallVisibility(entry: WorkEntry, visibility: ToolCallVisibility): Boolean = when {
    visibility == ToolCallVisibility.showAll || entry.itemType !in HideableItemTypes -> false
    visibility != ToolCallVisibility.hideSuccessful -> true
    else -> entry.toolLifecycleStatus == WorkStatus.Completed && !workEntryDisplayIndicatesToolFailure(entry)
}

private val GrepWord = Regex("(?<![$WorkWord])grep$WorkWordEnd", RegexOption.IGNORE_CASE)

private fun isLocalCodeSearch(entry: WorkEntry): Boolean =
    entry.itemType == "file_search" ||
        (entry.itemType == "web_search" && GrepWord.containsMatchIn(normalizeCompactToolLabel(entry.toolTitle ?: entry.label)))

/** `create`, `edit` or null. */
fun workEntryFileAction(entry: WorkEntry): String? =
    if (entry.item.type != "file_change") null else fileChangeOperation(entry.item)?.takeIf { it == "create" || it == "edit" }

fun workEntryFileLabel(entry: WorkEntry, label: String? = entry.changedFiles?.firstOrNull()): String? {
    val create = (workEntryFileAction(entry) ?: return null) == "create"
    if (label.isNullOrEmpty()) return null
    return when (entry.toolLifecycleStatus) {
        WorkStatus.Declined -> threadWords.declinedStep(label)
        WorkStatus.Stopped -> threadWords.stoppedStep(label)
        WorkStatus.Failed -> if (create) threadWords.createFileFailed(label) else threadWords.editFileFailed(label)
        WorkStatus.InProgress -> if (create) threadWords.creatingFile(label) else threadWords.editingFile(label)
        WorkStatus.Completed -> if (create) threadWords.createdFile(label) else threadWords.editedFile(label)
        WorkStatus.Idle, null -> null
    }
}

fun toolGroupAction(entry: WorkEntry): ToolGroupAction = entry.action

private fun fallbackAction(entry: WorkEntry) = if (isToolLike(entry)) ToolGroupAction.Other else ToolGroupAction.Update

internal fun computeToolGroupAction(entry: WorkEntry): ToolGroupAction {
    if (entry.itemType == "thread_created") return ToolGroupAction.ThreadCreate
    val presentation = resolveWorkEntryToolPresentation(entry)
    presentation?.action?.let { return it }
    if (presentation?.icon == "browser") return ToolGroupAction.Browser
    if (presentation?.icon == "device") return ToolGroupAction.Device
    if (entry.requestKind == "file-read" || entry.viewedImagePath != null) return ToolGroupAction.Read
    if (entry.itemType == "approval_request" || entry.itemType == "user_input_request") return fallbackAction(entry)
    val item = entry.item
    if (item.type == "file_search" && !item.title.isNullOrEmpty() && !item.pattern.isNullOrEmpty()) {
        // Searches for names and for content share one wire type; only the title tells them apart.
        val glob = formatSearchToolLabel(JsonObject(mapOf("globPattern" to JsonPrimitive(item.pattern))), EnglishWords)
        if (glob != null && (item.title == glob || item.title.startsWith("$glob in "))) return ToolGroupAction.FileSearch
    }
    val data = entry.toolData.obj()
    val toolName = if (item.type == "dynamic_tool") item.toolName else data?.get("toolName").str() ?: entry.toolTitle
    val classified = classifyToolActivity(
        itemType = when (entry.itemType) {
            "command_execution", "file_change", "web_search" -> entry.itemType
            "dynamic_tool" -> "dynamic_tool_call"
            else -> null
        },
        title = entry.toolTitle ?: entry.label,
        data = if (toolName.isNullOrEmpty()) data else JsonObject(data.orEmpty() + ("toolName" to JsonPrimitive(toolName))),
    )
    return when {
        classified == "read" -> ToolGroupAction.Read
        classified == "file_change" || entry.itemType == "file_change" -> ToolGroupAction.Edit
        classified == "command" || entry.itemType == "command_execution" || !entry.command.isNullOrEmpty() -> ToolGroupAction.Command
        classified == "search" ->
            if (entry.itemType == "web_search" && !isLocalCodeSearch(entry)) ToolGroupAction.Search else ToolGroupAction.CodeSearch
        isLocalCodeSearch(entry) -> ToolGroupAction.CodeSearch
        !entry.changedFiles.isNullOrEmpty() -> ToolGroupAction.Edit
        else -> fallbackAction(entry)
    }
}

/** The picture a step opened. Null until the call has run, because the file may not exist before. */
fun workEntryViewedImagePath(entry: WorkEntry): String? =
    if (entry.toolLifecycleStatus == WorkStatus.Failed || entry.toolLifecycleStatus == WorkStatus.InProgress) null else viewedImagePathOf(entry)

private fun viewedImagePathOf(entry: WorkEntry): String? =
    viewedImagePreviewPath(entry.viewedImagePath)
        ?: if (toolGroupAction(entry) == ToolGroupAction.Read) viewedImagePreviewPath(entry.detail) else null

/** The distinct pictures the agent opened across a group, in viewing order. */
fun workEntriesViewedImages(entries: List<WorkEntry>): List<ViewedImage> {
    val pendingByPath = LinkedHashMap<String, Boolean>()
    for (entry in entries) {
        if (entry.toolLifecycleStatus == WorkStatus.Failed) continue
        val path = viewedImagePathOf(entry) ?: continue
        pendingByPath[path] = (pendingByPath[path] ?: true) && entry.toolLifecycleStatus == WorkStatus.InProgress
    }
    return pendingByPath.map { (path, pending) -> ViewedImage(path, pending) }
}

fun workEntriesViewedImagePaths(entries: List<WorkEntry>): List<String> =
    workEntriesViewedImages(entries).filterNot { it.pending }.map { it.path }

// Groups of steps

private fun entryFiles(action: ToolGroupAction, entry: WorkEntry): List<String> = when {
    action == ToolGroupAction.Edit -> entry.changedFiles.orEmpty()
    entry.item.type == "dynamic_tool" -> collectToolFilePaths(JsonObject(mapOf("input" to (entry.item.input ?: JsonNull))))
    else -> collectToolFilePaths(entry.toolData)
}

private fun actionCount(action: ToolGroupAction, entries: List<WorkEntry>): Int {
    if (action != ToolGroupAction.Edit && action != ToolGroupAction.Read) return entries.size
    val files = HashSet<String>()
    var withoutFiles = 0
    for (entry in entries) {
        val named = entryFiles(action, entry)
        if (named.isEmpty()) withoutFiles++ else files += named
    }
    return files.size + withoutFiles
}

private fun actionLabel(action: ToolGroupAction, count: Int): String = when (action) {
    ToolGroupAction.LinkPr -> threadWords.linkedPulls(count)
    ToolGroupAction.UnlinkPr -> threadWords.unlinkedPulls(count)
    ToolGroupAction.WatchPr -> threadWords.watchingPulls(count)
    ToolGroupAction.UnwatchPr -> threadWords.stoppedWatchingPulls(count)
    ToolGroupAction.ListPrs -> if (count == 1) threadWords.checkedLinkedPullsOnce() else threadWords.checkedLinkedPulls(count)
    ToolGroupAction.Read -> threadWords.readFiles(count)
    ToolGroupAction.Edit -> threadWords.changedFileCount(count)
    ToolGroupAction.Command -> threadWords.ranCommands(count)
    ToolGroupAction.ThreadCreate -> threadWords.createdThreads(count)
    ToolGroupAction.Device -> threadWords.usedDevice(count)
    ToolGroupAction.Browser -> threadWords.usedBrowser(count)
    ToolGroupAction.Search -> threadWords.searchedTheWebTimes(count)
    ToolGroupAction.FileSearch -> threadWords.searchedFiles()
    ToolGroupAction.CodeSearch -> threadWords.searchedCode(count)
    ToolGroupAction.Other -> threadWords.usedTools(count)
    ToolGroupAction.Update -> threadWords.receivedUpdates(count)
}

private fun summaryCall(entry: WorkEntry) = T3ToolSummaryCall(
    toolInputOf(entry),
    toolOutputOf(entry),
    when {
        entry.toolLifecycleStatus == WorkStatus.Failed || entry.toolLifecycleStatus == WorkStatus.Declined || entry.tone == WorkTone.Error -> "failed"
        entry.toolLifecycleStatus == WorkStatus.Completed -> "completed"
        else -> "unfinished"
    },
)

private val LeadingSummaryActions = setOf(
    "delegate", "task-cancel", "thread-create", "thread-send", "thread-interrupt", "workflow-stop", "background-wait",
    "schedule-create", "schedule-update", "schedule-delete", "schedule-run", "thread-configure", "thread-fork", "thread-merge",
    "thread-organize", "thread-update", "queue-edit", "queue-cancel", "queue-reorder", "queue-steer", "question-respond",
    "worktree-handoff", "project-create", "project-update", "project-delete", "project-clone", "environment-update", "theme-set",
    "widget-set", "widget-delete", "mcp-server-update", "mcp-server-remove", "attachment-prepare", "attachment-discard", "attachment-send",
)

private fun priority(action: ToolGroupAction, summaryAction: String?): Int = when {
    summaryAction != null -> if (summaryAction in LeadingSummaryActions) 0 else if (summaryAction == "tool-search") 2 else 1
    action == ToolGroupAction.Command || action == ToolGroupAction.Edit || action == ToolGroupAction.ThreadCreate -> 0
    action == ToolGroupAction.Other || action == ToolGroupAction.Update -> 2
    else -> 1
}

/** Approvals and completion notices report on other steps, so counting them inflates the total. */
private fun summarizedSteps(entries: List<WorkEntry>): List<WorkEntry> =
    entries.filter { it.itemType != "approval_request" && it.itemType != "notification" }.ifEmpty { entries }

data class ToolGroupSummary(val summary: String, val hasFailure: Boolean)

private class SummaryGroup(val action: ToolGroupAction, val summaryAction: String?) {
    val entries = ArrayList<WorkEntry>()
    var label = ""
    var failed = false
    val priority: Int get() = priority(action, summaryAction)
}

/** One line for a group of steps, such as "Read 2 files, ran 1 command, and performed 3 other actions". */
fun summarizeToolGroup(entries: List<WorkEntry>): ToolGroupSummary {
    val toolEntries = entries.filter { it.itemType != "reasoning" }
    if (entries.isNotEmpty() && toolEntries.isEmpty()) {
        return ToolGroupSummary(if (entries.size == 1) threadWords.thought() else threadWords.thoughtTimes(entries.size), false)
    }
    val steps = summarizedSteps(toolEntries)
    // The server's own actions and the general ones share some names, and then count together.
    val groups = LinkedHashMap<String, SummaryGroup>()
    val sources = LinkedHashMap<String, JsonObject>()
    var sourced = 0
    for (entry in steps) {
        val summaryAction = resolveT3McpSummaryAction(toolNameOf(entry), toolInputOf(entry))
        if (entry.toolSource != null && summaryAction == null) {
            sources[entry.toolSource["key"].str().orEmpty()] = entry.toolSource
            sourced++
            continue
        }
        val action = toolGroupAction(entry)
        groups.getOrPut(summaryAction ?: actionKey(action)) { SummaryGroup(action, summaryAction) }.entries += entry
    }
    for (group in groups.values) {
        if (group.summaryAction != null) {
            val summary = summarizeT3ToolCalls(group.summaryAction, group.entries.map(::summaryCall))
            group.label = summary.label
            group.failed = summary.failedCount > 0
        } else {
            group.label = actionLabel(group.action, actionCount(group.action, group.entries))
            group.failed = group.entries.any(::workEntryDisplayIndicatesToolFailure)
        }
    }
    val chosen = groups.values.sortedBy { it.priority }.take(2)
    val selected = groups.values.filter { it in chosen }
    val labels = selected.mapTo(ArrayList()) { it.label }
    if (sources.isNotEmpty()) {
        val names = sources.values.mapTo(LinkedHashSet()) { it["name"].str().orEmpty() }.toList()
        val joined = formatConjunctionList(names)
        val integrations = sources.values.all { it["kind"].str() == "integration" }
        labels.add(0, if (!integrations) threadWords.usedNamed(joined) else if (names.size == 1) threadWords.usedIntegration(joined) else threadWords.usedIntegrations(joined))
    }
    val remaining = steps.size - sourced - selected.sumOf { it.entries.size }
    if (remaining > 0) labels += threadWords.otherActions(remaining)
    return ToolGroupSummary(threadWords.steps(labels), groups.values.any { it.failed })
}

private fun actionKey(action: ToolGroupAction): String = when (action) {
    ToolGroupAction.LinkPr -> "link-pr"
    ToolGroupAction.UnlinkPr -> "unlink-pr"
    ToolGroupAction.ListPrs -> "list-prs"
    ToolGroupAction.WatchPr -> "watch-pr"
    ToolGroupAction.UnwatchPr -> "unwatch-pr"
    ToolGroupAction.ThreadCreate -> "thread-create"
    ToolGroupAction.FileSearch -> "file-search"
    ToolGroupAction.CodeSearch -> "code-search"
    else -> action.name.lowercase()
}

/** What the steps of a group have in common, for its icon. */
sealed interface ToolGroupSummaryKind {
    /** Every step did the same thing. */
    data class Action(val action: ToolGroupAction) : ToolGroupSummaryKind
    data object PullRequest : ToolGroupSummaryKind
    data object DynamicTool : ToolGroupSummaryKind
    data object Reasoning : ToolGroupSummaryKind
    data object AgentTool : ToolGroupSummaryKind
    data object ToneTool : ToolGroupSummaryKind
    data object Mixed : ToolGroupSummaryKind
}

fun toolGroupSummaryKind(entries: List<WorkEntry>): ToolGroupSummaryKind {
    val toolEntries = entries.filter { it.itemType != "reasoning" }
    if (entries.isNotEmpty() && toolEntries.isEmpty()) return ToolGroupSummaryKind.Reasoning
    val steps = summarizedSteps(toolEntries)
    if (steps.isNotEmpty() && steps.all { resolveWorkEntryToolPresentation(it)?.icon == "pull-request" }) return ToolGroupSummaryKind.PullRequest
    val action = steps.mapTo(HashSet(), ::toolGroupAction).singleOrNull() ?: return ToolGroupSummaryKind.Mixed
    if (action != ToolGroupAction.Other) return ToolGroupSummaryKind.Action(action)
    return steps.mapTo(HashSet()) { entry ->
        when {
            entry.itemType == "dynamic_tool" -> ToolGroupSummaryKind.DynamicTool
            entry.itemType == "subagent" || entry.tone == WorkTone.Thinking -> ToolGroupSummaryKind.AgentTool
            entry.tone == WorkTone.Tool -> ToolGroupSummaryKind.ToneTool
            else -> ToolGroupSummaryKind.Action(ToolGroupAction.Other)
        }
    }.singleOrNull() ?: ToolGroupSummaryKind.Mixed
}
