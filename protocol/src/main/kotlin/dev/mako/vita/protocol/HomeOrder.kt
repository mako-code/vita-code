package dev.mako.vita.protocol

private val identity = compareBy<HomeThread>({ it.id }, { it.environmentId })

private val ThreadShell.anchor: Long get() = maxOf(createdAt, unsettledAt ?: 0)

/** How Active places its threads. */
interface ActiveOrder {
    fun key(thread: HomeThread): String

    /** The place a user gave it, or null when it was given before [since] and no longer holds. */
    fun arranged(thread: HomeThread, since: Long): String?

    /** When the first thread of a group last came back, as seen when the group formed. */
    fun originAt(thread: HomeThread, formedAt: Long): Long = 0
}

object ArrangedOrder : ActiveOrder {
    override fun key(thread: HomeThread) = thread.shell.activeOrderKey ?: OrderKeys.at(thread.shell.anchor)
    override fun arranged(thread: HomeThread, since: Long) = thread.shell.activeOrderKey
}

/**
 * Keys that hold each group at its first member's place. A member without its own key lists below
 * the members that were there before it, so a later move does not drag it along. [context] adds
 * members in other sections, so one that settles does not move the rest.
 */
private fun groupKeys(
    threads: List<HomeThread>,
    context: List<HomeThread>,
    own: (HomeThread, formedAt: Long?) -> String?,
    first: (HomeThread, formedAt: Long) -> String? = { thread, at -> own(thread, at) },
    ownAt: (HomeThread) -> Long = { Long.MIN_VALUE },
): Map<String, String?> {
    if (threads.none { it.shell.group != null }) return emptyMap()
    val rows = LinkedHashMap<String, HomeThread>()
    context.forEach { if (it.shell.group != null && it.shell.archivedAt == null) rows[it.key] = it }
    threads.forEach { rows[it.key] = it }
    val listed = threads.mapTo(HashSet()) { it.key }
    val keys = HashMap<String, String?>()
    for (members in rows.values.filter { it.shell.group != null }.groupBy { it.shell.group!!.id }.values) {
        if (members.none { it.key in listed }) continue
        val sorted = members.sortedWith(compareBy<HomeThread> { it.shell.createdAt }.then(identity))
        val formedAt = sorted.getOrNull(1)?.shell?.createdAt ?: Long.MAX_VALUE
        val ownKeys = sorted.mapIndexed { index, thread -> own(thread, if (index == 0) formedAt else null) }
        val placed = sorted.indices.mapNotNull { index -> ownKeys[index]?.let { it to ownAt(sorted[index]) } }
        val lead = ownKeys[0] ?: first(sorted[0], formedAt)
        var floor = if (ownKeys[0] != null) placed.minOf { it.first } else lead
        sorted.forEachIndexed { index, thread ->
            var key = if (index == 0) lead else ownKeys[index]
            if (key == null) {
                var base = floor
                for ((other, at) in placed) if (at < thread.shell.createdAt && (base == null || other > base)) base = other
                // "n" sorts right after the base and leaves room on both sides.
                key = base?.let { "${it}n" }
                floor = key
            }
            if (thread.key in listed) keys[thread.key] = key
        }
    }
    return keys
}

/** Sort keys of Active. Planning a move reads the same keys, so it matches the listed order. */
fun activeSortKeys(threads: List<HomeThread>, order: ActiveOrder = ArrangedOrder, context: List<HomeThread> = threads): Map<String, String> {
    fun placedAt(thread: HomeThread, formedAt: Long?) = maxOf(thread.shell.anchor, formedAt?.let { order.originAt(thread, it) } ?: 0)
    fun arranged(thread: HomeThread, formedAt: Long?) = order.arranged(thread, placedAt(thread, formedAt))
    val grouped = groupKeys(
        threads, context, ::arranged,
        first = { thread, formedAt -> arranged(thread, formedAt) ?: OrderKeys.at(placedAt(thread, formedAt)) },
        ownAt = { it.shell.activeOrderAt ?: Long.MIN_VALUE },
    )
    return threads.associate { it.key to (grouped[it.key] ?: order.key(it)) }
}

