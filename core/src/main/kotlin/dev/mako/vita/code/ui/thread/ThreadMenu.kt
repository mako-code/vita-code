package dev.mako.vita.code.ui.thread

import android.content.ClipData
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Pref
import dev.mako.vita.code.data.ThreadAlerts
import dev.mako.vita.code.data.alertChoice
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ProjectGrouping
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.editSign
import dev.mako.vita.code.ui.sign.kind
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.sign.title
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.ChildRequest
import dev.mako.vita.protocol.ComposerClip
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ProjectGroupMode
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SnoozeSetting
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.canArchive
import dev.mako.vita.protocol.canMarkRead
import dev.mako.vita.protocol.canMarkUnread
import dev.mako.vita.protocol.clipHtml
import dev.mako.vita.protocol.encodeClip
import dev.mako.vita.protocol.groupName
import dev.mako.vita.protocol.hostedThreadLink
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.joinableGroups
import dev.mako.vita.protocol.projectGroups
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.runtimeStatus
import dev.mako.vita.protocol.shownState
import dev.mako.vita.protocol.snoozeRefusal
import dev.mako.vita.protocol.threadRecord
import java.text.NumberFormat
import java.util.UUID

/** What a list and a chat each do in their own way, such as letting a row slide out or closing the chat. */
interface ThreadActs {
    fun settle()
    fun reopen()
    fun snooze(until: Long)
    fun wake()
    fun pin()
    fun unpin()
    fun rename(title: String)
    fun retitle()
    fun markRead()
    fun markUnread()
    fun autoSettle(on: Boolean)
    fun archive()
    fun unarchive()
    /** Null for no project. */
    fun moveToProject(projectId: String?)
    fun turnIntoProject()
    /** Null takes it out of its group. */
    fun group(group: ThreadGroup?)
    fun stop()
    fun delete()
}

/** What only one of the places offers: [tiles], rows that come [first] or [last], the [order] on the page Organize, and [more] on the page More. */
class ThreadExtras(val tiles: List<Entry> = emptyList(), val first: List<Entry> = emptyList(), val last: List<Entry> = emptyList(), val order: List<Entry> = emptyList(), val more: List<Entry> = emptyList())

/**
 * Everything that can be done with one thread. A list and the chat both take it from here, so an action has one
 * name, one place and one sign wherever the thread is.
 */
