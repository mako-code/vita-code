package dev.mako.vita.protocol

/**
 * Turns the feed into what the screen shows: finished turns behind one line, steps behind another,
 * and one row that says what is happening now. Port of the official clients' rules.
 *
 * @param since when the work going on now began, or null while the agent rests.
 * @param runless the work belongs to no run, as in an agent's own thread.
 */
fun presentThreadFeed(
    whole: List<FeedEntry>,
    latest: FeedRun?,
    since: Long?,
    runless: Boolean,
    display: FeedDisplay,
    cache: FeedCache = FeedCache(),
): List<FeedEntry> {
    val unreadFrom = whole.indexOfLast { !(it is FeedEntry.Message && it.waitsToSteer) } + 1
    val unread = whole.subList(unreadFrom, whole.size)
    val feed = whole.subList(0, unreadFrom)
    val visibility = display.visibility
    val zen = visibility == ToolCallVisibility.zen
    val working = since != null && latest?.status != "preparing"
    val active = latest?.takeIf { it.unsettled }?.runId
    val answering = working && latest?.turnEnded != true
    val failedRuns = failedRuns(feed, latest)
    val groups = turnGroups(feed, latest)
    val kept = retainedReplies(groups)
    val zenAnswers = if (zen) zenAnswers(feed, answering, active.takeIf { answering }, kept) else null

    val trailing = HashSet<String>()
    for ((key, group) in groups.byKey) {
        if (key == active || (working && runless && key == groups.runlessKey) || group.streaming) continue
        val last = group.entries.indexOfLast(::isTerminalReply)
        if (last < 0) continue
        for (entry in group.entries.subList(last + 1, group.entries.size)) if (entry is FeedEntry.Group && !entry.isAgents) trailing += entry.id
    }
    val retained = feed.mapNotNull { entry ->
        when {
            entry is FeedEntry.Group && visibility != ToolCallVisibility.showAll && !(display.hasAgents && entry.isAgents) -> entry.shownFor(visibility)
            zenAnswers != null && entry is FeedEntry.Message && !entry.fromUser && entry.id != display.revealed && entry.id !in zenAnswers -> null
            else -> entry
        }
    }
    val source = ArrayList<FeedEntry>(retained.size)
    retained.forEachIndexed { index, entry ->
        val settled = if (entry is FeedEntry.Group) entry.settledThoughts(index == retained.lastIndex) else entry
        if (settled is FeedEntry.Group && settled.id in trailing) source += settled.splitTrailing() else source += settled
    }

    // A bare `/compact` is the compaction itself, so its divider stands in for the message.
    val compactRuns = feed.mapNotNullTo(HashSet()) { entry -> (entry as? FeedEntry.Message)?.takeIf { it.asksToCompact }?.runId }
    val compacted = feed.mapNotNullTo(HashSet()) { entry -> (entry as? FeedEntry.Group)?.takeIf { it.isCompaction }?.runId }
    val sourceGroups = if (source.size == feed.size && visibility == ToolCallVisibility.showAll && trailing.isEmpty()) groups else turnGroups(source, latest)
    val folds = if (zen) emptyMap() else turnFolds(source, sourceGroups, latest, working && runless, kept + finalAnswers(source), display.hasAgents)
    val collapsed = folds.values.filter { it.key !in display.openRuns }.flatMapTo(HashSet()) { it.hidden }

    val runlessPrompt = if (active == null && runless) source.lastOrNull { it is FeedEntry.Message && it.fromUser && it.runId == null } as? FeedEntry.Message else null
    val liveRun = active ?: runlessPrompt?.let(::runlessKeyOf)
    var live = if (zen || !working || liveRun == null || liveRun in compactRuns) null else {
        FeedEntry.Fold("run-fold:$liveRun", since, liveRun, null, threadWords.working(), expanded = false, workingSince = since)
    }
    val agents = if (display.hasAgents) agentRows(groups, folds, live, zen, display) else AgentRows(emptyMap(), emptyMap())
    val liveAgents = live?.let { agents.byFold[it.runId] }
    if (live != null && liveAgents != null) live = live.copy(expanded = live.runId in display.openRuns, agents = liveAgents.count)

    val out = ArrayList<FeedEntry>(source.size + 8)
    val next = HashMap<String, FeedCache.PresentedGroup>()
    val tail = source.lastOrNull()
    var placed = false
    // Earlier turns can hold this run's own rows, so its line waits for its prompt.
    var ready = live != null && active != null && source.none { it is FeedEntry.Message && it.fromUser && it.runId == active }
    for (entry in source) {
        val runId = entry.runId
        val prompt = entry is FeedEntry.Message && entry.fromUser
        if (live != null && !placed && runId == active) {
            if (prompt) {
                ready = active != null || entry === runlessPrompt
            } else if (ready && (!staysOutOfFold(entry) || (liveAgents != null && entry is FeedEntry.Group && entry.isAgents)) && !(entry is FeedEntry.Group && entry.isCompaction)) {
                out += live
                placed = true
            }
        }
        val fold = folds[entry.id]
        if (fold != null) {
            val open = fold.key in display.openRuns
            out += FeedEntry.Fold(
                "run-fold:${fold.key}", fold.createdAt, fold.key, if (open) entry.endOrdinal else fold.endOrdinal, fold.label, open,
                agents = agents.byFold[fold.key]?.count, deferred = fold.deferred, tookMs = fold.tookMs,
            )
        }
        if (entry is FeedEntry.Message && runId != null && runId in compacted && entry.asksToCompact) continue
        if (entry is FeedEntry.Group && runId != null && runId in compacted && entry.isCompactionAnswer()) continue
        val agentFold = agents.foldOf[entry.id]
        if (agentFold != null && entry is FeedEntry.Group) {
            val rows = agents.byFold.getValue(agentFold)
            val shown = entry.activities.filter { it in rows.visible }
            if (shown.isNotEmpty()) out += entry.copy(activities = shown, agentToggle = rows.toggle?.takeIf { shown.last() === rows.last })
            continue
        }
        if (live?.agents != null && !live.expanded && fold == null && entry is FeedEntry.Group && entry.first.row.workAnchorId == null && runId == active &&
            !staysOutOfFold(entry) && entry.activities.all {
                it.status != FeedStatus.Failure && (it.entry.itemType == "reasoning" || workEntryHiddenByToolCallVisibility(it.entry, ToolCallVisibility.hideAll))
            }
        ) {
            continue
        }
        if (entry.id in collapsed) continue
        if (entry !is FeedEntry.Group) {
            out += entry
            continue
        }
        // Rows kept only to anchor a fold have done their part.
        val shown = if (visibility == ToolCallVisibility.showAll || zen) entry else {
            val left = entry.activities.filterNot { workEntryHiddenByToolCallVisibility(it.entry, visibility) }
            if (left.isEmpty()) continue
            if (left.size == entry.activities.size) entry else entry.copy(activities = left)
        }
        val atTail = working && (active != null || runless) && entry === tail && runId == active
        present(out, shown, display, active, working, atTail, runId != null && runId != active && runId in failedRuns, cache.rows, next)
    }

    // Removed or folded groups can hold entire tool results. Only keep work still on the page.
    cache.rows = next
    val lastContent = out.lastOrNull()
    if (live != null && !placed) out += live
    val streaming = (out.lastOrNull() as? FeedEntry.Message)?.let { !it.fromUser && it.streaming } == true
    val compacting = out.any { it is FeedEntry.Group && it.runId == active && it.single?.item?.isCompactionActive() == true }
    if (answering && !streaming && (active == null || active !in compactRuns) && !compacting && out.none { it.id == LiveActivityRowId }) {
        val waiting = if (active == null) 0 else agentsAtTail(feed, active, display)
        val starting = latest?.starting
        // A row for each of them already says that they are at work.
        val told = waiting > 0 && lastContent is FeedEntry.Group && lastContent.runId == active && lastContent.activities.count { isLiveSubagentTurnItem(it.item) } == waiting
        if (!told || starting != null) {
            out += FeedEntry.Thinking(
                LiveActivityRowId, since, active,
                label = if (waiting > 0) waitingOnSubagentsLabel(waiting) else if (zen) answerPreview(feed) else null,
                waitsOnAgents = waiting > 0, starting = starting, startingDriver = latest?.startingDriver, waitsForUser = display.waitsForUser,
            )
        }
    }
    if (display.hasAgents && out.none { it is FeedEntry.Fold && it.agents != null }) {
        out += FeedEntry.Fold("thread-agents", out.lastOrNull()?.createdAt ?: latest?.startedAt ?: 0, "runless:agents", null, threadWords.agents(), expanded = false, agentsOnly = true)
    }
    out += unread
    for (index in 0 until out.lastIndex) if (out[index].isWork && out[index + 1].isWork) out[index] = out[index].continued()
    return out
}

