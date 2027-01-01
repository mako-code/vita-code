package dev.mako.vita.code.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.forTriage
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.ui.LocalHomeSlots
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.thread.copyThreadLink
import dev.mako.vita.code.ui.thread.moveToComputer
import dev.mako.vita.protocol.ArrangedOrder
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.HidePressure
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.IndefiniteSnooze
import dev.mako.vita.protocol.IssueLink
import dev.mako.vita.protocol.Move
import dev.mako.vita.protocol.MovePlanner
import dev.mako.vita.protocol.OrderKeys
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.ThreadChange
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.Undoable
import dev.mako.vita.protocol.boardSection
import dev.mako.vita.protocol.canArchive
import dev.mako.vita.protocol.hidePressure
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.snoozeRefusal
import dev.mako.vita.protocol.status
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.undoPlan
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val LeaveMs = 210L

/** What the user is in the middle of on the list. */
@Stable
internal class HomeUi {
    /** What the header says about the computers. Kept here, or it would push the list again each time it comes back into view. */
    var notice by mutableStateOf<LinkNotice?>(null)

    /** How tall the headline has been, and for which width, while somebody looks. */
    var headline = IntSize.Zero

    var searching by mutableStateOf(false)

    /** Where the field on the list stood when it was touched, for the one of the search to start there. */
    var searchFrom: Float? = null

    /** How high the row with the search is. */
    var toolsHeight = 0

    /** The page is in front and nothing covers it, so its rows may ask what is new. */
    var awake by mutableStateOf(false)

    /** Keys of the chosen threads, or null outside of selecting. */
    var selected by mutableStateOf<Set<String>?>(null)

    /** How much of the list the bar for the chosen threads covers. */
    var barHeight by mutableIntStateOf(0)

    /** The one row whose swipe buttons are open. */
    var openSwipe by mutableStateOf<String?>(null)

    /** Rows sliding out because of something the user just did. */
    val leaving = mutableStateMapOf<String, Unit>()

    fun search(from: Float? = null) {
        searchFrom = from
        selected = null
        searching = true
    }

    fun select(key: String?) {
        openSwipe = null
        selected = setOfNotNull(key)
    }

    fun chooseGroup(keys: List<String>) {
        val now = selected ?: return
        selected = if (now.containsAll(keys)) now - keys.toSet() else now + keys
    }

    fun toggle(key: String) {
        val now = selected ?: return
        selected = if (key in now) now - key else now + key
    }

    /** These threads are gone. What else has been chosen meanwhile stays. */
    fun deselect(keys: Set<String>) {
        val now = selected ?: return
        if (now.any { it in keys }) selected = (now - keys).ifEmpty { null }
    }
}

/** Newer decisions about a thread make an older Undo pointless. */
private object UndoClaims {
    private class Offer(val message: String, val keys: List<String>, val token: Any)

    private val current = HashMap<String, Any>()
    private var offer: Offer? = null

    /** Remembers the Undo on screen, so it can go once nothing is left for it to take back. */
    @Synchronized fun offer(message: String, keys: List<String>, token: Any) {
        offer = Offer(message, keys, token)
    }

    /** The message of an offer that newer decisions have made pointless, once. */
    @Synchronized fun outdated(): String? = offer?.takeIf { one -> one.keys.none { current[it] === one.token } }?.also { offer = null }?.message

    @Synchronized fun claim(keys: List<String>): Any = Any().also { token -> keys.forEach { current[it] = token } }

    @Synchronized fun holds(key: String, token: Any) = current[key] === token

    @Synchronized fun end(keys: List<String>) = keys.forEach { current.remove(it) }
}