class ThreadMenu(
    private val graph: Graph,
    private val connection: EnvironmentConnection,
    private val shell: ThreadShell,
    private val child: ChildRequest?,
    private val navigator: Navigator,
    private val colors: VitaColors,
    private val acts: ThreadActs,
    /** The conversation, where it is open. Reading marks it as read, so it can't be marked unread there. */
    private val open: ThreadSession? = null,
    private val toast: (String) -> Unit = { navigator.toast(it) },
) {
    private val project = connection.shell.value.projects[shell.projectId]
    private val settings = connection.config.value.settings()
    private val scopes = connection.scopes.value

    // Until the computer has answered, only what can wait on this phone is offered.
    private val operates = scopes != null && Scope.OrchestrationOperate.wire in scopes
    private val triages = scopes == null || operates
    private fun can(capability: String, assumed: Boolean = true) = connection.descriptor.value?.has(capability) ?: assumed

    private val now = System.currentTimeMillis()
    private val asleep = shell.isSnoozed(now, child)
    private val settled = shell.settledOverride == "settled"
    private val listed = shell.lineage.listed

    /** Why most things have to wait while the agent works, or null when they don't. */
    private val busy: String? = if (shell.canArchive) null else say(if (shell.runtimeStatus == "running") R.string.core_menu_stop_first else R.string.core_menu_wait_start)

    fun menu(head: MenuHead, extras: ThreadExtras = ThreadExtras()): Menu {
        val archived = shell.archivedAt != null
        val standing = if (!triages) emptyList() else if (archived) listOf(Act(say(R.string.core_menu_unarchive), icon = Icons.Unarchive) { acts.unarchive() }).takeIf { operates && listed }.orEmpty() else standing()
        val about = listOfNotNull(pull(), issue())
        val read = Act(say(R.string.core_menu_read), icon = Icons.Eye) { acts.markRead() }
            .takeIf { open == null && operates && !archived && shell.canMarkRead(now, child) }
        val unread = Act(say(R.string.core_menu_unread), icon = Icons.Unread, done = say(R.string.core_menu_unread_done)) { acts.markUnread() }.takeIf { open == null && operates && !archived && shell.canMarkUnread }
        val pages = if (archived) listOf(share()) else listOfNotNull(organize(extras.order), share(), alerts(), more(extras.more))
        return Menu(
            head, standing,
            listOf(extras.first + about + listOfNotNull(read ?: unread) + extras.last, pages, ending()),
            second = extras.tiles, hint = if (archived || !listed) null else hint(standing),
        )
    }

    private fun alerts(): Entry {
        val choice = graph.prefs.alertChoice
        val chosen = choice.of(connection.id, shell.id, shell.projectId)
        val whole = choice.ofProject(connection.id, shell.projectId)
        fun label(mode: ThreadAlerts) = say(when (mode) {
            ThreadAlerts.All -> R.string.core_thread_alerts_all
            ThreadAlerts.Needed -> R.string.core_thread_alerts_needed
            ThreadAlerts.None -> R.string.core_menu_none
        })
        fun modes(now: ThreadAlerts, choose: (ThreadAlerts) -> Unit) = ThreadAlerts.entries.map { mode -> Act(label(mode), chosen = mode == now) { choose(mode) } }
        // One that says the same as its project follows it from then on.
        val own = modes(chosen) { set(DevicePrefs.threadAlerts, shell.id, it, whole) }
        val project = project?.takeIf { !it.isScratch }?.let { place ->
            Page(say(R.string.core_project_alerts), label(whole), Icons.Project, note = say(R.string.core_project_alerts_about, place.title)) {
                listOf(modes(whole) { set(DevicePrefs.projectAlerts, place.id, it, ThreadAlerts.All) })
            }
        }
        return Page(say(R.string.core_thread_alerts), label(chosen), Icons.Bell) { listOfNotNull(own, project?.let { listOf(it) }) }
    }

    private fun set(pref: Pref<Map<String, ThreadAlerts>>, id: String, mode: ThreadAlerts, usual: ThreadAlerts) {
        val key = threadKey(connection.id, id)
        val before = graph.prefs[pref]
        graph.prefs[pref] = if (mode == usual) before - key else before + (key to mode)
    }

    /** The four done most, always in this order. */
    private fun standing(): List<Entry> {
        val settle = if (listed && !settled && can("threadSettlement")) {
            Act(say(R.string.core_menu_settle), icon = Icons.Settle) {
                graph.prefs[DevicePrefs.menuSettled] = true
                acts.settle()
            }
        } else null
        val first = when {
            !listed -> null
            asleep -> Act(say(R.string.core_menu_wake), icon = Icons.Wake) { acts.wake() }
            settled -> Act(say(R.string.core_menu_reopen), icon = Icons.Reopen) { acts.reopen() }
            settle != null -> settle
            else -> Act(say(R.string.core_menu_archive), icon = Icons.Archive, enabled = busy == null, note = busy) { acts.archive() }
        }
        val refused = shell.snoozeRefusal(now, child)
        val snooze = Panel(say(R.string.core_menu_snooze), icon = Icons.Snooze, enabled = refused == null, note = refused?.reason) { close ->
            SnoozePanel(SnoozeSetting.of(settings["snoozePresets"])) { close(); graph.prefs[DevicePrefs.menuSnoozed] = true; acts.snooze(it) }
        }.takeIf { listed && !asleep && !settled && can("threadSnooze") }
        val pin = if (!listed || !operates || asleep) null
        else if (shell.pinnedAt == null) Act(say(R.string.core_menu_pin), icon = Icons.Pin, done = say(R.string.core_menu_pinned)) { acts.pin() }
        else Act(say(R.string.core_menu_unpin), icon = Icons.Unpin) { acts.unpin() }
        val rename = Act(say(R.string.core_menu_rename), icon = Icons.Rename) {
            navigator.askText(say(R.string.core_menu_rename_ask), say(R.string.core_menu_title), shell.title, say(R.string.core_menu_rename)) { if (it != shell.title) acts.rename(it) }
        }.takeIf { operates }
        return listOfNotNull(first, if (asleep) settle else snooze, pin, rename)
    }

    /** What Settle and Snooze mean, until somebody has used them. */
    private fun hint(tiles: List<Entry>): String? = listOfNotNull(
        say(R.string.core_menu_settle_about).takeIf { !graph.prefs[DevicePrefs.menuSettled] && tiles.any { it.icon == Icons.Settle } },
        say(R.string.core_menu_snooze_about).takeIf { !graph.prefs[DevicePrefs.menuSnoozed] && tiles.any { it.icon == Icons.Snooze } },
    ).joinToString(" ").ifEmpty { null }

    private fun pull(): Entry? {
        val pulls = shell.pulls.ifEmpty { listOfNotNull(shell.branchPullRequest) }
        fun open(pull: PullRequestLink) = navigator.open(Route.PullRequest(connection.id, pull.projectId ?: shell.projectId, pull.repository, pull.number, pull.snapshot?.title.orEmpty(), pull.host, pull.url))
        val one = pulls.singleOrNull() ?: return if (pulls.isEmpty()) null else Page(say(R.string.core_menu_pulls), number(pulls.size), Icons.PullRequest) {
            listOf(pulls.map { Act(it.snapshot?.title?.ifEmpty { null } ?: say(R.string.core_menu_pull, it.number), pullValue(it)) { open(it) } })
        }
        return Act(say(R.string.core_menu_pull, one.number), pullValue(one), Icons.PullRequest) { open(one) }
    }

    /** How much it changes, or how it stands while nobody has counted that. */
    private fun pullValue(pull: PullRequestLink): CharSequence {
        val added = pull.snapshot?.additions
        val removed = pull.snapshot?.deletions
        return if (added == null || removed == null || added + removed == 0) say(pullState(pull.shownState)) else changedLines(added, removed, colors)
    }

    private fun issue(): Entry? {
        fun act(issue: dev.mako.vita.protocol.IssueLink, name: String, value: String?, icon: String?) = Act(name, value, icon) { navigator.open(Route.Issue(connection.id, issue.projectId, issue.tracker, issue.scope, issue.key, issue.title, issue.host)) }
        val one = shell.issues.singleOrNull() ?: return if (shell.issues.isEmpty()) null else Page(say(R.string.core_menu_issues), number(shell.issues.size), Icons.Issue) {
            listOf(shell.issues.map { act(it, it.title.ifEmpty { it.displayKey }, it.displayKey.takeIf { _ -> it.title.isNotEmpty() }, null) })
        }
        return act(one, say(R.string.core_menu_issue), one.displayKey, Icons.Issue)
    }

    /** Where the thread belongs: its project, its group and its place in the list. */
    private fun organize(order: List<Entry>): Entry? {
        if (!operates || !listed) return null
        val inProject = project?.isScratch == false
        val others = connection.shell.value.projects.values.filter { it.archivedAt == null && !it.isScratch }.sortedByDescending { it.updatedAt }
        val toProject = Page(say(R.string.core_menu_project), project?.title?.takeIf { inProject } ?: say(R.string.core_menu_none), Icons.Project, enabled = busy == null, note = busy) {
            listOf(
                others.map { Act(it.title, chosen = it.id == shell.projectId) { if (it.id != shell.projectId) acts.moveToProject(it.id) } },
                listOfNotNull(Act(say(R.string.core_menu_no_project)) { acts.moveToProject(null) }.takeIf { inProject }),
            )
        }.takeIf { can("threadWorkspaceMoves", assumed = false) && (inProject || others.isNotEmpty()) }
        val make = Act(say(R.string.core_menu_project_make), icon = Icons.TurnIntoProject, enabled = busy == null, note = busy) { acts.turnIntoProject() }
            .takeIf { project?.isScratch == true && shell.worktreePath != null && can("threadProjectFromScratch", assumed = false) }
        val toGroup = groupPage(graph, navigator, shell.group, shell.group != null) { acts.group(it) }.takeIf { settings["threadGroupsEnabled"].bool() == true }
        val belongs = listOfNotNull(toProject, toGroup, make)
        if (belongs.isEmpty() && order.isEmpty()) return null
        return Page(say(R.string.core_menu_organize), project?.title?.takeIf { inProject }, Icons.Organize) { listOf(belongs, order) }
    }

    private fun share(): Entry = Page(say(R.string.core_menu_share), icon = Icons.Share) {
        listOf(
            listOfNotNull(
                Act(say(R.string.core_menu_copy_link), icon = Icons.Link) { copyThreadLink(graph, connection.id, shell.id, shell.title, toast) },
                Act(say(R.string.core_menu_guest), icon = Icons.Guest, note = say(R.string.core_menu_guest_about)) { navigator.shareWithGuest(graph, connection, shell.id, open) }.takeIf { shell.archivedAt == null && connection.mayShareWithGuest() },
                Act(say(R.string.core_menu_copy_id), icon = Icons.Id, note = say(R.string.core_menu_copy_id_about)) {
                    graph.context.copy(ClipData.newPlainText(null, shell.id))
                    toast(say(R.string.core_menu_id_copied))
                },
            ),
        )
    }

    private fun more(extras: List<Entry>): Entry? {
        if (!operates) return null
        val automatic = shell.autoSettleDisabledAt == null
        val scratch = project?.isScratch == true
        val writing = shell.titleRegeneration != null
        val moves = can("peerLinks", assumed = false) && connection.config.value?.policy?.limits?.get("linkedEnvironments").bool() != false
        val things = listOfNotNull(
            Act(say(R.string.core_menu_title_new), icon = Icons.NewTitle, enabled = !writing, note = say(if (writing) R.string.core_menu_title_new_busy else R.string.core_menu_title_new_about)) { acts.retitle() }.takeIf { can("threadTitleRegeneration") },
            Act(say(R.string.core_menu_new_on_branch, shell.branch.orEmpty()), icon = Icons.NewBranch) {
                navigator.open(Route.NewThread(connection.id, shell.projectId, branch = shell.branch, worktreePath = shell.worktreePath))
            }.takeIf { shell.branch != null && !scratch },
            Panel(say(R.string.core_menu_computer), icon = Icons.MoveComputer, enabled = busy == null, note = busy ?: say(R.string.core_menu_computer_about)) { close ->
                // The chat says itself that its thread is on its way.
                MoveToComputer(graph, connection, shell.id, navigator, close) { if (open == null) toast(say(R.string.core_move_moved, it)) }
            }.takeIf { moves && listed },
            Page(say(R.string.core_menu_settle_auto), say(if (automatic) R.string.core_menu_settle_follow else R.string.core_menu_never), Icons.SettleSelf) {
                listOf(
                    listOf(
                        Act(say(R.string.core_menu_settle_follow), chosen = automatic) { if (!automatic) acts.autoSettle(true) },
                        Act(say(R.string.core_menu_never), chosen = !automatic) { if (automatic) acts.autoSettle(false) },
                    ),
                )
            }.takeIf { can("threadAutoSettleOptOut", assumed = false) && !settled && listed },
            signEntry(graph, navigator, connection.id, shell.projectId.takeUnless { scratch }),
        )
        val archive = Act(say(R.string.core_menu_archive), icon = Icons.Archive, enabled = busy == null, note = busy ?: say(R.string.core_menu_archive_about)) { acts.archive() }
            // Where nothing settles it stands on the first tile.
            .takeIf { listed && (can("threadSettlement") || asleep || settled) }
        return Page(say(R.string.core_menu_more), icon = Icons.More) { listOf(extras, things, listOfNotNull(archive)) }.takeIf { extras.isNotEmpty() || things.isNotEmpty() || archive != null }
    }

    private fun ending(): List<Entry> = if (!operates) emptyList() else listOfNotNull(
        Ask(say(R.string.core_menu_stop), say(R.string.core_menu_stop_ask), say(R.string.core_menu_stop_yes), danger = false, icon = Icons.StopAgent) { acts.stop() }
            .takeIf { connection.link.value == Link.Online && shell.activeRunId != null && !shell.latestRunStopRequested },
        Ask(say(R.string.core_menu_delete), say(R.string.core_menu_delete_ask), say(R.string.core_menu_delete), icon = Icons.Trash) { acts.delete() }.takeIf { listed },
    )
}

