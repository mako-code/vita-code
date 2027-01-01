package dev.mako.vita.protocol

import java.util.Base64
import kotlinx.serialization.json.JsonObject

internal fun oldestSeam(rows: List<TimelineRow>): HistorySeam? =
    rows.firstOrNull { it.item.type != "run_interrupt_request" }?.let { HistorySeam(it.sourceItemId, it.item.ordinal) }

/** One answer of a server's history route. */
class HistoryPage(
    val rows: List<TimelineRow>,
    val subagents: List<Subagent>,
    val messages: List<Message>,
    val nextCursor: String?,
    val hasMore: Boolean,
    /** The rows of a whole turn, as asked for by a fold that stands for one. */
    val deferredTurn: Boolean,
    /** The page ends before the cursor it was asked from: rows between them are not in it. */
    val detached: Boolean,
    val hasEarlierUserMessage: Boolean,
) {
    val size: Int get() = rows.size

    companion object {
        fun of(page: JsonObject): HistoryPage {
            val messages = page["messages"].decodeEach(Message.serializer())
            val subagents = page["subagents"].decodeEach(Subagent.serializer())
            val bodies = bodiesOf(messages, emptyList(), subagents)
            return HistoryPage(
                rows = page["items"].decodeRows().map { it.restored(bodies) },
                subagents = subagents,
                messages = messages,
                nextCursor = page["nextCursor"].str(),
                hasMore = page["hasMoreHistory"].bool() == true,
                deferredTurn = page["deferredTurn"].bool() == true,
                detached = page["detached"].bool() == true,
                hasEarlierUserMessage = page["hasEarlierUserMessage"].bool() == true,
            )
        }
    }
}

/** Whether expanding this fold needs a page that holds the whole turn. */
fun DeferredWork.needsTurnPage(): Boolean = deferredTurn || runCatching {
    WireJson.parseToJsonElement(String(Base64.getUrlDecoder().decode(cursor))).obj()?.get("dt").bool() == true
}.getOrDefault(false)

/** Whether [cursor] still loads rows the conversation lacks: its top, or one of its gaps. */
fun ThreadState.holds(cursor: String): Boolean = historyCursor == cursor || gaps.any { it.cursor == cursor }

/** Puts an older page in front. A snapshot since the request replaced the cursor and voids the page. */
fun ThreadState.prependHistory(cursor: String, page: JsonObject): ThreadState = withOlder(cursor, HistoryPage.of(page))

/** So many entries of a conversation are kept for the next time. */
private const val KeptRows = 300

/**
 * What a phone keeps of a conversation for the next time: all of it while it is short, else its newest part, which
 * is read anew as soon as the computer answers. Whoever once went far back would carry thousands of entries for good.
 */
fun ThreadState.forNextTime(): ThreadState {
    if (rows.size <= KeptRows && items.size <= KeptRows * 4) {
        // Many tool calls can sit behind a single collapsed row. Bound their saved metadata
        // without dropping messages or the history cursor from an otherwise short chat.
        if (nodes.size <= KeptRows && checkpoints.size <= KeptRows && providerTurns.size <= KeptRows && plans.size <= KeptRows) return this
        return copy(resumes = false, nodes = nodes.takeLast(KeptRows), checkpoints = checkpoints.takeLast(KeptRows),
            providerTurns = providerTurns.takeLast(KeptRows), plans = plans.takeLast(KeptRows))
    }
    val newest = rows.takeLast(KeptRows)
    val shown = newest.mapTo(HashSet()) { it.item.id }
    val said = newest.mapNotNullTo(HashSet()) { it.item.messageId }
    return copy(
        resumes = false, rows = newest, items = items.filter { it.id in shown }, messages = messages.filter { it.id in said },
        nodes = nodes.takeLast(KeptRows), checkpoints = checkpoints.takeLast(KeptRows), providerTurns = providerTurns.takeLast(KeptRows), plans = plans.takeLast(KeptRows),
        historyCursor = null, partial = true, gaps = emptyList(), topSeam = null,
    )
}

fun ThreadState.withOlder(cursor: String, page: HistoryPage): ThreadState {
    if (historyCursor != cursor) return this
    val next = page.nextCursor.takeIf { page.hasMore }
    return merged(page, placed = false).copy(
        historyCursor = next,
        partial = next != null || gaps.isNotEmpty(),
        topSeam = if (page.nextCursor == null) null else oldestSeam(page.rows) ?: topSeam,
    )
}

/**
 * Places a page by its ordinals. The top of the history and each gap are stretches this device
 * lacks. A stretch the page lands in keeps what the page left of it.
 */