private val FeedEntry.isWork: Boolean
    get() = this is FeedEntry.Toggle || this is FeedEntry.Thinking || this is FeedEntry.Group && !isCompaction && !isHandoff &&
        activities.all { !it.prominent && it.item.type != "notification" && it.item.type != "subagent" }

private fun FeedEntry.continued(): FeedEntry = when (this) {
    is FeedEntry.Toggle -> copy(continues = true)
    is FeedEntry.Thinking -> copy(continues = true)
    is FeedEntry.Group -> copy(continues = true)
    else -> this
}

/** Runs that ended in an error, for the marks on their last rows. */
fun failedRuns(feed: List<FeedEntry>, latest: FeedRun?): Set<String> {
    val failed = HashSet<String>()
    if (latest?.status == "failed") failed += latest.runId
    for (entry in feed) if (entry is FeedEntry.Group) for (step in entry.activities) {
        val item = step.item
        if (item.type == "error" && item.status == "failed" && item.parentItemId == null) item.runId?.let { failed += it }
    }
    return failed
}

private fun zenKeeps(step: FeedActivity): Boolean = step.prominent || step.entry.questionAnswer != null || when (step.item.type) {
    "compaction", "handoff", "notification" -> true
    "error" -> step.item.status != "completed"
    else -> false
}

