package dev.mako.vita.code.review.issue

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mako.vita.code.composer.DictationButton
import dev.mako.vita.code.composer.DictationStatus
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.Answer
import dev.mako.vita.code.review.AskAboutComment
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.ForgePlace
import dev.mako.vita.code.review.ForgeText
import dev.mako.vita.code.review.LabelDots
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.MorePages
import dev.mako.vita.code.review.PendingAct
import dev.mako.vita.code.review.PendingActs
import dev.mako.vita.code.review.PickCommit
import dev.mako.vita.code.review.PickItem
import dev.mako.vita.code.review.PickSheet
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.SectionName
import dev.mako.vita.code.review.ThingPage
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.WritingField
import dev.mako.vita.code.review.addressStrip
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.begin
import dev.mako.vita.code.review.changes
import dev.mako.vita.code.review.chooseReviewDraft
import dev.mako.vita.code.review.confirmed
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.labelColor
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.oneLine
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.pull.PullSkeletons
import dev.mako.vita.code.review.pull.ReactionRow
import dev.mako.vita.code.review.pull.WorkflowRuns
import dev.mako.vita.code.review.pull.place
import dev.mako.vita.code.review.pull.sendReaction
import dev.mako.vita.code.review.pullState
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.rememberFromBar
import dev.mako.vita.code.review.rememberSending
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.visibleLinks
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalBesideList
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.cardPlaces
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.issue
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.AssigneeCandidate
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.IssueCandidates
import dev.mako.vita.protocol.review.IssueComment
import dev.mako.vita.protocol.review.IssueCommentsPage
import dev.mako.vita.protocol.review.IssueDetail
import dev.mako.vita.protocol.review.IssueEvent
import dev.mako.vita.protocol.review.IssueRef
import dev.mako.vita.protocol.review.IssueScope
import dev.mako.vita.protocol.review.IssueState
import dev.mako.vita.protocol.review.LinkedThreads
import dev.mako.vita.protocol.review.Reaction
import dev.mako.vita.protocol.review.asEntry
import dev.mako.vita.protocol.review.canQuote
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.issueStartRecord
import dev.mako.vita.protocol.review.trackerLabel
import dev.mako.vita.protocol.take
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun issueKey(environmentId: String, ref: IssueRef) = "$environmentId ${ref.tracker} ${ref.host.orEmpty().lowercase()} ${ref.scope.lowercase()} ${ref.key.lowercase()}"

@Composable
fun stateColor(state: IssueState): Color = when {
    state.open -> Vita.colors.mint
    state.closeReason == null || state.completed -> Vita.colors.violet
    else -> Vita.colors.muted
}

private class IssueActs(
    val ref: IssueRef,
    val connection: EnvironmentConnection?,
    val online: Boolean,
    val writes: Boolean,
    val issue: IssueDetail?,
    val answer: Answer<IssueDetail>,
    private val busy: MutableList<String>,
    val pending: MutableList<PendingAct>,
    private val graph: Graph,
    private val onChanged: () -> Unit,
    private val say: (String) -> Unit,
) {
    private val may get() = if (writes && issue?.writable == true) issue.viewerPermissions else null
    val moves get() = may?.setState == true && issue!!.states.isNotEmpty()
    val edits get() = may?.edit == true && issue!!.capabilities.edit
    val labels get() = may?.labels == true && issue!!.capabilities.labels
    val assigns get() = may?.assignees == true && issue!!.capabilities.assignees
    val comments get() = may?.comment == true && issue!!.capabilities.comment
    val reacts get() = writes && issue?.writable == true && issue.capabilities.reactions
    val working get() = busy.isNotEmpty()

    /** The first thing in the way of a change, or null. */
    val block: String? get() = when {
        !online -> say(R.string.review_connect_to_change)
        !writes -> say(R.string.review_issues_read_only)
        issue == null -> null
        !issue.writable -> if (issue.tracker == "linear") say(R.string.review_issue_unbound_team) else say(R.string.review_issue_unbound_project)
        issue.capabilities.comment && !issue.viewerPermissions.comment -> say(R.string.review_no_comment_allowed)
        else -> null
    }

    fun changed() {
        onChanged()
        answer.refresh()
    }

    /** With a [label] the page says what is on its way, and what became of it when it fails. */
    fun change(name: String, method: String, payload: JsonElement, label: String? = null, onDone: (Boolean) -> Unit = {}) {
        val machine = connection ?: return
        busy += name
        val act = label?.let { pending.begin(PendingAct(it, "${ref.scope.substringAfterLast('/')} ${issue?.displayKey ?: ref.key}  ·  ${machine.saved.label}")) }
        act?.send()
        graph.scope.launch {
            val problem = attempt { machine.request(method, payload) }
            busy -= name
            if (act != null) if (problem == null) pending -= act else act.fail(problem)
            if (problem != null) say(problem) else onChanged()
            answer.refresh()
            onDone(problem == null)
        }
    }

    /** Shows at once where it was tapped, so nothing else on the page waits for it or says that it is being saved. */
    fun react(subject: String?, content: String, on: Boolean, onDone: (Boolean) -> Unit) {
        val machine = connection ?: return
        val payload = ref.json("subjectId" to subject?.let(::JsonPrimitive), "content" to JsonPrimitive(content), "reacted" to JsonPrimitive(on))
        graph.sendReaction("issue ${issueKey(machine.id, ref)}", subject, content, { machine.request("issues.react", payload) }) { problem ->
            if (problem != null) say(problem) else onChanged()
            answer.refresh()
            onDone(problem == null)
        }
    }
}

