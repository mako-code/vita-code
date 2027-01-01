package dev.mako.vita.code.home

import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.IssueAddress
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.data.SwipeAction
import dev.mako.vita.code.data.SwipeActions
import dev.mako.vita.code.data.AlertChoice
import dev.mako.vita.code.data.ThreadAlerts
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.chats.asked
import dev.mako.vita.code.ui.sayBytes
import dev.mako.vita.code.ui.sayCores
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.SectionCount
import dev.mako.vita.protocol.GroupDifferences
import dev.mako.vita.protocol.HiddenSignal
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.IssueLink
import dev.mako.vita.protocol.MessageMatch
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.askedAt
import dev.mako.vita.protocol.canArchive
import dev.mako.vita.protocol.canMarkRead
import dev.mako.vita.protocol.canMarkUnread
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.lastActivityAt
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.pullBadge
import dev.mako.vita.protocol.replyEnd
import dev.mako.vita.protocol.showsWoke
import dev.mako.vita.protocol.snoozeRefusal
import dev.mako.vita.protocol.status
import dev.mako.vita.protocol.wakeLabel
import dev.mako.vita.protocol.workingSince

/** Something a swipe or a big menu button does to a thread. */
internal enum class RowAction(@param:StringRes val label: Int, val icon: String) {
    Settle(R.string.home_settle, Icons.Settle),
    Unsettle(R.string.home_reopen, Icons.Reopen),
    Snooze(R.string.home_snooze, Icons.Snooze),
    Wake(R.string.home_wake, Icons.Wake),
    Pin(R.string.home_pin, Icons.Pin),
    Unpin(R.string.home_unpin, Icons.Unpin),
    Archive(R.string.home_archive, Icons.Archive),
    Copy(R.string.home_copy_link, Icons.Link),
    Read(CoreR.string.core_menu_read, Icons.Eye),
    Unread(R.string.home_mark_unread, Icons.Unread),
    Unarchive(R.string.home_unarchive, Icons.Unarchive),
    Delete(R.string.home_delete, Icons.Trash),
    Discard(R.string.home_discard, Icons.Trash),
}

internal object HomeIcons {
    const val Undo = Icons.Undo
    const val Reply = Icons.Reply
    const val Sun = Icons.Wake
    const val Unpin = Icons.Unpin
    const val Unread = Icons.Unread
    const val Warning = Icons.Warning
    const val Queue = Icons.Queue
    const val Offline = Icons.Offline
    const val Handle = Icons.Handle
    const val Select = Icons.Select
    const val Group = Icons.Group
    const val Handoff = Icons.Handoff
    const val Agents = Icons.Agents
    const val Person = Icons.Person
    const val Up = Icons.Up
    const val Laptop = Icons.Laptop
    const val Server = Icons.Server
    const val Desktop = Icons.Desktop
    const val Box = Icons.Mini
    const val Cloud = Icons.Cloud
    const val Down = Icons.Down
}

/**
 * What a swipe does. Pulled to the left a row shows [second] and [first], pulled to the right [across]. [first] and [across]
 * also run when the row is pulled all the way. While [across] is [held], it cannot be done now: the row gives way a little and says why.
 */
@Immutable
internal data class RowSwipe(val first: RowAction?, val second: RowAction?, val across: RowAction? = null, val held: Boolean = false) {
    val actions: List<RowAction> get() = listOfNotNull(second, first)

    /** All of it by name, for whoever does not swipe. */
    val spoken: List<RowAction> get() = listOfNotNull(first, second, across.takeIf { !held }).distinct()
}

/** The project without a name of its own has one in every language. */
internal val ProjectShell.shownTitle: String get() = if (isScratch && !hasCustomTitle) say(R.string.home_no_project) else title

/** What the tile of a row stands for: a [project] and what its [thread] does, or the [letter] somebody gave a group. */
@Immutable
internal data class ProjectMark(val letter: String, val color: String? = null, val project: TileProject? = null, val thread: TileThread? = null, /** Belongs to no project. */ val none: Boolean = false) {
    companion object {
        fun of(environmentId: String, project: ProjectShell?): ProjectMark {
            if (project == null || project.isScratch) return ProjectMark("·", none = true)
            val key = environmentId to project.id
            made[key]?.let { (of, mark) -> if (of === project) return mark }
            return ProjectMark("", project = project.tile(environmentId)).also { made[key] = project to it }
        }

        /** Every row asks with every update, and a project hardly ever changes. */
        private val made = lately<Pair<String, String>, Pair<ProjectShell, ProjectMark>>(500)

        fun of(group: ThreadGroup) = ProjectMark(group.icon?.emoji ?: group.icon?.text ?: "", group.icon?.color)
    }
}

