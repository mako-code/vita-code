package dev.mako.vita.code.review.issue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.LeftOut
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.ListTools
import dev.mako.vita.code.review.NoRepository
import dev.mako.vita.code.review.PickLine
import dev.mako.vita.code.review.PickPanel
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.Repositories
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.ListSearchKeys
import dev.mako.vita.code.review.SearchLine
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.Views
import dev.mako.vita.code.review.addressStrip
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.choices
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.entry
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.headline
import dev.mako.vita.code.review.issuesNow
import dev.mako.vita.code.review.labelColor
import dev.mako.vita.code.review.markOpen
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.pickOne
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.projectsOf
import dev.mako.vita.code.review.pull.PaneHead
import dev.mako.vita.code.review.pull.ProjectTrouble
import dev.mako.vita.code.review.pull.PullSkeletons
import dev.mako.vita.code.review.pull.awayNote
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.returnTo
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.rowMotion
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.shows
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.FollowsHero
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalOpenRoute
import dev.mako.vita.code.ui.Measure
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.prepareFirstRows
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.AssigneeCandidate
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.review.IssueCandidates
import dev.mako.vita.protocol.review.IssueDestination
import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.IssueListResult
import dev.mako.vita.protocol.review.IssuePages
import dev.mako.vita.protocol.review.IssueScope
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.ListProjectError
import dev.mako.vita.protocol.review.PlacedIssue
import dev.mako.vita.protocol.review.Repository
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.review.SavedIssueView
import dev.mako.vita.protocol.review.destinations
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.listClaim
import dev.mako.vita.protocol.review.mergeIssues
import dev.mako.vita.protocol.review.repositoriesOf
import dev.mako.vita.protocol.review.unhosted
import dev.mako.vita.protocol.review.repositoryKey
import dev.mako.vita.protocol.review.sourceState
import dev.mako.vita.protocol.review.steady
import dev.mako.vita.protocol.review.trackerLabel
import dev.mako.vita.protocol.take
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val states get() = listOf("open" to say(R.string.review_open), "closed" to say(R.string.review_closed), "all" to say(R.string.review_all_states))
private val whose get() = listOf("all" to say(R.string.review_seg_all), "assigned" to say(R.string.review_seg_assigned), "authored" to say(R.string.review_seg_yours), "mentioned" to say(R.string.review_seg_mentioned))
private val orders get() = listOf("updated" to say(R.string.review_recently_updated), "created" to say(R.string.review_newest))

/** The merged list of issues. Only machines that answer now take part, as issues change under other hands. */
@Stable
internal class IssueListModel(private val scope: CoroutineScope, /** Every repository somebody has told of, by its key. */ private val seen: MutableMap<String, String> = HashMap()) {
    private var connections: List<EnvironmentConnection> = emptyList()
    private var filters by mutableStateOf(IssueFilters())
    private var query by mutableStateOf("")
    private var choice by mutableStateOf(RepositoryChoice())
    private var projects by mutableStateOf<Map<String, Map<String, ProjectShell>>>(emptyMap())
    private val pages = mutableStateMapOf<String, IssuePages>()

    /** By computer, the projects that have a tracker of their own, whose issues belong to no repository. */
    private val trackers = HashMap<String, Set<String>>()
    private val failures = mutableStateMapOf<String, String>()

    /** What each computer last failed with. Unlike [failures] it outlasts other filters, until the computer has answered. */
    private val troubled = mutableStateMapOf<String, String>()
    private val online = mutableStateMapOf<String, Boolean>()
    private val connecting = mutableStateMapOf<String, Boolean>()

    /** The round of questions each computer has answered. An answer to earlier filters is none to these. */
    private val fresh = mutableStateMapOf<String, Int>()
    private var round by mutableIntStateOf(0)
    private var asked by mutableStateOf<List<String>?>(null)

    /** The rows as they lay when news came. They stay in their places until the reader asks for the list anew. */
    private var before by mutableStateOf(emptyList<String>())
    var refreshing by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var moreError by mutableStateOf<String?>(null)
        private set

    private val live: List<Pair<String, IssuePages>> by derivedStateOf { pages.entries.filter { online[it.key] == true }.map { it.key to it.value } }
    val rows: List<PlacedIssue> by derivedStateOf {
        steady(before, mergeIssues(live, filters, query).filter { row -> looksAt(row.environmentId, row.entry.let { IssueScope(it.projectId, it.tracker, it.host, it.scope) }) }) { it.key }
    }