private fun FeedEntry.Group.shownFor(visibility: ToolCallVisibility): FeedEntry.Group? {
    val left = activities.filter {
        if (visibility == ToolCallVisibility.zen) zenKeeps(it)
        // A row that stands for a whole turn stays, or its fold could not be reached.
        else !workEntryHiddenByToolCallVisibility(it.entry, visibility) || it.item.deferredWork?.deferredTurn == true
    }
    return if (left.isEmpty()) null else if (left.size == activities.size) this else copy(activities = left)
}

/** Only the newest thought can still be going on, whatever the provider forgot to finish. */
private fun FeedEntry.Group.settledThoughts(tail: Boolean): FeedEntry.Group {
    fun over(index: Int, step: FeedActivity) = step.entry.itemType == "reasoning" && step.lifecycle == WorkStatus.InProgress && (!tail || index < activities.lastIndex)
    if (activities.withIndex().none { (index, step) -> over(index, step) }) return this
    return copy(activities = activities.mapIndexed { index, step ->
        if (over(index, step)) step.with(lifecycle = WorkStatus.Completed, status = FeedStatus.Success, entry = step.entry.copy(toolLifecycleStatus = WorkStatus.Completed)) else step
    })
}

/** After the answer, what went wrong stays in view and the rest folds. */
private fun FeedEntry.Group.splitTrailing(): List<FeedEntry.Group> {
    val parts = ArrayList<ArrayList<FeedActivity>>()
    for (step in activities) {
        val last = parts.lastOrNull()
        if (last != null && workEntryIsFoldableTrailingActivity(last[0].entry) && workEntryIsFoldableTrailingActivity(step.entry)) last += step else parts += arrayListOf(step)
    }
    return if (parts.size == 1) listOf(this) else parts.map { copy(id = it[0].id, createdAt = it[0].createdAt, activities = it) }
}

private fun FeedEntry.Group.isCompactionAnswer() = activities.all { step -> step.entry.questionAnswer?.let(::claudeResumeCompactionAge) != null }

private class AgentGroup(val count: FeedEntry.AgentCount, val visible: Set<FeedActivity>, val toggle: FeedEntry.AgentToggle?, val last: FeedActivity?)
private class AgentRows(val byFold: Map<String, AgentGroup>, val foldOf: Map<String, String>)

