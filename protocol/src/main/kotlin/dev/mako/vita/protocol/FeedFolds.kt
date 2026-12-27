package dev.mako.vita.protocol

/** The output of one turn, with the turns that only woke up for it. */
internal class TurnGroup(val key: String, val runless: Boolean, val startedAt: Long?) {
    val entries = ArrayList<FeedEntry>()

    /** Where work continued after a message sent into the turn. */
    val steers = ArrayList<Pair<Int, FeedEntry>>()

    /** Where a turn that an agent's return started was folded in. */
    val wakes = ArrayList<Pair<Int, String>>()
    val streaming: Boolean get() = entries.any { it is FeedEntry.Message && it.streaming }
}

internal class TurnGroups(val byKey: Map<String, TurnGroup>, val runlessKey: String?, val wakeEntries: Set<String>)

/** A stretch of a turn that folds on its own, and how long it took. */
private data class Segment(val key: String, val entries: List<FeedEntry>, val label: String, val tookMs: Long)

/** A line that stands for hidden work. */
internal class TurnFold(
    val key: String,
    val createdAt: Long,
    val hidden: Set<String>,
    val endOrdinal: Long?,
    val label: String,
    val deferred: List<String>,
    val tookMs: Long? = null,
)

private fun foldKey(entry: FeedEntry, runlessKey: String?): String? = when (entry) {
    is FeedEntry.Message -> if (entry.fromUser) null else entry.runId ?: runlessKey
    is FeedEntry.Group, is FeedEntry.Html, is FeedEntry.Widget, is FeedEntry.Sent, is FeedEntry.App -> entry.runId ?: runlessKey
    else -> null
}

internal fun runlessKeyOf(message: FeedEntry.Message): String? = if (message.runId == null) "runless:${message.id}" else null

/** Puts each turn's output under the turn it folds with. [apart] are runs that never fold into another. */
internal fun turnGroups(feed: List<FeedEntry>, latest: FeedRun?): TurnGroups {
    val apart = if (latest == null || latest.status == "completed") null else latest.runId
    val promptAt = HashMap<String, Int>()
    feed.forEachIndexed { index, entry -> if (entry is FeedEntry.Message && entry.startsTurn && entry.runId != null) promptAt.putIfAbsent(entry.runId, index) }
    val groups = LinkedHashMap<String, TurnGroup>()
    val wakeTarget = HashMap<String, String>()
    val wakeEntries = HashSet<String>()
    val wakes = SubagentWakeMatcher()
    var runlessKey: String? = null
    var response: String? = null
    var boundary: Long? = null
    var previous: String? = null
    feed.forEachIndexed { index, entry ->
        if (entry is FeedEntry.Message && entry.fromUser) {
            val steered = if (entry.steers && entry.runId != null) groups[wakeTarget[entry.runId] ?: entry.runId] else null
            if (steered != null && steered.entries.isNotEmpty()) {
                if (steered.steers.lastOrNull()?.first == steered.entries.size) steered.steers.removeAt(steered.steers.lastIndex)
                steered.steers += steered.entries.size to entry
            }
            boundary = entry.createdAt
            runlessKey = runlessKeyOf(entry)
            response = entry.runId ?: runlessKey
            if (!entry.steers) previous = response
            return@forEachIndexed
        }
        if (entry is FeedEntry.Turn) {
            // What follows it belongs to nothing before it.
            boundary = null
            runlessKey = null
            response = entry.runId
            previous = entry.runId
            return@forEachIndexed
        }
        val own = foldKey(entry, runlessKey) ?: return@forEachIndexed
        val last = previous
        if (last != null && last != own && own != apart && entry is FeedEntry.Group && wakes.matches(entry.first.item, last)) {
            wakeTarget[own] = last
            wakeEntries += entry.id
        }
        // An agent that was resumed keeps its first place, which can be above the prompt of its new turn.
        val resolved = response?.takeIf { (promptAt[own] ?: -1) > index } ?: own
        val key = wakeTarget[resolved] ?: resolved
        if (entry is FeedEntry.Group && entry.isAgents) entry.activities.forEach { wakes.record(it.item, key) }
        previous = key
        val group = groups.getOrPut(key) { TurnGroup(key, key == runlessKey, if (response == key) boundary else null).also { boundary = null } }
        if (resolved != key && group.wakes.lastOrNull()?.second != resolved) group.wakes += group.entries.size to resolved
        group.entries += entry
    }
    return TurnGroups(groups, runlessKey, wakeEntries)
}