/** What stands in the place of the time. [since] adds a running clock, and [running] is the sentence it stands in. */
@Immutable
internal data class RowStatus(val text: String, val kind: ThreadStatus, val since: Long? = null, val woke: Boolean = false, @param:StringRes val running: Int = R.string.home_status_working_for) {
    /** A whole sentence about what the user should do. It leads the second line, and the time stays. */
    val asks: Boolean get() = kind == ThreadStatus.Approval || kind == ThreadStatus.Input || kind == ThreadStatus.Action || kind == ThreadStatus.Request
}

/**
 * Which facts tell the rows of a list apart. In the default layout a fact that is the same
 * everywhere is left out. A layout of the user's own shows what it names.
 */
@Immutable
internal data class RowVariety(val providers: Boolean, val own: Boolean)

@Immutable
internal data class ThreadRow(
    val key: String,
    val environmentId: String,
    val threadId: String,
    val section: ThreadSection,
    val title: String,
    val status: RowStatus?,
    val time: String,
    /** The error of a failed run, or the message a search found. */
    val note: String?,
    /** The message a search result opens at. */
    val messageId: String?,
    val mark: ProjectMark,
    /** Empty while the computer has not told its projects. */
    val project: String,
    val machine: String?,
    val branch: String?,
    val worktree: Boolean,
    val pull: PullBadge?,
    val issues: List<IssueLink>,
    val providers: List<String>,
    val subagents: Int,
    val pinned: Boolean,
    val queued: Boolean,
    /** Settled or snoozed here, but the server does not know yet. */
    val pending: Boolean,
    val pressure: String?,
    val unread: Boolean,
    /** From a machine that is still catching up. */
    val stale: Boolean,
    val retitling: Boolean,
    val group: GroupDifferences?,
    val lastOfGroup: Boolean,
    val swipe: RowSwipe?,
    /** Not on the server yet, so nothing can be done to it. */
    val launching: Boolean,
    /** Whether the layout is the user's own, which shows every fact it names. */
    val ownLayout: Boolean = false,
    /** Listed in its project's folder, which already shows the project. */
    val inFolder: Boolean = false,
    /** What a search looks for. The words that match stand out. */
    val sought: String? = null,
    val draft: String? = null,
    val alerts: ThreadAlerts = ThreadAlerts.All,
    /** The end of the agent's last reply, in plain words. */
    val said: String? = null,
    /** The same project lies on another computer as well, so its name alone does not say where this is. */
    val twofold: Boolean = false,
    /** The list is narrowed to its project, whose name stands over all of it. */
    val narrowed: Boolean = false,
    /** A finishing board card can still refer to the run it just showed. */
    val runId: String? = null,
) {
    val slim: Boolean get() = section == ThreadSection.Snoozed || section == ThreadSection.Settled
}

/** Everything a row needs to know about its machine. */
internal class RowContext(
    val machine: Machine,
    val showMachine: Boolean,
    val variety: RowVariety,
    val swipes: SwipeActions,
    val now: Long,
    val queued: Set<String>,
    val pending: Set<String>,
    val stale: Boolean,
    val launching: Set<String>,
    val pullStates: Map<String, String> = emptyMap(),
    /** Names of projects that lie on more than one computer. */
    val twofold: Set<String> = emptySet(),
    val replies: Map<String, String> = emptyMap(),
    val alerts: AlertChoice = AlertChoice(),
    /** The list holds the threads of one project only. */
    val narrowed: Boolean = false,
) {
    val providers: Map<String, ServerProvider> = machine.providers.associateBy { it.instanceId }

    fun copy(variety: RowVariety) = RowContext(machine, showMachine, variety, swipes, now, queued, pending, stale, launching, pullStates, twofold, replies, alerts, narrowed)
}