private fun agentRows(groups: TurnGroups, folds: Map<String, TurnFold>, live: FeedEntry.Fold?, zen: Boolean, display: FeedDisplay): AgentRows {
    val known = folds.values.mapTo(HashSet()) { it.key }
    live?.let { known += it.runId }
    val byFold = LinkedHashMap<String, ArrayList<FeedActivity>>()
    val foldOf = HashMap<String, String>()
    for ((key, group) in groups.byKey) {
        var fold: TurnFold? = null
        for (entry in group.entries) {
            fold = folds[entry.id] ?: fold
            if (entry !is FeedEntry.Group || !entry.isAgents) continue
            val id = if (fold != null && entry.id in fold.hidden) fold.key else key
            foldOf[entry.id] = id
            byFold.getOrPut(id) { ArrayList() } += entry.activities
        }
    }
    return AgentRows(byFold.mapValues { (id, steps) -> agentGroup(id, steps, !zen && (id !in known || id in display.openRuns), display) }, foldOf)
}

/** Closed, only agents with a problem or a question show. Open, two of the others do, and the rest on request. */
private fun agentGroup(fold: String, steps: List<FeedActivity>, open: Boolean, display: FeedDisplay): AgentGroup {
    val visible = HashSet<FeedActivity>()
    val running = ArrayList<FeedActivity>()
    val settled = ArrayList<FeedActivity>()
    for (step in steps) {
        val item = step.item
        val child = (item.remoteChild?.threadId ?: item.childThreadId)?.let { FeedChild(item.remoteChild?.environmentId ?: display.environmentId.orEmpty(), it) }
        if (item.status == "failed" || item.status == "waiting" || child in display.waitingChildren) visible += step
        else if (open) (if (isLiveSubagentTurnItem(item)) running else settled) += step
    }
    val routine = running + settled
    val groupId = "agents:$fold"
    val all = groupId in display.openGroups
    visible += if (all) routine else routine.take(2)
    fun count(rows: List<FeedActivity>) = countSubagentTurnItems(rows.map { it.item }, display.workflowCounts)
    val toggle = if (routine.size > 2) {
        val more = count(routine.subList(2, routine.size)).total
        FeedEntry.AgentToggle(groupId, more, all, subagentGroupSummary(steps.map { it.item.status }).label)
    } else null
    return AgentGroup(count(steps), visible, toggle, if (toggle == null) null else steps.lastOrNull { it in visible })
}

/** Agents the run waits for. Reads the feed before settings hide anything, since hidden newer work still counts. */
private fun agentsAtTail(feed: List<FeedEntry>, runId: String, display: FeedDisplay): Int {
    val items = ArrayList<TurnItem>()
    for (entry in feed.asReversed()) {
        if (entry is FeedEntry.Message && !entry.fromUser && !entry.streaming && entry.runId == runId) continue
        if (entry !is FeedEntry.Group || entry.runId != runId || !entry.isAgents) break
        entry.activities.mapTo(items) { it.item }
    }
    return countSubagentTurnItems(items, display.workflowCounts).active
}

/** Whether a new answer starts here: at a message, or when something that finished woke the agent. */
private fun startsResponse(feed: List<FeedEntry>, index: Int): Boolean {
    val entry = feed[index]
    if (entry is FeedEntry.Message) return entry.startsTurn
    if (entry !is FeedEntry.Group) return false
    return entry.activities.withIndex().any { (at, step) ->
        step.item.type == "notification" && (!isCommandCompletion(step.item) || (at == 0 && feed.getOrNull(index - 1)?.runId.let { index == 0 || it != entry.runId }))
    }
}

private fun zenAnswers(feed: List<FeedEntry>, answering: Boolean, answeringRun: String?, kept: Set<String>): Set<String> {
    val replies = ArrayList<Pair<FeedEntry.Message, Int>>()
    val last = HashMap<String, String>()
    val keep = HashSet(finalAnswers(feed))
    var prompts = 0
    var awaiting = false
    var candidate: String? = null
    var from = if (answering) 0 else feed.size
    feed.forEachIndexed { index, entry ->
        if (entry is FeedEntry.Group && entry.activities.all { it.entry.itemType == "reasoning" }) return@forEachIndexed
        val reply = (entry as? FeedEntry.Message)?.takeIf { !it.fromUser }
        candidate?.let { if (reply != null) keep += it }
        candidate = null
        if (answering && startsResponse(feed, index)) from = index + 1
        if (entry is FeedEntry.Message && entry.fromUser) {
            prompts++
            awaiting = entry.steers
        } else if (reply != null) {
            replies += reply to index
            if (reply.item?.delivery != "async") {
                last[reply.runId ?: "runless:$prompts"] = reply.id
                if (awaiting) {
                    candidate = reply.id
                    awaiting = false
                }
            }
        }
    }
    val terminal = last.values.toHashSet()
    return replies.filter { (message, index) ->
        message.id in keep || ((message.id in terminal || message.id in kept) && index < from && (answeringRun == null || message.runId != answeringRun))
    }.mapTo(HashSet()) { it.first.id }
}

