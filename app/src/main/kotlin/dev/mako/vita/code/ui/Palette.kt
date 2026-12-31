package dev.mako.vita.code.ui

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.home.R as HomeR
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.links.ChatTile
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.MessageMatch
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SearchNames
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.matchesText
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.rankMessages
import dev.mako.vita.protocol.recentChats
import dev.mako.vita.protocol.searchThreads
import dev.mako.vita.protocol.searchesMessages
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** [detail] begins with what kind of thing it is, and goes on with where that is or what it acts on. */
private class Found(val key: String, val title: String, val detail: String?, val icon: String?, val keys: String? = null, val thread: HomeThread? = null, val go: () -> Unit)

/** One field for everything: what the app can do, projects, threads, and words said in them. `>` lists actions only. */
@Composable
fun Palette(workspace: Workspace, close: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val screens = LocalScreenKeys.current
    var input by remember { mutableStateOf("") }
    val query = input
    var selected by remember { mutableStateOf<String?>(null) }
    var searching by remember(query) { mutableStateOf(!query.startsWith(">") && searchesMessages(query)) }
    var finished by remember(query) { mutableStateOf(false) }
    var missed by remember(query) { mutableStateOf(emptyList<String>()) }
    var messages by remember(query) { mutableStateOf(emptyList<MessageMatch>()) }
    var results by remember { mutableStateOf(emptyList<Found>()) }
    var resultsFor by remember { mutableStateOf<String?>(null) }
    var submitWhenReady by remember { mutableStateOf(false) }
    val chosen = selected?.let { key -> results.indexOfFirst { it.key == key } } ?: 0
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    BestFirst(list, query, results.map { it.key })
    val text = LocalResources.current
    fun edit(value: String) {
        if (input == value) return
        input = value
        selected = null
        submitWhenReady = false
    }
    fun go(key: String?) {
        if (input != resultsFor) return
        val found = if (key == null) results.firstOrNull() else results.find { it.key == key }
        if (found == null) return
        close()
        found.go()
    }
    fun submit() {
        // A keyboard can deliver the edit and Enter before the next frame.
        if (input != resultsFor || searching && results.isEmpty()) submitWhenReady = true else go(selected)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        if (!searching) return@LaunchedEffect
        delay(200)
        askMessages(graph, query.trim()) { label, matches ->
            if (matches == null) missed = missed + label
            else if (matches.isNotEmpty()) messages = messages + matches
        }
        searching = false
    }
    LaunchedEffect(query, messages, text, searching) {
        val found = withContext(Dispatchers.Default) { find(graph, workspace, screens, text, query, messages) { run(it, workspace, screens, graph, context) } }
        if (query != input) return@LaunchedEffect
        finished = !searching
        results = found
        resultsFor = query
        if (submitWhenReady && (found.isNotEmpty() || !searching)) {
            submitWhenReady = false
            go(selected)
        }
    }
    LaunchedEffect(chosen) {
        if (chosen !in results.indices) return@LaunchedEffect
        // Keep three rows above the selection when there is room for them.
        val view = list.layoutInfo
        val visible = view.visibleItemsInfo.filter { it.offset >= view.viewportStartOffset && it.offset + it.size <= view.viewportEndOffset }
        val above = (visible.size - 1).coerceIn(0, 3)
        list.animateScrollToItem((chosen - above).coerceAtLeast(0))
        // A result with a second line may be taller than the rows it replaced.
        val after = list.layoutInfo
        val row = after.visibleItemsInfo.find { it.index == chosen }
        if (row == null || row.offset + row.size > after.viewportEndOffset) list.scrollToItem(chosen)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val step = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                else -> 0
            }
            when {
                step != 0 && input == resultsFor && results.isNotEmpty() -> true.also { selected = results[(chosen + step).mod(results.size)].key }
                event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { submit() }
                event.key == Key.Escape -> true.also { close() }
                else -> false
            }
        },
    ) {
        TextBox(
            query, { edit(it) }, text.getString(R.string.app_find), Modifier.focusRequester(focus),
            keyboard = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false), leading = Icons.Search, onDone = { submit() },
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).padding(vertical = 8.dp), list) {
            itemsIndexed(results, key = { _, it -> it.key }, contentType = { _, _ -> "found" }) { index, found ->
                FoundRow(found, index == chosen) { go(found.key) }
            }
            val status = when {
                !finished && (searching || messages.isNotEmpty()) -> text.getString(HomeR.string.home_search_running)
                missed.isNotEmpty() -> missed.joinToString() + " · " + text.getString(HomeR.string.home_search_failed)
                resultsFor == query && results.isEmpty() && query.isNotBlank() -> text.getString(R.string.app_find_none)
                else -> null
            }
            if (status != null) item { Text(status, Vita.type.body, Modifier.padding(horizontal = 12.dp, vertical = 20.dp), color = Vita.colors.muted) }
        }
    }
}

