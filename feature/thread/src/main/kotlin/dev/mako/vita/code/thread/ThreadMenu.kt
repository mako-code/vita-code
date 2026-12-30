package dev.mako.vita.code.thread

import androidx.compose.runtime.State
import dev.mako.vita.code.composer.GitSheet
import dev.mako.vita.code.composer.GitTarget
import dev.mako.vita.code.composer.gitQuickStep
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.chats.switchMenu
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel as MenuPanel
import dev.mako.vita.code.ui.offersTerminals
import dev.mako.vita.code.ui.terminalEntry
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.thread.ThreadActs
import dev.mako.vita.code.ui.thread.ThreadExtras
import dev.mako.vita.code.ui.thread.ThreadMenu
import dev.mako.vita.code.ui.thread.changedLines
import dev.mako.vita.code.ui.thread.copyThreadLink
import dev.mako.vita.protocol.ChildRequest
import dev.mako.vita.protocol.GitStatus
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SetupMode
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadChange
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.Undoable
import dev.mako.vita.protocol.childRequests
import dev.mako.vita.protocol.contextWindow
import dev.mako.vita.protocol.quickStep
import dev.mako.vita.protocol.sideChats
import dev.mako.vita.protocol.threadOrigin
import dev.mako.vita.protocol.undoPlan
import java.text.NumberFormat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A few things to choose from, about [title]. */
internal fun ThreadHost.choose(title: String?, actions: List<Action>) =
    menus.open(Menu(MenuHead(title.orEmpty()), groups = listOf(actions.map { Act(it.label, it.detail, it.icon, danger = it.danger, enabled = it.enabled, run = it.run) })))

/** The branch, what changed on it, and how full the agent's memory is. What is not known is left out. */
internal fun ThreadHost.facts(git: GitStatus?, colors: VitaColors): List<Fact> = listOfNotNull(
    (git?.branch ?: shell?.branch)?.let { Fact(it, say(R.string.thread_branch)) },
    git?.takeIf { it.changed && it.added + it.removed > 0 }?.let { Fact(changedLines(it.added, it.removed, colors), many(R.plurals.thread_changed_files, it.fileCount)) },
    states.value.contextWindow()?.fraction?.let { Fact(NumberFormat.getPercentInstance().format(it.toDouble()), say(R.string.thread_context)) },
)

/** All that can be done with the thread: the same as on a list, with what is in this chat before it. */
internal fun ThreadHost.threadMenu(
    colors: VitaColors, head: MenuHead, shell: ThreadShell?, git: GitStatus?, feed: State<FeedView>, from: Origin, onFind: () -> Unit,
): Menu {
    val project = shell?.let { connection.shell.value.projects[it.projectId] }
    val folder = cwd
    val state = states.value
    val tiles = listOfNotNull(
        Act(say(R.string.thread_find), icon = Icons.Search, run = onFind),
        if (folder != null && may(Scope.FilesystemRead)) Act(say(R.string.thread_files), icon = Icons.Files) { navigator.open(Route.Files(environmentId, folder, threadId)) } else null,
        if (state.checkpoints.any { it.files.isNotEmpty() }) Act(say(R.string.thread_changes), icon = Icons.Changes) { navigator.open(Route.Review(environmentId, threadId)) } else null,
        if (project != null && connection.offersTerminals(project)) navigator.terminalEntry(say(R.string.thread_terminal), connection, threadId, project, shell.worktreePath, parts.terminals.value.of(threadId)) else null,
    )
    val view = feed.value
    val steps = view.tasks?.let { plan ->
        val label = feed.stepsTitle(plan.runId)
        MenuPanel(label.value, plan.countLabel(), Icons.Steps, title = label) {
            StepsPanel(feed, title = null, runId = plan.runId)
        }
    }
    if (shell == null) return Menu(head, tiles, groups = listOfNotNull(steps?.let { listOf(it) }))
    val agents = parts.list.value
    // Historical records remain in the transcript even after the last child was removed.
    val agentCount = when {
        agents == null -> null
        agents.running > 0 -> many(R.plurals.thread_running, agents.running)
        agents.parked > 0 -> ThreadWords.current.waitingNamed(agents.parked.toString())
        else -> agents.people.size.takeIf { it > 0 }?.toString()
    }
    val hasAgents = agents?.takeIf { it.loaded }?.cards?.isNotEmpty() ?: (
        state.subagents.isNotEmpty() || connection.shell.value.threads.values.any {
            it.lineage.parentThreadId == threadId && it.lineage.relationshipToParent == "subagent" &&
                !it.lineage.sideChat && it.deletedAt == null && it.archivedAt == null
        }
    )
    val current = dev.mako.vita.protocol.threadKey(environmentId, threadId)
    val here = listOfNotNull(
        if (nowHolds(shell, view.currentSteps)) Act(say(R.string.thread_now), doing?.text, Icons.Now) { openNowAfterMenu(from) } else null,
        steps,
        if (graph.chatChoices.value.any { it.key != current }) Page(say(dev.mako.vita.code.core.R.string.core_switch_chat), icon = Icons.Switcher) {
            switchMenu(graph.chatChoices.value, current, graph.tiles.look.show == TileShow.Nothing) { navigator.replace(it) }.groups
        } else null,
        if (hasAgents) Act(say(R.string.thread_agents_2), agentCount, Icons.Agents) { openAgents() } else null,
        localPagesAct(),
        picturesAct(),
        requestMap?.takeIf { it.available }?.let { map ->
            Act(say(R.string.thread_requests_map), icon = Icons.List) { map.open() }
        },
        requestMap?.takeIf { it.canReturn }?.let { map ->
            Act(say(R.string.thread_return_reading), icon = Icons.FirstThread) { map.restore() }
        },
        bookmarksAct(),
        costPanel(),
        compareAct(shell),
    )
    val changes = if (folder != null && project?.isScratch != true && git?.isRepository != false) gitPage(GitTarget(connection, folder, threadId, shell.projectId, shell.title), git) else null
    val child = childRequests(connection.shell.value.threads)[threadId]
    return ThreadMenu(graph, connection, shell, child, navigator, colors, ChatActs(this, shell, child), session)
        .menu(head, ThreadExtras(tiles = tiles, first = here, more = whereFrom(shell, folder)))
        .arranged(changes)
}