    /** Every repository there is to choose from, shown or not. */
    val repositories: List<Repository> by derivedStateOf {
        repositoriesOf(projects.values.flatMap { all -> all.values.filter { it.archivedAt == null } }, seen.toList() + choice.named)
    }
    val signedIn: Set<String> by derivedStateOf { live.flatMapTo(HashSet()) { (_, held) -> held.head.viewers.values.map { it.lowercase() } } }

    /** No project has a repository on a host, and no tracker of its own either. */
    val unhosted: Boolean by derivedStateOf { unhosted(projects.values.flatMap { it.values }) && live.all { (_, held) -> held.places().isEmpty() } }

    /** Repositories are left out, and none is left. */
    val nothingChosen: Boolean by derivedStateOf { !choice.everything && rows.isEmpty() && repositories.isNotEmpty() && repositories.none { choice.shows(it.key) } }
    private fun IssuePages.places() = head.scopes ?: entries.map { IssueScope(it.projectId, it.tracker, it.host, it.scope) }.distinct()

    /** Where to read on. Nobody does so in a repository that is not looked at. */
    private fun IssuePages.due(): Map<String, String> = if (choice.everything) nextCursors else nextCursors.filterKeys(choice::readsOn)
    private fun looksAt(environmentId: String, place: IssueScope) = choice.everything || place.repositoryKey(projects[environmentId]?.get(place.projectId))?.let(choice::shows) != false

    val answered: Boolean by derivedStateOf { live.isNotEmpty() }

    /** Computers that are out of reach, and not only on their way back. */
    val away: List<String> by derivedStateOf { asked.orEmpty().filter { online[it] == false && connecting[it] != true } }

    /** What the list may say about itself, given who has answered. */
    val claim: ListClaim by derivedStateOf {
        asked?.let { ids -> listClaim(rows.size, hasMore, ids.map { sourceState(online[it], connecting[it] == true, fresh[it] == round, it in failures) }, gaps = live.any { (_, held) -> held.errors.any { !choice.hushes(it.message, repositories) } || rows.isEmpty() && held.head.trackers.any { !it.configured } }) } ?: ListClaim.Looking
    }
    val hasMore: Boolean by derivedStateOf { live.any { it.second.due().isNotEmpty() } }

    /** Every computer within reach has answered these questions itself. */
    val told: Boolean by derivedStateOf { asked.orEmpty().let { ids -> ids.any { fresh[it] == round } && ids.none { online[it] == true && fresh[it] != round } } }
    val failed: Boolean by derivedStateOf { live.isEmpty() && failures.isNotEmpty() }
    val errors: List<ListProjectError> by derivedStateOf {
        // With several computers a failure has to name its own.
        (live.flatMap { it.second.errors } + troubled.entries.filter { online[it.key] == true }.map { (id, words) -> ListProjectError("", if (asked.orEmpty().size > 1) connections.find { it.id == id }?.saved?.label.orEmpty() else "", words) }).filterNot { choice.hushes(it.message, repositories) }.distinctBy { it.projectTitle + it.message }
    }

    /** Computers whose rows are from before they failed. */
    val stale: Set<String> by derivedStateOf { live.mapNotNullTo(HashSet()) { (id, _) -> id.takeIf { it in troubled } } }
    val unreadable: List<String> by derivedStateOf { live.flatMap { it.second.head.trackers }.filter { !it.configured }.map { tracker -> tracker.detail?.let { "${trackerLabel(tracker.tracker)}: $it" } ?: say(R.string.review_tracker_sign_in, trackerLabel(tracker.tracker)) }.distinct() }

    /** Every place whose labels and people can be filtered by. */
    val scopes: List<Pair<String, IssueScope>> by derivedStateOf {
        live.flatMap { (id, held) -> held.places().filter { looksAt(id, it) }.map { id to it } }
            .distinctBy { (id, scope) -> if ('/' in scope.scope) "${scope.host} ${scope.scope}".lowercase() else "$id ${scope.host} ${scope.scope}".lowercase() }
    }