@Composable
private fun FoundRow(found: Found, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().semantics { selected = on }.background(if (on) Vita.colors.lifted else Color.Transparent, Shapes.tile)
        .touchRow(inset = 0.dp, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    if (found.thread != null) ChatTile(found.thread)
    else if (found.icon != null) Icon(found.icon, size = 20.dp, color = Vita.colors.muted)
    Column(Modifier.weight(1f)) {
        Text(found.title, Vita.type.row, maxLines = 1)
        if (found.detail != null) Text(found.detail, Vita.type.small, color = Vita.colors.muted, maxLines = 2)
    }
    if (found.keys != null) Text(found.keys, Vita.type.code, color = Vita.colors.faint, maxLines = 1)
}

private fun Command.keys(text: Resources) = text.getString(if (shift) R.string.app_ctrl_shift else R.string.app_ctrl, when (key) {
    android.view.KeyEvent.KEYCODE_COMMA -> ","
    android.view.KeyEvent.KEYCODE_GRAVE -> "`"
    android.view.KeyEvent.KEYCODE_TAB -> "Tab"
    else -> ('A' + (key - android.view.KeyEvent.KEYCODE_A)).toString()
})

private fun find(graph: Graph, workspace: Workspace, screens: ScreenKeys, text: Resources, query: String, messages: List<MessageMatch>, act: (Command) -> Unit): List<Found> {
    val actionsOnly = query.startsWith(">")
    val words = query.removePrefix(">").trim()
    val open = workspace.main.top as? Route.Thread
    val connections = graph.environments.connections.value.orEmpty()
    val several = connections.size > 1
    val names = connections.associate { it.id to it.saved.label }
    fun kind(name: Int, vararg where: String?) = (listOf(text.getString(name)) + where.filterNot { it.isNullOrBlank() }).joinToString(" · ")
    val everywhere = if (several) text.getString(HomeR.string.home_all_computers) else names.values.singleOrNull()
    // What is open can have got another name since.
    val here = open?.let { graph.environments.find(it.environmentId)?.shell?.value?.threads?.get(it.threadId)?.title ?: it.title }
    val computer = open?.let { names[it.environmentId] }
    fun scope(command: Command): String = when {
        command.ofThread -> kind(R.string.app_kind_action, here, computer)
        // With several computers the page itself asks for one.
        command == Command.NewThread -> kind(R.string.app_kind_action, names.values.singleOrNull())
        command == Command.Search -> kind(R.string.app_kind_action, everywhere)
        command == Command.Find -> kind(R.string.app_kind_action, here, computer.takeIf { here != null })
        command == Command.NextTab || command == Command.PreviousTab || command == Command.Settings -> kind(R.string.app_kind_page)
        else -> kind(R.string.app_kind_action)
    }
    val actions = Command.entries.filter { it != Command.Palette && offered(it, workspace, screens) && (words.isEmpty() || matchesText(words, text.getString(it.title))) }
        .map { command -> Found("action:$command", text.getString(command.title), scope(command), command.icon, command.keys(text)) { act(command) } }
    val tabs = Place.entries.filter { it != workspace.place && it != Place.Settings && it != Place.Gallery && (words.isEmpty() && actionsOnly || words.isNotEmpty() && matchesText(words, text.getString(it.title))) }
        .map { place -> Found("tab:$place", text.getString(place.title), kind(R.string.app_kind_page), place.icon) { workspace.goTo(place) } }
    val workflows = listOf(Found("action:workflows", text.getString(R.string.app_workflows), kind(R.string.app_kind_page), Icons.Branch) { workspace.fromOutside.open(Route.Workflows()) })
        .filter { (words.isEmpty() || matchesText(words, it.title)) && connections.any { it.saved.enabled && it.config.value.settings()["workflowsEnabled"].bool() == true } }
    val review = text.getString(dev.mako.vita.code.core.R.string.core_year_review)
    val gallery = text.getString(dev.mako.vita.code.core.R.string.core_gallery)
    val bookmarks = text.getString(HomeR.string.home_bookmarks)
    val pictures = text.getString(dev.mako.vita.code.thread.R.string.thread_gallery_title)
    val extras = buildList {
        addAll(workflows)
        // Keep recent chats near the top until the user actually searches for a setting.
        if (actionsOnly || words.isNotEmpty()) {
            fun setting(page: String, label: Int) {
                val title = text.getString(label)
                if (words.isEmpty() || matchesText(words, title)) {
                    add(Found("settings:$page", title, kind(R.string.app_kind_page, text.getString(R.string.app_settings)), Icons.Gear) {
                        workspace.fromOutside.open(Route.Settings(page))
                    })
                }
            }
            setting(SettingsPages.Notifications, SettingsR.string.settings_page_notifications)
            setting(SettingsPages.Appearance, SettingsR.string.settings_page_appearance)
            setting(SettingsPages.Help, SettingsR.string.settings_page_help)
            setting(SettingsPages.ThreadList, SettingsR.string.settings_page_thread_rows)
            setting(SettingsPages.About, SettingsR.string.settings_page_about)
        }
        if (connections.isNotEmpty() && (words.isEmpty() || matchesText(words, "$gallery $pictures gallery pictures"))) {
            add(Found("action:gallery", gallery, kind(R.string.app_kind_page, everywhere), Icons.Pictures) { workspace.goTo(Place.Gallery) })
        }
        if (connections.isNotEmpty() && (actionsOnly && words.isEmpty() || words.isNotEmpty() && matchesText(words, bookmarks))) {
            add(Found("action:bookmarks", bookmarks, kind(R.string.app_kind_page, everywhere), Icons.Pin) { workspace.fromOutside.open(Route.Bookmarks) })
        }
        if (connections.any { it.saved.enabled } && (words.isEmpty() || matchesText(words, "$review wrapped"))) {
            add(Found("action:wrapped", review, kind(R.string.app_kind_page), Icons.Gauge) { workspace.fromOutside.open(Route.Settings("wrapped")) })
        }
    }
    if (actionsOnly) return actions + tabs + extras
    val threads = connections.flatMap { connection ->
        connection.shell.value.threads.values.mapNotNull { thread ->
            val current = connection.id == open?.environmentId && thread.id == open.threadId
            if (current || thread.handoff?.state == "departed" || !thread.lineage.listed || thread.archivedAt != null || thread.deletedAt != null) null
            else HomeThread(connection.id, thread)
        }
    }
    fun projectOf(thread: HomeThread) = graph.environments.find(thread.environmentId)?.shell?.value?.projects?.get(thread.shell.projectId)?.title
    fun row(thread: HomeThread, detail: String?) = Found("thread:${thread.key}", thread.shell.title, detail, null, thread = thread) {
        workspace.fromOutside.open(Route.Thread(thread.environmentId, thread.id, thread.shell.title))
    }
    fun place(thread: HomeThread) = kind(R.string.app_thread, projectOf(thread), names[thread.environmentId].takeIf { several })
    val now = System.currentTimeMillis()
    if (words.isEmpty()) return actions + extras + recentChats(threads, 8).map { row(it, place(it)) }
    val ranked = searchThreads(threads, words, SearchNames(::projectOf) { names[it.environmentId] }, now).take(12)
    val listed = ranked.mapTo(HashSet()) { it.key }
    val byKey = threads.associateBy { it.key }
    val said = rankMessages(messages, byKey, now).filter { it.key !in listed }.distinctBy { it.key }.take(8).map { match -> row(byKey.getValue(match.key), kind(R.string.app_kind_message, names[match.environmentId].takeIf { several }, match.snippet.replace('\n', ' '))) }
    val projects = connections.flatMap { connection -> connection.shell.value.projects.values.filter { it.archivedAt == null && matchesText(words, it.title) }.map { connection to it } }
        .take(5).map { (connection, project) ->
            Found("project:${connection.id}:${project.id}", project.title, kind(R.string.app_kind_project, if (several) text.getString(R.string.app_new_thread_on, connection.saved.label) else text.getString(R.string.app_new_thread)), Icons.Folder) {
                workspace.fromOutside.open(Route.NewThread(connection.id, project.id))
            }
        }
    return ranked.map { row(it, place(it)) } + (actions + tabs + extras).take(5) + projects + said
}

private suspend fun askMessages(graph: Graph, query: String, report: (String, List<MessageMatch>?) -> Unit) = coroutineScope {
    graph.environments.connections.value.orEmpty().filter { it.link.value == Link.Online }.forEach { connection ->
        launch {
            val matches = try {
                withTimeoutOrNull(5_000) {
                    val response = connection.call("orchestration.searchThreads", buildJsonObject {
                        put("query", query.take(200))
                        put("limit", 20)
                    })
                    response.obj()?.get("matches").arr()?.mapNotNull { match ->
                        match.obj()?.let { MessageMatch.of(connection.id, it) }
                    }
                }
            } catch (_: IOException) {
                null
            } catch (_: RpcException) {
                null
            }
            report(connection.saved.label, matches)
        }
    }
}