/**
 * The rows of a chat by what they are for: where to go in it and how to manage it, in the same order as the list. Stopping
 * the agent and deleting the thread each stand apart, so that neither is touched for something beside it.
 */
internal fun Menu.arranged(git: Entry? = null): Menu {
    val (asks, plain) = groups.flatten().partition { it is Ask }
    val (stop, gone) = asks.partition { it.icon == Icons.StopAgent }
    val pages = plain.filter { it is Page }
    val manage = listOfNotNull(git) + pages.filter { it.icon in setOf(Icons.Organize, Icons.Share, Icons.Bell, Icons.More) }
    val navigate = plain.filter { it !in manage }
    val headings = buildMap {
        if (navigate.size > 1) put(navigate.first(), R.string.thread_navigate)
        if (manage.size > 1) put(manage.first(), R.string.thread_manage)
    }
    return Menu(head, strip, listOf(navigate, manage, stop, gone).filter { it.isNotEmpty() },
        second, hint, headings = headings, content = content)
}

/** Copies the web address of any thread, known here or not. */
internal fun ThreadHost.copyLinkTo(environmentId: String, threadId: String, title: String) = copyThreadLink(graph, environmentId, threadId, title) { navigator.toast(it) }

/** Whether the card about now would say anything. */
private fun ThreadHost.nowHolds(shell: ThreadShell, tasks: TaskList?): Boolean =
    doing != null || holds || tasks != null || shell.pendingBackgroundTasks.any { it.kind != "subagent" } || parts.setup.value?.mode == SetupMode.Chip ||
        sideChats(connection.shell.value.threads, threadId).isNotEmpty() || parts.terminals.value.of(threadId).orEmpty().any { it.live }

/** The thread it came from, and other places its work can go on. */
private fun ThreadHost.whereFrom(shell: ThreadShell, folder: String?): List<Entry> {
    val parent = shell.lineage.takeIf { it.relationshipToParent == "fork" }?.parentThreadId
    val operates = may(Scope.OrchestrationOperate)
    val devin = "devin" in connection.config.value?.editors.orEmpty()
    return listOfNotNull(
        threadOrigin(shell, states.value.thread)?.let { from ->
            Act(say(R.string.thread_open_origin), from.thread.title?.ifEmpty { null } ?: connection.shell.value.threads[from.thread.threadId]?.title, Icons.FirstThread) { open(from.thread) }
        },
        if (parent != null && operates) Act(say(R.string.thread_merge_back), icon = Icons.ReportBack, note = say(R.string.thread_merge_back_about)) { mergeBack() } else null,
        if (devin && folder != null && operates) Act(say(R.string.thread_open_in_devin), machine, Icons.OpenIn) { act { connection.call("shell.openInEditor", buildJsonObject { put("cwd", folder); put("editor", "devin") }) } } else null,
    )
}

