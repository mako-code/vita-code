package dev.mako.vita.code.review.pull

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.review.AskAboutComment
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.FilterButton
import dev.mako.vita.code.review.ForgeText
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.LineCounts
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.MorePages
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.Sure
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.WritingField
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.choices
import dev.mako.vita.code.review.confirmed
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberSending
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.review.toggle
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.cardPlaces
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.ActivityEntry
import dev.mako.vita.protocol.review.ActivityFilter
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.Approval
import dev.mako.vita.protocol.review.Discussion
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullAnchor
import dev.mako.vita.protocol.review.PullCommit
import dev.mako.vita.protocol.review.Reaction
import dev.mako.vita.protocol.review.ReviewDraft
import dev.mako.vita.protocol.review.Tap
import dev.mako.vita.protocol.review.ThreadComment
import dev.mako.vita.protocol.review.ThreadCommentsPage
import dev.mako.vita.protocol.review.Timeline
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.anchorMatches
import dev.mako.vita.protocol.review.approval
import dev.mako.vita.protocol.review.canQuote
import dev.mako.vita.protocol.review.mayEditComment
import dev.mako.vita.protocol.review.mayReply
import dev.mako.vita.protocol.review.mayResolve
import dev.mako.vita.protocol.review.pullCommentRecord
import dev.mako.vita.protocol.review.reactionEmoji
import dev.mako.vita.protocol.review.reactionOrder
import dev.mako.vita.protocol.review.timeline
import dev.mako.vita.protocol.review.unsettled
import dev.mako.vita.protocol.review.verdict
import dev.mako.vita.protocol.review.withTaps
import dev.mako.vita.protocol.review.withdrawn
import dev.mako.vita.protocol.take
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive

/** The activity tab: what is shown of it, and the entry a link pointed at. */
@Stable
class Talk(
    val filter: ActivityFilter, val timeline: Timeline?, val target: String?, /** What is not settled, whatever the filter hides. */ val open: List<ActivityEntry.Thread>,
    /** Shows the open ones for now, and leaves the saved filters alone. */ val reveal: () -> Unit, val change: (ActivityFilter) -> Unit,
) {
    var arrived by mutableStateOf(false)
}

@Composable
internal fun rememberTalk(model: PullModel, anchor: PullAnchor?, route: Route.PullRequest): Talk {
    val prefs = LocalGraph.current.prefs
    val bots by prefs.state(ReviewPrefs.showBots)
    val resolved by prefs.state(ReviewPrefs.showResolved)
    var kind by rememberSaveable { mutableStateOf(if (anchor == PullAnchor.Commits) "commits" else "all") }
    val newest by prefs.state(ReviewPrefs.newestFirst)
    // A link may name a hidden comment. Keep its temporary overrides out of the saved filters.
    val follow = anchor is PullAnchor.Timeline || route.commentId != null
    var revealBots by rememberSaveable(follow) { mutableStateOf(follow) }
    var revealResolved by rememberSaveable(follow) { mutableStateOf(follow) }
    val filter = ActivityFilter(kind, bots || revealBots, resolved || revealResolved, newest)
    val activity = model.activity.value
    val timeline = remember(activity, filter, model.forge.kind) { activity?.let { timeline(it, filter, model.forge.kind) } }
    val target = remember(activity, anchor, route) {
        when {
            route.discussionId != null -> activity?.discussions?.find { it.id == route.discussionId }?.let { ActivityEntry.Thread(it).key }
            route.commentId != null -> activity?.comments?.find { it.id == route.commentId && it.canQuote }?.let { ActivityEntry.Comment(it).key }
            else -> (anchor as? PullAnchor.Timeline)?.let { activity?.entryFor(it.id) }
        }
    }
    return remember(filter, timeline, target) {
        Talk(filter, timeline, target, unresolved(activity, newest), reveal = { if (kind == "commits") kind = "all"; revealBots = true }) { next ->
            kind = next.kind
            if (next.newestFirst != filter.newestFirst) prefs[ReviewPrefs.newestFirst] = next.newestFirst
            if (next.bots != filter.bots) {
                revealBots = false
                prefs[ReviewPrefs.showBots] = next.bots
            }
            if (next.resolved != filter.resolved) {
                revealResolved = false
                prefs[ReviewPrefs.showResolved] = next.resolved
            }
        }
    }
}

