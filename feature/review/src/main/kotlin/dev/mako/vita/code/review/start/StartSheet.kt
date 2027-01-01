package dev.mako.vita.code.review.start

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attemptOr
import dev.mako.vita.code.review.choices
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.issue.IssueListModel
import dev.mako.vita.code.review.lasting
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.pull.rememberPullList
import dev.mako.vita.code.review.pullState
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.StartKind
import dev.mako.vita.code.ui.StartPoint
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.IssueDetail
import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.IssueRef
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.asDetail
import dev.mako.vita.protocol.review.asEntry
import dev.mako.vita.protocol.review.issueStartRecord
import dev.mako.vita.protocol.review.parseIssueLink
import dev.mako.vita.protocol.review.parsePullLink
import dev.mako.vita.protocol.review.pastedPullLink
import dev.mako.vita.protocol.review.placeOf
import dev.mako.vita.protocol.review.projectNear
import dev.mako.vita.protocol.review.pullStartRecord
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** How long a tap waits for the whole text before it goes on with what the list knows. */
private const val PatienceMs = 4_000L

/** One line of the sheet. What it stands for is read in full only when it is picked. */
@Stable
internal class StartRowData(
    val key: String,
    val kind: StartKind,
    val environmentId: String,
    val title: String,
    val name: String,
    val author: Actor?,
    val updatedAt: Long,
    val state: Pair<String, Tone>?,
    val original: Route? = null,
    val pick: suspend () -> StartPoint,
)

@Composable
internal fun rememberServing(kind: StartKind): List<EnvironmentConnection> {
    val all by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    return all.orEmpty().filter { connection ->
        val descriptor by connection.descriptor.collectAsStateWithLifecycle()
        descriptor?.has(if (kind == StartKind.PullRequest) "pullRequests" else "issues") == true
    }
}

@Composable
internal fun StartBody(kind: StartKind, environmentId: String?, projectId: String?, onPick: (StartPoint) -> Unit, close: () -> Unit) {
    val graph = LocalGraph.current
    val serving = rememberServing(kind)
    val home = serving.find { it.id == environmentId }
    val project = projectId?.let { home?.shell?.value?.projects?.get(it) }?.takeIf { kind == StartKind.Issue && !it.isScratch || placeOf(environmentId.orEmpty(), it) != null }
    var here by rememberSaveable { mutableStateOf(project != null) }
    var whose by rememberSaveable { mutableStateOf("all") }
    var typed by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) {
        if (typed.isNotEmpty()) delay(250)
        query = typed.trim()
    }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val within = project?.takeIf { here }
    fun take(row: StartRowData) {
        if (busy != null) return
        busy = row.key
        scope.launch {
            val machine = serving.find { it.id == row.environmentId }
            val start = row.pick()
            if (machine != null && row.original != null) graph.reviewSources.keep(machine, start.record, row.original)
            onPick(start)
            close()
        }
    }

    val choices = if (kind == StartKind.PullRequest) listOf("all" to R.string.review_seg_all, "reviewing" to R.string.review_seg_to_review, "authored" to R.string.review_seg_yours)
    else listOf("all" to R.string.review_seg_all, "assigned" to R.string.review_seg_assigned, "authored" to R.string.review_seg_yours)
    val named = rememberNamed(query, kind, serving, if (within != null) environmentId else null, within?.id)
    val listed = if (kind == StartKind.PullRequest) pullRows(serving, whose, query, environmentId.takeIf { within != null }, within?.id) else issueRows(serving, whose, query, environmentId.takeIf { within != null }, within?.id)

    StartFrame(
        say(if (kind == StartKind.PullRequest) R.string.review_start_pull else R.string.review_start_issue), typed, { typed = it },
        choices = {
            Segments(choices.map { say(it.second) }, choices.indexOfFirst { it.first == whose }) { whose = choices[it].first }
            if (project != null) StartScope(project.title, here) { here = it }
        },
    ) {
        startRows(named, listed, busy, within?.title, typed.isNotBlank() || whose != "all", onWiden = { here = false }, onTake = { take(it) })
    }
}

/** Only this project, or all of them. */
@Composable
internal fun StartScope(project: String, here: Boolean, onChange: (Boolean) -> Unit) =
    ValueRow(say(R.string.review_project), if (here) project else say(R.string.review_all_projects), Modifier.layoutWider(16.dp).padding(top = 4.dp)) { onChange(!here) }