/** An issue: its name, its state, what it says, and the conversation. Writing sits at the bottom. */
@Composable
fun IssueScreen(route: Route.Issue) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val store = review()
    val scope = rememberCoroutineScope()
    val machine = connection(route.environmentId)
    val online = machine.online()
    val ref = remember(route) { IssueRef(route.projectId, route.tracker, route.host, route.scope, route.key) }
    val key = issueKey(route.environmentId, ref)
    var force by remember { mutableStateOf(false) }
    val answer = rememberAnswer(machine, "issues.detail", remember(ref) { ref.json() }, IssueDetail.serializer(), load = { connection ->
        connection.call("issues.detail", ref.json("refresh" to if (force) JsonPrimitive(true) else null)).also { force = false }
    })
    val issue = answer.value
    val known = store.issues[key]
    val busy = remember { mutableStateListOf<String>() }
    val acts = IssueActs(ref, machine, online, online && machine.may(Scope.SourceControlWrite), issue, answer, busy, store.pending("issue $key"), graph, { store.issueChanges++ }) { navigator.toast(it) }
    val canLink = machine.has("issueLinkedThreads")
    val threads = rememberAnswer(machine, "issues.linkedThreads", remember(ref, issue?.host) { buildJsonObject { put("tracker", ref.tracker); put("host", issue?.host ?: ref.host.orEmpty()); put("scope", ref.scope); put("key", ref.key) } }, LinkedThreads.serializer(), enabled = canLink && issue != null, keep = false)
    LifecycleResumeEffect(ref) {
        if (answer.fresh) answer.refresh()
        if (threads.fresh) threads.refresh()
        onPauseOrDispose { }
    }
    val older = remember(ref) { MorePages<IssueComment>() }
    val readOlder: suspend (String) -> Pair<List<IssueComment>, String?> = { at -> machine!!.ask("issues.comments", ref.json("cursor" to JsonPrimitive(at)), IssueCommentsPage.serializer()).let { it.comments to it.nextCursor } }
    val list = rememberLazyListState()
    val wanted = route.commentId
    var followed by rememberSaveable(route) { mutableStateOf(wanted == null) }
    val talk = remember(issue, older.pages) { issue?.conversation(older).orEmpty() }
    LaunchedEffect(older, machine, online, answer.confirmed, issue?.commentsCursor, answer.over) {
        if (issue == null || !online || !answer.confirmed) return@LaunchedEffect
        val problem = attempt {
            older.renew(issue.commentsCursor, readOlder)
            if (followed) return@attempt
            if (!issue.matches(ref) || issue.commentsUnavailable == true) {
                followed = true
                return@attempt navigator.toast(say(R.string.review_comment_missing))
            }
            if (issue.comments.none { it.id == wanted }) older.seek(readOlder) { it.id == wanted }
            if (issue.comments.none { it.id == wanted && it.canQuote } && older.findCurrent { it.id == wanted && it.canQuote } == null) {
                followed = true
                navigator.toast(say(R.string.review_comment_missing))
            }
        }
        if (!followed && problem != null) navigator.toast(problem)
    }
    // Wait until the requested page is in the composed list. The total before that still
    // describes the shorter conversation. Activity is the final section, after labels and chats.
    LaunchedEffect(talk, answer.confirmed, older.current) {
        if (followed || !answer.confirmed || !older.current || issue == null || !issue.matches(ref) || issue.commentsUnavailable == true) return@LaunchedEffect
        val at = talk.indexOfFirst { it is IssueComment && it.id == wanted && it.canQuote }
        if (at < 0) return@LaunchedEffect
        withFrameNanos { }
        list.scrollToItem((list.layoutInfo.totalItemsCount - talk.size + at).coerceAtLeast(0))
        followed = true
    }
    var olderBusy by remember { mutableStateOf(false) }
    val title = issue?.title ?: known?.title ?: route.title.ifEmpty { route.key }
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(answer.loading) { if (!answer.loading) pulled = false }
    val place = ForgePlace(route.environmentId, Forge.of(route.tracker), issue?.url.orEmpty(), machine?.shell?.value?.projects?.get(route.projectId)?.workspaceRoot, route.scope.takeIf { '/' in it }, issue?.url?.substringBefore("/-/issues")?.substringBefore("/issues/")?.takeIf { '/' in route.scope }, route.projectId)
    val context = LocalContext.current
    val bar = rememberFromBar()
    val state = issue?.state ?: known?.state
    val address = issue?.url ?: known?.url
    val mayAsk = online && machine.may(Scope.OrchestrationRead) && machine.may(Scope.OrchestrationOperate)
    val ready = answer.confirmed && (!canLink || threads.confirmed || threads.failure != null)
    fun ask(origin: Origin, comment: IssueComment? = null) {
        val read = issue ?: return
        val source = machine ?: return
        val prompt = say(if (comment == null) R.string.review_help_issue else R.string.review_help_comment)
        chooseReviewDraft(graph, source, TaskPlace(route.environmentId, route.projectId), threads, navigator, scope, bar.menus, origin, prompt,
            Route.Issue(source.id, ref.projectId, read.tracker, read.scope, read.key, host = read.host, commentId = comment?.id),
        ) { id ->
            if (!answer.confirmed || answer.value != read || !read.matches(ref)) return@chooseReviewDraft null
            if (comment != null) {
                val shown = read.comments.find { it.id == comment.id } ?: older.findCurrent { it.id == comment.id }
                if (read.commentsUnavailable == true || shown != comment || !comment.canQuote) return@chooseReviewDraft null
            }
            issueStartRecord(read.asEntry(), read.body, id, comment)
        }
    }
    PageDock(
        DockForm.Actions(
            if (mayAsk) DockAct(say(R.string.review_ask_agent), ready, menu = { ask(it) }) else null, null,
            if (issue?.capabilities?.comment == false) null else DockAct(say(R.string.review_comment_action), acts.comments) { bar.open { close -> IssueCommentSheet(acts, "issue:${route.environmentId}/$key", close) } },
        ),
    )
    Refreshing(pulled, { pulled = true; force = true; answer.refresh(); threads.refresh() }) {
        ThingPage(title, if (LocalBesideList.current(route)) null else navigator::back, list, menu = { issueMenu(acts, title, known?.shownKey ?: route.key, address, issue?.updatedAt ?: known?.updatedAt, navigator, context) }) {
            item(key = "about") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val author = (issue?.author ?: known?.author)?.login
                    val opened = (issue?.createdAt ?: known?.createdAt)?.let { agoInWords(it) }
                    val closed = (issue?.closedAt ?: known?.closedAt).takeIf { state?.open == false }
                    Text(
                        listOfNotNull(
                            known?.shownKey ?: issue?.displayKey, if (opened == null) author else if (author == null) say(R.string.review_opened_ago, opened) else say(R.string.review_opened_by, author, opened),
                            closed?.let { say(R.string.review_closed_ago, agoInWords(it)) }, if (online) null else say(R.string.review_offline),
                        ).joinToString("  ·  "),
                        Vita.type.value, color = Vita.colors.muted,
                    )
                    // Said once, here, and not again by every button that is missing.
                    if (online) acts.block?.let { Text(it, Vita.type.value, color = Vita.colors.muted) }
                }
            }
            if (acts.pending.isNotEmpty()) item(key = "pending") { PendingActs(acts.pending) }
            if (state != null) item(key = "facts") { IssueFacts(acts, state, issue, known?.commentCount ?: 0) }
            if (issue == null) {
                item(key = "wait") {
                    if (answer.error != null) Column(Modifier.padding(top = 24.dp)) {
                        Text(say(R.string.review_issue_failed), Vita.type.body, Modifier.padding(horizontal = 24.dp))
                        Trouble(answer.error!!) { answer.refresh() }
                    } else PullSkeletons(4)
                }
                return@ThingPage
            }
            if (answer.error != null && online) item(key = "stale") { Trouble(answer.error!!) { answer.refresh() } }
            item(key = "body") {
                Column(Modifier.padding(horizontal = 24.dp)) {
                    if (issue.body.isBlank()) Text(say(R.string.review_no_description), Vita.type.body, color = Vita.colors.faint) else ForgeText(issue.body, place)
                    IssueReactions(acts, null, issue.reactions)
                }
            }
            if (issue.labels.isNotEmpty() || acts.labels) item(key = "rows") {
                Rows(Modifier.padding(top = 20.dp)) {
                    ValueRow(
                        say(R.string.review_labels), if (issue.labels.isEmpty()) say(R.string.review_none_yet) else sayList(issue.labels.map { it.name }), trailing = if (issue.labels.isEmpty()) null else ({ LabelDots(issue.labels) }),
                        onClick = if (acts.labels) ({ navigator.sheet { close -> IssueLabelsSheet(acts, issue, close) } }) else null,
                    )
                }
            }
            if (issue.linkedPullRequests.isNotEmpty()) {
                item(key = "pulls") { SectionName(say(R.string.review_pull_requests)) }
                itemsIndexed(issue.linkedPullRequests, key = { _, pull -> "pull:${pull.url}" }) { index, pull ->
                    val context = LocalContext.current
                    val all = LocalGraph.current.environments.connections.value.orEmpty()
                    Column(Modifier.fillMaxWidth().listCard(placeOf(index, issue.linkedPullRequests.size), 32.dp, end = 32.dp).touchRow { if (!Links.openPull(pull.url, all, navigator, place.near)) Links.browse(context, pull.url) }.semantics(mergeDescendants = true) { }.heightIn(min = 56.dp).padding(horizontal = 32.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(pull.title, Vita.type.row, maxLines = 2)
                        Text(listOfNotNull("${pull.repository.substringAfterLast('/')} #${pull.number}", pullState(pull.state, pull.isDraft), if (pull.closesIssue) say(R.string.review_closes_this) else null).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted)
                    }
                }
            }
            val linked = if (canLink) machine?.visibleLinks(threads.value?.threads.orEmpty()).orEmpty() else emptyList()
            if (linked.isNotEmpty()) {
                item(key = "threads") { SectionName(say(R.string.review_threads)) }
                itemsIndexed(linked, key = { _, thread -> "thread:${thread.id}" }) { index, thread ->
                    Row(Modifier.fillMaxWidth().listCard(placeOf(index, linked.size), 32.dp, end = 32.dp).touchRow { navigator.open(Route.Thread(route.environmentId, thread.id, thread.title)) }.heightIn(min = 52.dp).padding(horizontal = 32.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(thread.title, Vita.type.body, Modifier.weight(1f), maxLines = 2)
                        if (thread.archivedAt != null) Text(say(R.string.review_archived), Vita.type.small, color = Vita.colors.faint)
                    }
                }
            }
            item(key = "runs") { WorkflowRuns(issue = ref.copy(host = ref.host ?: issue.host.ifEmpty { null }), url = issue.url) }
            item(key = "talk") { SectionName(say(R.string.review_activity)) }
            if (older.cursor != null) item(key = "older") {
                QuietAction(if (olderBusy) say(R.string.review_loading) else say(R.string.review_older_comments), Modifier.padding(start = 12.dp), Vita.colors.muted, enabled = online && !olderBusy) {
                    olderBusy = true
                    scope.launch {
                        val problem = attempt { older.more(readOlder) }
                        olderBusy = false
                        if (problem != null) navigator.toast(problem)
                    }
                }
            }
            if (issue.commentsUnavailable == true) item(key = "no-comments") { Trouble(say(R.string.review_comments_failed)) { force = true; answer.refresh() } }
            val places = cardPlaces(talk) { it !is IssueComment }
            itemsIndexed(talk, key = { _, it -> if (it is IssueComment) "comment:${it.id}" else "event:${(it as IssueEvent).id}" }, contentType = { _, it -> it::class }) { index, entry ->
                if (entry is IssueComment) {
                    val askable = mayAsk && ready && issue.commentsUnavailable != true && (older.current || entry in issue.comments)
                    CommentRow(acts, entry, place, entry.id == wanted && entry.canQuote, if (askable) ({ ask(it, entry) }) else null)
                } else EventRow(entry as IssueEvent, machine, Modifier.listCard(places[index], 32.dp, end = 32.dp))
            }
            if (talk.isEmpty() && issue.commentsUnavailable != true) item(key = "quiet") { Text(say(R.string.review_nothing_happened), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted) }
        }
    }
}

