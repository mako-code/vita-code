package dev.mako.vita.code.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WithRowLines
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.SearchTools
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.SearchNames
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.markScratch
import dev.mako.vita.protocol.matchesText
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.searchThreads
import dev.mako.vita.protocol.threadKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class ArchivePage(val environmentId: String, val machine: String, val projects: List<ProjectShell>, val threads: List<ThreadShell>)

@Immutable
internal data class ArchiveGroup(val key: String, val title: String, val machine: String?, val mark: ProjectMark, val rows: List<ArchiveRow>)

@Immutable
internal data class ArchiveRow(val key: String, val environmentId: String, val threadId: String, val title: String, val time: String, /** What tells it from the others below the same heading: its branch, or the end of what was said last. */ val facts: String)

/** Groups archived threads by project. A search that names the project or computer keeps all of its threads. */
internal fun archiveGroups(pages: List<ArchivePage>, only: String?, query: String, oldestFirst: Boolean, several: Boolean, now: Long): List<ArchiveGroup> {
    fun ThreadShell.at() = archivedAt ?: updatedAt
    val order = compareBy<ThreadShell> { if (oldestFirst) it.at() else -it.at() }.thenBy { it.title }.thenBy { it.id }
    return pages.filter { only == null || it.environmentId == only }.flatMap { page ->
        val byProject = page.threads.filter { it.archivedAt != null }.groupBy { it.projectId }
        page.projects.mapNotNull { project ->
            val threads = byProject[project.id] ?: return@mapNotNull null
            val folder = project.workspaceRoot.split('/', '\\').filter { it.isNotEmpty() }.takeLast(2).joinToString("/")
            val whole = query.isBlank() || matchesText(query, project.title) || matchesText(query, folder) || matchesText(query, page.machine)
            val shown = if (whole) threads else searchThreads(threads.map { HomeThread(page.environmentId, it) }, query, SearchNames({ null }, { null }), now).map { it.shell }
            if (shown.isEmpty()) return@mapNotNull null
            val sorted = shown.sortedWith(order)
            sorted.first().at() to ArchiveGroup(
                "${page.environmentId}:${project.id}", project.shownTitle, page.machine.takeIf { several }, ProjectMark.of(page.environmentId, project),
                sorted.map { ArchiveRow(threadKey(page.environmentId, it.id), page.environmentId, it.id, it.title, ago(it.at(), now), it.branch?.removePrefix("t3/") ?: it.said().orEmpty()) },
            )
        }
    }.sortedWith(compareBy<Pair<Long, ArchiveGroup>> { if (oldestFirst) it.first else -it.first }.thenBy { it.second.title }.thenBy { it.second.key }).map { it.second }
}

private class ArchiveState(val pages: List<ArchivePage>? = null, val loading: Boolean = true, /** Computers that did not answer. */ val missing: List<String> = emptyList())