/** The sheet around its rows. Its height does not follow them, so nothing jumps while a list is being read. */
@Composable
internal fun StartFrame(title: String, typed: String, onType: (String) -> Unit, choices: @Composable () -> Unit, rows: LazyListScope.() -> Unit) = SheetBody(title) {
    TextBox(typed, onType, say(R.string.review_start_search), leading = Icons.Search)
    BoxWithConstraints(Modifier.weight(1f, fill = false)) {
        // Above a keyboard the filters can take up the entire list. Let them scroll away with its rows.
        val compact = maxHeight < 240.dp
        Column {
            if (!compact) Column(Modifier.padding(top = 12.dp)) { choices() }
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().height(440.dp).padding(top = if (compact) 0.dp else 8.dp), rememberLazyListState()) {
                if (compact) item { Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) { choices() } }
                rows()
            }
        }
    }
}

/** What a list has to say besides its rows. */
@Stable
internal class Listed(val rows: List<StartRowData>, val claim: ListClaim, val problem: String?, val loadMore: () -> Unit, val retry: () -> Unit)

/** The one thing a number or link means. [note] says why there is none, when that can be said. */
internal class Named(val row: StartRowData? = null, val note: String? = null, val looking: Boolean = false)

internal fun LazyListScope.startRows(named: Named, listed: Listed, busy: String?, project: String?, narrowed: Boolean, onWiden: () -> Unit, onTake: (StartRowData) -> Unit) {
    val rows = listOfNotNull(named.row) + listed.rows.filter { it.key != named.row?.key }
    items(rows, key = { it.key }, contentType = { "row" }) { row -> StartRow(row, busy, Modifier.animateItem()) { onTake(row) } }
    if (rows.isNotEmpty() && busy == null) item(key = "more") { LaunchedEffect(rows.size) { listed.loadMore() } }
    if (rows.isNotEmpty()) return
    if (named.note != null) item(key = "note") { Note(named.note) }
    else if (named.looking || listed.claim == ListClaim.Looking) item(key = "looking") { Looking() }
    else item(key = "none") {
        Column {
            Note(listed.problem ?: if (listed.claim == ListClaim.Unsure) say(R.string.review_list_unsure) else if (narrowed) say(R.string.review_nothing_matches) else if (project != null) say(R.string.review_start_none_in, project) else say(R.string.review_nothing_open))
            if (listed.problem != null || listed.claim == ListClaim.Unsure) QuietAction(say(R.string.review_try_again), Modifier.offset((-8).dp), onClick = listed.retry)
            else if (project != null) QuietAction(say(R.string.review_all_projects), Modifier.offset((-8).dp), onClick = onWiden)
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Vita.type.body, Modifier.padding(horizontal = 4.dp, vertical = 16.dp), color = Vita.colors.muted)

@Composable
private fun Looking() {
    if (!lasting(true)) return
    Column {
        repeat(4) { index ->
            Column(Modifier.padding(horizontal = 4.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Skeleton(Modifier.fillMaxWidth(if (index % 2 == 0) 0.86f else 0.64f).height(16.dp))
                Skeleton(Modifier.width(150.dp).height(12.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartRow(row: StartRowData, busy: String?, modifier: Modifier, onClick: () -> Unit) {
    val waits = say(R.string.review_loading)
    Column(
        modifier.fillMaxWidth().cardRow(4.dp).touchRow(enabled = busy == null, inset = (-8).dp, onClick = onClick)
            .semantics(mergeDescendants = true) { if (busy == row.key) stateDescription = waits }
            // The one that was touched stays, and the others step back while its text is read.
            .alpha(if (busy == null || busy == row.key) 1f else 0.4f).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(row.title, Vita.type.row, maxLines = 2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Avatar(row.author, 16.dp)
            Text(row.name, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
            row.state?.let { (word, tone) -> Text(word, Vita.type.small, color = Vita.colors.of(tone), maxLines = 1) }
            Text(if (busy == row.key) waits else ago(row.updatedAt), Vita.type.small, color = if (busy == row.key) Vita.colors.iris else Vita.colors.faint, maxLines = 1)
        }
    }
}

@Composable
private fun pullRows(serving: List<EnvironmentConnection>, whose: String, query: String, environmentId: String?, projectId: String?): Listed {
    val store = review()
    // Someone who searches may well mean what is already closed.
    val controls = remember(whose, query.isEmpty(), environmentId, projectId) { PullListControls(if (query.isEmpty()) "open" else "all", whose, projectId = projectId, projectEnvironmentId = environmentId) }
    val model = rememberPullList(serving, controls, query)
    val rows = remember(model.rows, serving) {
        model.rows.map { row ->
            val connection = serving.find { it.id == row.environmentId }
            pullRow(row.environmentId, connection, row.entry) { whole(store, connection, "pullRequests.detail", row.entry.ref.json(), PullDetail.serializer()) ?: row.entry.asDetail() }
        }
    }
    return Listed(rows, model.claim, model.moreError ?: model.signInNeeded.firstOrNull() ?: model.errors.firstOrNull()?.second?.message, model::loadMore) { model.refresh() }
}

private fun pullRow(environmentId: String, connection: EnvironmentConnection?, entry: PullEntry, read: suspend () -> PullDetail) = StartRowData(
    "$environmentId:${entry.key}", StartKind.PullRequest, environmentId, entry.title, "${entry.repository.substringAfterLast('/')} #${entry.number}", entry.author, entry.updatedAt,
    if (entry.state == "open" && !entry.isDraft) null else pullState(entry.state, entry.isDraft) to Tone.Plain,
    Route.PullRequest(environmentId, entry.projectId, entry.repository, entry.number, host = entry.host.ifBlank { parsePullLink(entry.url)?.host }, fromContext = true),
) { pullStart(environmentId, read(), connection?.preparesWorktree(entry) == true) }

/** Whether a thread can work on the branch of [pull]: its project is a clone of that repository, and this phone may change it. */
private fun EnvironmentConnection.preparesWorktree(pull: PullEntry): Boolean =
    scopes.value?.contains(Scope.SourceControlWrite.wire) != false && shell.value.projects[pull.projectId]?.let { placeOf(id, it) }?.repository.equals(pull.repository, true)

internal fun pullStart(environmentId: String, pull: PullDetail, worktree: Boolean) = StartPoint(
    StartKind.PullRequest, environmentId, pull.projectId, "#${pull.number}", pull.title, pull.url, pullStartRecord(pull, UUID.randomUUID().toString()), pull.url.takeIf { worktree && pull.state == "open" },
)

@Composable
private fun issueRows(serving: List<EnvironmentConnection>, whose: String, query: String, environmentId: String?, projectId: String?): Listed {
    val store = review()
    val scope = rememberCoroutineScope()
    val model = remember { IssueListModel(scope) }
    val filters = remember(whose, query.isEmpty(), environmentId, projectId) { IssueFilters(if (query.isEmpty()) "open" else "all", whose, projectId, environmentId) }
    LaunchedEffect(serving, filters, query) { model.show(serving, filters, query) }
    LaunchedEffect(serving) { serving.forEach { connection -> launch { connection.link.collectLatest { model.reach(connection, it) } } } }
    val rows = remember(model.rows, serving) {
        model.rows.map { row -> issueRow(row.environmentId, row.entry) { whole(store, serving.find { it.id == row.environmentId }, "issues.detail", row.entry.ref.json(), IssueDetail.serializer())?.body.orEmpty() } }
    }
    return Listed(rows, model.claim, model.moreError ?: model.unreadable.firstOrNull() ?: model.errors.firstOrNull()?.message, model::loadMore) { model.refresh() }
}

private fun issueRow(environmentId: String, entry: IssueEntry, read: suspend () -> String) = StartRowData(
    "$environmentId:${entry.identity}", StartKind.Issue, environmentId, entry.title, entry.shownKey, entry.author, entry.updatedAt, if (entry.state.open && entry.state.name == "Open") null else entry.state.name to Tone.Plain,
    Route.Issue(environmentId, entry.projectId, entry.tracker, entry.scope, entry.key, host = entry.host),
) { issueStart(environmentId, entry, read()) }

internal fun issueStart(environmentId: String, entry: IssueEntry, body: String) =
    StartPoint(StartKind.Issue, environmentId, entry.projectId, entry.displayKey, entry.title, entry.url, issueStartRecord(entry, body, UUID.randomUUID().toString()))

/** All of a pull request or an issue: fresh if the computer answers soon, else as it was read last. */
private suspend fun <T> whole(store: ReviewStore, connection: EnvironmentConnection?, method: String, payload: JsonObject, into: DeserializationStrategy<T>): T? {
    val key = "${connection?.id}\n$method\n$payload"
    val raw = connection?.let { withTimeoutOrNull(PatienceMs) { attemptOr(null) { it.request(method, payload) } } }
    val answer = raw ?: store.cache.read(key) ?: return null
    return withContext(Dispatchers.Default) { runCatching { WireJson.decodeFromJsonElement(into, answer) }.getOrNull() }?.also { if (raw != null) store.cache.write(key, raw) }
}

/** Finds what a pasted link or a typed number means, wherever it is, so that it need not be in a list. */
@Composable
private fun rememberNamed(query: String, kind: StartKind, serving: List<EnvironmentConnection>, environmentId: String?, projectId: String?): Named {
    var named by remember { mutableStateOf(Named()) }
    val connected = serving.map { it.online() }
    LaunchedEffect(query, kind, connected, environmentId, projectId) {
        named = Named()
        val ref = reference(query, kind, serving, environmentId, projectId) ?: return@LaunchedEffect
        if (ref is Reference.Nowhere) {
            named = Named(note = say(R.string.review_start_foreign))
            return@LaunchedEffect
        }
        named = Named(looking = true)
        named = try {
            Named(
                when (ref) {
                    is Reference.Pull -> ref.connection.ask("pullRequests.detail", ref.ref.json(), PullDetail.serializer()).let { pull -> pullRow(ref.connection.id, ref.connection, pull.asEntry(ref.ref.host.orEmpty())) { pull } }
                    is Reference.Issue -> ref.connection.ask("issues.detail", ref.ref.json(), IssueDetail.serializer()).let { issue -> issueRow(ref.connection.id, issue.asEntry()) { issue.body } }
                    Reference.Nowhere -> null
                },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The number may be a word of a title, which the list below looks for.
            Named()
        }
    }
    return named
}

internal sealed interface Reference {
    data class Pull(val connection: EnvironmentConnection, val ref: PullRef) : Reference
    data class Issue(val connection: EnvironmentConnection, val ref: IssueRef) : Reference

    /** A link to a repository that no project here belongs to. */
    data object Nowhere : Reference
}

private fun reference(query: String, kind: StartKind, serving: List<EnvironmentConnection>, environmentId: String?, projectId: String?): Reference? {
    if (query.isEmpty()) return null
    val places = serving.map { it.id to it.shell.value.projects.values }
    pastedPullLink(query)?.let(::parsePullLink)?.let { link ->
        val (id, project) = projectNear(link.host, link.repository, places) ?: return Reference.Nowhere
        return Reference.Pull(serving.first { it.id == id }, PullRef(project.id, link.host, link.repository, link.number))
    }
    parseIssueLink(query)?.let { link ->
        // Teams of Linear and Jira are bound to projects in settings. Their key is found by searching.
        if (link.tracker == "linear" || link.tracker == "jira") return null
        val (id, project) = projectNear(link.host, link.scope, places) ?: return Reference.Nowhere
        return Reference.Issue(serving.first { it.id == id }, IssueRef(project.id, link.tracker, link.host, link.scope, link.key))
    }
    val number = Regex("""^[#!]?(\d{1,9})$""").matchEntire(query)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val numbered = serving.filter { environmentId == null || it.id == environmentId }.flatMap { connection ->
        connection.shell.value.projects.values.filter { it.archivedAt == null && (projectId == null || it.id == projectId) }.mapNotNull { project -> placeOf(connection.id, project)?.let { connection to it to project.repositoryIdentity?.provider } }
    }
    val (at, provider) = numbered.distinctBy { (at, _) -> "${at.second.host}/${at.second.repository}".lowercase() }.singleOrNull() ?: return null
    val (connection, place) = at
    return if (kind == StartKind.PullRequest) Reference.Pull(connection, PullRef(place.projectId, place.host, place.repository, number))
    else Reference.Issue(connection, IssueRef(place.projectId, provider ?: return null, place.host, place.repository, number.toString()))
}

private fun PullDetail.asEntry(host: String) = PullEntry(
    provider = provider, host = host, projectId = projectId, projectTitle = projectTitle, repository = repository, number = number, title = title, url = url, author = author,
    headBranch = headBranch, baseBranch = baseBranch, state = state, isDraft = isDraft, createdAt = createdAt, updatedAt = updatedAt,
)