fun ThreadState.withPlaced(cursor: String, page: HistoryPage): ThreadState {
    if (!holds(cursor)) return this
    val range = page.rows.filter { it.item.type != "run_interrupt_request" }
    val reachesStart = !page.hasMore || page.nextCursor == null
    var nextCursor = historyCursor
    var seam = topSeam
    val left = ArrayList<HistoryGap>()

    fun covers(gap: HistoryGap, top: Boolean) {
        fun inside(row: TimelineRow) = row.item.ordinal > gap.afterOrdinal && row.item.ordinal < gap.ordinal
        val first = range.firstOrNull(::inside)
        val last = range.lastOrNull(::inside)
        val requested = gap.cursor == cursor && !page.detached
        val coversStart = reachesStart || range.any { it.item.ordinal <= gap.afterOrdinal }
        val coversEnd = requested || range.any { it.item.ordinal >= gap.ordinal }
        if (top) {
            if (reachesStart || requested || first != null) {
                nextCursor = if (reachesStart) null else page.nextCursor
                if (reachesStart) seam = null else if (first != null) seam = HistorySeam(first.sourceItemId, first.item.ordinal)
            }
        } else if (first != null) {
            if (!coversStart && page.nextCursor != null) {
                left += gap.copy(cursor = page.nextCursor, seamItemId = first.sourceItemId, ordinal = first.item.ordinal)
            }
        } else if (!coversStart || !coversEnd) {
            // Newer activity can leave an older cursor pointing above its seam.
            left += if (requested) gap.copy(cursor = page.nextCursor ?: gap.cursor) else gap
        }
        if (!coversEnd && last != null) left += gap.copy(afterOrdinal = last.item.ordinal)
    }

    val top = seam ?: oldestSeam(rows)
    if (historyCursor != null && top != null) covers(HistoryGap(top.itemId, top.ordinal, -1, historyCursor), top = true)
    gaps.forEach { covers(it, top = false) }
    return merged(page, placed = true).copy(
        historyCursor = nextCursor, topSeam = seam, gaps = left, partial = nextCursor != null || left.isNotEmpty(),
    )
}

/** Fills a fold whose work the server had left out. [anchorId] is the row that stands for it. */
fun ThreadState.withWork(anchorId: String, page: HistoryPage): ThreadState {
    val start = rows.indexOfFirst { it.sourceItemId == anchorId }
    val anchor = rows.getOrNull(start) ?: return this
    val deferred = anchor.item.deferredWork ?: return this
    if (deferred.needsTurnPage() && !page.deferredTurn) return this
    // Until its run is over, the loaded rows stay together as "Earlier work".
    val owner = if (!page.deferredTurn && runs.lastOrNull { it.id == anchor.item.runId }?.completedAt == null) anchorId else null
    val inside = page.rows.filter {
        it.sourceThreadId == anchor.sourceThreadId && it.item.ordinal >= anchor.item.ordinal && it.item.ordinal <= deferred.lastOrdinal
    }
    val fresh = fresh(inside).map { if (owner == null) it else it.copy(workAnchorId = owner) }
    var end = start + 1
    while (end < rows.size) {
        val row = rows[end]
        if (row.sourceThreadId != anchor.sourceThreadId || row.visibility == "synthetic" || row.item.ordinal > deferred.lastOrdinal) break
        end++
    }
    val item = anchor.item.copy(deferredWork = page.nextCursor?.let { deferred.copy(cursor = it) })
    val opened = anchor.copy(item = item, workAnchorId = owner ?: anchor.workAnchorId)
    val keys = fresh.mapTo(HashSet()) { it.sourceItemId }
    val held = rows.subList(start, end).filter { it.sourceItemId !in keys }.map { if (it.sourceItemId == anchorId) opened else it }
    val section = (fresh + held).sortedBy { it.item.ordinal }
    val local = fresh.filter { isOwn(it) }.map { it.item }
    val known = items.mapTo(HashSet()) { it.id }
    return copy(
        rows = rows.subList(0, start) + section + rows.subList(end, rows.size),
        items = items.map { if (it.id == item.id && anchor.visibility == "local") item else it } + local.filter { it.id !in known },
    ).withRecords(page)
}

private fun ThreadState.isOwn(row: TimelineRow) = row.visibility == "local" || row.sourceThreadId == thread["id"].str()

/** The rows of a page this device lacks and may show. */
private fun ThreadState.fresh(page: List<TimelineRow>): List<TimelineRow> {
    val shown = rows.mapTo(HashSet()) { it.sourceThreadId to it.sourceItemId }
    val held by lazy(LazyThreadSafetyMode.NONE) { items.associateBy { it.id } }
    val undone = runs.filter { it.status == "rolled_back" }.mapTo(HashSet()) { it.id }
    val seen = HashSet<Pair<String, String>>()
    return page.mapNotNull { row ->
        val key = row.sourceThreadId to row.sourceItemId
        if (key in shown || !seen.add(key)) return@mapNotNull null
        if (!isOwn(row)) return@mapNotNull row
        if (row.item.runId in undone) return@mapNotNull null
        val current = held[row.sourceItemId] ?: return@mapNotNull row
        // Snapshots keep stop requests and open questions outside the window. Other held rows are hidden on purpose.
        val kept = current.type == "run_interrupt_request" || current.type == "approval_request" || current.type == "user_input_request"
        if (kept && shows(current)) row.copy(item = current) else null
    }
}

