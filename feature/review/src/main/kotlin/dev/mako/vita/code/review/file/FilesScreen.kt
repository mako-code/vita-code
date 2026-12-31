package dev.mako.vita.code.review.file

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.SearchLine
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.code.CodePage
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.markOpen
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.pull.PullSkeletons
import dev.mako.vita.code.review.pull.runCatchingStream
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.returnTo
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayNamed
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.review.toggle
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.ContentMatch
import dev.mako.vita.protocol.review.TreeRow
import dev.mako.vita.protocol.review.joinPath
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadId
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A file can itself be called "cut" or "search-error", the keys of the notices. */
internal fun fileRowKey(path: String) = "file:$path"

/** Keep the same room for names and retry actions even in deeply nested folders. */
internal fun folderIndent(depth: Int) = (minOf(depth, 10) * 16).dp

/** The folder a thread works in. Files can be read here, and nothing can be changed. */
@Composable
fun FilesScreen(route: Route.Files) {
    val navigator = LocalNavigator.current
    var picked by rememberSaveable(route) { mutableStateOf<String?>(null) }
    var line by rememberSaveable(route) { mutableStateOf<Int?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < 840.dp) {
            Folder(route, null, Modifier.fillMaxSize()) { path, at, origin -> navigator.open(Route.File(route.environmentId, route.cwd, path, route.threadId, at), origin) }
        } else {
            var shown by rememberSaveable { mutableStateOf(true) }
            Row {
                if (shown || picked == null) Folder(route, picked, Modifier.width(320.dp).fillMaxHeight()) { path, at, _ -> picked = path; line = at }
                Box(Modifier.weight(1f)) {
                    val path = picked
                    if (path != null) key(path, line) { FileScreen(Route.File(route.environmentId, route.cwd, path, route.threadId, line), onBack = { if (shown) shown = false else shown = true }, backIcon = Icons.Folder, backLabel = if (shown) say(R.string.review_hide_files) else say(R.string.review_show_files)) }
                }
            }
        }
    }
}

