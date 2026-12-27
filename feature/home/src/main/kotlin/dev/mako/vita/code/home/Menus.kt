package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.thread.SnoozePanel
import dev.mako.vita.code.ui.thread.ThreadActs
import dev.mako.vita.code.ui.thread.ThreadExtras
import dev.mako.vita.code.ui.thread.ThreadMenu
import dev.mako.vita.protocol.Move
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.SnoozeSetting
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.current

/** Snooze as an entry of any menu here. */
internal fun snoozeEntry(settings: List<SnoozeSetting>, name: String = say(R.string.home_snooze), onPick: (Long) -> Unit) =
    Panel(name, icon = Icons.Snooze) { close -> SnoozePanel(settings) { close(); onPick(it) } }

/** What can be done with the things on the lists. A menu grows out of the [Origin] of the row that was held. */
internal class MenuMaker(
    private val actions: HomeActions,
    private val navigator: Navigator,
    private val menus: Menus,
    private val colors: () -> VitaColors,
) {
    /** It has what the row has, so that nothing changes when the menu comes out of it. */
    private fun head(row: ThreadRow, aside: @Composable () -> Unit) = MenuHead(
        row.title, listOfNotNull(row.project.takeIf { it.isNotEmpty() }, row.machine).joinToString(Between).ifEmpty { null }, aside = aside,
        tile = { ProjectIcon(row.mark, dimmed = row.slim) },
    )

    /** Snoozing alone, for a swipe that chose it. */
    fun snooze(row: ThreadRow, from: Origin, aside: @Composable () -> Unit) {
        val machine = actions.machine(row.environmentId) ?: return
        menus.open(Menu(head(row, aside), content = { close -> SnoozePanel(machine.snoozes) { close(); actions.snooze(listOf(row.key), it) } }), from)
    }

    fun open(row: ThreadRow, from: Origin, aside: @Composable () -> Unit) {
        val thread = actions.thread(row.key) ?: return
        val machine = actions.machine(row.environmentId) ?: return
        if (row.launching) return
        actions.ui.openSwipe = null
        val menu = ThreadMenu(actions.store.graph, machine.connection, thread.shell, thread.child, navigator, colors(), Acts(row.key))
        val select = Act(say(R.string.home_select), icon = Icons.Select) { actions.ui.select(row.key) }
        menus.open(menu.menu(head(row, aside), ThreadExtras(last = listOf(select), order = order(row))), from)
    }

    /** On the list a thread takes the way of its row, with Undo, and what it can do without its computer waits here. */
    private inner class Acts(private val key: String) : ThreadActs {
        private val keys = listOf(key)
        override fun settle() = actions.settle(keys)
        override fun reopen() = actions.unsettle(keys)
        override fun snooze(until: Long) = actions.snooze(keys, until)
        override fun wake() = actions.wake(keys)
        // The menu shows the pin, and then closes into the row where that is by then.
        override fun pin() = actions.pin(keys, leaves = false)
        override fun unpin() = actions.unpin(keys, leaves = false)
        override fun rename(title: String) = actions.rename(key, title)
        override fun retitle() = actions.retitle(keys)
        override fun markRead() = actions.markRead(keys)
        override fun markUnread() = actions.markUnread(keys)
        override fun autoSettle(on: Boolean) = actions.autoSettle(key, on)
        override fun archive() = actions.archive(keys)
        override fun unarchive() = Unit
        override fun moveToProject(projectId: String?) = actions.moveToProject(key, projectId)
        override fun turnIntoProject() = actions.turnIntoProject(key)
        override fun group(group: ThreadGroup?) = actions.setGroup(keys, group)
        override fun stop() = actions.stop(key)
        override fun delete() = actions.remove(keys)
    }

    /** Its place in the list, where that is the user's to choose. */
    private fun order(row: ThreadRow): List<Entry> {
        val part = actions.store.snapshot.partOf(row.key)
        val steps = part?.let { actions.steps(row.key, it) }.orEmpty()
        val up = Move.Up in steps
        val down = Move.Down in steps
        fun step(name: Int, icon: String, move: Move, can: Boolean, end: Int) =
            Act(say(name), icon = icon, enabled = can, note = if (can) null else say(end)) { if (part != null) actions.move(row.key, part, move) }.takeIf { up || down }
        return listOfNotNull(
            step(R.string.home_move_up, Icons.Up, Move.Up, up, dev.mako.vita.code.core.R.string.core_menu_first_one),
            step(R.string.home_move_down, Icons.Down, Move.Down, down, dev.mako.vita.code.core.R.string.core_menu_last_one),
            Act(say(R.string.home_arrange), icon = Icons.Arrange) { navigator.arrange(actions) },
        )
    }

    /** A group can span projects, computers and sections. Offer each writable destination once. */
    private fun startIn(group: ThreadGroup): Entry? {
        val members = actions.store.snapshot.threads.values.filter { it.shell.group?.id == group.id }
        val choices = members.distinctBy { it.environmentId to it.shell.projectId }.mapNotNull { thread ->
            val machine = actions.machine(thread.environmentId)?.takeIf { it.groups } ?: return@mapNotNull null
            val project = machine.shell.projects[thread.shell.projectId]?.takeIf { it.archivedAt == null } ?: return@mapNotNull null
            machine to project
        }.sortedBy { it.second.shownTitle }
        if (choices.isEmpty()) return null
        val title = say(R.string.home_new_thread_in, group.name)
        fun begin(machine: Machine, project: ProjectShell) {
            val current = group.current(machine.connection.shell.value.threads.values)
            navigator.open(Route.NewThread(machine.id, project.id, group = current))
        }
        if (choices.size == 1) {
            val (machine, project) = choices.first()
            return Act(title, icon = Icons.NewThread) { begin(machine, project) }
        }
        return Page(title, icon = Icons.NewThread) {
            listOf(choices.map { (machine, project) ->
                Act(project.shownTitle, machine.label) { begin(machine, project) }
            })
        }
    }

    fun open(row: HeadingRow, from: Origin) {
        val pinned = row.section == ThreadSection.Pinned
        val settled = row.section == ThreadSection.Settled
        val asleep = row.section == ThreadSection.Snoozed
        val snoozes = row.threads.firstOrNull()?.let(actions::thread)?.let { actions.machine(it.environmentId) }?.snoozes ?: SnoozeSetting.Default
        val pin = Act(say(if (pinned) R.string.home_unpin else R.string.home_pin), icon = if (pinned) Icons.Unpin else Icons.Pin) { actions.pinGroup(row) }.takeIf { row.mayPin && !asleep && !settled }
        val settle = Act(say(if (settled) R.string.home_reopen else R.string.home_settle), icon = if (settled) Icons.Reopen else Icons.Settle) {
            if (settled) actions.unsettle(row.threads) else actions.settle(row.threads)
        }.takeIf { row.maySettle }
        val snooze = (if (asleep) Act(say(R.string.home_wake), icon = Icons.Wake) { actions.wake(row.threads) } else snoozeEntry(snoozes) { actions.snoozeGroup(row, it) }).takeIf { row.maySnooze }
        menus.open(
            Menu(
                MenuHead(row.group.name, sayCount(R.plurals.home_menu_threads, row.threads.size), tile = { GroupMark(row, MarkSize) }), listOfNotNull(settle, snooze, pin),
                listOf(
                    listOfNotNull(startIn(row.group)),
                    if (!row.mayEdit) emptyList() else listOf(
                        Act(say(R.string.home_group_edit), icon = Icons.Rename) { navigator.editGroup(row.group) { actions.saveGroup(row.group, it) } },
                        Ask(say(R.string.home_group_ungroup), say(R.string.home_ungroup_ask, row.group.name), say(R.string.home_ungroup), danger = false, icon = Icons.Ungroup) { actions.ungroup(row.group) },
                    ),
                ),
            ),
            from,
        )
    }

    fun open(row: UnsentRow, from: Origin) = menus.open(
        Menu(
            MenuHead(row.title, listOf(row.project, row.machine).filter { it.isNotEmpty() }.joinToString(Between).ifEmpty { null }),
            groups = listOf(
                listOf(Act(say(R.string.home_edit), icon = Icons.Rename) { actions.openUnsent(row, null, 0f) }),
                listOf(
                    say(if (row.draft) R.string.home_discard else R.string.home_delete).let { word ->
                        Ask(word, say(if (row.draft) R.string.home_discard_ask else R.string.home_unsent_delete_ask), word, icon = Icons.Trash, onAsk = { actions.holdUnsent(row, it) }) { actions.removeUnsent(row) }
                    },
                ),
            ),
        ),
        from,
    )
}