internal fun threadRow(
    thread: HomeThread,
    section: ThreadSection,
    context: RowContext,
    group: GroupDifferences? = null,
    lastOfGroup: Boolean = false,
    hideWake: Boolean = false,
    match: MessageMatch? = null,
    sought: String? = null,
): ThreadRow {
    val shell = thread.shell
    val machine = context.machine
    val now = context.now
    val slim = section == ThreadSection.Snoozed || section == ThreadSection.Settled
    val kind = shell.status(machine.here, machine.connecting, thread.child, thread.remoteWorking)
    val woke = !slim && shell.showsWoke(now, thread.child)
    val project = machine.shell.projects[shell.projectId]
    val launching = thread.key in context.launching
    val status = when {
        slim && kind != ThreadStatus.Working -> null
        woke && (kind == ThreadStatus.Ready || kind == ThreadStatus.Done) -> RowStatus(say(R.string.home_status_woke), ThreadStatus.Done, woke = true)
        else -> statusOf(kind, thread, machine)
    }
    val at = if (section == ThreadSection.Settled) shell.settledAt ?: shell.lastActivityAt else shell.lastActivityAt
    val culprit = machine.pressure?.takeIf { machine.online }?.culprit(shell.id)
    val excerpt = match?.snippet?.replace('\n', ' ')
    val runtime = if (shell.latestRunId != null) shell.providerInstanceId else shell.modelSelection.instanceId
    return ThreadRow(
        key = thread.key,
        runId = shell.activeRunId ?: shell.latestRunId.takeUnless { kind == ThreadStatus.Working },
        environmentId = thread.environmentId,
        threadId = shell.id,
        section = section,
        title = shell.title,
        status = status,
        time = when {
            section == ThreadSection.Snoozed -> if (hideWake) "" else wakeLabel(shell.snoozedUntil ?: 0, now)
            // Since when it waits for an answer says more than when it last did something.
            status?.asks == true -> ago(thread.askedAt, now)
            else -> ago(at, now)
        },
        alerts = context.alerts.of(thread.environmentId, shell.id, shell.projectId),
        draft = context.replies[Drafts.thread(thread.environmentId, shell.id)],
        note = excerpt ?: shell.lastError?.takeIf { kind == ThreadStatus.Failed || kind == ThreadStatus.Limited }?.lineSequence()?.firstOrNull { it.isNotBlank() },
        messageId = match?.messageId,
        mark = ProjectMark.of(thread.environmentId, project).copy(thread = TileThread(status?.kind, context.providers[runtime]?.driver ?: runtime, thread.key)),
        project = project?.shownTitle.orEmpty(),
        machine = machine.label.takeIf { context.showMachine },
        narrowed = context.narrowed,
        twofold = project != null && !project.isScratch && project.shownTitle in context.twofold,
        // A thread on the project's own checkout is on the usual branch, which is no news.
        branch = shell.branch?.takeIf { context.variety.own || shell.worktreePath != null }?.removePrefix("t3/"),
        worktree = shell.worktreePath != null,
        pull = shell.pullBadge()?.with(context.pullStates, thread.environmentId),
        issues = shell.issues,
        providers = if (!context.variety.own && !context.variety.providers) emptyList() else (shell.providerInstanceHistory.filter { it != runtime }.takeLast(2) + runtime).map { id -> context.providers[id]?.let { it.displayName ?: providerName(it.driver) } ?: providerName(id) }.distinct(),
        subagents = shell.runningSubagentCount,
        pinned = shell.pinnedAt != null && section != ThreadSection.Pinned,
        queued = thread.key in context.queued,
        pending = thread.key in context.pending,
        pressure = culprit?.let { agent ->
            val cores = agent.cpuCores
            val byMemory = machine.pressure.byMemory || cores == null
            if (byMemory) say(R.string.home_pressure_memory_row, sayBytes(agent.memoryBytes), machine.label) else say(R.string.home_pressure_cpu_row, sayCores(cores), machine.label)
        },
        unread = kind == ThreadStatus.Done || woke,
        stale = context.stale,
        retitling = shell.titleRegeneration != null,
        group = group,
        lastOfGroup = lastOfGroup,
        swipe = if (launching) null else swipeOf(thread, section, machine, context),
        launching = launching,
        ownLayout = context.variety.own,
        sought = sought,
        said = shell.said(),
    )
}

/** Looks over a whole list for what differs between its threads. */
internal fun varietyOf(threads: List<HomeThread>, ownLayout: Boolean): RowVariety =
    RowVariety(providers = threads.flatMapTo(HashSet()) { it.shell.providerInstanceHistory + it.shell.modelSelection.instanceId }.size > 1, own = ownLayout)