    /** A write needs a fresh listing and an explicit choice of computer, even for two copies of one repository. */
    val destinations: List<Pair<String, IssueDestination>> by derivedStateOf {
        live.filter { (id, _) -> fresh[id] == round && id !in troubled }.flatMap { (id, held) ->
            held.head.destinations().filter { looksAt(id, it.scope) }.map { id to it }
        }
    }

    fun show(connections: List<EnvironmentConnection>, filters: IssueFilters, query: String, choice: RepositoryChoice = RepositoryChoice(), projects: Map<String, Map<String, ProjectShell>> = emptyMap()) {
        val changed = filters != this.filters || query != this.query || choice != this.choice || projects.any { (id, all) -> choice.leftOutOf(all.values) != choice.leftOutOf(this.projects[id].orEmpty().values) }
        this.choice = choice
        this.projects = projects
        this.connections = connections.filter { filters.projectEnvironmentId == null || it.id == filters.projectEnvironmentId }
        this.filters = filters
        this.query = query
        pages.keys.retainAll(this.connections.map { it.id }.toSet())
        troubled.keys.retainAll(this.connections.map { it.id }.toSet())
        asked = this.connections.map { it.id }
        if (changed) {
            moreError = null
            // What is still read for the questions before is dropped when it comes.
            loadingMore = false
            failures.clear()
            before = emptyList()
            round++
        }
        this.connections.forEach { if (online[it.id] == true && (changed || it.id !in pages)) load(it) }
    }

    fun reach(connection: EnvironmentConnection, link: Link) {
        val isOnline = link == Link.Online
        connecting[connection.id] = link == Link.Connecting
        if (!isOnline) fresh.remove(connection.id)
        val was = online[connection.id]
        online[connection.id] = isOnline
        if (isOnline && was != true && connections.any { it.id == connection.id }) load(connection)
    }

    private fun load(connection: EnvironmentConnection) {
        val asked = round
        scope.launch { read(connection, refresh = false, deep = false, asked) }
    }

    private suspend fun page(connection: EnvironmentConnection, input: JsonObject) = connection.ask("issues.list", input, IssueListResult.serializer())

    /**
     * The projects a computer need not read. One with a tracker of its own is read all the same, for that has issues of
     * no repository. When the computer does not say which those are, all are read, and the rest is left out here.
     */
    private suspend fun leftOut(connection: EnvironmentConnection): List<String> {
        val all = choice.leftOutOf(projects[connection.id].orEmpty().values)
        if (all.isEmpty() || filters.projectId != null) return emptyList()
        val own = trackers[connection.id] ?: try {
            connection.call("issueTrackers.list").obj().let { it?.get("bindings").obj().orEmpty().keys + it?.get("accountBindings").obj().orEmpty().keys }.also { trackers[connection.id] = it }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return emptyList()
        }
        return all - own
    }

    private suspend fun read(connection: EnvironmentConnection, refresh: Boolean, deep: Boolean, asked: Int) {
        try {
            val depth = pages[connection.id]?.depth ?: 0
            if (refresh) trackers.remove(connection.id)
            val without = leftOut(connection)
            var next = IssuePages(page(connection, filters.input(query, refresh, without)), filters = filters)
            // A refresh reads as far down as the reader had got.
            if (deep) repeat(depth) { if (next.due().isNotEmpty()) next = next.plus(page(connection, JsonObject(filters.input(query, without = without) + ("cursors" to JsonObject(next.due().mapValues { JsonPrimitive(it.value) }))))) }
            if (asked != round) return
            pages[connection.id] = next
            next.places().forEach { place -> place.repositoryKey(projects[connection.id]?.get(place.projectId))?.let { seen.getOrPut(it) { place.scope } } }
            failures.remove(connection.id)
            troubled.remove(connection.id)
            fresh[connection.id] = asked
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (asked == round) error.said().let { failures[connection.id] = it; troubled[connection.id] = it }
        }
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        moreError = null
        scope.launch {
            try {
                coroutineScope { connections.filter { online[it.id] == true }.map { async { read(it, refresh = true, deep = true, round) } }.awaitAll() }
                before = emptyList()
            } finally {
                refreshing = false
            }
        }
    }

    /** Reads again quietly after something on screen was changed. */
    fun touch() {
        before = rows.map { it.key }
        connections.filter { online[it.id] == true }.forEach { connection -> scope.launch { read(connection, refresh = false, deep = true, round) } }
    }