/** The newest line of thought or answer, for the one row that Zen shows meanwhile. */
private fun answerPreview(feed: List<FeedEntry>): String? {
    for (index in feed.indices.reversed()) {
        if (startsResponse(feed, index)) return null
        val entry = feed[index]
        val texts = when {
            entry is FeedEntry.Message && !entry.fromUser -> listOf(entry.text)
            entry is FeedEntry.Group -> entry.activities.asReversed().filter { it.entry.itemType == "reasoning" }.map { it.entry.detail.orEmpty() }
            else -> continue
        }
        texts.firstNotNullOfOrNull { thoughtPreview(it).ifEmpty { null } }?.let { return it }
    }
    return null
}

/** Whether a request with a card of its own is still open. */
internal val TurnItem.waitsForAnswer: Boolean
    get() = when (type) {
        "secret_request" -> secretStatus
        "link_request" -> linkStatus
        "handoff_request" -> handoffStatus
        "feedback_request" -> feedbackStatus
        else -> null
    } == "pending"

private data class PresentKey(
    val activities: List<FeedActivity>, val working: Boolean, val tail: Boolean, val failed: Boolean, val active: String?, val open: Boolean, val waits: Boolean,
    val read: List<String>,
)

private fun present(
    out: ArrayList<FeedEntry>, entry: FeedEntry.Group, display: FeedDisplay, active: String?, working: Boolean, tail: Boolean, failed: Boolean,
    previous: Map<String, FeedCache.PresentedGroup>, next: MutableMap<String, FeedCache.PresentedGroup>,
) {
    if (entry.isCompaction) {
        val before = out.lastOrNull()
        if (before is FeedEntry.Group && before.isCompaction && before.runId == entry.runId && before.first.item.status != "failed") out[out.lastIndex] = entry else out += entry
        return
    }
    val single = entry.single
    // What waits for the user has its card at the message box, below everything that is said meanwhile.
    if (single != null && single.row.visibility == "local" && single.item.waitsForAnswer) return
    if (entry.isHandoff || entry.isAgents || entry.activities.any { it.entry.questionAnswer != null } ||
        (single != null && (single.prominent || single.item.type == "notification"))
    ) {
        out += entry
        return
    }
    val shown = entry.activities.filter { step ->
        val type = step.item.type
        if (type == "approval_request" || type == "user_input_request") {
            // Open requests have their card above the composer.
            step.lifecycle != WorkStatus.InProgress
        } else {
            (step.isSettledOrPlain && !turnItemIsWorkspacePreparation(step.item)) || (step.lifecycle == WorkStatus.InProgress && (failed || (working && step.runId == active)))
        }
    }
    if (shown.isEmpty()) return
    // By the entry and not by the first step that shows: a setting can hide that one once it is done, and the group would close.
    val groupId = "work-group:${entry.id}"
    val key = PresentKey(
        shown, working && entry.runId == active, tail, failed, active.takeIf { it == entry.runId }, groupId in display.openGroups, display.waitsForUser && tail,
        if (display.openSteps.isEmpty()) emptyList() else shown.mapNotNull { step -> step.id.takeIf { it in display.openSteps } },
    )
    val group = previous[groupId]?.takeIf { it.key == key }
        ?: FeedCache.PresentedGroup(key, toolRows(entry, shown, groupId, display, active, working, tail))
    next[groupId] = group
    out += group.rows
}

private val FeedActivity.isSettledOrPlain: Boolean
    get() = prominent || lifecycle == WorkStatus.Stopped || lifecycle == WorkStatus.Declined || lifecycle == WorkStatus.Idle || !(toolLike && status == FeedStatus.Neutral)

private val Lookups = setOf(ToolGroupAction.Read, ToolGroupAction.FileSearch, ToolGroupAction.CodeSearch)