/** A review without words of its own is found through the first line comment it left. */
private fun PullActivity.entryFor(anchor: String): String? {
    comments.find { anchorMatches(anchor, it.url) }?.let { return ActivityEntry.Comment(it).key }
    discussions.find { thread -> thread.comments.any { anchorMatches(anchor, it.url) } }?.let { return ActivityEntry.Thread(it).key }
    return discussions.filter { thread -> thread.comments.any { anchorMatches(anchor, it.reviewUrl) } }.minByOrNull { it.comments.first().createdAt }?.let { ActivityEntry.Thread(it).key }
}

/** Brings the linked entry into view once, and leaves the list alone after that. */
@Composable
internal fun Follow(model: PullModel, route: Route.PullRequest, talk: Talk, list: LazyListState, place: TalkPlace) {
    val navigator = LocalNavigator.current
    var done by rememberSaveable(route) { mutableStateOf(false) }
    val ready = route.commentId == null || model.detail.confirmed && model.activity.confirmed
    LaunchedEffect(talk.target, talk.timeline, ready) {
        if (done || !ready) return@LaunchedEffect
        val at = talk.timeline?.entries?.indexOfFirst { it.key == talk.target } ?: -1
        if (at < 0 || route.commentId != null && !model.onOriginalPage()) {
            if (route.commentId != null) {
                done = true
                navigator.toast(say(R.string.review_comment_missing))
            }
            return@LaunchedEffect
        }
        // Only a list that is laid out says how high the filters are that stay above the entry.
        withFrameNanos { }
        list.scrollToItem(TalkHead + at)
        list.scrollToItem(TalkHead + at, -place.under)
        done = true
        route.discussionId?.let { navigator.discussion(model, it, commentId = route.commentId) }
    }
}

internal fun LazyListScope.activity(model: PullModel, talk: Talk, place: TalkPlace) {
    // They stay in reach however long the history is.
    stickyHeader(key = TalkFiltersKey, contentType = TalkFiltersKey) { TalkFilters(talk, place) }
    val timeline = talk.timeline
    if (timeline == null) {
        item(key = "talk-loading") { if (model.activity.error != null) Trouble(model.activity.error!!) { model.activity.refresh() } else PullSkeletons(4) }
        return
    }
    // Comments are read, and stand on the ground with the pictures and code in them. The rows between are a list.
    val places = cardPlaces(timeline.entries) { it !is ActivityEntry.Comment }
    itemsIndexed(timeline.entries, key = { _, entry -> entry.key }, contentType = { _, entry -> entry::class }) { index, entry ->
        Box(Modifier.listCard(places[index], 32.dp, end = 32.dp).then(if (entry.key == (place.last ?: talk.target)) Modifier.background(Vita.colors.iris.copy(alpha = 0.12f)) else Modifier)) {
            when (entry) {
                is ActivityEntry.Comment -> CommentEntry(model, entry)
                is ActivityEntry.Thread -> ThreadEntry(model, entry.thread)
                is ActivityEntry.Commit -> CommitEntry(model, entry.commit)
            }
        }
    }
    if (timeline.entries.isEmpty()) item(key = "talk-empty") { Text(if (timeline.hidden > 0) say(R.string.review_talk_filtered) else say(R.string.review_nothing_happened), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = Vita.colors.muted) }
    if (timeline.hidden > 0) item(key = "talk-hidden") { Text(sayCount(R.plurals.review_entries_hidden, timeline.hidden), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.faint) }
    if (timeline.truncated) item(key = "talk-more") {
        val context = LocalContext.current
        QuietAction(say(R.string.review_more_on, model.forge.label), Modifier.padding(start = 12.dp), Vita.colors.muted) { model.url?.let { Links.browse(context, it) } }
    }
}

