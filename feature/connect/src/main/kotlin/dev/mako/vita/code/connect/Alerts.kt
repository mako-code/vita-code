package dev.mako.vita.code.connect

import android.content.res.Resources
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.data.AlertChoice
import dev.mako.vita.protocol.BackgroundTask
import dev.mako.vita.protocol.ChildRequest
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.subagentAsk
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How long the phone stays connected after it is put away. */
@Serializable
enum class Keep {
    @SerialName("working") WhileWorking,
    @SerialName("always") Always,
}

object AlertPrefs {
    val alerts = pref("agentAlertsEnabled", false)
    /** Alerts for what an agent asks. */
    val whenNeeded = pref("agentAlertsWhenNeeded", true)

    /** No alerts for what is simply done. */
    val onlyWhenNeeded = pref("agentAlertsOnlyWhenNeeded", false)

    /** A turn of the main session is done when it ends, also while subagents or background tasks still run. */
    val mainSession = pref("agentAlertsMainSession", false)

    /** The last picture a finished agent showed stands in its alert. */
    val picture = pref("agentAlertsPicture", true)
    val ongoing = pref("ongoingAgentActivityEnabled", true)
    val keep = pref("backgroundConnection", Keep.WhileWorking)

    /** The computers wake this phone through a push service. Off until the user turns it on. */
    val push = pref("agentAlertsPush", false)

    /** Alerts are silent from [quietFrom] until [quietUntil], both in minutes of the day. */
    val quiet = pref("quietHours", false)
    val quietFrom = pref("quietHoursFrom", 22 * 60)
    val quietUntil = pref("quietHoursUntil", 7 * 60)

    /** Ids of the last alerts shown, so a restart never shows one twice. */
    val shown = pref("shownAlertIds", emptyList<String>())

    /** Those of [shown] that do not stand in the shade yet, since their words are still read. A restart tells them after all. */
    val untold = pref("untoldAlertIds", emptyList<String>())
}

/** Whether [minute] of the day lies between [from] and [until], which may be on the next day. The same time twice is a whole day. */
fun isQuiet(minute: Int, from: Int, until: Int): Boolean = if (from < until) minute in from..<until else minute >= from || minute < until

enum class Phase(val priority: Int) {
    Approval(0), Input(0), Failed(1), Starting(2), Running(2), Completed(3);

    val needsUser: Boolean get() = this == Approval || this == Input
    val finished: Boolean get() = this == Completed || this == Failed
}

/** What a thread wants of the user. A task it left running, such as a sign-in, can ask without a [request]. */
private class Ask(val phase: Phase, val id: String, val at: Long?, val request: PendingRequest? = null)

private fun ThreadShell.requestAsk(): Ask? = pendingRuntimeRequest?.takeIf { it.kind != "auth_refresh" }?.let {
    Ask(if (it.kind == "user_input") Phase.Input else Phase.Approval, it.id, it.createdAt, it)
}

/** The task that has waited longest, whatever order the computer names them in. */
private fun ThreadShell.taskAsk(): Ask? {
    if (pendingBackgroundTasks.isEmpty()) return null
    val task = pendingBackgroundTasks.asSequence().filter { it.needsUserAction }
        .minWithOrNull(compareBy<BackgroundTask>({ it.needsUserActionAt ?: Long.MAX_VALUE }, { it.taskId }))
        ?: return null
    return Ask(Phase.Input, "task/${task.taskId}", task.needsUserActionAt)
}

private fun ThreadShell.ownAsk(): Ask? = requestAsk() ?: taskAsk()

/** The same of a child. Its request no longer counts when nobody waits for the answer, but a task of it still can. */
private fun ThreadShell.childAsk(): Ask? = when (subagentAsk()) {
    null -> null
    ChildRequest.Approval, ChildRequest.Input -> requestAsk()
    ChildRequest.UserOnlyInput -> requestAsk()?.takeIf { it.request?.userOnly == true } ?: taskAsk()
}