/** The plain words of replies, which are long to work out and asked for again with every change of the list. */
private object Replies {
    private val known = Spare.of(LruCache<String, String>(400))

    fun end(markdown: String): String? = (known[markdown] ?: replyEnd(markdown).also { known.put(markdown, it) }).ifEmpty { null }
}

/** The end of the agent's last reply, in plain words. */
internal fun ThreadShell.said(): String? = latestVisibleMessage?.takeIf { it.role == "assistant" }?.let { Replies.end(it.text) }

/** Names people know the agents by, for a server that gives none. */
internal fun providerName(driver: String): String = when (driver.lowercase()) {
    "codex" -> "Codex"
    "claudeagent", "claude" -> "Claude"
    "cursor" -> "Cursor"
    "opencode" -> "OpenCode"
    "devreplay" -> "Replay"
    else -> driver.replaceFirstChar { it.uppercase() }
}

/** The action goes in the heading. The card below it gives the details. */
@StringRes
internal fun requestHeadline(kind: ThreadStatus, thread: HomeThread): Int = when (kind) {
    ThreadStatus.Approval -> if (thread.shell.pendingRuntimeRequest?.kind == "mcp-elicitation") {
        CoreR.string.core_thread_input_requested
    } else CoreR.string.core_thread_approval_requested
    ThreadStatus.Input -> CoreR.string.core_thread_input_requested
    ThreadStatus.Request -> CoreR.string.core_chat_asks_guest
    else -> R.string.home_headline_action
}

private fun statusOf(kind: ThreadStatus, thread: HomeThread, machine: Machine): RowStatus? = when (kind) {
    ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> RowStatus(say(asked(kind, thread) ?: CoreR.string.core_chat_asks_guest), kind)
    ThreadStatus.Connecting -> RowStatus(say(if (machine.shell.sequence >= 0) R.string.home_status_reconnecting else R.string.home_status_connecting), kind)
    ThreadStatus.Offline -> if (machine.off) null else RowStatus(say(if (machine.retrying) R.string.home_status_reconnecting else R.string.home_status_offline), kind)
    ThreadStatus.Preparing -> RowStatus(say(R.string.home_status_setting_up), kind, thread.shell.workingSince ?: thread.shell.createdAt, running = R.string.home_status_setting_up_for)
    ThreadStatus.Working ->
        if (thread.shell.goal?.status == "active") RowStatus(say(R.string.home_status_goal), kind, thread.shell.workingSince, running = R.string.home_status_goal_for)
        else RowStatus(say(R.string.home_status_working), kind, thread.shell.workingSince)
    ThreadStatus.Waiting -> RowStatus(say(R.string.home_status_waiting), kind)
    ThreadStatus.Failed -> RowStatus(say(R.string.home_status_failed), kind)
    ThreadStatus.Limited -> RowStatus(say(R.string.home_status_limited), kind)
    ThreadStatus.Done -> RowStatus(say(R.string.home_status_done), kind)
    ThreadStatus.Ready -> null
}

/** The buttons follow the thread: a sleeping one wakes, a settled one comes back. */
private fun swipeOf(thread: HomeThread, section: ThreadSection, machine: Machine, context: RowContext): RowSwipe? {
    if (!machine.mayTriage) return null
    val shell = thread.shell
    val archive = RowAction.Archive.takeIf { machine.mayOperate }
    val works = !shell.canArchive
    if (shell.isSnoozed(context.now, thread.child)) {
        // Keep Wake on a full swipe. Settle is a separate choice and sends no intermediate wake.
        val settle = RowAction.Settle.takeIf { machine.can("threadSettlement") }
        return RowSwipe(RowAction.Wake, settle, archive, works)
    }
    val settle = if (!machine.can("threadSettlement")) archive else if (section == ThreadSection.Settled) RowAction.Unsettle else RowAction.Settle
    val snooze = RowAction.Snooze.takeIf { machine.can("threadSnooze") && shell.snoozeRefusal(context.now, thread.child) == null }
    fun resolve(action: SwipeAction): RowAction? = when (action) {
        SwipeAction.Settle -> settle
        SwipeAction.Snooze -> snooze
        SwipeAction.Pin -> if (!machine.mayOperate) null else if (shell.pinnedAt == null) RowAction.Pin else RowAction.Unpin
        SwipeAction.CopyThread -> RowAction.Copy.takeIf { machine.mayOperate }
        SwipeAction.MarkRead -> RowAction.Read.takeIf { machine.mayOperate && shell.canMarkRead(context.now, thread.child) }
        SwipeAction.MarkUnread -> RowAction.Unread.takeIf { machine.mayOperate && shell.canMarkUnread }
    }
    return RowSwipe(resolve(context.swipes.full), resolve(context.swipes.secondary), archive, works).takeIf { it.actions.isNotEmpty() || it.across != null }
}