@Composable
private fun Folder(route: Route.Files, current: String?, modifier: Modifier, onOpen: (path: String, line: Int?, origin: androidx.compose.ui.geometry.Rect) -> Unit) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val machine = connection(route.environmentId)
    val online = machine.online()
    val title = route.cwd.trimEnd('/').substringAfterLast('/').ifEmpty { route.cwd }
    if (machine == null || !machine.may(Scope.FilesystemRead)) {
        return Box(modifier) { CodePage(title, null, navigator::back) { NoFileAccess(machine) } }
    }
    val scope = rememberCoroutineScope()
    val model = remember(machine, route.cwd) { FolderModel.of(machine, route.cwd) }
    val reach = rememberFileReach(route.environmentId, route.cwd, route.threadId)
    var searching by rememberSaveable { mutableStateOf(model.query.isNotEmpty()) }
    var asked by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    // Leaving the search returns to the folder that was read before it.
    var beforeItem by rememberSaveable { mutableIntStateOf(0) }
    var beforeOffset by rememberSaveable { mutableIntStateOf(0) }
    fun search() {
        if (!searching) { beforeItem = list.firstVisibleItemIndex; beforeOffset = list.firstVisibleItemScrollOffset }
        searching = true
    }
    fun closeSearch() {
        searching = false
        model.query = ""
        scope.launch { list.returnTo(beforeItem to beforeOffset) { model.query.isEmpty() } }
    }
    val hits = model.hits.takeIf { searching && model.inside && model.query.isNotEmpty() && model.hitsAnswered }
    val target = if (online && hits != null && hits.matches.isNotEmpty() && model.searchError == null &&
        machine.may(Scope.OrchestrationRead) && machine.may(Scope.OrchestrationOperate)
    ) {
        val shell by machine.shell.collectAsStateWithLifecycle()
        val task = route.taskDraftKey?.let { remember(it) { graph.drafts.open(it) } }
        route.destination(shell, task?.place)
    } else null
    // Keep selections on this screen only. The cached folder may also be open from another chat.
    var picks by remember(model, route, target, hits) { mutableStateOf<Set<ContentMatch>?>(null) }
    val chosen = picks
    fun pick(match: ContentMatch) {
        val currentPicks = picks.orEmpty()
        picks = if (match in currentPicks) currentPicks - match else currentPicks + match
    }
    BackHandler(enabled = searching && LocalOnTop.current) { if (picks != null) picks = null else closeSearch() }
    OnScreenKey(ScreenKey.Find, enabled = LocalOnTop.current && route.cwd.isNotBlank()) { picks = null; search(); asked++ }
    LaunchedEffect(model, machine, online) { if (online) model.renew(machine) }
    LaunchedEffect(model, machine, online, model.query, model.inside, model.options) {
        if (!online) return@LaunchedEffect
        if (model.query.isNotEmpty()) delay(if (model.inside) 350 else 200)
        model.search(machine)
    }
    Box(modifier) {
        CodePage(
            chosen?.let { sayCount(R.plurals.review_lines, it.size) } ?: title,
            if (!online && model.loaded) say(R.string.review_offline) else null,
            onBack = { if (picks != null) picks = null else navigator.back() },
            backIcon = if (chosen != null) Icons.Close else Icons.Back,
            backLabel = say(if (chosen != null) R.string.review_cancel else R.string.review_back),
            actions = {
                when {
                    chosen != null && target != null -> QuietAction(say(R.string.review_ask_agent), enabled = chosen.isNotEmpty()) {
                        if (picks == chosen && model.hits === hits && model.hitsAnswered && model.searchError == null &&
                            route.askAbout(graph, machine, navigator, target, chosen)
                        ) picks = null
                    }
                    target != null -> IconButton(Icons.Select, say(R.string.review_select_matches)) { picks = emptySet() }
                    !searching && route.cwd.isNotBlank() -> IconButton(Icons.Search, say(R.string.review_search_files)) { search() }
                }
            },
        ) {
            Column {
                if (searching && chosen == null) {
                    SearchLine(model.query, say(R.string.review_search_files), { model.query = it }, {}, asked = asked, onClose = { closeSearch() })
                    Segments(listOf(say(R.string.review_search_names), say(R.string.review_search_contents)), if (model.inside) 1 else 0, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { model.inside = it == 1 }
                    if (model.inside) SearchOptions(model.options) { model.options = it }
                }
                if (searching && model.inside && model.query.isNotEmpty()) {
                    if (hits?.regexFallbackError != null) {
                        Text(say(R.string.review_regex_literal), Vita.type.small, Modifier.padding(24.dp, 8.dp), color = Vita.colors.amber)
                    }
                    when {
                        model.tooLong -> Text(say(R.string.review_search_too_long), Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.rose)
                        hits != null && hits.matches.isEmpty() -> Text(say(R.string.review_no_file_contains), Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.muted)
                        hits != null -> ContentHits(hits, chosen, if (target == null) null else ({ pick(it) })) { match, origin -> model.selected = match.path; onOpen(match.path, match.lineNumber, origin) }
                        !online -> Text(sayNamed(R.string.review_files_wait, R.string.review_files_wait_unnamed, machine.saved.label), Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.muted)
                        model.searchError != null -> Trouble(model.searchError!!.said()) { scope.launch { model.search(machine) } }
                        else -> PullSkeletons()
                    }
                    return@Column
                }
                // Neither the whole folder nor the matches for other words are an answer to these.
                val unanswered = model.query.isNotBlank() && !model.answered && (!online || model.searchError != null)
                val rows = if (unanswered) emptyList() else model.rows
                val currentRows by rememberUpdatedState(rows)
                val failedSearch by rememberUpdatedState(model.searchError != null && model.query.isNotBlank())
                val message = when {
                    route.cwd.isBlank() -> say(R.string.review_no_folder)
                    unanswered && model.searchError == null -> sayNamed(R.string.review_files_wait, R.string.review_files_wait_unnamed, machine.saved.label)
                    !unanswered && model.query.isNotBlank() && model.found != null && rows.isEmpty() -> say(R.string.review_no_file_named)
                    !model.loaded && !online -> sayNamed(R.string.review_files_wait, R.string.review_files_wait_unnamed, machine.saved.label)
                    model.empty && model.query.isBlank() -> say(R.string.review_folder_empty)
                    else -> null
                }
                if (message != null) return@Column Text(message, Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.muted)
                if (!model.loaded && model.query.isBlank()) {
                    if (model.errors[""] != null) Trouble(model.errors[""]!!.said()) { scope.launch { model.fill(machine) } } else PullSkeletons()
                    return@Column
                }
                val folder by remember(list) { derivedStateOf { parentOf(currentRows, list.firstVisibleItemIndex - if (failedSearch) 1 else 0) } }
                val parent = rows.indexOfFirst { it.entry.path == folder }
                PathStrip(rememberBranch(machine, route), folder, goes = parent >= 0) {
                    scope.launch { list.animateScrollToItem(parent + if (failedSearch) 1 else 0) }
                }
                Refreshing(model.refreshing, { if (online) scope.launch { model.refresh(machine) } }) {
                    LazyColumn(Modifier.fillMaxSize().edgeFade(Vita.colors.ground, top = 16.dp, bottom = 24.dp) { if (list.canScrollBackward) 1f else 0f }, list, PaddingValues(bottom = 48.dp)) {
                        if (model.searchError != null && model.query.isNotBlank()) item(key = "search-error") { Trouble(model.searchError!!.said(), action = null) }
                        itemsIndexed(rows, key = { _, row -> fileRowKey(row.entry.path) }, contentType = { _, row -> if (row.entry.folder) "folder" else "file" }) { index, row ->
                            Entry(row, model, reach, placeOf(index, rows.size), row.entry.path == current, onTouch = { if (!row.entry.folder && online) FileReads.start(machine, route.cwd, row.entry.path, graph.scope) }) { origin ->
                                if (row.entry.folder) model.toggle(machine.takeIf { online }, row.entry.path, scope) else { model.selected = row.entry.path; onOpen(row.entry.path, null, origin) }
                            }
                            model.errors[row.entry.path]?.takeIf { row.open }?.let { Trouble(it.said(), Modifier.padding(start = folderIndent(row.depth))) { scope.launch { model.fill(machine) } } }
                        }
                        if ((model.query.isNotBlank() && !unanswered && model.found?.truncated == true) || (model.query.isBlank() && model.cut)) item(key = "cut") {
                            Text(if (model.query.isNotBlank()) say(R.string.review_matches_cut) else say(R.string.review_folder_cut), Vita.type.small, Modifier.padding(24.dp, 12.dp), color = Vita.colors.muted)
                        }
                    }
                }
            }
        }
    }
}

