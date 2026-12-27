package dev.mako.vita.protocol

private const val WatchPrefix = "pull-request-watch:"

val BackgroundTask.isPullRequestWatch: Boolean get() = taskId.startsWith(WatchPrefix)

private val PullRequestLink.watchId: String get() = "$WatchPrefix${host.orEmpty().lowercase()}/${repository.lowercase()}#$number"

private fun rank(kind: String): Int = when (kind) {
    "subagent" -> 0
    "command" -> 1
    "monitor" -> 2
    else -> 3
}

private fun noun(kind: String): String = when (kind) {
    "subagent" -> threadWords.workAgent()
    "command" -> threadWords.workCommand()
    "monitor" -> threadWords.workMonitor()
    else -> threadWords.workTask()
}

private fun counted(kind: Int, count: Int): String = when (kind) {
    0 -> threadWords.workAgents(count)
    1 -> threadWords.workCommands(count)
    2 -> threadWords.workMonitors(count)
    else -> threadWords.workTasks(count)
}

private fun waitingOn(kind: String): String = when (kind) {
    "subagent" -> threadWords.waitingOnAgent()
    "command" -> threadWords.waitingOnCommand()
    "monitor" -> threadWords.waitingOnMonitor()
    else -> threadWords.waitingOnTask()
}

private fun runningA(kind: String): String = when (kind) {
    "subagent" -> threadWords.runningAgent()
    "command" -> threadWords.runningOneCommand()
    "monitor" -> threadWords.runningMonitor()
    else -> threadWords.runningTask()
}

/** What a piece of background work calls itself, or the word for its kind. */
val BackgroundTask.label: String get() = ownLabel ?: noun(kind)

private val BackgroundTask.ownLabel: String?
    get() {
        val text = description.toolText()
        val shown = when {
            text == null -> null
            kind == "subagent" -> formatSubagentDisplayTitle(text).toolText()
            kind == "command" || kind == "monitor" -> commandDisplayText(text)
            else -> plainLine(text)
        }
        return shown?.ifEmpty { null }
    }

/** Work the user has to do something for comes first, then agents, commands and the rest. */
fun sortedBackgroundWork(tasks: List<BackgroundTask>): List<BackgroundTask> =
    tasks.sortedWith(compareByDescending<BackgroundTask> { it.needsUserAction }.thenBy { rank(it.kind) })

/** One line for everything in [tasks]: "Running · npm run dev", "Waiting on 2 subagents and 1 command". */
fun backgroundWorkTitle(tasks: List<BackgroundTask>): String? {
    val items = sortedBackgroundWork(tasks)
    if (items.isEmpty()) return null
    if (items.any { it.needsUserAction }) return threadWords.waitingOnYou(formatConjunctionList(items.filter { it.needsUserAction }.map { it.label }))
    val waiting = items.any { it.awaited || it.kind == "subagent" || it.kind == "background_task" }
    items.singleOrNull()?.let { only ->
        val name = only.ownLabel ?: return if (waiting) waitingOn(only.kind) else runningA(only.kind)
        return if (waiting) threadWords.waitingNamed(name) else threadWords.runningNamed(name)
    }
    val groups = formatConjunctionList(items.groupBy { rank(it.kind) }.map { (kind, all) -> counted(kind, all.size) })
    return if (waiting) threadWords.waitingOnList(groups) else threadWords.runningList(groups)
}

/** A piece of background work with the entry of the conversation that started it. */
data class BackgroundEntry(val task: BackgroundTask, val item: TurnItem?) {
    val childThreadId: String? get() = task.childThreadId ?: item?.takeIf { it.type == "subagent" }?.childThreadId
}

fun backgroundEntries(tasks: List<BackgroundTask>, items: List<TurnItem>): List<BackgroundEntry> =
    sortedBackgroundWork(tasks.filterNot { it.isPullRequestWatch }).map { task ->
        val native = task.nativeItemId ?: task.taskId
        BackgroundEntry(
            task,
            items.lastOrNull { item ->
                if (task.itemId != null) item.id == task.itemId
                else item.id == native || (item.type == "subagent" && item.subagentId == task.taskId) ||
                    // A terminal an agent keeps open goes by its own name with a prefix.
                    item.nativeItemRef?.get("nativeId").str().let { it == native || it?.endsWith(":$native") == true }
            },
        )
    }

data class PullWatch(val task: BackgroundTask, val link: PullRequestLink?)

/** Watched pull requests, the ones that need their author first. */
fun pullWatches(tasks: List<BackgroundTask>, links: List<PullRequestLink>): List<PullWatch> {
    val byId = links.associateBy { it.watchId }
    return tasks.filter { it.isPullRequestWatch }.map { PullWatch(it, byId[it.taskId]) }.sortedBy { watch -> watch.link?.snapshot?.let(::authorPriority) ?: Int.MAX_VALUE }
}

private fun authorPriority(pull: PullRequestSnapshot): Int = when {
    pull.state != "open" -> 6
    pull.mergeability == "conflicting" -> 0
    pull.reviewDecision == "changes-requested" -> 1
    pull.checksState == "failing" -> 2
    pull.isDraft -> 3
    pull.checksState == "passing" && pull.reviewDecision == "approved" -> 5
    else -> 4
}

data class PullFact(val text: String, val bad: Boolean = false)

/** Where a pull request stands, most pressing first: conflicts, checks, review. */
fun pullFacts(pull: PullRequestSnapshot): List<PullFact> {
    val state = when (pull.state) {
        "open" -> if (pull.isDraft) threadWords.pullDraft() else threadWords.pullOpen()
        "closed" -> threadWords.pullClosed()
        "merged" -> threadWords.pullMerged()
        else -> pull.state.replaceFirstChar { it.uppercase() }
    }
    if (pull.state != "open") return listOf(PullFact(state))
    return listOfNotNull(
        PullFact(state),
        if (pull.mergeability == "conflicting" && !pull.isDraft) PullFact(if (pull.baseBranch.isEmpty()) threadWords.pullHasConflicts() else threadWords.pullConflictsWith(pull.baseBranch), bad = true) else null,
        when (pull.checksState) {
            "passing" -> PullFact(threadWords.checksPassing())
            "failing" -> PullFact(threadWords.checksFailing(), bad = true)
            "pending" -> PullFact(threadWords.checksRunning())
            else -> null
        },
        when (pull.reviewDecision) {
            "changes-requested" -> PullFact(threadWords.changesRequested(), bad = true)
            "approved" -> PullFact(threadWords.approved())
            "review-required" -> PullFact(threadWords.reviewRequired())
            else -> null
        },
    )
}
