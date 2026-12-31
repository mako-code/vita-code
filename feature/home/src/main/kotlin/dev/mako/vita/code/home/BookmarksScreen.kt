package dev.mako.vita.code.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.MarkExcerpts
import dev.mako.vita.code.data.MarkWords
import dev.mako.vita.code.data.bookmarkKey
import dev.mako.vita.code.data.bookmarkParts
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.SearchTools
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.letterStart
import dev.mako.vita.protocol.markedRanges
import dev.mako.vita.protocol.matchesText
import dev.mako.vita.protocol.plainWords
import dev.mako.vita.protocol.quoteOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Bookmark(
    val key: String,
    val route: Route.Thread,
    val computer: MachineChoice,
    val project: ProjectChoice?,
    val excerpt: MarkWords,
    val connection: EnvironmentConnection,
    val pairing: String,
    val canQuote: Boolean,
) {
    fun matches(query: String, text: String = excerpt.words) = query.isBlank() || matchesText(
        query, listOfNotNull(route.title, computer.label, project?.label, excerpt.asked, text).joinToString(" "),
    )

    suspend fun read(marks: MarkExcerpts) = marks.read(connection, route.threadId, checkNotNull(route.itemId))
}

/** Show why a result matched even if the word was at the very end of a long reply. */
private fun nearMatch(text: String, query: String): String {
    val at = text.indexOf(query.trim(), ignoreCase = true).takeIf { it >= 0 } ?: markedRanges(query, text).firstOrNull()?.first ?: 0
    val start = letterStart(text, at - 56)
    val end = letterEnd(text, start + 160).coerceAtLeast(start)
    return (if (start > 0) "…" else "") + text.substring(start, end).trim() + (if (end < text.length) "…" else "")
}

/** Use the same excerpts as the chat, without starting a conversation subscription or asking a computer to search. */
@Composable
private fun bookmarks(connection: EnvironmentConnection, saved: Map<String, Map<String, MarkWords>>): List<Bookmark> {
    val record by connection.record.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val access by connection.chatAccess.collectAsStateWithLifecycle()
    if (access == null || !scopes.canReadChats()) return emptyList()
    val entries = saved[record.pairing] ?: return emptyList()
    val shell by connection.shell.collectAsStateWithLifecycle()
    return remember(record, entries, shell, scopes) {
        val computer = MachineChoice(record.id, record.label)
        val prefix = "${record.id.length}:${record.id}:"
        entries.mapNotNull { (key, words) ->
            val (thread, message) = bookmarkParts(key) ?: return@mapNotNull null
            if (!connection.mayKeep(thread)) return@mapNotNull null
            val chat = shell.threads[thread]
            val route = Route.Thread(record.id, thread, chat?.title ?: words.title.orEmpty(), message)
            val project = (chat?.projectId ?: words.projectId)?.let { id ->
                val title = shell.projects[id]?.shownTitle ?: words.projectTitle?.takeIf { id == words.projectId }
                title?.let { ProjectChoice(prefix + id, it) }
            }
            val writable = scopes?.contains(Scope.OrchestrationOperate.wire) != false &&
                chat?.archivedAt == null && chat?.isProviderSubagent != true
            Bookmark(prefix + key, route, computer, project, words, connection, record.pairing, words.reply && writable)
        }.asReversed()
    }
}