private fun replies(entry: FeedEntry): List<TurnFoldReplyEntry> = when {
    entry is FeedEntry.Message && !entry.fromUser -> listOf(TurnFoldReplyEntry.Assistant(entry.id, entry.text, entry.item?.phase, entry.item?.delivery))
    entry is FeedEntry.Group -> entry.activities.map { if (it.entry.questionAnswer != null) TurnFoldReplyEntry.QuestionAnswer else turnItemFoldReplyEntry(it.item) }
    else -> listOf(TurnFoldReplyEntry.Work())
}

/** Replies that stay in view when their turn folds, besides the last one. */
internal fun retainedReplies(groups: TurnGroups): Set<String> {
    val kept = HashSet<String>()
    for (group in groups.byKey.values) {
        if (group.streaming || group.entries.none { it is FeedEntry.Message }) continue
        val steers = group.steers.mapTo(HashSet()) { it.first }
        val wakes = group.wakes.mapTo(HashSet()) { it.first }
        val list = ArrayList<TurnFoldReplyEntry>()
        for (index in 0..group.entries.size) {
            if (index in steers) list += TurnFoldReplyEntry.Steer
            if (index in wakes) list += TurnFoldReplyEntry.Wake
            group.entries.getOrNull(index)?.let { list += replies(it) }
        }
        kept += selectRetainedTurnFoldAssistantIds(list)
    }
    return kept
}

internal fun isTerminalReply(entry: FeedEntry): Boolean = entry is FeedEntry.Message && entry.item?.delivery != "async"

/** Rows a fold leaves in view. The live one skips them too, so that finishing does not move them. */
internal fun staysOutOfFold(entry: FeedEntry): Boolean = when (entry) {
    is FeedEntry.Html, is FeedEntry.Widget, is FeedEntry.Sent, is FeedEntry.App -> true
    is FeedEntry.Group -> entry.activities.any {
        it.prominent || it.entry.questionAnswer != null || (it.item.type == "notification" && entry.activities.size == 1) || it.item.type == "handoff" ||
            // An agent outlives the turn that started it.
            isLiveSubagentTurnItem(it.item)
    }
    else -> false
}

/** Work cut short ends when it stopped, not when it began. */
private fun endOf(entry: FeedEntry): Long = when (entry) {
    is FeedEntry.Message -> entry.updatedAt
    is FeedEntry.Group -> entry.activities.maxOf { step ->
        val item = step.item
        if (item.type != "subagent" && item.completedAt != null && (item.status == "interrupted" || item.status == "cancelled")) item.completedAt else step.createdAt
    }.coerceAtLeast(entry.createdAt)
    else -> entry.createdAt
}

private fun deferredOf(entries: List<FeedEntry>): List<String> =
    entries.flatMap { entry -> (entry as? FeedEntry.Group)?.activities.orEmpty().filter { it.item.deferredWork != null }.map { it.row.sourceItemId } }