/** The next step of a change comes first, with everything else about Git behind it. */
private fun ThreadHost.gitPage(target: GitTarget, status: GitStatus?): Entry {
    val step = status.quickStep()
    val ahead = status?.ahead ?: 0
    val behind = status?.behind ?: 0
    val waits = if (ahead > 0 && behind > 0) say(R.string.thread_to_push_and_pull, ahead, behind) else if (ahead > 0) say(R.string.thread_to_push, ahead) else if (behind > 0) say(R.string.thread_to_pull, behind) else null
    val all = Act(say(R.string.thread_all_of_git), icon = Icons.Branch) { navigator.sheet { close -> GitSheet(target, close) } }
    if (step.blocked != null) return Act(say(R.string.thread_git), waits, Icons.Branch, run = all.run)
    return Page(say(R.string.thread_git), waits ?: step.label, Icons.Branch) { listOf(listOf(Act(step.label, icon = Icons.Up) { gitQuickStep(target, status, graph, navigator) }, all)) }
}

/** What the menu does here. The chat stays where it is, unless its thread is gone. */
private class ChatActs(private val host: ThreadHost, private val shell: ThreadShell, private val child: ChildRequest?) : ThreadActs {
    private suspend fun send(change: ThreadChange) = host.command(change.type) { change.fields.forEach { (name, value) -> put(name, value) } }

    private fun does(change: ThreadChange, said: Int? = null) = host.act {
        send(change)
        if (said != null) host.navigator.toast(say(said))
    }

    private fun undoably(change: ThreadChange, undo: Undoable, said: Int) = host.act {
        val back = undoPlan(undo, shell, System.currentTimeMillis(), child)
        send(change)
        host.navigator.toast(say(said), say(R.string.thread_undo)) { host.act { back.forEach { send(it) } } }
    }

    override fun settle() { undoably(ThreadChange.Settle, Undoable.Settle, R.string.thread_settled) }
    override fun reopen() { does(ThreadChange.Unsettle()) }
    override fun snooze(until: Long) {
        if (until <= System.currentTimeMillis()) host.navigator.toast(say(R.string.thread_that_time_has_passed_choose_another))
        else undoably(ThreadChange.Snooze(until), Undoable.Snooze, R.string.thread_snoozed)
    }
    override fun wake() { does(ThreadChange.Unsnooze) }
    override fun pin() { does(ThreadChange.Pin(null)) }
    override fun unpin() { does(ThreadChange.Unpin) }
    override fun rename(title: String) { does(ThreadChange.Rename(title)) }
    override fun retitle() { does(ThreadChange.RegenerateTitle) }
    override fun markRead() = Unit
    override fun markUnread() = Unit
    override fun autoSettle(on: Boolean) { does(ThreadChange.AutoSettle(on), if (on) R.string.thread_auto_on else R.string.thread_auto_off) }
    override fun archive() {
        host.act {
            send(ThreadChange.Archive)
            host.navigator.toast(say(R.string.thread_archived_done), say(R.string.thread_undo)) { unarchive() }
        }
    }
    override fun unarchive() { host.act { host.command("thread.unarchive"); host.navigator.toast(say(R.string.thread_unarchived)) } }
    override fun moveToProject(projectId: String?) {
        host.act {
            host.connection.call("threads.moveWorkspace", buildJsonObject {
                put("threadId", host.threadId)
                putJsonObject("target") {
                    put("type", if (projectId == null) "scratch" else "project")
                    if (projectId != null) put("projectId", projectId)
                }
            })
            host.navigator.toast(say(R.string.thread_moved))
        }
    }
    override fun turnIntoProject() {
        host.act {
            host.connection.call("projects.createFromThread", buildJsonObject { put("threadId", host.threadId) })
            host.navigator.toast(say(R.string.thread_project_made))
        }
    }
    override fun group(group: ThreadGroup?) { does(ThreadChange.SetGroup(group, shell.group)) }
    override fun stop() {
        val run = shell.activeRunId ?: return
        host.act { host.command("run.interrupt") { put("runId", run); put("holdQueue", true) } }
    }
    override fun delete() {
        host.act {
            send(ThreadChange.Delete)
            host.graph.drafts.discard(Drafts.thread(host.environmentId, host.threadId))
            host.navigator.back()
        }
    }
}