/** What an agent is doing, for alerts. Null when there is nothing to tell. With [mainSession] what it has started and still runs does not count. */
fun phaseOf(thread: ThreadShell, child: ThreadShell? = null, mainSession: Boolean = false): Phase? {
    // A parent can finish its own turn while an agent it started waits for the user.
    (thread.ownAsk() ?: child?.childAsk())?.let { return it.phase }
    return when (thread.activityRunStatus ?: thread.status) {
        "preparing", "starting" -> Phase.Starting
        "running", "waiting" -> Phase.Running
        "completed" -> if (!mainSession && thread.pendingBackgroundTasks.any { it.kind == "subagent" || it.awaited }) Phase.Running else Phase.Completed
        "failed" -> Phase.Failed
        else -> null
    }
}

data class Alert(
    val id: String,
    val environmentId: String,
    val threadId: String,
    val phase: Phase,
    val title: String,
    val project: String,
    val at: Long,
    val requestId: String? = null,
    /** The thread that holds the request, which can be an agent this thread started. */
    val requestThreadId: String = threadId,
    /** Tells one question from the next, also where a task asks and there is no request to answer. */
    val asks: String? = requestId,
    val projectId: String? = null,
) {
    /** Push wakes the same watcher. A child's question belongs to the thread shown in the alert. */
    fun allowed(choice: AlertChoice) = choice.of(environmentId, threadId, projectId).allows(phase.needsUser)

    /** Where Android keeps the sound of it. Finished work can be quieter than what waits for the user. */
    val channel: String get() = if (phase == Phase.Completed) FinishedChannel else AlertChannel
}

sealed interface AlertChange {
    data class Post(val alert: Alert) : AlertChange

    /** Nothing about this thread needs saying any more. */
    data class Clear(val environmentId: String, val threadId: String) : AlertChange
}

/** What an alert says that was posted before the app was ended and still stands. */
data class StandingAlert(val threadId: String, val phase: Phase, val requestId: String?, val at: Long)

/**
 * With [helped] the turn itself is over and only what it has started still runs. [over] is the end of the turn that was
 * already seen as done, which stays so while something else is asked in between.
 */
private data class Seen(val phase: Phase?, val requestId: String?, val finishedAt: Long?, val visitedAt: Long?, val helped: Boolean = false, val over: Long? = null)

/**
 * Turns thread lists into alerts. Only a change is news: what was already so when a machine was first
 * heard, or was said before, stays quiet.
 */
class AlertRules(shown: List<String> = emptyList(), untold: List<String> = emptyList()) {
    private val shownIds = ArrayDeque(shown)

    /** Alerts that were given out and not [told] yet. Words come from other threads, so this has a lock of its own. */
    private val untoldIds = LinkedHashSet(untold)
    private val before = HashMap<String, Map<String, Seen>>()

    /** The list each computer had when the app was ended, until it is heard for the first time. */
    private val saved = HashMap<String, Shell>()

    /** When the last turn of each thread ended and what it asks, as far as T3 Code tells of that by itself. */
    private val marks = HashMap<String, Map<String, Pair<Long?, String?>>>()
    private val moved = HashSet<String>()

    /** When each computer's list was last read. */
    private val heard = HashMap<String, Long>()
    val shown: List<String> get() = shownIds.toList()
    val untold: List<String> get() = synchronized(untoldIds) { untoldIds.toList() }

    /** The alert with this [id] stands in the shade, or nobody needs it any more. False when that was known. */
    fun told(id: String): Boolean = synchronized(untoldIds) { untoldIds.remove(id) }

    fun forget(environmentId: String) {
        saved.remove(environmentId)
        before.remove(environmentId)
        marks.remove(environmentId)
        heard.remove(environmentId)
        moved -= environmentId
    }