    /** Whether the rows are those for [query] already. */
    fun shows(query: String) = this.query == query

    fun loadMore(retry: Boolean = false) {
        if (loadingMore || refreshing || (moreError != null && !retry)) return
        val due = connections.filter { online[it.id] == true && pages[it.id]?.due()?.isNotEmpty() == true }
        if (due.isEmpty()) return
        loadingMore = true
        moreError = null
        val asked = round
        scope.launch {
            try {
                val problems = coroutineScope {
                    due.map { connection ->
                        async {
                            try {
                                while (asked == round) {
                                    val held = pages[connection.id] ?: break
                                    if (held.due().isEmpty()) break
                                    val page = page(connection, JsonObject(filters.input(query, without = leftOut(connection)) + ("cursors" to JsonObject(held.due().mapValues { JsonPrimitive(it.value) }))))
                                    if (asked != round) break
                                    // The list was read again meanwhile, so this page goes on from rows that are no more.
                                    if (pages[connection.id] !== held) continue
                                    pages[connection.id] = held.plus(page)
                                    return@async page.errors.firstOrNull()?.message
                                }
                                null
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                error.said()
                            }
                        }
                    }.awaitAll()
                }
                if (asked == round) moreError = problems.filterNotNull().firstOrNull()
            } finally {
                if (asked == round) loadingMore = false
            }
        }
    }
}

/** Filters last until the app closes, unlike those of pull requests. */
private var lastFilters = IssueFilters()