/** What is shown is in sight. How it is shown is in the menu beside it. */
@Composable
private fun TalkFilters(talk: Talk, place: TalkPlace) = Column(Modifier.fillMaxWidth().background(Vita.colors.ground)) {
    fun change(next: ActivityFilter) {
        place.hold(talk.timeline)
        talk.change(next)
    }
    val menus = LocalMenus.current
    val origin = rememberOrigin(22.dp, 12.dp)
    val filter = talk.filter
    val kinds = listOf("all" to say(R.string.review_everything), "comments" to say(R.string.review_comments_only), "commits" to say(R.string.review_commits_only))
    Row(Modifier.fillMaxWidth().menuOrigin(origin).padding(start = 12.dp, end = 11.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Segments(kinds.map { it.second }, kinds.indexOfFirst { it.first == filter.kind }, Modifier.weight(1f)) { change(filter.copy(kind = kinds[it].first)) }
        FilterButton(filter.bots || filter.resolved || !filter.newestFirst) {
            menus.open(
                Menu(MenuHead(say(R.string.review_show)), groups = listOf(listOf(
                    choices(say(R.string.review_order), listOf(true to say(R.string.review_newest_first), false to say(R.string.review_oldest_first)), filter.newestFirst, Icons.Order) { change(filter.copy(newestFirst = it)) },
                    toggle(say(R.string.review_bots), filter.bots, Icons.Agent) { change(filter.copy(bots = it)) },
                    toggle(say(R.string.review_resolved), filter.resolved, Icons.Check) { change(filter.copy(resolved = it)) },
                ))),
                origin,
            )
        }
    }
    if (talk.open.isNotEmpty()) QuietAction(sayCount(R.plurals.review_next_unresolved, talk.open.size), Modifier.padding(start = 12.dp, bottom = 4.dp)) { place.next(talk) }
}

@Composable
private fun Byline(actor: Actor?, at: Long, note: String? = null, tone: Tone = Tone.Plain, askable: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    // Keep room for the name and both actions even beside a long verdict.
    val below = note != null && (askable || LocalDensity.current.fontScale >= 1.3f)
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(actor, 22.dp)
        Text(actor?.login ?: say(R.string.review_someone), Vita.type.label, Modifier.weight(1f, fill = askable), maxLines = 1)
        if (note != null && !below) Text(note, Vita.type.small, color = Vita.colors.of(tone), maxLines = 1)
        Text(ago(at), Vita.type.small, color = Vita.colors.faint)
        trailing?.invoke()
    }
    if (below) Text(note.orEmpty(), Vita.type.small, Modifier.padding(start = 30.dp), color = Vita.colors.of(tone))
}

/** Long comments show their beginning until someone wants the rest. */
@Composable
private fun Clipped(model: PullModel, body: String) {
    val long = body.length > 450 || body.count { it == '\n' } >= 8
    var open by rememberSaveable(body.hashCode()) { mutableStateOf(!long) }
    // Between two words, so that no link and no name is cut in half.
    val shown = if (open) body else body.lineSequence().take(8).joinToString("\n").let { if (it.length > 450) it.take(450).substringBeforeLast(' ') else it }.trimEnd() + "…"
    ForgeText(shown, model.place)
    if (long) QuietAction(if (open) say(R.string.review_show_less) else say(R.string.review_show_more), Modifier.padding(start = 0.dp), Vita.colors.muted) { open = !open }
}

@Composable
private fun CommentEntry(model: PullModel, entry: ActivityEntry.Comment) {
    val comment = entry.comment
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val (note, tone) = if (withdrawn(comment, model.forge.kind)) say(R.string.review_approval_withdrawn) to Tone.Plain else when (comment.verdict) {
        "APPROVED" -> when (model.activity.value?.approval(comment)) {
            Approval.Former -> say(R.string.review_approved_before) to Tone.Plain
            Approval.Outdated -> say(R.string.review_approved_outdated) to Tone.Plain
            else -> say(R.string.review_approved) to Tone.Good
        }
        "CHANGES_REQUESTED" -> say(R.string.review_changes_requested) to Tone.Bad
        "DISMISSED" -> say(R.string.review_review_dismissed) to Tone.Plain
        "COMMENTED" -> say(R.string.review_reviewed) to Tone.Plain
        else -> null to Tone.Plain
    }
    val askable = model.asksAboutComment && remember(comment) { comment.canQuote }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Byline(comment.author, comment.createdAt, note, tone, askable) {
            if (askable) AskAboutComment { origin ->
                model.askAboutComment(menus, origin, comment.id) { pull, id ->
                    if (model.activity.value?.comments?.find { it.id == comment.id } != comment) null
                    else pullCommentRecord(pull, id, comment)
                }
            }
            if (model.writes && model.pull?.let { mayEditComment(it, comment.kind, comment.author, comment.canEdit) } == true) {
                IconButton(Icons.Pencil, say(R.string.review_edit_comment), tint = Vita.colors.faint) { navigator.sheet { close -> EditSheet(model, EditWhat.Comment(comment.id, comment.kind, comment.body), close) } }
            }
        }
        if (comment.body.isNotBlank()) Clipped(model, comment.body)
        Reactions(model, comment.id, comment.reactions, comment.kind)
    }
}