@Composable
fun ArchiveScreen(route: Route.Archive) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val store = remember(graph) { HomeStore.of(graph) }
    val ui = remember { HomeUi() }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var state by remember { mutableStateOf(ArchiveState()) }
    var query by rememberSaveable(route.query) { mutableStateOf(route.query) }
    var oldest by rememberSaveable { mutableStateOf(false) }
    var machine by rememberSaveable { mutableStateOf(route.environmentId) }
    var refresh by remember { mutableStateOf(0) }
    val machines by store.machines.collectAsStateWithLifecycle(emptyList())
    val on = machines.filter { !it.off }

    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    // Asked again when a computer comes back, so a late one fills its gap by itself.
    val answering = on.filter { it.online }.map { it.id }.toSet()
    LaunchedEffect(refresh, answering) {
        if (refresh == 0) return@LaunchedEffect
        state = ArchiveState(state.pages, loading = true, state.missing)
        val asked = store.machines.first().filter { !it.off }
        val answers = withContext(Dispatchers.Default) { coroutineScope { asked.map { async { it to readArchive(store, it) } }.awaitAll() } }
        // What a computer sent before stays until it answers again.
        val before = state.pages.orEmpty().associateBy { it.environmentId }
        state = ArchiveState(
            answers.mapNotNull { (machine, page) -> page ?: before[machine.id] }, loading = false,
            missing = answers.filter { it.second == null }.map { it.first.label },
        )
    }
    // Archive contents and session permissions arrive independently. A retry or a
    // change of grants must update the visible actions without another archive request.
    val operators = on.filter { it.mayOperate }.mapTo(HashSet()) { it.id }
    val pages = state.pages
    val groups by produceState<List<ArchiveGroup>?>(null, pages, query, oldest, machine, on.size) {
        value = pages?.let { withContext(Dispatchers.Default) { archiveGroups(it, machine, query, oldest, on.size > 1, System.currentTimeMillis()) } }
    }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it) ui.openSwipe = null } }
    val menus = LocalMenus.current

    fun leave(row: ArchiveRow, method: String, failed: String, done: String?) {
        store.scope.launch {
            scope.launch { ui.leaving[row.key] = Unit }
            val answer = store.changes.ask(row.environmentId, "orchestration.dispatchCommand", buildJsonObject {
                put("type", method)
                put("commandId", java.util.UUID.randomUUID().toString())
                put("threadId", row.threadId)
            })
            delay(260)
            scope.launch {
                if (answer.isSuccess) {
                    state = ArchiveState(state.pages?.map { page ->
                        if (page.environmentId != row.environmentId) page else ArchivePage(page.environmentId, page.machine, page.projects, page.threads.filter { it.id != row.threadId })
                    }, state.loading, state.missing)
                    if (done != null) navigator.toast(done, say(R.string.home_open)) { navigator.open(Route.Thread(row.environmentId, row.threadId, row.title)) }
                } else {
                    Haptics.reject(view)
                    navigator.toast(sayBoth(failed, answer.exceptionOrNull()?.message))
                }
                ui.leaving.remove(row.key)
            }
        }
    }
    fun delete(row: ArchiveRow) {
        graph.drafts.discard(dev.mako.vita.code.data.Drafts.thread(row.environmentId, row.threadId))
        leave(row, "thread.delete", sayCount(R.plurals.home_could_delete, 1), null)
    }
    // The menu has asked already. A swipe has not.
    fun act(row: ArchiveRow, action: RowAction, asked: Boolean) {
        if (action == RowAction.Unarchive) {
            Haptics.commit(view)
            leave(row, "thread.unarchive", say(R.string.home_could_unarchive), say(R.string.home_unarchived))
        } else if (asked) delete(row)
        else navigator.confirm(sayCount(R.plurals.home_delete_ask, 1), say(R.string.home_delete_one, row.title), say(R.string.home_delete)) { delete(row) }
    }

    val listed = groups.orEmpty()
    val cards = rememberListCards(
        remember(listed) { listed.flatMap { group -> listOf("group:${group.key}") + group.rows.map { it.key } } },
        remember(listed) { listed.flatMap { group -> listOf<CardPlace?>(null) + group.rows.indices.map { place(it, group.rows.size) } } }, CardRound,
    )
    PullRefresh(state.loading && pages != null, stringResource(R.string.home_refresh), { refresh++ }, Modifier.fillMaxSize(), WindowInsets.statusBars.asPaddingValues().calculateTopPadding()) {
        Page(stringResource(R.string.home_archive_title), navigator::back, state = list, cards = cards) {
            item(key = "search") {
                val changed = oldest || machine != null
                SearchTools(
                    stringResource(if (changed) R.string.home_filter_on else R.string.home_filter), changed,
                    Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
                    onFilter = { from ->
                        menus.open(archiveMenu(on.map { MachineChoice(it.id, it.label) }, { machine }, { oldest }, { machine = it }, { oldest = it }) { refresh++ }, from)
                    },
                ) { field -> SearchField(query, stringResource(R.string.home_archive_search), { query = it }, field) }
            }
            if (state.missing.isNotEmpty() && !state.loading) item(key = "missing") {
                Row(Modifier.fillMaxWidth().padding(horizontal = Margin), verticalAlignment = Alignment.CenterVertically) {
                    Text(pluralStringResource(R.plurals.home_archive_missing, state.missing.size, state.missing.size, sayList(state.missing)), Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted)
                    Button(stringResource(R.string.home_try_again), tone = Tone.Quiet) { refresh++ }
                }
            }
            val shown = groups
            when {
                shown == null -> item(key = "loading") { LoadingRows() }
                shown.isEmpty() && query.isNotBlank() -> item(key = "none") { Empty(stringResource(R.string.home_nothing_found), stringResource(R.string.home_archive_none, query.trim())) }
                shown.isEmpty() && state.missing.isEmpty() -> item(key = "empty") { Empty(stringResource(R.string.home_archive_empty_title), stringResource(R.string.home_archive_empty)) }
                else -> shown.forEach { group ->
                    item(key = "group:${group.key}", contentType = "group") {
                        SectionLabel(listOfNotNull(group.title, group.machine).joinToString(Between), Modifier.settling(this, fades = false))
                    }
                    itemsIndexed(group.rows, key = { _, row -> row.key }, contentType = { _, _ -> "row" }) { index, row ->
                        val at = place(index, group.rows.size)
                        ArchivedItem(row, group.mark, at, ui, row.environmentId in operators, Modifier.settling(this, fades = false).onCard(cards, row.key, at)) { action, asked -> act(row, action, asked) }
                    }
                }
            }
        }
    }
}