@Composable
fun IssuesPane(padding: PaddingValues) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by graph.environments.connections.collectAsStateWithLifecycle()
    val serving = all.orEmpty().filter { connection ->
        val descriptor by connection.descriptor.collectAsStateWithLifecycle()
        descriptor?.has("issues") ?: true
    }
    val connected = serving.map { it.online() }
    val choice by graph.prefs.state(ReviewPrefs.repositories)
    var filters by remember { mutableStateOf(lastFilters) }
    fun change(next: IssueFilters) { filters = next; lastFilters = next }
    var typed by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) {
        if (typed.isNotEmpty()) delay(300)
        query = typed
    }
    val store = review()
    val model = remember { IssueListModel(scope, store.repositoriesSeen) }
    // Leaving the search returns to where the list was before it.
    var before by remember { mutableStateOf(0 to 0) }
    LaunchedEffect(serving, filters, query, choice) { projectsOf(serving).collect { model.show(serving, filters, query, choice, it) } }
    LaunchedEffect(serving) { serving.forEach { connection -> launch { connection.link.collectLatest { model.reach(connection, it) } } } }
    val page = object : Repositories {
        override val repositories get() = model.repositories
        override val signedIn get() = model.signedIn
        override fun lookAt(next: RepositoryChoice) {
            graph.prefs[ReviewPrefs.repositories] = next
            // A project that is not looked at any more can't be the only one that is listed.
            if (!next.shows(serving.find { it.id == filters.projectEnvironmentId }?.shell?.value?.projects?.get(filters.projectId))) change(filters.copy(projectId = null, projectEnvironmentId = null))
        }
    }
    LaunchedEffect(store) { snapshotFlow { store.issueChanges }.distinctUntilChanged().collect { if (it > 0) model.touch() } }
    val list = rememberLazyListState()
    fun search() {
        if (!searching) before = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        searching = true
    }
    fun closeSearch() {
        searching = false
        typed = ""
        scope.launch { list.returnTo(before) { query.isEmpty() && model.shows("") } }
    }
    ListSearchKeys(list, searching, { search(); asked++ }, { closeSearch() })
    LaunchedEffect(list, model) {
        snapshotFlow { list.layoutInfo.let { info -> (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount } }.distinctUntilChanged().collect { (last, total) ->
            if (total > 0 && last >= total - 8 && list.canScrollBackward) model.loadMore()
        }
    }
    val rows = model.rows
    val more = model.claim == ListClaim.AtLeast
    SideEffect { store.issuesNow = issuesNow(rows, filters, query.isNotBlank(), model.told, model.claim) }
    val headline = when {
        all != null && serving.isEmpty() -> say(R.string.review_issues)
        model.claim == ListClaim.Looking -> say(R.string.review_issues_looking)
        model.claim == ListClaim.Unsure -> say(R.string.review_issues)
        // The page says below what that means.
        rows.isEmpty() -> say(R.string.review_issues)
        filters.involvement == "assigned" && filters.state == "open" -> headline(R.plurals.review_issues_assigned, rows.size, more)
        filters.state == "closed" -> headline(R.plurals.review_issues_closed, rows.size, more)
        filters.state == "all" -> headline(R.plurals.review_issues_all, rows.size, more)
        else -> headline(R.plurals.review_issues_open, rows.size, more)
    }
    val views = rememberIssueViews(filters, typed, { change(it) }) { typed = it }
    val menus = LocalMenus.current
    val projects = serving.flatMap { machine ->
        machine.shell.value.projects.values.filter { it.archivedAt == null && choice.shows(it) }.map { Triple(machine.id, it.id, if (serving.size > 1) "${it.title} · ${machine.saved.label}" else it.title) }
    }.sortedBy { it.third.lowercase() }
    // Nothing about an issue goes on by itself, so the wave lies flat.
    FollowsHero(list, Measure())
    val note = awayNote(R.string.review_away_issues, serving, model.away)
    val places = model.scopes.map { it.second }
    val motion = rowMotion(listOf(note, searching, model.errors.size, model.unreadable.size))
    val cards = rememberListCards(remember(rows) { rows.map { it.key } }, remember(rows.size) { rows.indices.map { placeOf(it, rows.size) } }, animated = motion != null)
    Refreshing(model.refreshing, model::refresh, wave = true) {
        LazyColumn(Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 640.dp).fillMaxSize().cardGround(cards).prepareFirstRows(), state = list, contentPadding = padding) {
            item(key = "head", contentType = "head") { PaneHead(headline, note) }
            item(key = "tools", contentType = "tools") {
                val chosen = whose.indexOfFirst { it.first == filters.involvement }
                fun show(index: Int) = change(filters.copy(involvement = whose[index].first))
                // The choice below stays where it is, or the whole list would leap.
                if (searching) Column {
                    SearchLine(typed, say(R.string.review_search_issues), { typed = it }, below = 8.dp, asked = asked, onSubmit = {
                        // A key or number that only one listed issue has means that issue.
                        val named = rows.filter { it.entry.key.equals(typed.trim().removePrefix("#"), true) }.singleOrNull()
                        if (named != null) navigator.open(Route.Issue(named.environmentId, named.entry.projectId, named.entry.tracker, named.entry.scope, named.entry.key, named.entry.title, named.entry.host))
                        if (named != null || Links.openIssue(typed.trim(), serving, navigator, context, scope)) typed = ""
                    }, onClose = { closeSearch() })
                    Segments(whose.map { it.second }, chosen, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), onSelect = { show(it) })
                } else Column {
                    ListTools(
                        filters.words(views.name, projects), say(R.string.review_search_issues), filters.copy(involvement = "all") != IssueFilters(), whose.map { it.second }, chosen,
                        onSearch = { search() }, onFilter = { menus.open(filterMenu(model, serving, projects, filters, views, navigator, page.entry(choice)) { change(it) }, it) }, onSelect = { show(it) },
                    )
                    NewIssueAction(model)
                }
            }
            items(model.unreadable, key = { "tracker:$it" }) { Text(it, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted) }
            items(model.errors, key = { "error:${it.projectTitle}:${it.message}" }) { ProjectTrouble(it.projectTitle, it.message, model::refresh) }
            itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, _ -> "row" }) { _, row -> IssueRow(row, Modifier.animateItem(placementSpec = motion).cardPart(cards, row.key), issueName(row.entry, places), row.environmentId in model.stale) }
            when {
                model.nothingChosen -> item(key = "empty") { NoRepository(navigator, page) }
                model.claim == ListClaim.Looking && !(all != null && serving.isEmpty()) -> item(key = "loading") { PullSkeletons() }
                rows.isEmpty() -> item(key = "empty") {
                    val filtered = filters != IssueFilters() || typed.isNotBlank()
                    val known = connected.any { it } && !model.failed && model.claim != ListClaim.Unsure
                    // What is missing stands above already. Whether something is open there, nobody knows.
                    if (known && !filtered && model.unreadable.isNotEmpty() && model.scopes.isEmpty()) return@item QuietAction(say(R.string.review_open_settings), Modifier.padding(start = 12.dp)) { navigator.open(Route.Settings("code-hosts", serving.firstOrNull()?.id)) }
                    if (known && !filtered && model.unhosted) return@item Empty(say(R.string.review_no_remote), say(R.string.review_no_remote_issues))
                    if (known) return@item if (filtered) Empty(say(R.string.review_nothing_matches), say(R.string.review_issues_filtered), action = say(R.string.review_reset_filters)) { change(IssueFilters()); typed = "" } else Empty(say(R.string.review_nothing_open), say(R.string.review_issues_empty))
                    val (message, action) = when {
                        serving.isEmpty() && all.isNullOrEmpty() -> say(R.string.review_issues_no_computer) to R.string.review_add_computer
                        serving.isEmpty() -> say(R.string.review_issues_old_server) to null
                        connected.none { it } -> say(R.string.review_issues_unreachable) to null
                        model.failed -> say(R.string.review_issues_failed) to R.string.review_try_again
                        else -> say(R.string.review_list_unsure) to R.string.review_try_again
                    }
                    Column {
                        Text(message, Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                        if (action != null) QuietAction(say(action), Modifier.padding(start = 12.dp)) { when (action) { R.string.review_add_computer -> navigator.open(Route.Pair()); else -> model.refresh() } }
                    }
                }
                model.moreError != null -> item(key = "more") { Trouble(model.moreError!!) { model.loadMore(retry = true) } }
                model.loadingMore -> item(key = "more") { PullSkeletons(2) }
                model.hasMore && !list.canScrollBackward && !list.canScrollForward -> item(key = "more") { QuietAction(say(R.string.review_load_more), Modifier.padding(start = 12.dp)) { model.loadMore() } }
            }
            // What is left out for good is said once, where the list ends.
            val left = model.repositories.count { !choice.shows(it.key) }
            if (left > 0 && !model.nothingChosen && !model.hasMore && model.claim != ListClaim.Looking) item(key = "left out") { LeftOut(left, navigator, page) }
        }
    }
}