private fun number(value: Int) = NumberFormat.getInstance(dev.mako.vita.code.data.Language.resources.configuration.locales[0]).format(value)

/** Added and removed lines in their colors. */
fun changedLines(added: Int, removed: Int, colors: VitaColors): AnnotatedString = buildAnnotatedString {
    if (added > 0 || removed == 0) withStyle(SpanStyle(color = colors.mint)) { append("+${number(added)}") }
    if (added > 0 && removed > 0) append(" ")
    if (removed > 0) withStyle(SpanStyle(color = colors.rose)) { append("−${number(removed)}") }
}

private fun pullState(state: String) = when (state) {
    "draft" -> R.string.core_menu_pull_draft
    "merged" -> R.string.core_menu_pull_merged
    "closed" -> R.string.core_menu_pull_closed
    else -> R.string.core_menu_pull_open
}

/** The groups there are, a new one, and out of the one it is in. For one thread or for [several][current], which then have none in common. */
fun groupPage(graph: Graph, navigator: Navigator, current: ThreadGroup?, leaves: Boolean, onGroup: (ThreadGroup?) -> Unit): Entry = Page(say(R.string.core_menu_group), current?.name ?: say(R.string.core_menu_none).takeIf { !leaves }, Icons.Group) {
    val groups = joinableGroups(graph.environments.connections.value.orEmpty().flatMap { machine -> machine.shell.value.threads.values.map { HomeThread(machine.id, it) } })
    listOf(
        groups.map { group -> Act(group.name, icon = Icons.Group, chosen = group.id == current?.id) { if (group.id != current?.id) onGroup(group) } },
        listOfNotNull(
            Act(say(R.string.core_menu_group_new), icon = Icons.NewGroup) {
                navigator.askText(say(R.string.core_menu_group_ask), say(R.string.core_menu_group_name), "", say(R.string.core_menu_create), say(R.string.core_menu_group_about)) { raw ->
                    // Typing the name of a group that is there joins it.
                    val name = groupName(raw) ?: return@askText
                    onGroup(groups.find { it.name.equals(name, ignoreCase = true) } ?: ThreadGroup(UUID.randomUUID().toString(), name))
                }
            },
            Act(say(R.string.core_menu_group_remove), icon = Icons.OutOfGroup) { onGroup(null) }.takeIf { leaves },
        ),
    )
}