    /**
     * Whether the last list of a computer showed something that a push tells of: a turn had ended, an agent asked or got its
     * answer. That holds also where no alert follows, as in a side chat, for a turn the user stopped, or for one whose agent
     * waits for its helpers. What the helpers do themselves is not told, and neither is what was read at the computer.
     */
    fun moved(environmentId: String): Boolean = environmentId in moved

    /**
     * With [newsSince] somebody has said that there is news since then, by the machine's clock. What happened after it is
     * told even when this is the first list there is, as after a start. Only that one asks for the alerts that are [standing]
     * from before. They say how it was with their threads, so what was answered or read since goes, and what came instead is told.
     *
     * The list that was saved before a restart is no news either, but it says what is: a request that is not in it, and a turn
     * that was at work in it and ended a moment ago. So does an alert that was never [told].
     */
    fun update(environmentId: String, shell: Shell, now: Long, onlyWhenNeeded: Boolean, whenNeeded: Boolean = true, newsSince: Long? = null, mainSession: Boolean = false, standing: () -> List<StandingAlert> = { emptyList() }): List<AlertChange> {
        // Rows from before a reconnect are history, not news.
        if (!shell.live) {
            if (environmentId !in before && shell.sequence >= 0) saved[environmentId] = shell
            return emptyList()
        }
        val previous = before[environmentId]
        val kept = saved.remove(environmentId)?.takeIf { previous == null }
        val keptChildren = kept?.let(::childRequests).orEmpty()
        val late = if (previous == null) untold.filter { it.startsWith("$environmentId/") } else emptyList()
        val left = if (previous == null) standing().associateBy { it.threadId } else emptyMap()
        val children = childRequests(shell)
        val next = HashMap<String, Seen>()
        val changes = ArrayList<AlertChange>()
        for (thread in shell.threads.values) {
            if (!thread.lineage.listed || thread.archivedAt != null || thread.deletedAt != null) continue
            val child = children[thread.id]
            val seen = seenOf(thread, child, mainSession)
            val phase = seen.phase
            val holder = holderOf(thread, child)
            val ask = askOf(thread, child)
            val request = ask?.request
            val earlier = previous?.get(thread.id)
            val stood = left[thread.id]
            val keptSeen = kept?.threads?.get(thread.id)?.let { seenOf(it, keptChildren[it.id], mainSession) }
            next[thread.id] = seen.copy(over = if (phase?.finished == true) seen.finishedAt else earlier?.over ?: keptSeen?.finishedAt?.takeIf { keptSeen.phase?.finished == true })
            val since = kept != null && changed(keptSeen, seen, now)
            // Whether this phone itself knows that there is something new, without anybody having said so.
            val known = stood != null || since || late.any { it.startsWith("$environmentId/${thread.id}/") }
            // An alert of an earlier version did not say which task asked.
            val old = earlier ?: stood?.let { Seen(it.phase, it.requestId ?: seen.requestId.takeIf { _ -> it.phase == Phase.Input && phase == Phase.Input }, it.at.takeIf { seen.finishedAt != null }, thread.lastVisitedAt?.takeIf { read -> read < it.at }) } ?: keptSeen?.takeIf { since && it.helped } ?: Seen(null, null, null, null).takeIf { previous == null && (newsSince != null || known) }
            if (old != null && settled(old, seen)) changes += AlertChange.Clear(environmentId, thread.id)
            if (previous == null && newsSince == null && !known || phase == null || phase.needsUser && !whenNeeded) continue
            val at = when {
                phase.needsUser -> if (old != null && old.phase?.needsUser == true && old.requestId == seen.requestId) continue else ask?.at ?: now
                !phase.finished -> continue
                // It began and ended between two lists. One that ended before the last of them only came back, as from the archive.
                old == null -> if ((seen.finishedAt ?: 0) > (heard[environmentId] ?: Long.MAX_VALUE) && !(phase == Phase.Completed && (onlyWhenNeeded || thread.latestRunQuiet))) seen.finishedAt!! else continue
                // Its end was known before something else was asked, and that was answered since.
                old.over != null && old.over == seen.finishedAt || old.phase?.finished == true && old.finishedAt == seen.finishedAt -> continue
                phase == Phase.Completed && (onlyWhenNeeded || thread.latestRunQuiet) -> continue
                else -> thread.latestRunCompletedAt ?: now
            }
            // What ended while the phone was away is told as soon as it is back, unless it was read meanwhile. A push tells of it however late.
            // Whoever read a turn while its helpers still ran, and not since, has not read that all of it is over.
            val unread = (thread.lastVisitedAt ?: 0) < at || old?.helped == true && old.finishedAt == seen.finishedAt && old.visitedAt == seen.visitedAt
            val announced = newsSince != null && at >= newsSince
            if (phase.finished && (!unread || !announced && now - at > AwayMs)) continue
            if (previous == null && !known && at < newsSince!!) continue
            val id = "$environmentId/${thread.id}/$phase/${request?.id ?: ask?.let { "${it.id}/$at" } ?: at}"
            if (id in shownIds) {
                if (id !in late) continue
            } else {
                shownIds += id
                while (shownIds.size > RememberedIds) shownIds.removeFirst()
            }
            synchronized(untoldIds) {
                untoldIds += id
                while (untoldIds.size > RememberedIds) untoldIds.remove(untoldIds.first())
            }
            changes += AlertChange.Post(
                Alert(id, environmentId, thread.id, phase, thread.title, shell.projects[thread.projectId]?.title.orEmpty(), at, request?.id, holder.id, ask?.id, thread.projectId),
            )
        }
        // What was answered or read since needs no telling any more.
        if (late.isNotEmpty()) (late - changes.mapNotNull { (it as? AlertChange.Post)?.alert?.id }.toSet()).forEach(::told)
        (previous ?: left).keys.filter { it !in next }.forEach { changes += AlertChange.Clear(environmentId, it) }
        before[environmentId] = next
        heard[environmentId] = now
        val told = shell.threads.values.filter { it.lineage.relationshipToParent != "subagent" }
        val marked = told.associate { it.id to (it.latestRunCompletedAt to it.pendingRuntimeRequest?.takeIf { asked -> asked.kind != "auth_refresh" }?.id) }
        val earlier = marks.put(environmentId, marked)
        val news = if (earlier != null) marked.any { (id, mark) -> mark != (earlier[id] ?: (null to null)) }
        else newsSince != null && told.any { maxOf(it.latestRunCompletedAt ?: 0, it.pendingRuntimeRequest?.createdAt ?: 0) >= newsSince }
        if (news) moved += environmentId else moved -= environmentId
        return changes
    }