/** The folder the first row in sight lies in. Empty for the one on top. */
internal fun parentOf(rows: List<TreeRow>, first: Int): String = rows.getOrNull(first.coerceAtLeast(0))?.entry?.path?.trimEnd('/')?.substringBeforeLast('/', "").orEmpty()

/** The branch of this folder, as its computer tells it. A thread knows its own before that. */
@Composable
private fun rememberBranch(machine: EnvironmentConnection, route: Route.Files): String? {
    val shell by machine.shell.collectAsStateWithLifecycle()
    var told by remember(machine, route.cwd) { mutableStateOf<String?>(null) }
    val seen = LocalOnTop.current
    WhileSeen(machine, route.cwd, seen, machine.online()) {
        if (seen && machine.link.value == Link.Online) runCatchingStream {
            machine.follow("subscribeVcsStatus", buildJsonObject { put("cwd", route.cwd) }).collect { status -> status.obj()?.get("local").obj()?.let { told = it["refName"].str() } }
        }
    }
    return told ?: shell.threads[route.threadId]?.takeIf { it.worktreePath?.trimEnd('/') == route.cwd.trimEnd('/') }?.branch
}

/** Where the rows below lie, however deep the tree is. A touch goes back up to that folder. */
@Composable
internal fun PathStrip(branch: String?, folder: String, goes: Boolean, onFolder: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(if (!goes) Modifier else Modifier.touchRow(label = say(R.string.review_to_folder), onClick = onFolder)).heightIn(min = 48.dp).padding(horizontal = 24.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (branch != null) {
        Icon(Icons.Branch, size = 14.dp, color = Vita.colors.muted)
        PathText(branch, Modifier.weight(1f, fill = false))
    }
    Icon(Icons.Folder, size = 14.dp, color = Vita.colors.muted)
    PathText(folder.ifEmpty { say(R.string.review_top_folder) }, Modifier.weight(2f, fill = false), color = Vita.colors.ink)
}

@Composable
private fun Entry(row: TreeRow, model: FolderModel, reach: FileReach, place: CardPlace, here: Boolean, onTouch: () -> Unit, onOpen: (androidx.compose.ui.geometry.Rect) -> Unit) {
    val spot = rememberSpot()
    val origin = rememberOrigin()
    val menus = LocalMenus.current
    val context = LocalContext.current
    val entry = row.entry
    fun menu() = menus.open(
        fileMenu(
            MenuHead(entry.name, entry.path.substringBeforeLast('/', "").ifEmpty { null }),
            FileActs(
                add = reach.add?.takeIf { !entry.folder }?.let { { it(entry.path) } }, save = reach.save?.takeIf { !entry.folder }?.let { { it(entry.path) } }, share = reach.share?.takeIf { !entry.folder }?.let { { it(entry.path) } },
                copies = listOf(Copying.path(entry.path) { Links.copy(context, entry.path) }, Copying.fullPath { Links.copy(context, joinPath(model.cwd, entry.path)) }),
            ),
        ),
        origin,
    )
    val turn by animateFloatAsState(if (row.open) 0f else -90f, Springs.spatial(), label = "folder")
    Row(
        // Lines start at the names, so they also show how deep a row lies.
        Modifier.fillMaxWidth().listCard(place, 52.dp + folderIndent(row.depth)).markOpen(Vita.colors.lifted) { here }.spot(spot)
            .pointerInput(entry.path) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); onTouch() } }
            .touchRow(onLongPress = { menu() }) { onOpen(spot.bounds) }.menuOrigin(origin).semantics(mergeDescendants = true) { if (entry.folder) stateDescription = if (row.open) say(R.string.review_expanded) else say(R.string.review_collapsed) }
            .graphicsLayer { alpha = if (entry.ignored == true) 0.5f else 1f }.heightIn(min = 48.dp)
            // Deep folders stop moving right, so that names keep some room.
            .padding(start = 24.dp + folderIndent(row.depth), end = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry.folder) Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turn }, 16.dp, Vita.colors.faint) else Icon(fileIcon(entry.name), size = 16.dp, color = if (here) Vita.colors.ink else Vita.colors.faint)
        PathText(entry.name, Modifier.weight(1f), Vita.type.body, if (entry.folder || here) Vita.colors.ink else Vita.colors.ink.copy(alpha = 0.86f))
        if (model.waits(entry.path) && row.open) Text(say(R.string.review_loading), Vita.type.small, color = Vita.colors.faint)
    }
}