/**
 * The number with its repository, or the key with its tracker, for several of them can have the same one. The owner is
 * named where two repositories of these [places] are called the same, and the host where even that is not enough.
 */
internal fun issueName(entry: IssueEntry, places: List<IssueScope>): String {
    if (!entry.displayKey.startsWith("#")) return "${trackerLabel(entry.tracker)} ${entry.displayKey}"
    val short = entry.scope.substringAfterLast('/')
    val others = places.filter { it.scope.substringAfterLast('/').equals(short, true) && !(it.scope.equals(entry.scope, true) && (it.host == null || it.host.equals(entry.host, true))) }
    val name = if (others.isEmpty()) short else if (others.none { it.scope.equals(entry.scope, true) }) entry.scope else "${entry.host}/${entry.scope}"
    return "$name ${entry.displayKey}"
}

@Composable
internal fun IssueRow(row: PlacedIssue, modifier: Modifier, name: String = issueName(row.entry, emptyList()), /** Its computer could not read it again. */ stale: Boolean = false) {
    val entry = row.entry
    val navigator = LocalNavigator.current
    val store = review()
    val spot = rememberSpot()
    val origin = rememberOrigin()
    val menus = LocalMenus.current
    val context = LocalContext.current
    fun open() {
        store.issues[issueKey(row.environmentId, entry.ref)] = entry
        navigator.open(Route.Issue(row.environmentId, entry.projectId, entry.tracker, entry.scope, entry.key, entry.title, entry.host), spot.bounds)
    }
    val spoken = remember(entry, name, stale, LocalConfiguration.current.locales) {
        listOfNotNull(name, if (stale) say(R.string.review_not_refreshed) else null, entry.title, entry.state.name, entry.author?.let { say(R.string.review_spoken_by, it.login) }, entry.labels.takeIf { it.isNotEmpty() }?.let { labels -> say(R.string.review_spoken_labels, sayList(labels.map { it.name })) }, if (entry.commentCount > 0) sayCount(R.plurals.review_comments, entry.commentCount) else null).joinToString(", ")
    }
    val beside = LocalOpenRoute.current
    val mark = Vita.colors.lifted
    fun menu() = menus.open(
        Menu(
            MenuHead(entry.title, "$name  ·  ${entry.state.name}", aside = { Text(ago(entry.updatedAt), Vita.type.small, color = Vita.colors.faint) }), addressStrip(entry.url, trackerLabel(entry.tracker), context, navigator),
        ),
        origin,
    )
    Column(
        modifier.fillMaxWidth().spot(spot)
            .markOpen(mark) { (beside() as? Route.Issue)?.let { it.environmentId == row.environmentId && it.tracker == entry.tracker && it.scope == entry.scope && it.key == entry.key } ?: false }
            .touchRow(onLongPress = { menu() }, onClick = { open() }).menuOrigin(origin).clearAndSetSemantics { contentDescription = spoken; onClick(say(R.string.review_open_action)) { open(); true }; onLongClick(say(R.string.review_more)) { menu(); true } }.padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.title, Vita.type.row, Modifier.weight(1f).menuPart(origin, OriginPart.Title), maxLines = 2)
            Text(ago(entry.updatedAt), Vita.type.small, Modifier.padding(top = 2.dp).menuPart(origin, OriginPart.Aside), color = Vita.colors.faint)
        }
        NameAndValue(
            name = { Text(listOfNotNull(name, if (stale) say(R.string.review_not_refreshed) else null, if (entry.commentCount > 0) sayCount(R.plurals.review_comments, entry.commentCount) else null).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted, maxLines = 1) },
            // Every open issue is open. Only another state, or a workflow's own name for it, says something.
            value = if (entry.state.open && entry.state.name == "Open") null else ({ Text(entry.state.name, Vita.type.small, color = stateColor(entry.state), maxLines = 1) }),
        )
    }
}