@Composable
fun BookmarksScreen() {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val saved by graph.prefs.state(MarkExcerpts.All)
    val sources = connections.orEmpty().map { connection -> key(connection) { bookmarks(connection, saved) } }
    val rows = remember(sources) { sources.flatten().sortedByDescending { it.excerpt.markedAt } }
    var query by rememberSaveable { mutableStateOf("") }
    var computer by rememberSaveable { mutableStateOf<String?>(null) }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    val machines = remember(rows) { rows.map { it.computer }.distinctBy { it.id }.sortedBy { it.label } }
    val projects = remember(rows, computer) {
        val choices = rows.filter { computer == null || it.computer.id == computer }.distinctBy { it.project?.key }
        val names = choices.groupingBy { it.project?.label }.eachCount()
        choices.mapNotNull { row ->
            val one = row.project ?: return@mapNotNull null
            if (names[one.label] == 1) one else one.copy(label = one.label + Between + row.computer.label)
        }.sortedBy { it.label }
    }
    val scoped = remember(rows, computer, project) {
        rows.filter { (computer == null || it.computer.id == computer) && (project == null || it.project?.key == project) }
    }
    val search = query.trim()
    val immediate = remember(scoped, search) { scoped.filter { it.matches(search) } }
    var more by remember(scoped, search) { mutableStateOf<Map<String, String>?>(null) }
    val looking = immediate.size < scoped.size && more == null
    LaunchedEffect(scoped, search) {
        if (immediate.size == scoped.size) return@LaunchedEffect
        delay(150)
        // Keep only small snippets in the list. Read one local message at a time and
        // cancel the old search when the user types or access to a computer changes.
        more = withContext(Dispatchers.Default) {
            val known = immediate.mapTo(HashSet()) { it.key }
            buildMap {
                for (row in scoped) {
                    if (row.key in known) continue
                    val text = row.read(graph.marks) ?: continue
                    if (row.matches(search, text)) put(row.key, nearMatch(text, search))
                }
            }
        }
    }
    val results = remember(scoped, immediate, more) {
        if (more.isNullOrEmpty()) immediate else {
            val keys = immediate.mapTo(HashSet()) { it.key } + more.orEmpty().keys
            scoped.filter { it.key in keys }
        }
    }
    val picked = projects.find { it.key == project }
    val machine = machines.find { it.id == computer }
    val filtered = project != null || computer != null
    fun reset() { computer = null; project = null }
    Page(stringResource(R.string.home_bookmarks), navigator::back) {
        if (connections == null) {
            item { LoadingRows() }
            return@Page
        }
        if (rows.isEmpty() && !filtered && query.isEmpty()) {
            item { Empty(stringResource(R.string.home_bookmarks_empty_title), stringResource(R.string.home_bookmarks_empty)) }
            return@Page
        }
        item(key = "search") {
            SearchTools(
                stringResource(if (filtered) R.string.home_filter_on else R.string.home_filter), filtered,
                Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
                onFilter = { from ->
                    menus.open(Menu(MenuHead(say(R.string.home_bookmarks)), groups = listOf(listOfNotNull(
                        filterPage(say(R.string.home_project), Icons.Project, say(R.string.home_all_projects), projects, picked, { it.label }) { project = it?.key }
                            .takeIf { projects.isNotEmpty() || project != null },
                        filterPage(say(R.string.home_computer), Icons.Machine, say(R.string.home_all_computers), machines, machine, { it.label }) {
                            computer = it?.id
                            if (computer != null && rows.none { row -> row.computer.id == computer && row.project?.key == project }) project = null
                        },
                        Act(say(R.string.home_filter_reset), icon = Icons.Reset) { reset() }.takeIf { filtered },
                    ))), from)
                },
            ) { field -> SearchField(query, stringResource(R.string.home_bookmarks_search), { query = it }, field) }
        }
        if (filtered) item(key = "filter") {
            val names = listOfNotNull(picked?.label, machine?.label).joinToString(Between)
            if (names.isNotEmpty()) Text(stringResource(R.string.home_only, names), Vita.type.small, Modifier.padding(horizontal = Margin).padding(bottom = 12.dp), color = Vita.colors.muted)
        }
        if (results.isEmpty() && looking) item { LoadingRows() }
        if (results.isEmpty() && !looking) item(key = "none") {
            Empty(stringResource(R.string.home_nothing_found), stringResource(R.string.home_bookmarks_none), action = stringResource(R.string.home_show_all)) {
                reset()
                query = ""
            }
        }
        itemsIndexed(results, key = { _, row -> row.key }) { index, row ->
            BookmarkItem(row, place(index, results.size), machines.size > 1, search, more?.get(row.key))
        }
    }
}

