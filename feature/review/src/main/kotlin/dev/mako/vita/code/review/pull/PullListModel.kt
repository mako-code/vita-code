package dev.mako.vita.code.review.pull

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.projectsOf
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.ListProjectError
import dev.mako.vita.protocol.review.PlacedPull
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.PullListResult
import dev.mako.vita.protocol.review.PullPageSize
import dev.mako.vita.protocol.review.PullPages
import dev.mako.vita.protocol.review.PullSource
import dev.mako.vita.protocol.review.PullStats
import dev.mako.vita.protocol.review.Repository
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.review.listClaim
import dev.mako.vita.protocol.review.mergePulls
import dev.mako.vita.protocol.review.pullListInput
import dev.mako.vita.protocol.review.repositoriesOf
import dev.mako.vita.protocol.review.unhosted
import dev.mako.vita.protocol.review.repositoryKey
import dev.mako.vita.protocol.review.sourceState
import dev.mako.vita.protocol.review.steady
import dev.mako.vita.protocol.take
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/** The merged list of pull requests: pages of every machine, their line counts and what went wrong. */
@Stable
class PullListModel(private val store: ReviewStore, private val scope: CoroutineScope) {
    private data class Target(val environmentId: String, val input: JsonObject) {
        val key get() = "$environmentId\npullRequests.list\n$input"
    }

    private var connections: List<EnvironmentConnection> = emptyList()
    private var targets by mutableStateOf<List<Target>>(emptyList())
    private var controls by mutableStateOf(PullListControls())
    private var query by mutableStateOf("")
    private var choice by mutableStateOf(RepositoryChoice())

    /** By computer, the projects it is asked about. Null stands for all of them. */
    private var asks by mutableStateOf<Map<String, List<String>?>>(emptyMap())
    /** The projects of each computer, by their ids. */
    private var projects by mutableStateOf<Map<String, Map<String, ProjectShell>>>(emptyMap())
    private val pages = mutableStateMapOf<String, PullPages>()
    private val failures = mutableStateMapOf<String, String>()
    private val busy = mutableStateListOf<String>()

    /** Changed again while it was being read, so that what is on its way is old already. */
    private val again = HashSet<String>()

    /** Computers whose news nobody listened to for a while, so that their lists may be old. */
    private val unheard = HashSet<String>()

    /** The rows as they lay when news came. They stay in their places until the reader asks for the list anew. */
    private var before by mutableStateOf(emptyList<String>())
    private val online = mutableStateMapOf<String, Boolean>()
    private val connecting = mutableStateMapOf<String, Boolean>()

    /** Lists a computer itself has answered since it was reached. A saved copy is no answer. */
    private val replied = mutableStateMapOf<String, Boolean>()
    /** When a computer last gave each of these answers. */
    private val readAt = mutableStateMapOf<String, Long>()
    private var started by mutableStateOf(false)
    private val stats = mutableStateMapOf<String, Triple<Long, Int, Int>>()
    private val asked = HashSet<String>()
    private var more: Job? = null

    var refreshing by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var moreError by mutableStateOf<String?>(null)
        private set

    val rows: List<PlacedPull> by derivedStateOf {
        val sources = targets.mapNotNull { target ->
            val held = pages[target.key] ?: return@mapNotNull null
            PullSource(target.environmentId, online[target.environmentId] == true, held, if (failures[target.key] == null) covered(target.environmentId, held.head) else emptySet())
        }
        steady(before, mergePulls(sources, controls, query).filter { choice.everything || choice.shows(repositoryKey(it.entry.host, it.entry.repository, projectOf(it.environmentId, it.entry))) }) { it.key }.map { row ->
            val counts = stats[statKey(row.environmentId, row.entry)]
            if (counts == null || row.entry.additions + row.entry.deletions > 0) row else row.copy(entry = row.entry.copy(additions = counts.second, deletions = counts.third))
        }
    }