/**
 * The step to name as the one that goes on: the newest. Agents mark all calls they send together as running. Looking
 * something up is over at once, so one that seems to run beside another call only waits for it.
 */
private fun runningStep(steps: List<FeedActivity>, runs: (FeedActivity) -> Boolean): FeedActivity? {
    val newest = steps.lastOrNull(runs) ?: return null
    if (toolGroupAction(newest.entry) !in Lookups) return newest
    return steps.lastOrNull { runs(it) && toolGroupAction(it.entry).let { action -> action !in Lookups && action != ToolGroupAction.Update } } ?: newest
}

private fun toolRows(
    group: FeedEntry.Group, all: List<FeedActivity>, groupId: String, display: FeedDisplay, active: String?, working: Boolean, tail: Boolean,
): List<FeedEntry> {
    fun runs(step: FeedActivity) = working && step.lifecycle == WorkStatus.InProgress && step.runId == active
    val running = runningStep(all, ::runs)
    val live = tail || running != null
    // Work that is over shows as one line, but not over a step that is being read.
    val open = groupId in display.openGroups || (!live && all.any { it.id in display.openSteps })
    // A lookup that waits behind the running step has not begun, so it gets its line once it does.
    val at = if (open || running == null) all.size else all.indexOf(running)
    val steps = if (at >= all.lastIndex) all else all.filterIndexed { index, step -> index <= at || !runs(step) || toolGroupAction(step.entry) !in Lookups }
    val waits = display.waitsForUser && tail
    val latest = running ?: steps.lastOrNull { it.item.type != "notification" } ?: steps.last()
    val shimmer = tail && !waits && (running != null || latest.status == FeedStatus.Success)
    val single = steps.singleOrNull()
    var thought: String? = null
    if (live && !open) {
        thought = steps.asReversed().firstNotNullOfOrNull { step -> if (step.entry.itemType == "reasoning") thoughtPreview(step.entry.detail.orEmpty()).ifEmpty { null } else null }
    }
    val summary = when {
        waits -> threadWords.waitingForYou()
        live && (open || thought != null) && latest.entry.itemType == "reasoning" -> if (latest.lifecycle == WorkStatus.InProgress) threadWords.thinking() else threadWords.thought()
        live -> goingLabel(latest, display.windowsHost)
        single != null && single.toolLike && (toolGroupAction(single.entry) != ToolGroupAction.Edit || workEntryFileAction(single.entry) != null) -> loneCallLabel(single, open)
        single != null && !single.toolLike -> single.entry.label
        else -> summarizeToolGroup(steps.map { it.entry }).summary
    }
    val id = if (shimmer || waits) LiveActivityRowId else "${if (live) "work-live" else "work-toggle"}:$groupId"
    val images = workEntriesViewedImages(steps.map { it.entry })
    val rows = ArrayList<FeedEntry>()
    if (single != null && single.entry.itemType != "reasoning") {
        rows += FeedEntry.Group(id, single.createdAt, single.runId, listOf(single.with(live = shimmer, standIn = FeedActivity.StandIn(groupId, summary, waits))), continues = true)
    } else {
        val sourced = steps.firstOrNull { it.entry.toolSource != null }?.entry
        val sourceKey = sourced?.toolSource?.get("key").str()
        val lastTool = steps.lastOrNull { it.toolLike }
        rows += FeedEntry.Toggle(
            id, steps.first().createdAt, group.runId, steps.last().item.ordinal, groupId, steps.size, open, summary,
            kind = toolGroupSummaryKind((if (live) listOf(latest) else steps).map { it.entry }),
            failed = lastTool != null && workEntryDisplayIndicatesToolFailure(lastTool.entry),
            live = live, shimmer = shimmer, thought = thought.takeUnless { waits },
            toolSurface = sourced?.toolSurface ?: latest.entry.toolSurface ?: steps.lastOrNull { it.entry.toolSurface != null }?.entry?.toolSurface,
            toolIcon = sourceKey?.let { key -> steps.firstOrNull { it.entry.toolSource?.get("key").str() == key && it.entry.toolIcon != null }?.entry?.toolIcon ?: sourced?.toolSource?.get("icon").obj() }
                ?: latest.entry.toolIcon ?: steps.lastOrNull { it.entry.toolIcon != null }?.entry?.toolIcon,
            toolSourceKey = sourceKey,
            tail = if (live && !open) newestSteps(steps, latest, running != null, display) else emptyList(),
            tookMs = if (live) null else spanOf(steps),
        )
        if (open) {
            rows += FeedEntry.Group(
                "work-details:$groupId", steps[0].createdAt, steps[0].runId,
                steps.map { it.with(grouped = true, live = working && it === latest && it.lifecycle == WorkStatus.InProgress && it.runId == active) },
            )
        }
    }
    if (images.isNotEmpty()) rows += FeedEntry.Images("$groupId:viewed-images", steps[0].createdAt, steps[0].runId, images)
    return rows
}