/** Works out which finished turns collapse, what each hides, and the words that stand for it. By the first hidden entry. */
internal fun turnFolds(
    feed: List<FeedEntry>, groups: TurnGroups, latest: FeedRun?, runlessWorking: Boolean, kept: Set<String>, foldAgents: Boolean,
): Map<String, TurnFold> {
    val active = latest?.takeIf { it.unsettled }?.runId
    val folds = LinkedHashMap<String, TurnFold>()
    for ((key, group) in groups.byKey) {
        val entries = group.entries
        val stopped = entries.any { entry -> entry is FeedEntry.Group && entry.activities.any { it.item.type == "run_interrupt_result" } }
        // A stopped turn stays open until the next one starts.
        if (key == active || (runlessWorking && key == groups.runlessKey) || (stopped && (latest == null || latest.runId == key)) || group.streaming) continue
        val terminalAt = entries.indexOfLast(::isTerminalReply)
        val end = if (terminalAt >= 0) terminalAt else entries.size
        val lastCompaction = entries.lastOrNull { it is FeedEntry.Group && it.isCompaction }?.id
        val hidden = LinkedHashSet<String>()
        entries.forEachIndexed { index, entry ->
            if (index == terminalAt) return@forEachIndexed
            if (foldAgents && entry is FeedEntry.Group && entry.isAgents) {
                hidden += entry.id
                return@forEachIndexed
            }
            val compaction = entry is FeedEntry.Group && entry.isCompaction
            val trailing = entry is FeedEntry.Group && entry.activities.all { it.item.type != "subagent" && workEntryIsFoldableTrailingActivity(it.entry) }
            if (!compaction && index > end && !trailing) return@forEachIndexed
            if (entry is FeedEntry.Message && entry.id in kept) return@forEachIndexed
            if (entry.id == lastCompaction) return@forEachIndexed
            if (!staysOutOfFold(entry) || entry.id in groups.wakeEntries) hidden += entry.id
        }
        fun hidesWork(some: List<FeedEntry>) = some.any { it.id in hidden && !(it is FeedEntry.Group && it.isCompaction) }
        if (entries.isEmpty() || !hidesWork(entries)) continue
        val runEnd = maxOf(endOf(entries.last()), (entries.getOrNull(terminalAt) as? FeedEntry.Message)?.updatedAt ?: 0)
        // Turns folded in count their own time, not the wait before them.
        val spans = listOf(Triple(key, 0, group.startedAt ?: entries.first().createdAt)) +
            group.wakes.map { (at, run) -> Triple(run, at, (entries.getOrNull(at) ?: entries.first()).createdAt) }
        val elapsed = spans.withIndex().sumOf { (index, span) ->
            val (run, from, start) = span
            if (latest?.runId == run && latest.startedAt != null && latest.completedAt != null) {
                (latest.completedAt - latest.startedAt).coerceAtLeast(0)
            } else {
                val until = spans.getOrNull(index + 1)?.second
                val stop = if (until == null) runEnd else entries.subList(from, until).maxOfOrNull(::endOf) ?: start
                (stop - start).coerceAtLeast(0)
            }
        }
        val time = formatWorkDuration(elapsed)
        val interrupted = stopped || (latest?.runId == key && (latest.status == "interrupted" || latest.status == "cancelled"))
        // The first line keeps the whole turn's time. What followed a steer folds on its own, below it.
        val cuts = group.steers
        val segments = listOf(Segment(key, entries.subList(0, cuts.firstOrNull()?.first ?: entries.size), if (interrupted) threadWords.stoppedAfter(time) else threadWords.workedFor(time), elapsed)) +
            cuts.mapIndexed { index, (at, steer) ->
                val part = entries.subList(at, cuts.getOrNull(index + 1)?.first ?: entries.size)
                val ms = ((part.maxOfOrNull(::endOf) ?: steer.createdAt) - steer.createdAt).coerceAtLeast(0)
                Segment("$key:steer:${steer.id}", part, threadWords.continuedFor(formatWorkDuration(ms)), ms)
            }
        for ((segment, part, label, took) in segments) {
            val covered = part.filter { it.id in hidden }
            if (covered.isEmpty() || !hidesWork(part)) continue
            folds[covered.first().id] = TurnFold(segment, covered.first().createdAt, covered.mapTo(HashSet()) { it.id }, covered.last().endOrdinal, label, deferredOf(part), took)
        }
    }
    // Work the server left out of a turn that is still running, or that no fold covers.
    val covered = folds.values.flatMapTo(HashSet()) { it.hidden }
    val owned = HashMap<String, HashSet<String>>()
    for (entry in feed) {
        if (entry !is FeedEntry.Group || entry.id in covered) continue
        val first = entry.first.row
        val owner = if (entry.runId == active) first.workAnchorId else null
        if (owner != null && owner != first.sourceItemId) {
            owned[owner]?.add(entry.id)
            continue
        }
        val deferred = deferredOf(listOf(entry))
        if (owner == null && deferred.isEmpty()) continue
        val hidden = hashSetOf(entry.id)
        if (owner != null) owned[owner] = hidden
        folds[entry.id] = TurnFold("deferred-work:${entry.id}", entry.createdAt, hidden, entry.endOrdinal, threadWords.earlierWork(), deferred)
    }
    return folds
}

/** The line of a finished turn that hides [entryId], so that something can open it. Null when nothing does. */
fun foldHiding(feed: List<FeedEntry>, entryId: String, latest: FeedRun?, display: FeedDisplay): String? {
    val groups = turnGroups(feed, latest)
    val kept = retainedReplies(groups) + finalAnswers(feed)
    val target = feed.firstOrNull { entry ->
        entry.id == entryId || entry is FeedEntry.Sent && entry.itemId == entryId || entry is FeedEntry.Group && entry.activities.any { it.row.sourceItemId == entryId }
    } ?: return null
    return turnFolds(feed, groups, latest, false, kept, display.hasAgents).values.firstOrNull { target.id in it.hidden }?.key
}

internal fun finalAnswers(feed: List<FeedEntry>): Set<String> = feed.mapNotNullTo(HashSet()) { entry ->
    (entry as? FeedEntry.Message)?.takeIf { !it.fromUser && it.item?.phase == "final_answer" }?.id
}