/** Everything the list can do. Each action says at once what happened, and what went wrong if it did. */
internal class HomeActions(
    val store: HomeStore,
    val ui: HomeUi,
    private val navigator: Navigator,
    val frame: HomeFrame,
    private val view: View,
    private val scope: CoroutineScope,
) {
    private val context: Context get() = view.context

    fun thread(key: String): HomeThread? = store.snapshot.threads[key]
    fun machine(environmentId: String): Machine? = store.snapshot.machines[environmentId]
    private fun threads(keys: Collection<String>) = keys.mapNotNull(::thread)

    fun problem(title: String, reason: String?) {
        Haptics.reject(view)
        navigator.toast(sayBoth(title, reason))
    }

    fun open(row: ThreadRow, origin: Rect?, radius: Float) {
        frame.returnTo = row.key.takeIf { ui.searching || frame.returnTo == it }
        navigator.open(Route.Thread(row.environmentId, row.threadId, row.title, row.messageId), origin, radius)
    }

    private class Sent(val thread: HomeThread, val outcome: Outcome)

    /** Rows slide away first, then the change shows. They come back when it is refused. */
    private fun change(
        threads: List<HomeThread>,
        failed: (Int) -> String,
        leaves: Boolean = false,
        undo: Undoable? = null,
        beside: String? = null,
        done: ((List<Sent>) -> Unit)? = null,
        change: (HomeThread) -> ThreadChange,
    ) {
        if (threads.isEmpty()) return
        val keys = threads.map { it.key }
        val token = UndoClaims.claim(keys)
        UndoClaims.outdated()?.let(navigator::withdraw)
        Haptics.commit(view)
        // Outside the screen's own scope: a change under way must not end because its list was left.
        store.scope.launch {
            if (leaves) {
                keys.forEach { ui.leaving[it] = Unit }
                delay(LeaveMs)
            }
            val now = System.currentTimeMillis()
            val plans = if (undo == null) emptyMap() else threads.associate { it.key to undoPlan(undo, it.shell, now, it.child) }
            val sent = coroutineScope { threads.map { thread -> async { Sent(thread, store.changes.send(thread, change(thread))) } }.awaitAll() }
            val refused = sent.filter { !it.outcome.ok }
            refused.forEach { ui.leaving.remove(it.thread.key) }
            scope.launch {
                val fine = sent.filter { it.outcome.ok }
                if (fine.isNotEmpty()) done?.invoke(fine)
                val reason = (refused.firstOrNull()?.outcome as? Outcome.Refused)?.reason
                // Something newer may have happened to these threads while this was on its way.
                val still = if (undo == null) emptyList() else fine.filter { UndoClaims.holds(it.thread.key, token) }
                if (undo == null || still.isEmpty()) {
                    if (refused.isNotEmpty()) problem(failed(refused.size), reason)
                    return@launch
                }
                // Only one message shows at a time, so what went wrong stands beside the Undo for the rest.
                val went = doneText(undo, fine, beside)
                val message = if (refused.isEmpty()) went else sayBoth(went, sayBoth(failed(refused.size), reason))
                if (refused.isNotEmpty()) Haptics.reject(view)
                UndoClaims.offer(message, still.map { it.thread.key }, token)
                navigator.toast(message, say(R.string.home_undo)) { takeBack(still.map { it.thread }, plans, token) }
            }
            if (leaves) {
                // Long enough for the row to be gone from its place before it could show up in another.
                delay(400)
                keys.forEach { ui.leaving.remove(it) }
            }
        }
    }

    private fun doneText(undo: Undoable, sent: List<Sent>, beside: String?): String {
        val what = when (undo) {
            Undoable.Settle -> R.plurals.home_done_settled
            Undoable.Snooze -> R.plurals.home_done_snoozed
            Undoable.Unpin -> R.plurals.home_done_unpinned
            Undoable.Archive -> R.plurals.home_done_archived
        }
        return sayBoth(sayCount(what, sent.size), beside ?: sent.firstNotNullOfOrNull { (it.outcome as? Outcome.Waiting)?.machine }?.let { say(R.string.home_syncs_later, it) })
    }

    private fun takeBack(threads: List<HomeThread>, plans: Map<String, List<ThreadChange>>, token: Any) {
        val still = threads.filter { UndoClaims.holds(it.key, token) }
        UndoClaims.end(still.map { it.key })
        store.scope.launch {
            val reasons = coroutineScope {
                still.map { thread -> async { undoOne(thread, plans.getValue(thread.key)) } }.awaitAll()
            }.filterNotNull()
            if (reasons.isNotEmpty()) scope.launch { problem(say(R.string.home_could_undo), reasons[0]) }
        }
    }

    /** Steps run in order and stop at the first refusal. */
    private suspend fun undoOne(thread: HomeThread, plan: List<ThreadChange>): String? {
        var neverSent = false
        for (step in plan) {
            if (step is ThreadChange.Snooze) {
                // Its time ran out meanwhile. A thread that would sleep again just wakes.
                if (step.until <= System.currentTimeMillis()) {
                    wakeInstead(thread, plan)?.let { return it }
                    continue
                }
                if (neverSent && store.snapshot.threads[thread.key]?.shell?.snoozedUntil == step.until) continue
            } else if (neverSent) {
                // The server never saw the change, so there is nothing else to put back.
                continue
            }
            when (val outcome = store.changes.send(thread, step)) {
                is Outcome.NeverSent -> neverSent = true
                // By the computer's clock that time can be over already.
                is Outcome.Refused -> if (step is ThreadChange.Snooze && "not in the future" in outcome.reason) wakeInstead(thread, plan)?.let { return it } else return outcome.reason
                else -> Unit
            }
        }
        return null
    }

    /** For a thread that would sleep until a time that is over. Whatever undoes more than a snooze has woken it already. */
    private suspend fun wakeInstead(thread: HomeThread, plan: List<ThreadChange>): String? =
        if (plan.size == 1) (store.changes.send(thread, ThreadChange.Unsnooze) as? Outcome.Refused)?.reason else null

    // A row that was thrown aside leaves that way, which is what [leaves] says. Every other one glides to its new place.

    private fun could(@PluralsRes sentence: Int): (Int) -> String = { sayCount(sentence, it) }

    fun settle(keys: Collection<String>, leaves: Boolean = false) = change(threads(keys).filter { it.shell.settledOverride != "settled" }, could(R.plurals.home_could_settle), leaves = leaves, undo = Undoable.Settle) { ThreadChange.Settle }

    fun unsettle(keys: Collection<String>, leaves: Boolean = false) = change(threads(keys), could(R.plurals.home_could_reopen), leaves = leaves) { ThreadChange.Unsettle() }

    fun wake(keys: Collection<String>, leaves: Boolean = false) = change(threads(keys), could(R.plurals.home_could_wake), leaves = leaves) { ThreadChange.Unsnooze }

    fun snooze(keys: Collection<String>, until: Long) {
        val now = System.currentTimeMillis()
        if (until <= now) return problem(say(R.string.home_snooze_passed), say(R.string.home_choose_other_time))
        val threads = threads(keys)
        val refusal = threads.firstNotNullOfOrNull { it.shell.snoozeRefusal(now, it.child) }
        val able = threads.filter { it.shell.snoozeRefusal(now, it.child) == null }
        if (able.isEmpty()) return problem(sayCount(R.plurals.home_could_snooze, maxOf(1, threads.size)), refusal?.reason)
        change(able, could(R.plurals.home_could_snooze), undo = Undoable.Snooze) { ThreadChange.Snooze(until) }
    }

    fun pin(keys: Collection<String>, leaves: Boolean = false) {
        val threads = threads(keys)
        val order = OrderKeys.topOfPinned(store.snapshot.threads.values.filter { it.shell.pinnedAt != null }.map { it.shell.pinOrderKey }, threads.size)
        val keyOf = threads.mapIndexed { index, thread -> thread.key to order[index] }.toMap()
        change(threads, could(R.plurals.home_could_pin), leaves = leaves) { ThreadChange.Pin(keyOf[it.key]) }
    }

    fun unpin(keys: Collection<String>, leaves: Boolean = false) = change(threads(keys).filter { it.shell.pinnedAt != null }, could(R.plurals.home_could_unpin), leaves = leaves, undo = Undoable.Unpin) { ThreadChange.Unpin }

    fun autoSettle(key: String, enabled: Boolean) = change(
        threads(listOf(key)), { say(R.string.home_could_auto) }, done = { navigator.toast(say(if (enabled) R.string.home_auto_on else R.string.home_auto_off)) },
    ) { ThreadChange.AutoSettle(enabled) }

    fun markRead(keys: Collection<String>) {
        val at = System.currentTimeMillis()
        change(threads(keys), { say(R.string.home_could_read) }) { ThreadChange.Visit(at) }
    }

    fun markUnread(keys: Collection<String>) = change(threads(keys), could(R.plurals.home_could_unread)) { ThreadChange.MarkUnread }

    /** Answers "Woke" without opening the thread. */
    fun clearWoke(key: String) = change(threads(listOf(key)), { say(R.string.home_could_clear) }) { ThreadChange.Visit(System.currentTimeMillis()) }

    fun archive(keys: Collection<String>) {
        val (able, busy) = threads(keys).partition { it.shell.canArchive }
        if (able.isEmpty()) return problem(sayCount(R.plurals.home_could_archive, maxOf(1, busy.size)), say(R.string.home_archive_busy))
        val stay = if (busy.isEmpty()) null else sayCount(R.plurals.home_still_working, busy.size)
        change(able, could(R.plurals.home_could_archive), leaves = true, undo = Undoable.Archive, beside = stay) { ThreadChange.Archive }
    }

    fun delete(keys: Collection<String>) {
        val threads = threads(keys)
        val one = threads.singleOrNull()
        navigator.confirm(
            sayCount(R.plurals.home_delete_ask, threads.size),
            if (one != null) say(R.string.home_delete_one, one.shell.title) else say(R.string.home_delete_many),
            say(R.string.home_delete),
        ) { remove(keys) }
    }

    /** Deletes what the user has already said yes to. Those that are gone leave the selection, and a refused one stays in it. */
    fun remove(keys: Collection<String>) = change(threads(keys), could(R.plurals.home_could_delete), leaves = true, done = { sent ->
        sent.forEach { store.graph.drafts.discard(Drafts.thread(it.thread.environmentId, it.thread.id)) }
        ui.deselect(sent.mapTo(HashSet()) { it.thread.key })
    }) { ThreadChange.Delete }

    fun rename(key: String, title: String) = change(threads(listOf(key)), could(R.plurals.home_could_rename)) { ThreadChange.Rename(title) }

    fun retitle(keys: Collection<String>) {
        val threads = threads(keys).filter { it.shell.titleRegeneration == null }
        if (threads.isEmpty()) return
        Haptics.commit(view)
        store.scope.launch {
            val refused = coroutineScope { threads.map { async { store.changes.retitle(it) } }.awaitAll() }.filterIsInstance<Outcome.Refused>()
            if (refused.isNotEmpty()) scope.launch { problem(sayCount(R.plurals.home_could_title, refused.size), refused[0].reason) }
        }
    }

    fun run(action: RowAction, key: String, anchor: Rect? = null) {
        when (action) {
            RowAction.Settle -> settle(listOf(key), leaves = true)
            RowAction.Unsettle -> unsettle(listOf(key), leaves = true)
            RowAction.Wake -> wake(listOf(key), leaves = true)
            RowAction.Pin -> pin(listOf(key), leaves = true)
            RowAction.Unpin -> unpin(listOf(key), leaves = true)
            RowAction.Archive -> archive(listOf(key))
            RowAction.Copy -> copyLink(key)
            RowAction.Read -> markRead(listOf(key))
            RowAction.Unread -> markUnread(listOf(key))
            RowAction.Delete -> delete(listOf(key))
            RowAction.Snooze, RowAction.Unarchive, RowAction.Discard -> Unit
        }
    }

    // Groups

    fun setGroup(keys: Collection<String>, group: ThreadGroup?) =
        change(threads(keys).filter { it.shell.group?.id != group?.id }, { say(R.string.home_could_group) }) { ThreadChange.SetGroup(group, it.shell.group) }

    private fun groupMembers(groupId: String) = store.snapshot.threads.values.filter { it.shell.group?.id == groupId }

    fun saveGroup(before: ThreadGroup, after: ThreadGroup) {
        // Only what was edited is written, so a rename keeps an icon someone else just chose.
        change(groupMembers(before.id), { say(R.string.home_could_group) }) { thread ->
            val live = checkNotNull(thread.shell.group)
            ThreadChange.SetGroup(live.copy(name = if (after.name == before.name) live.name else after.name, icon = if (after.icon == before.icon) live.icon else after.icon), live)
        }
    }

    fun ungroup(group: ThreadGroup) = change(groupMembers(group.id), { say(R.string.home_could_group) }) { ThreadChange.SetGroup(null, it.shell.group) }

    /** Unpinning reaches members the list hides too, since any of them would bring the group back to Pinned. */
    fun pinGroup(row: HeadingRow) =
        if (row.section == ThreadSection.Pinned) unpin(groupMembers(row.group.id).filter { it.shell.pinnedAt != null }.map { it.key }) else pin(row.threads)

    /** A group sleeps as a whole or not at all. */
    fun snoozeGroup(row: HeadingRow, until: Long) {
        val now = System.currentTimeMillis()
        val refusal = threads(row.threads).firstNotNullOfOrNull { it.shell.snoozeRefusal(now, it.child) }
        if (refusal != null) problem(say(R.string.home_could_snooze_group), refusal.reason) else snooze(row.threads, until)
    }

    // Order

    /** Steps count over the threads of a part, as Home shows them. Null where the user can't change their order, or no server keeps it. */
    fun planner(part: HomePart): MovePlanner? {
        val snapshot = store.snapshot
        val pinned = part == HomePart.Pinned
        val order = if (pinned) ArrangedOrder else snapshot.order?.takeIf { part == HomePart.Finished || part == HomePart.Recent } ?: return null
        return MovePlanner(snapshot.parts[part].orEmpty(), snapshot.threads.values.toList(), pinned, System.currentTimeMillis(), order) { thread ->
            snapshot.machines[thread.environmentId]?.let { it.online && it.mayOperate && it.can(if (pinned) "threadPinReorder" else "threadActiveReorder") } == true
        }
    }

    /** Which of the two steps a thread can take within its part. */
    fun steps(key: String, part: HomePart): Set<Move> {
        if (part == HomePart.Now) return store.atWork().let { all -> setOfNotNull(Move.Up.takeIf { all.indexOf(key) > 0 }, Move.Down.takeIf { all.indexOf(key) in 0..<all.lastIndex }) }
        val planner = planner(part) ?: return emptySet()
        return setOf(Move.Up, Move.Down).filterTo(HashSet()) { planner.can(key, it) }
    }

    fun move(key: String, part: HomePart, move: Move) {
        if (part == HomePart.Now) {
            val all = store.atWork()
            val at = all.indexOf(key)
            val to = if (move == Move.Up) at - 1 else at + 1
            // Agents go on while a menu is open, so the step it offers can be gone by now.
            if (at < 0 || to !in all.indices) return problem(sayCount(R.plurals.home_could_move, 1), null)
            return store.putAtWork(all.toMutableList().apply { add(to, removeAt(at)) })
        }
        val writes = planner(part)?.plan(key, move) ?: return problem(sayCount(R.plurals.home_could_move, 1), null)
        val threads = threads(writes.map { it.key })
        val orderOf = writes.associate { it.key to it.orderKey }
        change(threads, could(R.plurals.home_could_move)) { orderOf.getValue(it.key).let { order -> if (part == HomePart.Pinned) ThreadChange.ReorderPin(order) else ThreadChange.ReorderActive(order) } }
    }

    /** Where a thread goes when it is neither pinned nor asleep nor settled. */
    fun belongs(thread: HomeThread): HomePart {
        val now = System.currentTimeMillis()
        val awake = thread.copy(shell = freeing(thread, now).fold(thread.shell) { shell, step -> step.apply(shell, now, false) })
        val machine = store.snapshot.machines[thread.environmentId]
        val status = awake.shell.status(machine?.here == true, machine?.connecting == true, awake.child, awake.remoteWorking)
        return when (boardSection(awake, status, now, thread.key in store.snapshot.queued)) {
            BoardSection.Now -> HomePart.Now
            BoardSection.Finished -> if (awake.shell.group == null) HomePart.Finished else HomePart.Recent
            null -> HomePart.Recent
        }
    }

    private fun freeing(thread: HomeThread, now: Long) = listOfNotNull(
        ThreadChange.Unpin.takeIf { thread.shell.pinnedAt != null },
        ThreadChange.Unsettle().takeIf { thread.shell.settledOverride == "settled" },
        ThreadChange.Unsnooze.takeIf { thread.shell.isSnoozed(now, thread.child) },
    )

    /**
     * Drops a thread in a part of Home, at a place when that part keeps one. Returns null once
     * done, or what went wrong.
     */
    suspend fun drop(key: String, to: HomePart, move: Move?): String? {
        val thread = thread(key) ?: return say(R.string.home_thread_gone)
        val writes = move?.let { planner(to)?.plan(key, it) }
        val own = writes?.find { it.key == key }?.orderKey
        val now = System.currentTimeMillis()
        val steps = when (to) {
            HomePart.Settled -> listOf(ThreadChange.Settle)
            HomePart.Pinned -> listOf(ThreadChange.Pin(own))
            else -> freeing(thread, now)
        }
        UndoClaims.end(listOf(key))
        UndoClaims.outdated()?.let(navigator::withdraw)
        for (step in steps) (store.changes.send(thread, step) as? Outcome.Refused)?.let { return it.reason }
        for (write in writes.orEmpty()) {
            if (to == HomePart.Pinned && write.key == key && thread.shell.pinnedAt == null) continue
            val target = thread(write.key) ?: continue
            val change = if (to == HomePart.Pinned) ThreadChange.ReorderPin(write.orderKey) else ThreadChange.ReorderActive(write.orderKey)
            (store.changes.send(target, change) as? Outcome.Refused)?.let { return it.reason }
        }
        return null
    }

    // Copying and moving elsewhere

    private fun copy(text: String, said: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Vita Code", text))
        Haptics.commit(view)
        navigator.toast(said)
    }

    fun copyLink(key: String) {
        val thread = thread(key) ?: return
        Haptics.commit(view)
        copyThreadLink(store.graph, thread.environmentId, thread.id, thread.shell.title) { navigator.toast(it) }
    }

    fun openPull(row: ThreadRow) {
        val thread = thread(row.key) ?: return
        val pulls = thread.shell.pulls.ifEmpty { listOfNotNull(thread.shell.branchPullRequest) }
        if (pulls.size == 1) openPull(row, pulls[0]) else if (pulls.isNotEmpty()) navigator.choosePull(row.title, pulls) { openPull(row, it) }
    }

    fun openPull(row: ThreadRow, pull: PullRequestLink) {
        val projectId = pull.projectId ?: thread(row.key)?.shell?.projectId ?: return
        navigator.open(Route.PullRequest(row.environmentId, projectId, pull.repository, pull.number, pull.snapshot?.title.orEmpty(), pull.host, pull.url))
    }

    fun openIssue(row: ThreadRow) {
        if (row.issues.size == 1) openIssue(row, row.issues[0]) else if (row.issues.isNotEmpty()) navigator.chooseIssue(row.title, row.issues) { openIssue(row, it) }
    }

    private fun openIssue(row: ThreadRow, issue: IssueLink) {
        navigator.open(Route.Issue(row.environmentId, issue.projectId, issue.tracker, issue.scope, issue.key, issue.title, issue.host))
    }

    private fun request(environmentId: String, method: String, payload: JsonObject, failed: String, then: (JsonObject?) -> Unit) {
        store.scope.launch {
            val answer = store.changes.ask(environmentId, method, payload)
            scope.launch { answer.fold({ then(it.obj()) }, { problem(failed, it.message) }) }
        }
    }

    fun moveToProject(key: String, projectId: String?) {
        val thread = thread(key) ?: return
        request(thread.environmentId, "threads.moveWorkspace", buildJsonObject {
            put("threadId", thread.id)
            putJsonObject("target") {
                put("type", if (projectId == null) "scratch" else "project")
                if (projectId != null) put("projectId", projectId)
            }
        }, sayCount(R.plurals.home_could_move, 1)) { navigator.toast(say(R.string.home_moved)) }
    }

    fun turnIntoProject(key: String) {
        val thread = thread(key) ?: return
        request(thread.environmentId, "projects.createFromThread", buildJsonObject { put("threadId", thread.id) }, say(R.string.home_could_project)) { navigator.toast(say(R.string.home_project_made)) }
    }

    fun continueElsewhere(environmentId: String, threadId: String) {
        val machine = machine(environmentId) ?: return
        navigator.moveToComputer(store.graph, machine.connection, threadId)
    }

    // Unsent tasks

    fun openUnsent(row: UnsentRow, origin: Rect?, radius: Float) {
        val resume = row.resume
        if (resume != null) {
            val graph = store.graph
            val computer = graph.environments.connections.value.orEmpty().find { it.saved.pairing == resume.pairing } ?: return
            when (resume) {
                is ResumeDraft.Reply -> if (computer.scopes.value.canReadChats() && computer.mayKeep(resume.threadId)) {
                    frame.returnTo = threadKey(computer.id, resume.threadId).takeIf { ui.searching || frame.returnTo == it }
                    navigator.open(Route.Thread(computer.id, resume.threadId, row.project), origin, radius)
                }
                is ResumeDraft.Issue -> if (graph.issueDrafts.all.value.orEmpty().any { it.address == resume.address }) {
                    navigator.sheet { close -> LocalHomeSlots.current.issueDraft(resume.address, close) }
                }
                is ResumeDraft.Schedule -> if (graph.scheduledDrafts.all.value.orEmpty().any { it.pairing == resume.pairing && it.commandId == resume.commandId }) {
                    navigator.open(Route.Settings("scheduled-tasks/draft/${resume.commandId}", computer.id), origin, radius)
                }
                is ResumeDraft.Workflow -> navigator.sheet { close -> LocalHomeSlots.current.workflowDraft(resume.pairing, resume.draftId, close) }
            }
            return
        }
        if (row.draft) return navigator.open(Route.NewThread(draftId = row.id.removePrefix("task:")), origin, radius)
        scope.launch {
            val draft = store.graph.outbox.recall(row.id) ?: return@launch navigator.toast(say(R.string.home_already_sending))
            navigator.open(Route.NewThread(draftId = draft.key.removePrefix("task:")), origin, radius)
        }
    }

    fun previewDraft(row: UnsentRow, discarding: Boolean = false) {
        navigator.previewDraft(store.graph, row, discarding) { openUnsent(row, null, 0f) }
    }

    /** A queued task is held while the question is open, so a reconnect cannot send what is being deleted. */
    fun discardUnsent(row: UnsentRow) {
        if (row.draft) return previewDraft(row, discarding = true)
        holdUnsent(row, true)
        navigator.ask(
            say(R.string.home_unsent_delete_ask),
            say(R.string.home_unsent_delete_about, row.title),
            say(R.string.home_delete),
            onClosed = { confirmed -> if (confirmed) removeUnsent(row) else holdUnsent(row, false) },
        )
    }

    fun holdUnsent(row: UnsentRow, held: Boolean) {
        if (!row.draft) store.scope.launch { store.graph.outbox.hold(row.id, held) }
    }

    fun removeUnsent(row: UnsentRow) {
        if (row.draft) return
        val key = "unsent:${row.id}"
        store.scope.launch {
            ui.leaving[key] = Unit
            delay(LeaveMs)
            store.graph.outbox.discard(row.id)
            delay(400)
            ui.leaving.remove(key)
        }
    }

    // Computers out of reach

    /** Does not wait for the next attempt. Without an [environmentId] all of them are tried. */
    fun reconnect(environmentId: String?) {
        Haptics.tick(view)
        val environments = store.graph.environments
        environmentId?.let(environments::find)?.wake() ?: environments.wakeAll()
    }

    // Machines under pressure

    fun hidePressure(notes: List<PressureNote>, how: HidePressure) {
        val prefs = store.graph.prefs
        prefs[HomePrefs.hiddenPressure] = hidePressure(prefs[HomePrefs.hiddenPressure], notes.map { Triple(it.environmentId, it.pressure, it.kinds) }, how, System.currentTimeMillis())
    }

    /** Ends the turn that is running. The thread stays and can go on. */
    fun stop(key: String) {
        val thread = thread(key) ?: return
        val run = thread.shell.activeRunId ?: return
        Haptics.commit(view)
        request(thread.environmentId, "orchestration.dispatchCommand", buildJsonObject {
            put("type", "run.interrupt")
            put("commandId", UUID.randomUUID().toString())
            put("threadId", thread.id)
            put("runId", run)
            put("holdQueue", true)
        }, say(R.string.home_could_stop)) { }
    }

    /** Opens the thread with an answer already being written. The composer there takes it up. */
    fun draftReply(card: HomeCard, origin: Rect?, radius: Float) {
        val (environmentId, threadId) = card.row.environmentId to card.row.threadId
        store.graph.smart.draftReply(Drafts.thread(environmentId, threadId), ThreadKey(environmentId, threadId))
        open(card.row, origin, radius)
    }

    fun forceStop(environmentId: String, agent: PressureNote.Agent) {
        val threadId = agent.threadId ?: return
        navigator.confirm(say(R.string.home_stop_ask), say(R.string.home_stop_about, agent.name), say(R.string.home_stop)) {
            request(environmentId, "orchestration.forceStopThread", buildJsonObject {
                put("threadId", threadId)
                if (agent.runId != null) put("runId", agent.runId)
            }, say(R.string.home_could_stop)) { navigator.toast(say(R.string.home_stopped)) }
        }
    }

    /** Has a machine prepare a session for looking into an issue with it, and opens a task with the prompt. */
    fun triage() {
        val machine = store.snapshot.machines.values.filter { it.online && it.mayOperate && it.can("triage", assumed = false) }.let { able ->
            able.find { it.id == store.state.value.machine } ?: able.firstOrNull()
        } ?: return problem(say(R.string.home_could_prepare), say(R.string.home_triage_none))
        val command = "npx t3 triage"
        fun failed(reason: String?) {
            Haptics.reject(view)
            navigator.toast(sayBoth(reason ?: say(R.string.home_could_prepare), say(R.string.home_triage_instead, command, machine.label)), say(R.string.home_copy)) { copy(command, say(R.string.home_command_copied)) }
        }
        navigator.toast(say(R.string.home_preparing_on, machine.label))
        store.scope.launch {
            val project = store.changes.ask(machine.id, "projects.ensureScratch").getOrElse { error -> return@launch scope.launch { failed(error.message) }.let { } }
            val prompt = store.changes.ask(machine.id, "server.prepareTriage", store.graph.environments.client.forTriage()).getOrElse { error -> return@launch scope.launch { failed(error.message) }.let { } }
            scope.launch {
                // The user has gone somewhere else, so nothing opens over it.
                if (!frame.covered) navigator.open(Route.NewThread(machine.id, project.obj()?.get("projectId").str(), prompt.obj()?.get("prompt").str()))
            }
        }
    }
}

/** A snooze that only ends by hand. */
internal const val Forever = IndefiniteSnooze