/** How many steps of running work stand on their own. The ones before them share a line. */
private const val ShownSteps = 3

/** Only consecutive inspections with a known successful outcome can share a collapsed row. */
fun FeedActivity.isInspection(): Boolean {
    val step = this
    if (step.runId == null || step.lifecycle != WorkStatus.Completed || step.status == FeedStatus.Failure ||
        step.prominent || step.standIn?.waits == true || step.item.requestId != null ||
        step.entry.viewedImagePath != null || step.item.exitCode?.let { it != 0 } == true
    ) return false
    return when (toolGroupAction(step.entry)) {
        ToolGroupAction.Read, ToolGroupAction.FileSearch, ToolGroupAction.CodeSearch, ToolGroupAction.Search -> true
        else -> false
    }
}

private fun newestSteps(steps: List<FeedActivity>, latest: FeedActivity, running: Boolean, display: FeedDisplay): List<FeedActivity> {
    val newest = steps.filter { it === latest || it.entry.itemType != "reasoning" && it.item.type != "notification" }.takeLast(ShownSteps)
    // Keep an inspection group intact at the live cut. Never bury a failed call behind “earlier”.
    var first = steps.indexOf(newest.first())
    val edge = steps[first]
    if (edge.isInspection()) while (first > 0) {
        val prior = steps[first - 1]
        if (prior.runId != edge.runId || prior.attemptId != edge.attemptId ||
            prior.row.sourceThreadId != edge.row.sourceThreadId || !prior.isInspection()) break
        first--
    }
    return steps.filterIndexed { index, step ->
        index >= first && (step in newest || step.isInspection()) || step.id in display.openSteps ||
            step.status == FeedStatus.Failure || step.lifecycle == WorkStatus.Failed || step.item.exitCode?.let { it != 0 } == true
    }.map { step ->
        val live = running && step === latest
        val label = when {
            step.entry.itemType == "reasoning" -> thoughtPreview(step.entry.detail.orEmpty()).ifEmpty { if (live) threadWords.thinking() else threadWords.thought() }
            step.lifecycle == WorkStatus.InProgress -> goingLabel(step, display.windowsHost)
            step.toolLike -> loneCallLabel(step, false)
            else -> step.entry.label
        }
        step.with(grouped = true, live = live, standIn = FeedActivity.StandIn(step.id, label))
    }
}

private fun spanOf(steps: List<FeedActivity>): Long? {
    val from = steps.mapNotNull { it.item.startedAt }.minOrNull() ?: return null
    val to = steps.mapNotNull { it.item.completedAt }.maxOrNull() ?: return null
    return (to - from).takeIf { it > 0 }
}

/** What to call a compaction the server started by itself. By the id of the divider. */
fun compactionReasons(feed: List<FeedEntry>): Map<String, Pair<String, String>> {
    val byRun = HashMap<String, Pair<String, String>>()
    val asked = HashMap<String, String>()
    val out = HashMap<String, Pair<String, String>>()
    for (entry in feed) {
        val run = entry.runId ?: continue
        if (entry is FeedEntry.Message) {
            entry.idleCompaction?.let { reason -> byRun[run] = idleCompactionTitle(reason) to idleCompactingLabel(reason) }
        } else if (entry is FeedEntry.Group) {
            if (entry.isCompaction) {
                val age = asked.remove(run)
                (byRun[run] ?: age?.let { threadWords.compactedAfterIdle(it) to threadWords.compactingSoon() })?.let { out[entry.id] = it }
            }
            for (step in entry.activities) step.entry.questionAnswer?.let(::claudeResumeCompactionAge)?.let { asked[run] = it }
        }
    }
    return out
}