@Composable
private fun rememberIssueViews(filters: IssueFilters, query: String, change: (IssueFilters) -> Unit, search: (String) -> Unit): Views {
    val prefs = LocalGraph.current.prefs
    val views by prefs.state(ReviewPrefs.issueViews)
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val current = views.find { it.id == chosen } ?: views.find { it.shows(null, filters, query) }
    return Views(
        views.map { it.id to it.name }, current?.id, current != null && !current.shows(null, filters, query), filters != IssueFilters() || query.isNotBlank(),
        if (filters.involvement == "assigned") say(R.string.review_view_assigned) else "",
        onPick = { id -> views.first { it.id == id }.let { chosen = id; change(it.filters); search(it.query) } },
        onSave = { name -> SavedIssueView(UUID.randomUUID().toString(), name, null, filters, query).let { prefs[ReviewPrefs.issueViews] = views + it; chosen = it.id } },
        onUpdate = { id -> prefs[ReviewPrefs.issueViews] = views.map { if (it.id == id) it.copy(filters = filters, query = query) else it } },
        onRename = { id, name -> prefs[ReviewPrefs.issueViews] = views.map { if (it.id == id) it.copy(name = name) else it } },
        onDelete = { id -> prefs[ReviewPrefs.issueViews] = views.filter { it.id != id } },
    )
}

/** What the list shows, in a few words. */
private fun IssueFilters.words(view: String?, projects: List<Triple<String, String, String>>): String = listOfNotNull(
    view, states.first { it.first == state }.second, projects.find { it.first == projectEnvironmentId && it.second == projectId }?.third, labels.ifEmpty { null }?.let(::sayList), assigneeName ?: assignee,
).joinToString("  ·  ")

private fun filterMenu(model: IssueListModel, serving: List<EnvironmentConnection>, projects: List<Triple<String, String, String>>, filters: IssueFilters, views: Views, navigator: Navigator, repositories: Entry?, change: (IssueFilters) -> Unit): Menu = Menu(
    MenuHead(say(R.string.review_filters)),
    groups = listOf(
        listOfNotNull(
            views.page(navigator),
            repositories,
            pickOne(say(R.string.review_project), listOf<Pair<Pair<String?, String?>, String>>((null to null) to say(R.string.review_all_projects)) + projects.map { (machine, id, name) -> (machine to id) to name }, filters.projectEnvironmentId to filters.projectId, Icons.Project) { (machine, id) ->
                change(filters.copy(projectId = id, projectEnvironmentId = machine))
            },
        ),
        listOf(
            choices(say(R.string.review_state), states, filters.state, Icons.Issue) { change(filters.copy(state = it)) },
            Panel(say(R.string.review_labels), filters.labels.ifEmpty { null }?.let(::sayList) ?: say(R.string.review_all_labels), Icons.Tag) { LabelFilter(model, serving, filters, change) },
            Panel(say(R.string.review_assignee), filters.assigneeName ?: filters.assignee ?: say(R.string.review_anyone), Icons.Assigned) { close -> AssigneeFilter(model, serving, filters, close, change) },
            choices(say(R.string.review_order), orders, filters.sort, Icons.Order) { change(filters.copy(sort = it)) },
        ),
        if (filters == IssueFilters()) emptyList() else listOf(Act(say(R.string.review_reset_filters), icon = Icons.Reset) { change(IssueFilters()) }),
    ),
)