@Composable
private fun ThreadEntry(model: PullModel, thread: Discussion) {
    val navigator = LocalNavigator.current
    val first = thread.comments.firstOrNull()
    Column(Modifier.fillMaxWidth().touchRow(label = say(R.string.review_open_discussion)) { navigator.discussion(model, thread.id) }.semantics(mergeDescendants = true) { }.padding(horizontal = 32.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Byline(first?.author, first?.createdAt ?: 0)
        if (first != null) Text(first.body.replace(Regex("<!--[\\s\\S]*?-->"), "").trim(), Vita.type.body, maxLines = 4)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PathText(thread.path?.let { it.substringAfterLast('/') + (thread.line?.let { line -> ":$line" } ?: "") } ?: say(R.string.review_whole_change), Modifier.weight(1f, fill = false))
            Text(listOfNotNull(if (thread.count > 1) sayCount(R.plurals.review_replies, thread.count - 1) else null, if (thread.isResolved) say(R.string.review_resolved) else null, if (thread.isOutdated) say(R.string.review_outdated) else null).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
        }
    }
}

@Composable
private fun CommitEntry(model: PullModel, commit: PullCommit) {
    val navigator = LocalNavigator.current
    val spot = rememberSpot()
    // As a pull request in its list: the name and its age, and below what it is and how much.
    Column(
        Modifier.fillMaxWidth().spot(spot).touchRow(label = say(R.string.review_open_changes)) { navigator.open(model.diff(commit = commit.oid), spot.bounds) }.semantics(mergeDescendants = true) { }.padding(horizontal = 32.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(commit.messageHeadline.ifBlank { commit.oid.take(7) }, Vita.type.row, Modifier.weight(1f), maxLines = 3)
            Text(ago(commit.committedDate), Vita.type.small, Modifier.padding(top = 2.dp), color = Vita.colors.faint)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(commit.oid.take(7), Vita.type.small, color = Vita.colors.muted)
            if (commit.additions != null && commit.deletions != null) LineCounts(commit.additions!!, commit.deletions!!)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Reactions(model: PullModel, subject: String?, reactions: List<Reaction>?, kind: String, modifier: Modifier = Modifier) = ReactionRow(reactions, model.reacts(kind), modifier) { content, on, done -> model.react(subject, content, on, done) }

/** Pills with counts. Each of them, and the smile beside them, opens the same choice. What is picked there shows at once and is taken back if the host refuses it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionRow(reactions: List<Reaction>?, enabled: Boolean, modifier: Modifier = Modifier, send: (String, Boolean, (Boolean) -> Unit) -> Unit) {
    var taps by remember { mutableStateOf(emptyMap<String, Tap>()) }
    LaunchedEffect(reactions, taps) { taps = taps.unsettled(reactions.orEmpty()) }
    val shown = reactions.orEmpty().withTaps(taps)
    if (shown.isEmpty() && !enabled) return
    fun tap(content: String) {
        val tap = Tap(shown.find { it.content == content }?.viewerHasReacted != true)
        taps = taps + (content to tap)
        send(content, tap.on) { saved -> if (taps[content] === tap) taps = if (saved) taps + (content to Tap(tap.on, saved = true)) else taps - content }
    }
    val menus = LocalMenus.current
    val mine = shown.filter { it.viewerHasReacted }.mapTo(HashSet()) { it.content }
    fun choose(origin: Origin) = menus.open(Menu(MenuHead(say(R.string.review_react)), content = { close -> ReactionPicker(mine) { close(); tap(it) } }), origin)
    FlowRow(modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        shown.forEach { reaction ->
            val pill = rememberOrigin(18.dp, 0.dp)
            Row(
                Modifier.heightIn(min = 36.dp).semantics { contentDescription = sayCount(R.plurals.review_reacted, reaction.count, reactionName(reaction.content)); stateDescription = if (reaction.viewerHasReacted) say(R.string.review_including_you) else "" }
                    .then(if (enabled) Modifier.press { choose(pill) }.menuOrigin(pill) else Modifier).clip(CircleShape).background(if (reaction.viewerHasReacted) Vita.colors.line else Vita.colors.lifted).padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(reactionEmoji(reaction.content), Vita.type.small)
                Text(reaction.count.toString(), Vita.type.small, color = if (reaction.viewerHasReacted) Vita.colors.ink else Vita.colors.muted)
            }
        }
        if (enabled) {
            val origin = rememberOrigin(22.dp, 0.dp)
            IconButton(Glyphs.Smile, say(R.string.review_react), Modifier.then(if (shown.isEmpty()) Modifier.offset((-13).dp) else Modifier).menuOrigin(origin), tint = Vita.colors.faint) { choose(origin) }
        }
    }
}

@Composable
private fun ReactionPicker(mine: Set<String>, onPick: (String) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
    reactionOrder.forEach { content ->
        val on = content in mine
        Box(Modifier.size(48.dp).semantics { contentDescription = reactionName(content); selected = on }.press { onPick(content) }.then(if (on) Modifier.background(Vita.colors.accent, Shapes.tile) else Modifier), contentAlignment = Alignment.Center) { Text(reactionEmoji(content), Vita.type.unit) }
    }
}

internal fun Navigator.discussion(model: PullModel, id: String, files: PullFiles? = null, commentId: String? = null) =
    sheet { close -> DiscussionSheet(model, id, files, commentId, close) }

@Composable
private fun DiscussionSheet(model: PullModel, id: String, files: PullFiles?, commentId: String?, close: () -> Unit) {
    val thread = model.activity.value?.discussions?.find { it.id == id }
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val store = review()
    val menus = LocalMenus.current
    val ask = rememberOrigin(18.dp, 0.dp)
    if (thread == null) {
        SheetBody(say(R.string.review_discussion)) { Text(say(R.string.review_discussion_gone), Vita.type.body, Modifier.padding(4.dp), color = Vita.colors.muted) }
        return
    }
    val older = remember { MorePages<ThreadComment>() }
    val readOlder: suspend (String) -> Pair<List<ThreadComment>, String?> = { at -> model.connection!!.ask("pullRequests.threadComments", model.ref.json("threadId" to JsonPrimitive(id), "cursor" to JsonPrimitive(at)), ThreadCommentsPage.serializer()).let { it.comments to it.nextCursor } }
    val list = rememberLazyListState()
    var followed by rememberSaveable(commentId) { mutableStateOf(commentId == null) }
    val comments = remember(thread.comments, older.pages) { (thread.comments + older.pages.flatten()).distinctBy { it.id } }
    LaunchedEffect(older, thread.nextCommentsCursor, model.activity.confirmed, model.activity.over) {
        if (!model.activity.confirmed) return@LaunchedEffect
        val problem = attempt {
            older.renew(thread.nextCommentsCursor, readOlder)
            if (followed) return@attempt
            if (thread.comments.none { it.id == commentId }) older.seek(readOlder) { it.id == commentId }
            val at = (thread.comments + older.pages.flatten()).distinctBy { it.id }.indexOfFirst { it.id == commentId && it.canQuote }
            if (at < 0) navigator.toast(say(R.string.review_comment_missing)) else list.requestScrollToItem(at)
            followed = true
        }
        if (!followed && problem != null) navigator.toast(problem)
    }
    var loading by remember { mutableStateOf(false) }
    val draft by remember { store.draft(model.draftKey) }.collectAsStateWithLifecycle(ReviewDraft())
    val reply = draft.replies[id].orEmpty()
    val sending = rememberSending("reply $id")
    val resolving = rememberSending("resolve $id")
    var problem by remember { mutableStateOf<String?>(null) }
    val resolved = thread.isResolved
    val pull = model.pull
    SheetBody(null) {
        // Large words leave no room beside each other, and then the actions have a line of their own.
        val large = LocalDensity.current.fontScale >= 1.3f
        val name: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.padding(start = 4.dp)) {
                PathText(thread.path?.substringAfterLast('/') ?: say(R.string.review_whole_change), style = Vita.type.title, color = Vita.colors.ink)
                Text(listOfNotNull(thread.line?.let { say(R.string.review_line_number, it) }, if (resolved) say(R.string.review_resolved) else say(R.string.review_open), if (thread.isOutdated) say(R.string.review_outdated) else null).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted)
            }
        }
        val actions: @Composable () -> Unit = {
            if (thread.path != null) QuietAction(say(R.string.review_view_code)) { close(); navigator.open(model.diff(thread.path, line = thread.line, oldSide = thread.side == "left")) }
            if (model.writes && pull != null && mayResolve(pull, thread)) QuietAction(if (resolved) say(R.string.review_reopen) else say(R.string.review_resolve), Modifier.menuOrigin(ask), enabled = !resolving.busy) {
                val next = !resolved
                val sure = if (next) Sure(say(R.string.review_resolve_ask), say(R.string.review_resolve_detail), say(R.string.review_resolve)) else Sure(say(R.string.review_unresolve_ask), say(R.string.review_unresolve_detail), say(R.string.review_reopen))
                menus.ask(sure, ask) {
                    resolving.send(navigator, { model.activity.refresh() }) { model.connection!!.request("pullRequests.setThreadResolution", model.ref.json("threadId" to JsonPrimitive(id), "resolved" to JsonPrimitive(next))) }
                }
            }
        }
        if (large) {
            name(Modifier.fillMaxWidth())
            Row(Modifier.graphicsLayer { translationX = -8.dp.toPx() }) { actions() }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f)); actions() }
        LazyColumn(Modifier.weight(1f, fill = false).padding(top = 8.dp), state = list) {
            items(comments, key = { it.id }) { comment ->
                val selected = if (comment.id == commentId && comment.canQuote) Modifier.background(Vita.colors.iris.copy(alpha = 0.12f)) else Modifier
                Column(Modifier.fillMaxWidth().then(selected).padding(horizontal = 4.dp, vertical = 10.dp)) {
                    val askable = model.asksAboutComment && (older.current || comment in thread.comments) && remember(comment) { comment.canQuote }
                    Byline(comment.author, comment.createdAt, askable = askable) {
                        if (askable) AskAboutComment { origin ->
                            model.askAboutComment(menus, origin, comment.id, id, close) { read, key ->
                                val latest = model.activity.value?.discussions?.find { it.id == id }
                                val shown = thread.comments.find { it.id == comment.id } ?: older.findCurrent { it.id == comment.id }
                                if (latest != thread || shown != comment) return@askAboutComment null
                                val file = files?.takeIf { it.commit == null && it.live && it.error == null && !it.loading && it.head != null && it.head == read.headSha }
                                    ?.all?.find { it.path == thread.path }
                                pullCommentRecord(read, key, thread, comment, file)
                            }
                        }
                        if (model.writes && pull != null && mayEditComment(pull, "review-comment", comment.author, comment.canEdit)) {
                            IconButton(Icons.Pencil, say(R.string.review_edit_comment), tint = Vita.colors.faint) { navigator.sheet { done -> EditSheet(model, EditWhat.Comment(comment.id, "review-comment", comment.body), done) } }
                        }
                    }
                    ForgeText(comment.body, model.place)
                    Reactions(model, comment.id, comment.reactions, "review-comment")
                }
            }
            if (older.cursor != null) item(key = "more") {
                QuietAction(if (loading) say(R.string.review_loading) else say(R.string.review_more_replies), enabled = !loading && model.online) {
                    loading = true
                    scope.launch {
                        problem = attempt { older.more(readOlder) }
                        loading = false
                    }
                }
            }
        }
        (sending.problem ?: resolving.problem ?: problem)?.let { Text(it, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.rose) }
        if (model.writes && pull != null && mayReply(pull)) {
            WritingField(reply, { text -> store.editDraft(model.draftKey) { it.withReply(id, text) } }, say(R.string.review_reply), Modifier.padding(top = 8.dp), model.suggestions(), maxLines = 6) {
                IconButton(Icons.Send, say(R.string.review_post_reply), tint = if (reply.isBlank() || sending.busy) Vita.colors.faint else Vita.colors.ink) {
                    if (reply.isBlank()) return@IconButton
                    val text = reply
                    sending.send(navigator, { navigator.toast(say(R.string.review_reply_posted)); model.activity.refresh() }) {
                        model.connection!!.request("pullRequests.replyToThread", model.ref.json("threadId" to JsonPrimitive(id), "body" to JsonPrimitive(text)))
                        store.editDraft(model.draftKey) { if (it.replies[id] == text) it.withReply(id, "") else it }
                    }
                }
            }
        }
    }
}

private fun reactionName(content: String): String = when (content) {
    "thumbs-up" -> say(R.string.review_reaction_thumbs_up)
    "thumbs-down" -> say(R.string.review_reaction_thumbs_down)
    "laugh" -> say(R.string.review_reaction_laugh)
    "hooray" -> say(R.string.review_reaction_hooray)
    "confused" -> say(R.string.review_reaction_confused)
    "heart" -> say(R.string.review_reaction_heart)
    "rocket" -> say(R.string.review_reaction_rocket)
    "eyes" -> say(R.string.review_reaction_eyes)
    else -> content
}