private fun ThreadState.merged(page: HistoryPage, placed: Boolean): ThreadState {
    val fresh = fresh(page.rows)
    val next = when {
        fresh.isEmpty() -> rows
        placed -> placedByOrdinal(fresh)
        else -> interleaved(page.rows, fresh)
    }
    val known = items.mapTo(HashSet()) { it.id }
    return copy(rows = next, items = items + fresh.filter { isOwn(it) && it.sourceItemId !in known }.map { it.item }).withRecords(page)
}

private fun ThreadState.placedByOrdinal(fresh: List<TimelineRow>): List<TimelineRow> {
    val out = ArrayList<TimelineRow>(rows.size + fresh.size)
    var next = 0
    for (row in rows) {
        while (next < fresh.size && fresh[next].item.ordinal < row.item.ordinal) out += fresh[next++]
        out += row
    }
    while (next < fresh.size) out += fresh[next++]
    return out
}

/** A page is one stretch, so its new rows go right before the next row both lists hold. */
private fun ThreadState.interleaved(page: List<TimelineRow>, fresh: List<TimelineRow>): List<TimelineRow> {
    val new = fresh.associateBy { it.sourceThreadId to it.sourceItemId }
    val at = HashMap<Pair<String, String>, Int>()
    rows.forEachIndexed { index, row -> at[row.sourceThreadId to row.sourceItemId] = index }
    val shared = page.mapNotNull { at[it.sourceThreadId to it.sourceItemId] }
    if (shared.isEmpty()) return fresh + rows
    val before = HashMap<Int, MutableList<TimelineRow>>()
    val pending = ArrayList<TimelineRow>()
    var lastShared = -1
    for (row in page) {
        val key = row.sourceThreadId to row.sourceItemId
        val index = at[key]
        if (index != null) {
            if (pending.isNotEmpty()) before.getOrPut(index) { ArrayList() } += pending
            pending.clear()
            lastShared = index
        } else {
            new[key]?.let { pending += it }
        }
    }
    val out = ArrayList<TimelineRow>(rows.size + fresh.size)
    rows.forEachIndexed { index, row ->
        before[index]?.let { out += it }
        out += row
        if (index == lastShared) out += pending
    }
    return out
}

private fun ThreadState.withRecords(page: HistoryPage): ThreadState {
    val undone = runs.filter { it.status == "rolled_back" }.mapTo(HashSet()) { it.id }
    val agents = subagents.mapTo(HashSet()) { it.id }
    val texts = messages.mapTo(HashSet()) { it.id }
    val added = (page.messages + page.rows.filter { isOwn(it) }.mapNotNull { it.item.asMessage() })
        .filter { it.runId !in undone && texts.add(it.id) }
    return copy(
        subagents = page.subagents.filter { agents.add(it.id) } + subagents,
        messages = if (added.isEmpty()) messages else (added + messages).sortedBy { it.createdAt },
    )
}

private fun TurnItem.asMessage(): Message? {
    if ((type != "user_message" && type != "assistant_message") || textOmitted) return null
    return Message(
        id = messageId ?: return null, role = if (type == "user_message") "user" else "assistant", text = text.orEmpty(), runId = runId,
        streaming = streaming, attachments = attachments, createdAt = startedAt ?: updatedAt, updatedAt = updatedAt, context = context.obj(),
        createdBy = createdBy ?: "agent".takeIf { type == "assistant_message" }, senderThreadId = senderThreadId, scheduledTaskId = scheduledTaskId,
        workflowScript = workflowScript,
    )
}

private const val MaxPagesAtOnce = 16
private const val MaxRowsAtOnce = 4_000

/**
 * "Load earlier" should end at the start of a turn. Says whether [page] stops short of one, so that
 * the next page belongs to the same tap. [pages] and [rows] count what this tap has loaded before.
 */
fun wantsEarlier(page: HistoryPage, pages: Int, rows: Int): Boolean {
    if (page.detached || !page.hasMore || page.nextCursor == null) return false
    val short = page.hasEarlierUserMessage || page.rows.none { row ->
        val item = row.item
        item.type == "notification" ||
            (item.type == "user_message" && (item.createdBy == "user" || (item.inputIntent != "steer" && item.inputIntent != "promoted_queued_to_steer")))
    }
    return short && pages + 1 < MaxPagesAtOnce && rows + page.size < MaxRowsAtOnce
}
