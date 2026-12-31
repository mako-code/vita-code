package dev.mako.vita.code.home

import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Page

internal fun <T> filterPage(name: String, icon: String, all: String, choices: List<T>, chosen: T?, label: (T) -> String, choose: (T?) -> Unit) = Page(name, chosen?.let(label) ?: all, icon) {
    listOf(listOf<Entry>(Act(all, chosen = chosen == null) { choose(null) }), choices.map { one -> Act(label(one), chosen = one == chosen) { choose(one) } })
}

/** What the page shows with the way back to all of it, then what can be done with the list, and last the pages it leads to. [count] threads are there now. */
internal fun Menus.openFilter(state: HomeState, count: Int, parts: HomeParts, arranges: Boolean, from: Origin, items: List<HomeItem> = state.items) {
    val store = parts.store
    fun filter(change: HomeFilter.() -> HomeFilter) {
        parts.actions.frame.returnTo = null
        store.filter(change)
    }
    fun setAll(open: Boolean) {
        parts.ui.openSwipe = null
        parts.actions.frame.returnTo = null
        store.sections { it.all(items, store.snapshot, open) }
    }
    open(
        Menu(
            MenuHead(say(R.string.home_threads), sayCount(R.plurals.home_menu_threads, count)),
            groups = listOf(
                listOfNotNull(
                    filterPage(say(R.string.home_project), Icons.Project, say(R.string.home_all_projects), state.projects, state.projects.find { it.key == state.project }, { it.label }) { one -> filter { copy(projectKey = one?.key) } }
                        .takeIf { state.projects.isNotEmpty() },
                    filterPage(say(R.string.home_computer), Icons.Machine, say(R.string.home_all_computers), state.machines, state.machines.find { it.id == state.machine }, { it.label }) { one -> filter { copy(environmentId = one?.id) } }
                        .takeIf { state.machines.size > 1 },
                    filterPage(say(R.string.home_filter_status), Icons.Filter, say(R.string.home_filter_status_all), StatusFilter.entries, state.status, { say(it.words) }) { choice -> filter { copy(status = choice) } },
                    Act(say(R.string.home_filter_reset), icon = Icons.Reset) { filter { HomeFilter() } }.takeIf { state.filtered },
                ),
                listOfNotNull(
                    Act(say(R.string.home_collapse_all), icon = Icons.ChevronUp) { setAll(false) }.takeIf { items.any { it.expanded == true } },
                    Act(say(R.string.home_expand_all), icon = Icons.Chevron) { setAll(true) }.takeIf { items.any { it.expanded == false } },
                    Act(say(R.string.home_select_threads), icon = Icons.Select) { parts.ui.select(null) }.takeIf { count > 0 },
                    Act(say(R.string.home_arrange), icon = Icons.Arrange, note = say(if (arranges) R.string.home_arrange_about else R.string.home_arrange_about_time)) { parts.navigator.arrange(parts.actions) }.takeIf { count > 0 || store.snapshot.parts.values.any { it.isNotEmpty() } },
                ),
                listOf(
                    Act(say(dev.mako.vita.code.core.R.string.core_gallery), icon = Icons.Pictures) { parts.navigator.open(Route.Pictures()) },
                    Act(say(R.string.home_bookmarks), icon = Icons.Pin) { parts.navigator.open(Route.Bookmarks) },
                    Act(say(R.string.home_archive_title), icon = Icons.Archive) { parts.navigator.open(Route.Archive(state.machine)) },
                ),
            ),
        ),
        from,
    )
}