/** Local work that reopens in a specific editor on the original pairing. */
internal sealed interface ResumeDraft {
    val pairing: String
    data class Reply(override val pairing: String, val threadId: String) : ResumeDraft
    data class Issue(val address: IssueAddress) : ResumeDraft {
        override val pairing get() = address.pairing
    }
    data class Schedule(override val pairing: String, val commandId: String) : ResumeDraft
    data class Workflow(override val pairing: String, val draftId: String) : ResumeDraft
}

/** A local draft or a queued task that has not become a thread yet. */
@Immutable
internal data class UnsentRow(
    /** The draft's key or the outbox entry's id. */
    val id: String,
    val draft: Boolean,
    val title: String,
    /** Empty while the computer has not told its projects. */
    val project: String,
    val machine: String,
    val state: String,
    val failed: Boolean = false,
    val resume: ResumeDraft? = null,
    val taskPairing: String? = null,
) {
    val checkIssue get() = resume is ResumeDraft.Issue && failed
}

@Immutable
internal data class HeadingRow(
    val key: String,
    val group: ThreadGroup,
    val section: ThreadSection,
    val threads: List<String>,
    val count: String,
    val open: Boolean,
    val signal: HiddenSignal?,
    val pulls: Int,
    val wake: String?,
    val mayEdit: Boolean,
    val mayPin: Boolean,
    val maySettle: Boolean,
    val maySnooze: Boolean,
    val news: SectionCount = SectionCount(threads.size),
)

@Immutable
internal data class FolderRow(
    val key: String,
    val title: String,
    val mark: ProjectMark,
    val open: Boolean,
    val hidden: Int,
    val signal: HiddenSignal?,
    /** Where a new thread started from this folder goes. */
    val newIn: Pair<String, String>?,
    val count: SectionCount = SectionCount(hidden),
)

/** One line of the list. */
@Immutable
internal sealed interface HomeItem {
    val key: String

    /** It stands at the top of the page, above what goes on now. */
    val isPinned: Boolean get() = when (this) {
        is Label -> key == "label:${ThreadSection.Pinned}"
        is Row -> row.section == ThreadSection.Pinned
        is Heading -> row.section == ThreadSection.Pinned
        else -> false
    }

    data class Label(override val key: String, val text: String, val count: SectionCount = SectionCount(0), val open: Boolean = true, val sharesFilter: Boolean = false) : HomeItem
    data class Board(val row: BoardRow) : HomeItem {
        override val key get() = row.key
    }
    data object Search : HomeItem { override val key = Tools }
    data object Next : HomeItem { override val key = "offers" }
    data object Empty : HomeItem { override val key = "empty" }
    data object Room : HomeItem { override val key = "room" }
    data object Gap : HomeItem { override val key = "gap" }
    data class Unsent(val row: UnsentRow) : HomeItem {
        override val key get() = "unsent:${row.id}"
    }
    data class Row(val row: ThreadRow) : HomeItem {
        override val key get() = row.key
    }
    data class Shelf(val section: ThreadSection, val count: Int, val open: Boolean, val news: SectionCount = SectionCount(count)) : HomeItem {
        override val key get() = "shelf:$section"
    }
    data class Heading(val row: HeadingRow) : HomeItem {
        override val key get() = "group:${row.key}"
    }
    data class Folder(val row: FolderRow) : HomeItem {
        override val key get() = "folder:${row.key}"
    }
    data class FolderMore(val folder: String, val hidden: Int) : HomeItem {
        override val key get() = "folder-more:$folder"
    }
    data class MoreSettled(val hidden: Int, val state: State) : HomeItem {
        enum class State { Ready, Loading, Failed }

        override val key get() = "settled-more"
    }
}