    private fun holderOf(thread: ThreadShell, child: ThreadShell?) = if (thread.ownAsk() != null || child?.childAsk() == null) thread else child

    private fun askOf(thread: ThreadShell, child: ThreadShell?) = thread.ownAsk() ?: child?.childAsk()

    private fun seenOf(thread: ThreadShell, child: ThreadShell?, mainSession: Boolean): Seen {
        val phase = phaseOf(thread, child, mainSession)
        return Seen(phase, askOf(thread, child)?.id, thread.latestRunCompletedAt, thread.lastVisitedAt, helped = phase == Phase.Running && (thread.activityRunStatus ?: thread.status) == "completed")
    }

    /** Whether [seen] is news to somebody who has only the list from before a restart, where the thread was as [kept] says. */
    private fun changed(kept: Seen?, seen: Seen, now: Long): Boolean = when {
        seen.phase?.needsUser == true -> kept?.phase?.needsUser != true || kept.requestId != seen.requestId
        // An agent that waits for the user stays blocked however long that takes. What ended long ago is history.
        seen.phase?.finished == true -> kept?.phase?.finished == false && seen.finishedAt != null &&
            // Its helpers were still at work, however long ago the turn itself ended.
            now - seen.finishedAt <= if (kept.helped && kept.finishedAt == seen.finishedAt) AwayMs else FreshMs
        else -> false
    }