/** Copies an address that is a link in every app. Pasted into a message here it is a chip again. */
fun copyThreadLink(graph: Graph, environmentId: String, threadId: String, title: String, toast: (String) -> Unit) {
    val link = hostedThreadLink(environmentId, threadId)
    val chip = encodeClip(ComposerClip(environmentId, null, listOf(threadRecord(environmentId, threadId, title))))
    graph.context.copy(if (chip == null) ClipData.newPlainText("Vita Code", link) else ClipData.newHtmlText("Vita Code", link, clipHtml(link, chip)))
    toast(say(R.string.core_menu_link_copied))
}

/** The project and its checkouts on other computers, this one first. They have one sign. */
fun Graph.checkouts(environmentId: String, projectId: String): List<TileProject> {
    val all = environments.connections.value.orEmpty().flatMap { machine -> machine.shell.value.projects.values.filter { !it.isScratch }.map { ProjectMember(machine.id, it) } }
    val mode = when (prefs[DevicePrefs.projectGrouping]) {
        ProjectGrouping.Repository -> ProjectGroupMode.Repository
        ProjectGrouping.RepositoryPath -> ProjectGroupMode.RepositoryPath
        ProjectGrouping.Separate -> ProjectGroupMode.Separate
    }
    fun here(member: ProjectMember) = member.environmentId == environmentId && member.project.id == projectId
    val group = projectGroups(all, mode).find { group -> group.members.any(::here) }?.members ?: all.filter(::here)
    return group.sortedByDescending(::here).mapNotNull { it.project.tile(it.environmentId) }
}

/** What stands for a project, as an entry of any menu. Null where there is no project. */
fun signEntry(graph: Graph, navigator: Navigator, environmentId: String, projectId: String?): Act? {
    val all = projectId?.let { graph.checkouts(environmentId, it) }.orEmpty()
    val first = all.firstOrNull() ?: return null
    return Act(say(R.string.core_menu_sign), say((graph.tiles.look.choices[first.key]?.kind ?: graph.tiles.face(first).kind()).title), Icons.ProjectSign) { navigator.editSign(all) }
}