    /** Every repository there is to choose from, shown or not. */
    val repositories: List<Repository> by derivedStateOf {
        repositoriesOf(
            projects.values.flatMap { all -> all.values.filter { it.archivedAt == null } },
store.repositoriesSeen.toList() + choice.named,
        )
    }

    /** The names under which the user is signed in to the hosts, in small letters. */
    val signedIn: Set<String> by derivedStateOf { targets.flatMapTo(HashSet()) { target -> pages[target.key]?.head?.viewers?.values.orEmpty().map { it.lowercase() } } }

    /** No project has a repository on a host, so there is nothing to look into. */
    val unhosted: Boolean by derivedStateOf { unhosted(projects.values.flatMap { it.values }) }

    /** Nothing is left that somebody could be asked about. */
    val nothingChosen: Boolean by derivedStateOf { asks.isNotEmpty() && asks.values.all { it?.isEmpty() == true } }

    /** What the list may say about itself, given who has answered. */
    val claim: ListClaim by derivedStateOf {
        if (!started) ListClaim.Looking
        else listClaim(rows.size, hasMore, targets.map { sourceState(online[it.environmentId], connecting[it.environmentId] == true, replied[it.key] == true, it.key in failures) }, gaps = targets.any { target -> pages[target.key]?.head?.let { it.errors.any { error -> !choice.hushes(error.message, repositories) } || rows.isEmpty() && it.providers.any { host -> !host.configured } } == true })
    }

    /** How old the list is, which is as old as its oldest part. Null while there is none, or where nobody knows. */
    val synced: Long? by derivedStateOf {
        val shown = targets.filter { it.key in pages }
        if (shown.isEmpty() || shown.any { it.key !in readAt }) null else shown.minOf { readAt.getValue(it.key) }
    }

    /** Whether the rows are those for [query] already. */
    fun shows(query: String) = this.query == query
    val hasMore: Boolean by derivedStateOf { targets.any { target -> online[target.environmentId] == true && pages[target.key]?.next(target) != null } }
    val answered: Boolean by derivedStateOf { targets.any { it.key in pages } }

    /** Computers that are out of reach, and not only on their way back. */
    val away: List<String> by derivedStateOf { targets.map { it.environmentId }.filter { online[it] == false && connecting[it] != true } }

    /** Every computer within reach has answered these questions itself. */
    val told: Boolean by derivedStateOf { targets.any { replied[it.key] == true } && targets.none { online[it.environmentId] == true && replied[it.key] != true } }
    val errors: List<Pair<String, ListProjectError>> by derivedStateOf {
        targets.flatMap { target ->
            pages[target.key]?.head?.errors.orEmpty().map { target.environmentId to it } + listOfNotNull(failures[target.key]?.let { target.environmentId to ListProjectError("", "", it) })
        }.filterNot { choice.hushes(it.second.message, repositories) }.distinctBy { it.second.projectTitle + it.second.message }
    }
    val signInNeeded: List<String> by derivedStateOf { targets.flatMap { pages[it.key]?.head?.providers.orEmpty() }.filter { !it.configured }.mapNotNull { it.detail }.distinct() }