    private fun settled(old: Seen, now: Seen): Boolean =
        (old.phase?.needsUser == true && (now.phase?.needsUser != true || now.requestId != old.requestId)) ||
            // Read on another device, or a new turn began.
            (old.phase?.finished == true && (now.phase != old.phase || now.visitedAt != old.visitedAt && (now.visitedAt ?: 0) >= (now.finishedAt ?: 0)))

    private companion object {
        const val RememberedIds = 64
        const val FreshMs = 10 * 60_000L

        /** About a night. What is older than that is no news any more. */
        const val AwayMs = 12 * 3_600_000L
    }
}

private fun childRequests(shell: Shell): Map<String, ThreadShell> {
    val waiting = shell.threads.values.filter { it.lineage.relationshipToParent == "subagent" && it.childAsk() != null }
    if (waiting.isEmpty()) return emptyMap()
    return waiting.sortedByDescending { it.childAsk()?.at ?: Long.MAX_VALUE }.associateBy { it.lineage.rootThreadId ?: it.lineage.parentThreadId.orEmpty() }
}

data class ActivityRow(val environmentId: String, val threadId: String, val title: String, val project: String, val phase: Phase, val since: Long?, val runId: String? = null)

/** Every running agent in one place, for the ongoing notification and the widget. */
data class ActivityCard(val rows: List<ActivityRow>, val active: Int, val attention: Int) {
    val lead: ActivityRow get() = rows.first()
    private val failed = rows.count { it.phase == Phase.Failed }

    fun summary(text: Resources): String = when {
        rows.size == 1 -> lead.title
        attention > 0 -> text.getQuantityString(R.plurals.connect_need_you, attention, attention)
        failed > 0 -> text.getQuantityString(R.plurals.connect_failed, failed, failed)
        else -> text.getQuantityString(R.plurals.connect_working, active, active)
    }

    /** Seven letters or fewer, for the status bar. */
    fun chip(text: Resources): String = when {
        lead.phase == Phase.Approval -> text.getString(R.string.connect_chip_approve)
        lead.phase == Phase.Input -> text.getString(R.string.connect_chip_answer)
        active > 1 -> text.getString(R.string.connect_chip_live, if (active > 9) "9+" else active.toString())
        else -> text.getString(R.string.connect_chip_working)
    }
}

const val CardRows = 5
private const val FinishedStaysMs = 15 * 60_000L

/** Null when no agent is at work, whatever finished a moment ago. It has room for [most] rows. */
fun activityCard(shells: Map<String, Shell>, now: Long, most: Int = CardRows): ActivityCard? {
    val rows = shells.flatMap { (environmentId, shell) ->
        val children = childRequests(shell)
        shell.threads.values.mapNotNull { thread ->
            if (!thread.lineage.listed || thread.archivedAt != null || thread.deletedAt != null) return@mapNotNull null
            val phase = phaseOf(thread, children[thread.id]) ?: return@mapNotNull null
            val finished = thread.latestRunCompletedAt ?: 0
            if (phase.finished && now - finished > FinishedStaysMs) return@mapNotNull null
            val since = if (phase.finished) finished else thread.activityRunStartedAt ?: thread.latestRunStartedAt
            ActivityRow(environmentId, thread.id, thread.title, shell.projects[thread.projectId]?.title.orEmpty(), phase, since,
                if (phase.finished) thread.latestRunId else thread.activeRunId)
        }
    }
    val active = rows.filter { !it.phase.finished }.sortedWith(compareBy({ it.phase.priority }, { it.since ?: Long.MAX_VALUE }))
    if (active.isEmpty()) return null
    val finished = rows.filter { it.phase.finished }.sortedByDescending { it.since }
    return ActivityCard((active + finished).take(most), active.size, active.count { it.phase.needsUser })
}