fun sortActive(threads: List<HomeThread>, order: ActiveOrder = ArrangedOrder, context: List<HomeThread> = threads): List<HomeThread> {
    val keys = activeSortKeys(threads, order, context)
    return threads.sortedWith(compareBy<HomeThread> { keys.getValue(it.key) }.then(identity))
}

fun sortPinned(threads: List<HomeThread>): List<HomeThread> {
    val grouped = groupKeys(threads, threads, { thread, _ -> thread.shell.pinOrderKey })
    fun keyOf(thread: HomeThread) = if (thread.key in grouped) grouped[thread.key] else thread.shell.pinOrderKey
    val (keyed, keyless) = threads.partition { keyOf(it) != null }
    // Newest first, but a group's members list oldest first at the place of the oldest.
    val groupTimes = keyless.filter { it.shell.group != null }.groupBy { it.shell.group!!.id }.mapValues { (_, group) -> group.minOf { it.shell.createdAt } }
    fun placeOf(thread: HomeThread) = thread.shell.group?.let { groupTimes.getValue(it.id) } ?: thread.shell.createdAt
    return keyed.sortedWith(compareBy<HomeThread> { keyOf(it) }.then(identity)) + keyless.sortedWith(
        compareByDescending<HomeThread> { placeOf(it) }.thenBy { it.shell.group?.id.orEmpty() }.thenBy { it.shell.createdAt }.then(identity),
    )
}

fun sortBySend(threads: List<HomeThread>): List<HomeThread> = threads.sortedWith(
    compareByDescending<HomeThread> { maxOf(it.shell.createdAt, it.shell.latestUserAuthoredMessageAt ?: it.shell.latestRunRequestedAt ?: 0) }.then(identity),
)

/** Ties go by id, as the server pages them. */
fun sortSettled(threads: List<HomeThread>): List<HomeThread> =
    threads.sortedWith(compareByDescending<HomeThread> { it.shell.settledAt ?: it.shell.lastActivityAt }.thenBy { it.id })

/** Puts the members of each group together, at the place of the highest one or ahead of everything. */
fun groupsTogether(threads: List<HomeThread>, groupsFirst: Boolean = false): List<HomeThread> {
    val groups = threads.filter { it.shell.group != null }.groupByTo(LinkedHashMap()) { it.shell.group!!.id }
    if (groups.isEmpty()) return threads
    if (groupsFirst) return groups.values.flatten() + threads.filter { it.shell.group == null }
    return threads.flatMap { thread -> thread.shell.group?.let { groups.remove(it.id).orEmpty() } ?: listOf(thread) }
}

/** Where to put a thread: one step, or next to another. */
sealed interface Move {
    data object Up : Move
    data object Down : Move

    /** Beside [target], or at an end of the section when it is null. */
    data class Beside(val target: String?, val after: Boolean) : Move
}

data class OrderWrite(val key: String, val orderKey: String)