@Composable
private fun BookmarkItem(row: Bookmark, at: CardPlace, several: Boolean, query: String, match: String?) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val route = row.route
    val scope = rememberCoroutineScope()
    val message = checkNotNull(route.itemId)
    val connection = row.connection
    fun accessible() = graph.environments.find(route.environmentId) === connection &&
        connection.saved.pairing == row.pairing && connection.mayKeep(route.threadId) &&
        connection.chatAccess.value != null && connection.scopes.value.canReadChats()
    val source = listOfNotNull(row.project?.label, row.computer.label.takeIf { several || row.project == null }).joinToString(Between)
    val origin = remember { Place() }
    val radius = with(LocalDensity.current) { CardRound.toPx() }
    var full by remember(row) { mutableStateOf<String?>(null) }
    var loaded by remember(row) { mutableStateOf(false) }
    LaunchedEffect(row) { full = row.read(graph.marks); loaded = true }
    var quoting by remember(row) { mutableStateOf(false) }
    var expanded by rememberSaveable(row.key) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().placed(origin).onCard(at, tiled = false).cardEnds(at).padding(end = 16.dp), verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).touchRow {
                if (accessible()) {
                    navigator.open(route, origin.at?.takeIf { it.isAttached }?.boundsInRoot(), radius)
                }
            }.padding(start = CardText, end = 8.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(source, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
            if (route.title.isNotBlank()) Text(route.title, Vita.type.label, maxLines = 2)
            val colors = Vita.colors
            row.excerpt.asked?.takeIf { it.isNotBlank() && it != route.title }?.let {
                BasicText(remember(it, query, colors) { found(it, query, colors.ink) }, style = Vita.type.small.copy(color = colors.muted), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val words = full?.takeIf { expanded } ?: match ?: row.excerpt.words.ifBlank { stringResource(R.string.home_bookmark_message) }
            val shown = remember(words, query, colors) { found(words, query, colors.accent) }
            val style = Vita.type.body.copy(color = colors.ink)
            if (expanded) SelectionContainer { BasicText(shown, style = style) } else BasicText(shown, style = style)
        }
        Column {
            if (full != null) IconButton(
                if (expanded) Icons.ChevronUp else Icons.Chevron,
                stringResource(if (expanded) R.string.home_bookmark_collapse else R.string.home_bookmark_read),
                tint = Vita.colors.accent,
            ) { expanded = !expanded }
            if (row.canQuote && loaded && (full ?: row.excerpt.words).isNotBlank()) {
                IconButton(Icons.Quote, stringResource(R.string.home_bookmark_quote), tint = Vita.colors.accent) {
                    if (quoting) return@IconButton
                    quoting = true
                    val saved = full
                    scope.launch {
                        try {
                            // Never quote the highlighted search snippet in place of the saved reply.
                            val quote = withContext(Dispatchers.Default) {
                                val text = saved?.let(::plainWords) ?: row.excerpt.words
                                quoteOf(route.environmentId, route.threadId, message, text, 0, text.length)
                            }
                            graph.drafts.awaitLoaded()
                            val chat = connection.shell.value.threads[route.threadId]
                            if (!accessible() || chat?.archivedAt != null || chat?.isProviderSubagent == true ||
                                connection.scopes.value?.contains(Scope.OrchestrationOperate.wire) == false ||
                                graph.prefs[MarkExcerpts.All][row.pairing]?.get(bookmarkKey(route.threadId, message)) != row.excerpt) return@launch
                            if (quote == null) return@launch navigator.toast(say(R.string.home_bookmark_long))
                            if (!graph.drafts.whole) return@launch navigator.toast(say(R.string.home_try_again))
                            val draft = graph.drafts.open(Drafts.thread(route.environmentId, route.threadId))
                            if (draft.underway != null) return@launch navigator.toast(say(R.string.home_already_sending))
                            if (draft.insertQuote(quote, atEnd = true)) navigator.open(route.copy(itemId = null))
                            else navigator.toast(say(R.string.home_bookmark_no_room))
                        } finally {
                            quoting = false
                        }
                    }
                }
            }
            IconButton(Icons.Unpin, stringResource(R.string.home_unmark), tint = Vita.colors.muted) {
                graph.marks.set(connection, route.threadId, message, null)
            }
        }
    }
}