    /** Labels and authors seen in what is loaded, for the filters. */
    val labels: List<dev.mako.vita.protocol.review.ForgeLabel> by derivedStateOf {
        targets.flatMap { pages[it.key]?.entries.orEmpty() }.flatMap { it.labels }.distinctBy { it.name.lowercase() }.sortedBy { it.name.lowercase() }.take(60)
    }
    val authors: List<String> by derivedStateOf {
        targets.flatMap { pages[it.key]?.entries.orEmpty() }.mapNotNull { it.author?.login }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }.take(60)
    }

    /** What to ask for next. Nobody reads on in a repository that is not looked at. */
    private fun PullPages.next(target: Target): JsonObject? {
        if (choice.everything || nextCursors.isEmpty()) return next(target.input)
        val due = nextCursors.filterKeys(choice::readsOn)
        return copy(nextCursors = due, truncated = truncated && due.isNotEmpty()).next(target.input)
    }

    private fun see(environmentId: String, entries: List<PullEntry>) = entries.forEach { store.repositoriesSeen.getOrPut(repositoryKey(it.host, it.repository, projectOf(environmentId, it))) { it.repository } }

    private fun projectOf(environmentId: String, entry: PullEntry) = projects[environmentId]?.get(entry.projectId)

    /** The projects of this computer that the list is about, to look for names in. */
    fun asked(environmentId: String): List<String>? = asks[environmentId]

    private fun covered(environmentId: String, head: PullListResult): Set<String> {
        val shell = connections.find { it.id == environmentId }?.shell?.value ?: return emptySet()
        val failed = head.errors.mapTo(HashSet()) { it.projectId }
        val hosts = head.providers.filter { it.configured }.mapTo(HashSet()) { it.host.lowercase() }
        return shell.projects.values.filter { it.id !in failed && (controls.projectId == null || it.id == controls.projectId) && asks[environmentId]?.contains(it.id) != false }
            .mapNotNull { it.repositoryIdentity?.canonicalKey?.lowercase() }.filterTo(HashSet()) { it.substringBefore('/') in hosts }
    }

    private fun statKey(environmentId: String, entry: PullEntry) = "$environmentId:${entry.projectId}:${entry.key}"

    fun show(connections: List<EnvironmentConnection>, controls: PullListControls, query: String, choice: RepositoryChoice = RepositoryChoice(), projects: Map<String, Map<String, ProjectShell>> = emptyMap()) {
        this.connections = connections
        this.controls = controls
        this.query = query
        // Of a repository that comes back nobody has read on meanwhile, so all begin with their first pages again.
        if (choice != this.choice) targets.forEach { target -> pages[target.key]?.let { pages[target.key] = PullPages(it.head) } }
        this.choice = choice
        this.projects = projects
        val asks = projects.mapValues { choice.projectsOf(it.value.values) }
        this.asks = asks
        started = true
        val next = connections.filter { (controls.projectEnvironmentId == null || it.id == controls.projectEnvironmentId) && asks[it.id]?.isEmpty() != true }.map { Target(it.id, pullListInput(controls, query, asks[it.id])) }
        if (next == targets) return
        more?.cancel()
        moreError = null
        targets = next
        before = emptyList()
        scope.launch { next.forEach { restore(it) } }
        next.filter { online[it.environmentId] == true }.forEach { load(it) }
    }

    fun reach(environmentId: String, link: Link) {
        val isOnline = link == Link.Online
        connecting[environmentId] = link == Link.Connecting
        if (!isOnline) replied.keys.filter { it.startsWith("$environmentId\n") }.forEach { replied.remove(it) }
        val was = online[environmentId]
        online[environmentId] = isOnline
        val missed = isOnline && unheard.remove(environmentId)
        // What came meanwhile moves no row, as if it had been heard.
        if (missed && was == true) before = rows.map { it.key }
        if (isOnline && (was != true || missed)) {
            targets.filter { it.environmentId == environmentId }.forEach { load(it) }
            if (moreError != null) loadMore(retry = true)
        }
    }

    /** Nobody looks any more. All stays as it is, and is read again once [reach] tells of a computer after that. */
    fun leave() {
        unheard += online.keys
        again.clear()
    }

    private suspend fun restore(target: Target) {
        if (target.key in pages) return
        val kept = store.cache.saved(target.key) ?: return
        val saved = kept.value
        val head = withContext(Dispatchers.Default) { runCatching { WireJson.decodeFromJsonElement(PullListResult.serializer(), saved) }.getOrNull() } ?: return
        if (target.key in pages) return
        pages[target.key] = PullPages(head)
        kept.at?.let { readAt[target.key] = it }
    }

    private fun load(target: Target) {
        if (target.key in busy) { again += target.key; return }
        busy += target.key
        scope.launch {
            try {
                head(target, fresh = false)
            } finally {
                busy -= target.key
            }
            if (again.remove(target.key) && online[target.environmentId] == true && target in targets) load(target)
        }
    }

    private suspend fun head(target: Target, fresh: Boolean): String? {
        val connection = connections.find { it.id == target.environmentId } ?: return null
        return try {
            if (fresh) connection.request("pullRequests.invalidate")
            val raw = connection.request("pullRequests.list", target.input)
            val head = withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(PullListResult.serializer(), raw) }
            pages[target.key] = pages[target.key]?.under(head, fresh) ?: PullPages(head)
            failures.remove(target.key)
            replied[target.key] = true
            readAt[target.key] = System.currentTimeMillis()
            forgetMoved(target.environmentId, head.entries)
            see(target.environmentId, head.entries)
            store.cache.write(target.key, raw)
            if (!fresh) deepen(target, connection, PullPages(head))
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            error.said().also { failures[target.key] = it }
        }
    }

    /** Reads on from the [first] page as far as the reader had got. Only that tells which of those rows are gone. */
    private suspend fun deepen(target: Target, connection: EnvironmentConnection, first: PullPages) {
        var next = first
        // What could not be read on the first page keeps its rows anyway.
        val unread = first.head.errors.mapTo(HashSet()) { it.projectId }
        try {
            // Asked anew each time, because the reader may go on meanwhile.
            while (next.depth < (pages[target.key]?.depth ?: 0)) {
                val input = next.next(target) ?: break
                val page = withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(PullListResult.serializer(), connection.request("pullRequests.list", input)) }
                if (page.errors.any { it.projectId !in unread }) return
                forgetMoved(target.environmentId, page.entries)
                next = next.plus(page, (input["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: PullPageSize)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The rows that are there stay until the next try.
            return
        }
        pages[target.key]?.let { held -> if (held.depth > 0) pages[target.key] = next.inPlaceOf(held) }
    }

    internal fun connected(): List<String> = targets.map { it.environmentId }

    /** Something changed on the host. The first pages are read again, without a sign of it. */
    fun touch(environmentId: String) {
        before = rows.map { it.key }
        targets.filter { it.environmentId == environmentId && online[environmentId] == true }.forEach { load(it) }
    }

    fun refresh() {
        if (refreshing) return
        more?.cancel()
        moreError = null
        refreshing = true
        scope.launch {
            try {
                coroutineScope { targets.filter { online[it.environmentId] == true }.map { async { head(it, fresh = true) } }.awaitAll() }
                before = emptyList()
            } finally {
                refreshing = false
            }
        }
    }

    fun loadMore(retry: Boolean = false) {
        if (loadingMore || refreshing || (moreError != null && !retry)) return
        val due = targets.mapNotNull { target -> if (online[target.environmentId] == true) pages[target.key]?.next(target)?.let { target to it } else null }
        if (due.isEmpty()) return
        loadingMore = true
        moreError = null
        more = scope.launch {
            try {
                val problems = coroutineScope {
                    due.map { (target, input) ->
                        async {
                            try {
                                val connection = connections.find { it.id == target.environmentId } ?: return@async null
                                val raw = connection.request("pullRequests.list", input)
                                val page = withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(PullListResult.serializer(), raw) }
                                val held = pages[target.key] ?: return@async null
                                val limit = (input["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 30
                                val next = held.plus(page, limit)
                                val stuck = held.nextCursors.isNotEmpty() && next.nextCursors == held.nextCursors
                                if (page.errors.isEmpty() || page.entries.isNotEmpty() || !stuck) pages[target.key] = next
                                page.errors.firstOrNull()?.message ?: if (stuck) say(R.string.review_list_stuck) else null
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                error.said()
                            }
                        }
                    }.awaitAll()
                }
                moreError = problems.filterNotNull().firstOrNull()
            } finally {
                loadingMore = false
            }
        }
    }

    /** Counts belong to one state of a pull request. A newer one is counted again. */
    private fun forgetMoved(environmentId: String, entries: List<PullEntry>) = entries.forEach { entry ->
        val key = statKey(environmentId, entry)
        if (stats[key]?.first?.let { it != entry.updatedAt } == true) stats.remove(key)
        if (key !in stats) asked.remove(key)
    }

    /** Hosts leave line counts out of lists, so they are asked for the rows in view. */
    fun count(rows: List<PlacedPull>) {
        rows.filter { it.entry.additions + it.entry.deletions == 0 && online[it.environmentId] == true && asked.add(statKey(it.environmentId, it.entry)) }
            .groupBy { it.environmentId }.forEach { (environmentId, missing) ->
                val connection = connections.find { it.id == environmentId } ?: return@forEach
                scope.launch {
                    try {
                        val answer = connection.request("pullRequests.listStats", buildJsonObject { put("refs", JsonArray(missing.map { it.entry.ref.json() })) })
                        val counts = WireJson.decodeFromJsonElement(PullStats.serializer(), answer).stats
                        for (row in missing) {
                            val found = counts.find { it.projectId == row.entry.projectId && it.number == row.entry.number && it.repository.equals(row.entry.repository, true) && (it.host == null || it.host.equals(row.entry.host, true)) } ?: continue
                            stats[statKey(environmentId, row.entry)] = Triple(row.entry.updatedAt, found.additions, found.deletions)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        missing.forEach { asked.remove(statKey(environmentId, it.entry)) }
                    }
                }
            }
    }

    /** Shows a change this phone made before the host repeats it. */
    fun edit(row: PlacedPull, change: (PullEntry) -> PullEntry) {
        for (target in targets.filter { it.environmentId == row.environmentId }) {
            val held = pages[target.key] ?: continue
            pages[target.key] = held.copy(entries = held.entries.map { if (it.key == row.entry.key) change(it).copy(observedAt = System.currentTimeMillis().toDouble()) else it })
        }
        touch(row.environmentId)
    }
}

/** Machines that can list pull requests, kept in step with what the user filters by. */
@OptIn(FlowPreview::class)
@Composable
fun rememberPullList(connections: List<EnvironmentConnection>, controls: PullListControls, query: String, choice: RepositoryChoice = RepositoryChoice()): PullListModel {
    val store = review()
    val scope = rememberCoroutineScope()
    val model = remember { PullListModel(store, scope) }
    // A computer can stay connected while the app is out of sight, and then nobody needs the list. The bar tells of it beside
    // the other places too, so it goes by the window and not by its own tab, whose life stops with every other place.
    CompositionLocalProvider(LocalLifecycleOwner provides (LocalView.current.findViewTreeLifecycleOwner() ?: LocalLifecycleOwner.current)) {
        LifecycleStartEffect(model) { onStopOrDispose { model.leave() } }
        // A project that joins or gets another repository changes what there is to choose from, and who is asked about.
        WhileSeen(connections, controls, query, choice) { projectsOf(connections).collect { model.show(connections, controls, query, choice, it) } }
        WhileSeen(store, model) { snapshotFlow { store.pullChanges }.drop(1).collect { model.connected().forEach(model::touch) } }
        WhileSeen(connections) {
            for (connection in connections) {
                launch { connection.link.collectLatest { model.reach(connection.id, it) } }
                launch { runCatchingStream { connection.follow("pullRequests.subscribeRefreshes", buildJsonObject { put("scoped", true) }).debounce(400).collect { model.touch(connection.id) } } }
            }
        }
    }
    return model
}

internal suspend fun runCatchingStream(block: suspend () -> Unit) = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    // The machine offers no such stream. Reading again on demand still works.
}