/** Open the conversation in place. Holding it still offers Unarchive and Delete. */
@Composable
private fun ArchivedItem(row: ArchiveRow, mark: ProjectMark, at: CardPlace, ui: HomeUi, mayOperate: Boolean, modifier: Modifier, onAction: (RowAction, asked: Boolean) -> Unit) {
    val menus = LocalMenus.current
    val navigator = LocalNavigator.current
    val radius = with(LocalDensity.current) { CardRound.toPx() }
    val place = remember { Place() }
    val origin = rememberOrigin(corner = CardRound)
    val time = @Composable { place: Modifier -> Text(row.time, Vita.type.value, place, color = Vita.colors.muted, maxLines = 1) }
    fun menu() = menus.open(
        Menu(
            MenuHead(row.title, row.facts.ifEmpty { null }, aside = { time(Modifier) }, tile = { ProjectIcon(mark) }),
            groups = if (!mayOperate) emptyList() else listOf(
                listOf(Act(say(R.string.home_unarchive), icon = Icons.Unarchive) { onAction(RowAction.Unarchive, true) }),
                listOf(Ask(say(R.string.home_delete), say(dev.mako.vita.code.core.R.string.core_menu_delete_ask), say(R.string.home_delete), icon = Icons.Trash) { onAction(RowAction.Delete, true) }),
            ),
        ),
        origin,
    )
    val swipe = if (mayOperate) RowSwipe(RowAction.Unarchive, RowAction.Delete) else null
    SwipeRow(row.key, swipe, ui, enabled = true, onAction = { onAction(it, false) }, modifier = modifier) {
        CompositionLocalProvider(LocalOrigin provides origin) {
            Beat(
                Modifier.placed(place).menuOrigin(origin).touchRow(label = stringResource(R.string.home_open), onLongPress = { menu() }) {
                    if (ui.openSwipe != null) ui.openSwipe = null
                    else navigator.open(Route.Thread(row.environmentId, row.threadId, row.title), place.at?.takeIf { it.isAttached }?.boundsInRoot(), radius)
                }.semantics(mergeDescendants = true) {
                    if (swipe != null) customActions = listOf(RowAction.Unarchive, RowAction.Delete).map { CustomAccessibilityAction(say(it.label)) { onAction(it, false); true } }
                }.cardEnds(at),
                tile = { ProjectIcon(mark, Modifier.menuPart(OriginPart.Tile)) }, aside = { time(it.menuPart(OriginPart.Aside)) },
                line = if (row.facts.isEmpty()) null else ({ Text(row.facts, Vita.type.small, Modifier.menuPart(OriginPart.Detail), color = Vita.colors.muted, maxLines = 1) }),
            ) { Text(row.title, Vita.type.row, it.menuPart(OriginPart.Title, Vita.colors.ink), maxLines = 2) }
        }
    }
}

private suspend fun readArchive(store: HomeStore, machine: Machine): ArchivePage? {
    val answer = store.changes.ask(machine.id, "orchestration.getArchivedShellSnapshot").getOrNull()?.obj() ?: return null
    val live = machine.shell.threads
    val hidden = machine.hiddenTags.orEmpty()
    return ArchivePage(
        machine.id, machine.label,
        answer["projects"].arr().orEmpty().mapNotNull { row -> runCatching { WireJson.decodeFromJsonElement(ProjectShell.serializer(), row) }.getOrNull() }
            .let { all -> Shell(projects = all.associateBy { it.id }).markScratch(machine.scratchRoot).projects.values.toList() },
        // Brought back on another device meanwhile, or hidden by its tag like in the list.
        threadRows(answer["threads"]).filter { thread -> thread.id !in live && thread.lineage.listed && thread.tags.none { it in hidden } },
    )
}

/** The order, which computer, and asking all of them again. The choices stay open, since they can be seen at work behind it. */
private fun archiveMenu(machines: List<MachineChoice>, machine: () -> String?, oldest: () -> Boolean, onMachine: (String?) -> Unit, onOrder: (Boolean) -> Unit, onRefresh: () -> Unit) = Menu(MenuHead(say(R.string.home_archive_title)), content = { close ->
    WithRowLines(20.dp) { lines ->
        Column(lines.padding(bottom = 6.dp)) {
            Segments(listOf(stringResource(R.string.home_newest), stringResource(R.string.home_oldest)), if (oldest()) 1 else 0, Modifier.padding(horizontal = 8.dp).padding(bottom = 6.dp)) { onOrder(it == 1) }
            if (machines.size > 1 || machine() != null) {
                ValueRow(stringResource(R.string.home_all_computers), chosen = machine() == null) { onMachine(null) }
                machines.forEach { one -> ValueRow(one.label, chosen = machine() == one.id) { onMachine(one.id) } }
            }
            ValueRow(stringResource(R.string.home_refresh)) { close(); onRefresh() }
        }
    }
})