/** What every listed tracker offers, put together. */
@Composable
private fun rememberOffered(model: IssueListModel, serving: List<EnvironmentConnection>): Triple<List<ForgeLabel>, List<AssigneeCandidate>, Boolean> {
    var found by remember { mutableStateOf(Triple(emptyList<ForgeLabel>(), emptyList<AssigneeCandidate>(), true)) }
    LaunchedEffect(model.scopes) {
        val answers = coroutineScope {
            model.scopes.map { (id, scope) ->
                async {
                    try {
                        serving.find { it.id == id }?.ask("issues.candidates", scope.json(), IssueCandidates.serializer())
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        found = Triple(answers.flatMap { it.labels }.distinctBy { it.name.lowercase() }.sortedBy { it.name.lowercase() }, answers.flatMap { it.assignees }.distinctBy { it.login.lowercase() }.sortedBy { it.login.lowercase() }, false)
    }
    return found
}

@Composable
private fun LabelFilter(model: IssueListModel, serving: List<EnvironmentConnection>, first: IssueFilters, change: (IssueFilters) -> Unit) {
    var picked by remember { mutableStateOf(first.labels) }
    var query by remember { mutableStateOf("") }
    val (labels, _, loading) = rememberOffered(model, serving)
    val rows = (picked.filter { name -> labels.none { it.name.equals(name, true) } }.map { ForgeLabel(it) } + labels).distinctBy { it.name.lowercase() }.filter { folded(query.trim()) in folded(it.name) }
    PickPanel(query, { query = it }, say(R.string.review_search_labels), empty = if (rows.isNotEmpty()) null else if (loading) say(R.string.review_loading) else if (query.isBlank()) say(R.string.review_no_labels) else say(R.string.review_no_label_named)) {
        items(rows, key = { it.name.lowercase() }) { label ->
            val chosen = picked.any { it.equals(label.name, true) }
            PickLine(label.name, chosen, several = true, leading = { Dot(labelColor(label.color) ?: Vita.colors.faint) }) {
                picked = if (chosen) picked.filterNot { it.equals(label.name, true) } else (picked + label.name).take(20)
                change(first.copy(labels = picked))
            }
        }
    }
}

@Composable
private fun AssigneeFilter(model: IssueListModel, serving: List<EnvironmentConnection>, first: IssueFilters, close: () -> Unit, change: (IssueFilters) -> Unit) {
    var query by remember { mutableStateOf("") }
    val (_, people, loading) = rememberOffered(model, serving)
    val needle = folded(query.trim())
    val rows = (listOfNotNull(first.assignee?.takeIf { login -> people.none { it.login.equals(login, true) } }?.let { AssigneeCandidate(it, it, first.assigneeName) }) + people).distinctBy { it.login.lowercase() }.filter { needle in folded(it.login) || needle in folded(it.name.orEmpty()) }
    fun commit(next: IssueFilters) { close(); change(next) }
    PickPanel(query, { query = it }, say(R.string.review_search_people), empty = if (rows.isNotEmpty()) null else if (loading) say(R.string.review_loading) else say(R.string.review_nobody_named)) {
        if (query.isBlank()) item(key = "all:") { PickLine(say(R.string.review_anyone), first.assignee == null) { commit(first.copy(assignee = null, assigneeName = null)) } }
        items(rows, key = { it.login.lowercase() }) { person ->
            PickLine(person.name ?: person.login, person.login.equals(first.assignee, true), detail = person.login.takeIf { person.name != null }, leading = { Avatar(Actor(person.login, person.name, person.avatarUrl), 26.dp) }) { commit(first.copy(assignee = person.login, assigneeName = person.name)) }
        }
    }
}