private fun IssueDetail.matches(ref: IssueRef) = projectId == ref.projectId && tracker == ref.tracker &&
    scope.equals(ref.scope, true) && key.equals(ref.key, true) && (ref.host == null || host.equals(ref.host, true))

private fun IssueDetail.conversation(older: MorePages<IssueComment>): List<Any> =
    ((comments + older.pages.flatten()).distinctBy { it.id }.map { it.createdAt to it as Any } + events.map { it.createdAt to it as Any })
        .sortedBy { it.first }.map { it.second }

private fun IssueActs.states(issue: IssueDetail): List<Act> = issue.states.map { next ->
    Act(next.name, chosen = next.name == issue.state.name) { if (next.name != issue.state.name) change("state", "issues.setState", ref.json("state" to JsonPrimitive(next.name)), label = next.name) }
}

/** Its state, who has it, how much was said. The first two can be changed right there. */
@Composable
private fun IssueFacts(acts: IssueActs, state: IssueState, issue: IssueDetail?, listed: Int) {
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val origin = rememberOrigin(22.dp, 12.dp)
    val color = stateColor(state)
    val people = issue?.assignees.orEmpty()
    val said = maxOf(issue?.commentCount ?: 0, issue?.comments?.size ?: 0, listed)
    Facts(
        listOf(
            Fact(
                if (acts.working) AnnotatedString(say(R.string.review_saving)) else buildAnnotatedString { withStyle(SpanStyle(color)) { append(state.name) } }, say(R.string.review_state),
                if (!acts.moves || acts.working) null else ({
                    menus.open(Menu(MenuHead(say(R.string.review_move_to)), groups = listOf(acts.states(issue!!))), origin)
                }),
            ),
            Fact(
                people.firstOrNull()?.let { first -> (first.name ?: first.login) + if (people.size > 1) " +${people.size - 1}" else "" } ?: say(R.string.review_nobody), say(R.string.review_assigned),
                if (acts.assigns) ({ navigator.sheet { close -> IssueAssigneesSheet(acts, issue!!, close) } }) else null,
            ),
            Fact(if (said == 0) say(R.string.review_none_yet) else grouped(said), say(R.string.review_comments_only)),
        ),
        Modifier.menuOrigin(origin).padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

@Composable
private fun IssueReactions(acts: IssueActs, subject: String?, reactions: List<dev.mako.vita.protocol.review.Reaction>?) = ReactionRow(reactions, acts.reacts) { content, on, done -> acts.react(subject, content, on, done) }

@Composable
private fun CommentRow(acts: IssueActs, comment: IssueComment, place: ForgePlace, selected: Boolean, ask: ((Origin) -> Unit)?) = Column(
    Modifier.fillMaxWidth().then(if (selected) Modifier.background(Vita.colors.iris.copy(alpha = 0.12f)) else Modifier).padding(horizontal = 24.dp, vertical = 12.dp),
) {
    CommentByline(comment, ask)
    ForgeText(comment.body, place)
    IssueReactions(acts, comment.id, comment.reactions)
}

@Composable
internal fun CommentByline(comment: IssueComment, ask: ((Origin) -> Unit)? = null) {
    val note = comment.internal == true
    val below = note && LocalDensity.current.fontScale >= 1.3f
    val action = if (ask != null && remember(comment) { comment.canQuote }) ask else null
    Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(comment.author, 22.dp)
        Text(comment.author?.let { it.name ?: it.login } ?: say(R.string.review_someone), Vita.type.label, Modifier.weight(1f, fill = action != null), maxLines = 1)
        if (note && !below) Text(say(R.string.review_internal_note), Vita.type.small, color = Vita.colors.amber)
        Text(ago(comment.createdAt), Vita.type.small, color = Vita.colors.faint)
        if (action != null) AskAboutComment(action)
    }
    if (below) Text(say(R.string.review_internal_note), Vita.type.small, Modifier.padding(start = 30.dp), color = Vita.colors.amber)
}

@Composable
private fun EventRow(event: IssueEvent, machine: EnvironmentConnection?, modifier: Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reference = event.reference
    val who = event.actor?.login ?: say(R.string.review_someone)
    // Each event is a sentence of its own, with a shorter one for when the detail is missing.
    fun tell(@StringRes full: Int, @StringRes short: Int, detail: String? = event.detail) = if (detail == null) say(short, who) else say(full, who, detail)
    val what = when (event.kind) {
        "closed" -> tell(R.string.review_event_closed_as, R.string.review_event_closed)
        "reopened" -> say(R.string.review_event_reopened, who)
        "labeled" -> tell(R.string.review_event_labeled, R.string.review_event_labeled_some)
        "unlabeled" -> tell(R.string.review_event_unlabeled, R.string.review_event_unlabeled_some)
        "assigned" -> tell(R.string.review_event_assigned, R.string.review_event_assigned_some)
        "unassigned" -> tell(R.string.review_event_unassigned, R.string.review_event_unassigned_some)
        "renamed" -> say(R.string.review_event_renamed, who, event.detail.orEmpty())
        "referenced" -> tell(R.string.review_event_mentioned, R.string.review_event_mentioned_some, reference?.let { "${it.repository.substringAfterLast('/')} #${it.number}" } ?: event.detail)
        "state-changed" -> tell(R.string.review_event_moved, R.string.review_event_moved_some)
        else -> return
    }
    Row(
        modifier.fillMaxWidth().then(if (reference != null) Modifier.touchRow {
            val all = listOfNotNull(machine)
            if (!Links.openPull(reference.url, all, navigator) && !Links.openIssue(reference.url, all, navigator, context, scope)) Links.browse(context, reference.url)
        } else Modifier).semantics(mergeDescendants = true) { }.heightIn(min = 48.dp).padding(horizontal = 32.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(what, Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 3)
        Text(ago(event.createdAt), Vita.type.small, color = Vita.colors.faint)
    }
}

/** Words for the conversation, written or spoken. They stay until they are posted, also when the app was ended. */
@Composable
private fun IssueCommentSheet(acts: IssueActs, draftKey: String, close: () -> Unit) {
    val drafts = LocalGraph.current.drafts
    val issue = acts.issue ?: return
    // The customer sees nothing by mistake, so a note begins as an internal one.
    var audience by rememberSaveable { mutableStateOf("internal") }
    val comment = remember(draftKey) { drafts.open(draftKey) }
    val text = comment.string
    val asks = issue.commentAudiences == true
    SheetBody(say(R.string.review_verdict_comment)) {
        if (asks) Segments(listOf(say(R.string.review_internal_note), say(R.string.review_note_public)), if (audience == "internal") 0 else 1, Modifier.padding(bottom = 12.dp)) { audience = if (it == 0) "internal" else "public" }
        WritingField(text, comment::setText, if (asks && audience == "internal") say(R.string.review_write_note) else say(R.string.review_write_comment), Modifier.weight(1f, fill = false), minHeight = 128.dp, focused = true)
        DictationStatus(comment)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DictationButton(comment, Modifier.weight(1f, fill = false))
            Button(say(R.string.review_post_comment), Modifier.weight(1f), enabled = text.isNotBlank() && acts.comments) {
                comment.clear()
                close()
                acts.change("comment", "issues.comment", acts.ref.json("body" to JsonPrimitive(text), "audience" to if (asks) JsonPrimitive(audience) else null)) { saved ->
                    // What could not be posted comes back, before anything typed since.
                    if (!saved) comment.giveBack(text, emptyList(), emptyList(), null)
                }
            }
        }
    }
}

private fun issueMenu(acts: IssueActs, title: String, key: String, url: String?, updated: Long?, navigator: Navigator, context: Context): Menu = Menu(
    MenuHead(title, key, aside = updated?.let { { Text(ago(it), Vita.type.small, color = Vita.colors.faint) } }),
    url?.let { addressStrip(it, trackerLabel(acts.ref.tracker), context, navigator) }.orEmpty(),
    listOf(
        acts.issue?.let { issue ->
            listOfNotNull(
                if (acts.moves && !acts.working) Page(say(R.string.review_state), issue.state.name, Icons.Issue) { listOf(acts.states(issue)) } else null,
                if (acts.assigns) Act(say(R.string.review_assigned), sayList(issue.assignees.map { it.name ?: it.login }).ifEmpty { say(R.string.review_nobody) }, Icons.Assigned) { navigator.sheet { close -> IssueAssigneesSheet(acts, issue, close) } } else null,
                if (acts.labels) Act(say(R.string.review_labels), sayList(issue.labels.map { it.name }).ifEmpty { null }, Icons.Tag) { navigator.sheet { close -> IssueLabelsSheet(acts, issue, close) } } else null,
            )
        }.orEmpty(),
        if (!acts.edits) emptyList() else listOf(
            Act(say(R.string.review_edit_title), icon = Icons.Title) { navigator.sheet { done -> IssueEditSheet(acts, true, done) } },
            Act(say(R.string.review_edit_description), icon = Icons.Lines) { navigator.sheet { done -> IssueEditSheet(acts, false, done) } },
        ),
    ),
)

@Composable
private fun IssueEditSheet(acts: IssueActs, title: Boolean, close: () -> Unit) {
    val issue = acts.issue ?: return
    val before = if (title) issue.title else issue.body
    val store = review()
    val key = "${issue.url} ${if (title) "title" else "body"}"
    // What was changed is still there when the sheet was put away before it was saved.
    val text = store.edits[key] ?: before
    val navigator = LocalNavigator.current
    val sending = rememberSending("edit $key")
    SheetBody(if (title) say(R.string.review_edit_title) else say(R.string.review_edit_description)) {
        IssueEditFields(title, text, sending.problem) { store.edit(key, if (title) oneLine(it) else it, before) }
        Button(if (sending.busy) say(R.string.review_saving) else say(R.string.review_save), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = !sending.busy && acts.edits && text != before && (!title || text.isNotBlank())) {
            sending.send(navigator, { acts.changed(); close() }) {
                acts.connection!!.request("issues.update", acts.ref.json((if (title) "title" else "body") to JsonPrimitive(if (title) text.trim() else text)))
                store.edits.remove(key)
            }
        }
    }
}

/** Leave room for both the edit and Save even when the tracker sends a long explanation. */
@Composable
internal fun ColumnScope.IssueEditFields(title: Boolean, text: String, problem: String?, onChange: (String) -> Unit) {
    BoxWithConstraints(Modifier.weight(1f, fill = false)) {
        val limit = maxHeight / 2
        Column {
            WritingField(text, onChange, if (title) say(R.string.review_title) else say(R.string.review_description), Modifier.weight(1f, fill = false), minHeight = if (title) 52.dp else 200.dp, maxLines = if (title) 5 else 18, maxLength = if (title) 1024 else 65_536, focused = true)
            problem?.let { Text(it, Vita.type.small, Modifier.heightIn(max = limit).verticalScroll(rememberScrollState()).padding(4.dp, 8.dp), color = Vita.colors.rose) }
        }
    }
}

/** Picks that are still on their way, so that a sheet opened again right after builds on them. */
private val pending = lately<String, Pair<Long, Set<String>>>(50)
private fun recent(key: String): Set<String>? = pending[key]?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.second

/** Sends the whole new set of [field], by a button that says what it changes. */
@Composable
private fun commitOf(acts: IssueActs, key: String, field: String, before: Set<String>, picked: Set<String>, close: () -> Unit, name: (String) -> String): PickCommit {
    val navigator = LocalNavigator.current
    val sending = rememberSending(key)
    val says = changes(R.string.review_will_add, (picked - before).map(name), R.string.review_will_remove, (before - picked).map(name))
    return PickCommit(say(R.string.review_save), says, sending) {
        sending.send(navigator, { acts.changed(); close() }) {
            acts.connection!!.request("issues.update", acts.ref.json(field to JsonArray(picked.map(::JsonPrimitive))))
            pending[key] = System.currentTimeMillis() to picked
        }
    }
}

@Composable
private fun IssueLabelsSheet(acts: IssueActs, issue: IssueDetail, close: () -> Unit) {
    val key = issue.url + " labels"
    val scope = remember { IssueScope(acts.ref.projectId, acts.ref.tracker, acts.ref.host, acts.ref.scope) }
    val answer = rememberAnswer(acts.connection, "issues.candidates", remember { scope.json() }, IssueCandidates.serializer())
    val before = remember { recent(key) ?: issue.labels.mapTo(LinkedHashSet()) { it.name } }
    var picked by remember { mutableStateOf<Set<String>>(before) }
    var query by remember { mutableStateOf("") }
    val all = (answer.value?.labels.orEmpty() + issue.labels).distinctBy { it.name }
    PickSheet(
        say(R.string.review_labels), say(R.string.review_search_labels), query, { query = it },
        all.filter { folded(query.trim()) in folded(it.name) }.map { label -> PickItem(label.name, label.name, label.description, label.name in picked) { Dot(labelColor(label.color) ?: Vita.colors.faint) } },
        enabled = acts.labels, waiting = answer.loading, note = null, empty = if (query.isBlank()) say(R.string.review_no_labels) else say(R.string.review_no_label_named), error = answer.error,
        footnote = if (answer.value?.truncated == true) say(R.string.review_labels_cut) else null, onRetry = answer::refresh, commit = commitOf(acts, key, "labels", before, picked, close) { it },
    ) { picked = if (it.on) picked - it.key else picked + it.key }
}

@Composable
private fun IssueAssigneesSheet(acts: IssueActs, issue: IssueDetail, close: () -> Unit) {
    val key = issue.url + " assignees"
    val scope = remember { IssueScope(acts.ref.projectId, acts.ref.tracker, acts.ref.host, acts.ref.scope) }
    val answer = rememberAnswer(acts.connection, "issues.candidates", remember { scope.json() }, IssueCandidates.serializer())
    var query by remember { mutableStateOf("") }
    val found = searchAssignees(acts.connection, scope, query, answer.value?.assigneeSearch == true)
    val people = (answer.value?.assignees.orEmpty() + found?.assignees.orEmpty()).distinctBy { it.id }
    // An issue names people by login, a change names them by the tracker's own id.
    fun idOf(actor: Actor) = people.find { it.login.equals(actor.login, true) }?.id ?: actor.login
    val before = remember(answer.value) { recent(key) ?: issue.assignees.mapTo(LinkedHashSet(), ::idOf) }
    var picked by remember(before) { mutableStateOf<Set<String>>(before) }
    val needle = folded(query.trim())
    val matches = found?.assignees.orEmpty().mapTo(HashSet()) { it.id }
    val missing = issue.assignees.filter { actor -> people.none { it.login.equals(actor.login, true) } }.map { dev.mako.vita.protocol.review.AssigneeCandidate(it.login, it.login, it.name, it.avatarUrl) }
    PickSheet(
        say(R.string.review_assigned_to), say(R.string.review_search_people), query, { query = it },
        (people + missing).filter { it.id in matches || needle in folded(it.login) || needle in folded(it.name.orEmpty()) }.sortedByDescending { it.id in before }
            .map { person -> PickItem(person.id, person.name ?: person.login, if (person.name != null) person.login else null, person.id in picked) { Avatar(Actor(person.login, person.name, person.avatarUrl), 28.dp) } },
        enabled = acts.assigns && answer.value != null, waiting = answer.loading, note = null, empty = if (query.isBlank()) say(R.string.review_nobody_assignable) else say(R.string.review_nobody_named), error = answer.error,
        footnote = if (answer.value?.truncated == true && answer.value?.assigneeSearch != true) say(R.string.review_people_cut) else null, onRetry = answer::refresh, commit = commitOf(acts, key, "assignees", before, picked, close) { id -> (people + missing).find { it.id == id }?.let { it.name ?: it.login } ?: id },
    ) { picked = if (it.on) picked - it.key else picked + it.key }
}

@Composable
internal fun searchAssignees(connection: EnvironmentConnection?, scope: IssueScope, query: String, enabled: Boolean): IssueCandidates? {
    var found by remember { mutableStateOf<IssueCandidates?>(null) }
    LaunchedEffect(connection, scope, query, enabled) {
        found = null
        if (!enabled || query.isBlank()) return@LaunchedEffect
        delay(250)
        found = try { connection?.ask("issues.candidates", scope.json(query.trim().take(320)), IssueCandidates.serializer()) } catch (error: CancellationException) { throw error } catch (_: Exception) { null }
    }
    return found
}
