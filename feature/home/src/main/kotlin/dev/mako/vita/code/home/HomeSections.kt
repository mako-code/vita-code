package dev.mako.vita.code.home

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.groupOpen
import dev.mako.vita.protocol.groupToggleKey
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable

/** A single write for a whole page. Folders use the project scope, groups keep their joint memory across pinning. */
@Serializable
internal data class HomeSections(
    val closed: Set<String> = emptySet(),
    val folders: Set<String> = emptySet(),
    val shelves: Set<ThreadSection> = emptySet(),
    val groups: Set<String> = emptySet(),
) {
    fun toggle(item: HomeItem): HomeSections = when (item) {
        is HomeItem.Folder -> copy(folders = folders.toggle(item.row.key))
        is HomeItem.Shelf -> copy(shelves = shelves.toggle(item.section))
        is HomeItem.Heading -> copy(groups = groups.toggle(groupToggleKey(item.row.section, item.row.group.id)))
        else -> copy(closed = closed.toggle(item.key))
    }

    /** Include groups inside closed sections. Leave other projects and sections outside this view alone. */
    fun all(items: List<HomeItem>, snapshot: HomeSnapshot, open: Boolean): HomeSections {
        val names = items.filterIsInstance<HomeItem.Label>().map { it.key }
        val projects = items.filterIsInstance<HomeItem.Folder>().map { it.row.key }
        val parked = items.filterIsInstance<HomeItem.Shelf>().map { it.section }
        val toggled = groups.toMutableSet()
        for ((section, threads) in snapshot.sections) {
            if (section == ThreadSection.Active && projects.isNotEmpty()) continue
            for (thread in threads) {
                val id = thread.shell.group?.id ?: continue
                if (groupOpen(section, id, toggled) != open) {
                    val key = groupToggleKey(section, id)
                    if (!toggled.add(key)) toggled.remove(key)
                }
            }
        }
        return HomeSections(
            if (open) closed - names.toSet() else closed + names,
            if (open) folders - projects.toSet() else folders + projects,
            if (open) shelves + parked else shelves - parked.toSet(),
            toggled,
        )
    }

    private fun <T> Set<T>.toggle(key: T) = if (key in this) this - key else this + key
}

/** Before Home had one memory, three separate settings held these choices. */
internal fun Prefs.sections() = combine(
    flow(HomePrefs.sections), flow(HomePrefs.closedFolders), flow(HomePrefs.openShelves), flow(HomePrefs.toggledGroups),
) { saved, folders, shelves, groups -> saved ?: HomeSections(folders = folders, shelves = shelves, groups = groups.toSet()) }

internal fun HomeStore.sections(change: (HomeSections) -> HomeSections) = with(graph.prefs) {
    val now = this[HomePrefs.sections] ?: HomeSections(
        folders = this[HomePrefs.closedFolders], shelves = this[HomePrefs.openShelves], groups = this[HomePrefs.toggledGroups].toSet(),
    )
    this[HomePrefs.sections] = change(now)
}

internal val HomeItem.expanded: Boolean? get() = when (this) {
    is HomeItem.Label -> open
    is HomeItem.Shelf -> open
    is HomeItem.Heading -> row.open
    is HomeItem.Folder -> row.open
    else -> null
}