/** Works out the fewest order keys to write for a move inside Pinned or Active, which stands in [order]. */
class MovePlanner(
    visible: List<HomeThread>,
    all: List<HomeThread>,
    private val pinned: Boolean,
    private val now: Long,
    order: ActiveOrder = ArrangedOrder,
    writable: (HomeThread) -> Boolean,
) {
    // Unpinned members appear with a pinned group but do not own a position in pin order.
    private val ordered = if (pinned) visible.filter { it.shell.pinnedAt != null } else visible
    private val ids = ordered.map { it.key }

    /** Groups that stand together above all others, as Active has them. For a thread without one they are no neighbours. */
    private val grouped = ordered.takeWhile { it.shell.group != null }.takeIf { top -> !pinned && ordered.drop(top.size).none { it.shell.group != null } }.orEmpty().mapTo(HashSet()) { it.key }
    private val stored: Map<String, String?>
    private val writableIds = all.filter(writable).mapTo(HashSet()) { it.key }.apply {
        if (pinned) visible.forEach { if (it.shell.pinnedAt == null) remove(it.key) }
    }

    init {
        val keys = HashMap<String, String?>()
        // Rows that are not shown keep their stored key, so a new key never lands on one of theirs.
        all.forEach { keys[it.key] = if (pinned) it.shell.pinOrderKey else it.shell.activeOrderKey }
        if (pinned) ordered.forEach { keys[it.key] = it.shell.pinOrderKey } else keys.putAll(activeSortKeys(ordered, order, all))
        stored = keys
    }

    fun plan(moved: String, move: Move): List<OrderWrite>? {
        if (moved !in writableIds) return null
        val (id, to) = resolve(moved, move) ?: return null
        val next = reordered(id, to) ?: return null
        if (id !in grouped && next.filter { it !in grouped } == ids.filter { it !in grouped }) return null
        return assign(next, id).takeIf { writes -> writes.isNotEmpty() && writes.all { it.key in writableIds } }
    }

    fun can(moved: String, move: Move): Boolean = plan(moved, move) != null

    private fun groupAt(index: Int) = ordered.getOrNull(index)?.shell?.group?.id

    private fun lead(index: Int): Int {
        var start = index
        while (groupAt(start) != null && groupAt(start - 1) == groupAt(start)) start--
        return start
    }

    /** One step passes a whole group, because its members stay together. */
    private fun resolve(moved: String, move: Move): Pair<String, Move>? {
        // The finger can bring a thread in from a different section. Steps only apply within this one.
        if (move is Move.Beside) return moved to move
        val index = ids.indexOf(moved)
        if (index < 0) return null
        val group = groupAt(index)
        if (move == Move.Up) {
            if (index == 0) return null
            val above = if (group != null && groupAt(index - 1) == group) index - 1 else lead(index - 1)
            return moved to Move.Beside(ids[above], after = false)
        }
        val next = ids.getOrNull(index + 1) ?: return null
        if (group != null) {
            if (groupAt(index + 1) == group) {
                // The group stays at its first member's place, so the row moving into the lead takes it.
                return if (lead(index) == index) next to Move.Beside(moved, after = false) else moved to Move.Beside(next, after = true)
            }
            return next to Move.Beside(ids[lead(index)], after = false)
        }
        var last = index + 1
        while (groupAt(last) != null && groupAt(last + 1) == groupAt(last)) last++
        return moved to Move.Beside(ids[last], after = true)
    }

    private fun reordered(moved: String, move: Move): List<String>? {
        val beside = move as? Move.Beside ?: return null
        val rest = ids.filter { it != moved }
        val to = if (beside.target == null) {
            if (beside.after) rest.size else 0
        } else {
            rest.indexOf(beside.target).takeIf { it >= 0 }?.let { it + if (beside.after) 1 else 0 } ?: return null
        }
        if (to == ids.indexOf(moved)) return null
        return rest.take(to) + moved + rest.drop(to)
    }

    private fun assign(next: List<String>, moved: String): List<OrderWrite> {
        val visible = next.toHashSet()
        val reserved = stored.filterKeys { it !in visible }.values.filterNotNullTo(HashSet())
        val line = if (moved in grouped) next else next.filter { it !in grouped }
        val index = line.indexOf(moved)
        val before = line.getOrNull(index - 1)
        val after = line.getOrNull(index + 1)
        val beforeKey = before?.let { stored[it] }
        val afterKey = after?.let { stored[it] }
        if ((before == null || beforeKey != null) && (after == null || afterKey != null)) {
            // At the top of Active the key counts from now, so threads that arrive later still list above.
            val top = OrderKeys.at(now).takeIf { !pinned && beforeKey == null && (afterKey == null || it < afterKey) }
            var key = OrderKeys.between(beforeKey ?: top, afterKey)
            while (key != null && key in reserved) key = OrderKeys.between(key, afterKey)
            if (key != null) return listOf(OrderWrite(moved, key))
        }
        val keys = OrderKeys.spread(next.size + reserved.size).filter { it !in reserved }
        return next.mapIndexedNotNull { at, id -> OrderWrite(id, keys[at]).takeIf { stored[id] != it.orderKey } }
    }
}
