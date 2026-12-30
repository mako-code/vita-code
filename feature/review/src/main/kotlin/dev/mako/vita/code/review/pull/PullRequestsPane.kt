package dev.mako.vita.code.review.pull

import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.busy
import dev.mako.vita.code.review.LeftOut
import dev.mako.vita.code.review.LineCounts
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.ListTools
import dev.mako.vita.code.review.NoRepository
import dev.mako.vita.code.review.PendingAct
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.ListSearchKeys
import dev.mako.vita.code.review.SearchLine
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.addressStrip
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.begin
import dev.mako.vita.code.review.changedLines
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.entry
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.headline
import dev.mako.vita.code.review.lasting
import dev.mako.vita.code.review.markOpen
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.pullsNow
import dev.mako.vita.code.review.rememberMinute
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.returnTo
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.rowMotion
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.sayNamed
import dev.mako.vita.code.review.signOf
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.review.sure
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.FollowsHero
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalOpenRoute
import dev.mako.vita.code.ui.Measure
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.chats.WaveRoom
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.motion.prepareFirstRows
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.PlacedPull
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.ReviewWords
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.actionLabel
import dev.mako.vita.protocol.review.canRun
import dev.mako.vita.protocol.review.numberedPull
import dev.mako.vita.protocol.review.pastedPullLink
import dev.mako.vita.protocol.review.placeOf as repositoryOf
import dev.mako.vita.protocol.take
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add

@Composable
fun PullRequestsPane(padding: PaddingValues) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val all by graph.environments.connections.collectAsStateWithLifecycle()
    val serving = all.orEmpty().filter { connection ->
        val descriptor by connection.descriptor.collectAsStateWithLifecycle()
        // Until a machine has said what it can do, its saved rows are still worth showing.
        descriptor?.has("pullRequests") ?: true
    }
    val chosen by graph.prefs.state(ReviewPrefs.pullEnvironment)
    val environmentId = chosen?.takeIf { id -> serving.any { it.id == id } }
    val saved by graph.prefs.state(ReviewPrefs.pullControls)
    val controls = saved[environmentId.orEmpty()] ?: PullListControls()
    var typed by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) {
        if (typed.isNotEmpty()) delay(180)
        query = typed
    }
    fun change(next: PullListControls) { graph.prefs[ReviewPrefs.pullControls] = saved + (environmentId.orEmpty() to next) }
    val shown = remember(serving, environmentId) { serving.filter { environmentId == null || it.id == environmentId } }
    val choice by graph.prefs.state(ReviewPrefs.repositories)
    val model = rememberPullList(shown, controls, query, choice)
    val list = rememberLazyListState()
    // Leaving the search returns to where the list was before it.
    var before by remember { mutableStateOf(0 to 0) }
    fun search() {
        if (!searching) before = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        searching = true
    }
    val scope = rememberCoroutineScope()
    fun closeSearch() {
        searching = false
        typed = ""
        scope.launch { list.returnTo(before) { query.isEmpty() && model.shows("") } }
    }
    ListSearchKeys(list, searching, { search(); asked++ }, { closeSearch() })
    val connected = shown.map { it.online() }
    val rows = model.rows
    val refine = PullRefine(serving, environmentId, controls, typed, model, change = { next, text -> change(next); typed = text }, choose = { graph.prefs[ReviewPrefs.pullEnvironment] = it }, choice, look = { graph.prefs[ReviewPrefs.repositories] = it })

    val store = review()
    SideEffect { store.pullsNow = pullsNow(rows, controls, environmentId != null || query.isNotBlank(), model.told, model.claim) }
    val views = rememberPullViews(refine)
    val menus = LocalMenus.current

    LaunchedEffect(list, model) {
        snapshotFlow { list.layoutInfo.let { info -> (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount } }.distinctUntilChanged().collect { (last, total) ->
            if (total > 0 && last >= total - 8 && list.canScrollBackward) model.loadMore()
        }
    }
    LaunchedEffect(list, model, rows, connected) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNullTo(HashSet()) { it.key as? String } }.distinctUntilChanged().collect { keys ->
            delay(120)
            model.count(rows.filter { it.key in keys }.ifEmpty { rows.take(8) })
        }
    }
    val measure = rows.filter { it.entry.state == "open" }.let { open -> Measure(open.count { it.entry.checksState == "pending" }, open.any { it.entry.viewerReviewRequested && !it.entry.isDraft }) }
    FollowsHero(list, measure)
    val note = offline(connected, rows.isNotEmpty()) ?: awayNote(R.string.review_away_pulls, shown, model.away)
    val synced = model.synced?.let { say(R.string.review_synced, agoInWords(it, rememberMinute())) }
    val motion = rowMotion(listOf(note, synced != null, searching, model.errors.size, model.signInNeeded.size))
    val cards = rememberListCards(remember(rows) { rows.map { it.key } }, remember(rows.size) { rows.indices.map { placeOf(it, rows.size) } }, animated = motion != null)
    Refreshing(model.refreshing, model::refresh, wave = true) {
        LazyColumn(Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 640.dp).fillMaxSize().cardGround(cards).prepareFirstRows(), state = list, contentPadding = padding) {
            item(key = "head", contentType = "head") { PaneHead(headline(rows, controls, model, all != null && serving.isEmpty()), note, synced) }
            item(key = "tools", contentType = "tools") {
                val whose = involvements.indexOfFirst { it.first == controls.involvement }
                fun show(index: Int) = change(controls.copy(involvement = involvements[index].first))
                // The choice below stays where it is, or the whole list would leap.
                if (searching) Column {
                    SearchLine(
                        typed, say(R.string.review_search_pulls), onChange = { typed = it },
                        onSubmit = {
                            val link = pastedPullLink(typed)
                            if (link != null) {
                                if (Links.openPull(link, serving, navigator)) typed = ""
                                return@SearchLine
                            }
                            val places = shown.flatMap { machine -> machine.shell.value.projects.values.filter { controls.projectId == null || it.id == controls.projectId }.mapNotNull { project -> repositoryOf(machine.id, project) }.filter { choice.shows("${it.host}/${it.repository}".lowercase()) } }
                            val (place, number) = numberedPull(typed, rows, places) ?: return@SearchLine
                            typed = ""
                            navigator.open(Route.PullRequest(place.environmentId, place.projectId, place.repository, number, host = place.host))
                        },
                        below = 8.dp, asked = asked,
                        onClose = { closeSearch() },
                    )
                    Segments(involvements.map { it.second }, whose, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), onSelect = { show(it) })
                } else {
                    ListTools(
                        refine.words(views.name), say(R.string.review_search_pulls), refine.narrowed, involvements.map { it.second }, whose,
                        onSearch = { search() },
                        onFilter = { menus.open(refine.menu(navigator, views), it) }, onSelect = { show(it) },
                    )
                }
            }
            items(model.errors, key = { "error:${it.first}:${it.second.projectTitle}:${it.second.message}" }, contentType = { "error" }) { (_, error) -> ProjectTrouble(error.projectTitle, error.message, model::refresh) }
            // Where nothing is listed, the same is said there with the way out.
            if (rows.isNotEmpty()) items(model.signInNeeded, key = { "host:$it" }, contentType = { "error" }) { Text(it, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted) }
            itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, _ -> "row" }) { _, row ->
                PullRow(row, shown.find { it.id == row.environmentId }, model, Modifier.animateItem(placementSpec = motion).cardPart(cards, row.key))
            }
            when {
                model.nothingChosen -> item(key = "empty") { NoRepository(navigator, refine) }
                model.claim == ListClaim.Looking && !(all != null && serving.isEmpty()) -> item(key = "loading") { PullSkeletons() }
                rows.isEmpty() -> item(key = "empty") { PullsEmpty(all.isNullOrEmpty(), serving, connected, controls, typed, model) { change(PullListControls()); typed = "" } }
                model.moreError != null -> item(key = "more") { Trouble(model.moreError!!) { model.loadMore(retry = true) } }
                model.loadingMore -> item(key = "more") { PullSkeletons(2) }
                model.hasMore && !list.canScrollBackward && !list.canScrollForward -> item(key = "more") { QuietAction(say(R.string.review_load_more), Modifier.padding(start = 12.dp)) { model.loadMore() } }
            }
            // What is left out for good is said once, where the list ends.
            val left = model.repositories.count { !choice.shows(it.key) }
            if (left > 0 && !model.nothingChosen && !model.hasMore && model.claim != ListClaim.Looking) item(key = "left out") { LeftOut(left, navigator, refine) }
        }
    }
}

private fun offline(connected: List<Boolean>, saved: Boolean): String? = if (connected.isNotEmpty() && connected.none { it } && saved) say(R.string.review_offline_list) else null

/** Names the computers among [all] whose part of the list is old or missing. */
internal fun awayNote(@StringRes sentence: Int, all: List<EnvironmentConnection>, away: List<String>): String? =
    if (away.isEmpty() || away.size >= all.size) null else say(sentence, sayList(all.filter { it.id in away }.map { it.saved.label }))

/** The situation first: what waits for the reader, or how much there is. */
private fun headline(rows: List<PlacedPull>, controls: PullListControls, model: PullListModel, none: Boolean): String {
    val waiting = rows.count { it.entry.viewerReviewRequested && it.entry.state == "open" && !it.entry.isDraft }
    val more = model.claim == ListClaim.AtLeast
    return when {
        none -> say(R.string.review_pull_requests)
        model.claim == ListClaim.Looking -> say(R.string.review_pulls_looking)
        model.claim == ListClaim.Unsure -> say(R.string.review_pull_requests)
        waiting > 0 -> headline(R.plurals.review_pulls_waiting, waiting, more)
        // The page says below what that means.
        rows.isEmpty() -> say(R.string.review_pull_requests)
        controls.state == "merged" -> headline(R.plurals.review_pulls_merged, rows.size, more)
        controls.state == "closed" -> headline(R.plurals.review_pulls_closed, rows.size, more)
        controls.state == "all" -> headline(R.plurals.review_pulls_all, rows.size, more)
        controls.involvement == "authored" -> headline(R.plurals.review_pulls_yours, rows.size, more)
        else -> headline(R.plurals.review_pulls_open, rows.size, more)
    }
}

private val Words = Handover()

/** The top of a home pane. The space above it leaves the wave its room. */
@Composable
internal fun PaneHead(headline: String, note: String?, synced: String? = null) = Column {
    WaveRoom()
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        AnimatedContent(
            headline, Modifier.placeHeadline(),
            transitionSpec = {
                (slideInVertically(Springs.spatial()) { it / 2 } + Words.come).togetherWith(slideOutVertically(Springs.spatial()) { -it / 2 } + Words.leave)
                    .using(SizeTransform(clip = false))
            },
            label = "headline",
        ) { Text(it, Vita.type.headline) }
        if (synced != null) Text(synced, Vita.type.small, Modifier.padding(top = 4.dp), color = Vita.colors.muted)
        if (note != null) Text(note, Vita.type.small, Modifier.padding(top = if (synced == null) 8.dp else 4.dp), color = Vita.colors.muted)
    }
}

@Composable
internal fun ProjectTrouble(project: String, message: String, onRetry: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val text = if (project.isEmpty()) message else "$project: $message"
    Column(Modifier.fillMaxWidth().touchRow { open = !open }.heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 12.dp)) {
        if (open) androidx.compose.foundation.text.selection.SelectionContainer { Text(text, Vita.type.small, color = Vita.colors.rose) } else Text(text, Vita.type.small, color = Vita.colors.rose, maxLines = 1)
        if (open) QuietAction(say(R.string.review_try_again), Modifier.padding(top = 4.dp).graphicsLayer { translationX = -12.dp.toPx() }, onClick = onRetry)
    }
}

/** Where a pull request stands, in one word: what somebody has to do about it, before what only is so. */
private fun standing(entry: PullEntry): Pair<String, Tone> = when {
    entry.state == "merged" -> say(R.string.review_merged) to Tone.Plain
    entry.state == "closed" -> say(R.string.review_closed) to Tone.Plain
    entry.isDraft -> say(R.string.review_draft) to Tone.Plain
    entry.viewerReviewRequested && entry.reviewDecision != "approved" -> say(R.string.review_your_review) to Tone.Wait
    entry.reviewDecision == "changes-requested" -> say(R.string.review_changes_requested) to Tone.Bad
    entry.checksState == "failing" -> say(R.string.review_checks_failing) to Tone.Bad
    entry.mergeability == "conflicting" -> say(R.string.review_conflicts) to Tone.Bad
    entry.checksState == "pending" -> say(R.string.review_checks_running) to Tone.Work
    entry.reviewDecision == "approved" -> say(R.string.review_approved) to Tone.Good
    entry.reviewDecision == "review-required" -> say(R.string.review_needs_review) to Tone.Plain
    else -> say(R.string.review_open) to Tone.Plain
}

private fun spoken(entry: PullEntry): String = buildList {
    add(say(R.string.review_spoken_number, entry.repository, entry.number))
    add(entry.title)
    if (entry.visibility == "private") add(say(R.string.review_spoken_private))
    entry.author?.let { add(say(R.string.review_spoken_by, it.login)) }
    add(standing(entry).first)
    if (entry.checksState == "passing") add(say(R.string.review_checks_passed))
    entry.stack?.let { add(say(R.string.review_spoken_layer, it.position, it.size)) }
    if (entry.labels.isNotEmpty()) add(say(R.string.review_spoken_labels, sayList(entry.labels.map { it.name })))
    if (entry.additions + entry.deletions > 0) add(say(R.string.review_spoken_lines, grouped(entry.additions), grouped(entry.deletions)))
}.joinToString(", ")

@Composable
internal fun PullRow(row: PlacedPull, connection: EnvironmentConnection?, model: PullListModel, modifier: Modifier) {
    val entry = row.entry
    val navigator = LocalNavigator.current
    val store = review()
    val spot = rememberSpot()
    val origin = rememberOrigin()
    val menu = rememberPullMenu(row, connection, model, origin)
    val online = connection.online()
    // What was saved may be over by now, so it calls for nothing.
    val (word, tone) = standing(entry).let { (word, tone) -> word to if (online) tone else Tone.Plain }
    val beside = LocalOpenRoute.current
    val mark = Vita.colors.lifted
    fun open() {
        store.pulls[ReviewStore.key(row.environmentId, entry.ref)] = entry
        navigator.open(Route.PullRequest(row.environmentId, entry.projectId, entry.repository, entry.number, entry.title, entry.host), spot.bounds)
    }
    Column(
        modifier.fillMaxWidth().spot(spot)
            .markOpen(mark) { (beside() as? Route.PullRequest)?.let { it.environmentId == row.environmentId && it.number == entry.number && it.repository == entry.repository } ?: false }
            .touchRow(enabled = !menu.busy, onLongPress = { menu.open() }, onClick = { open() }).menuOrigin(origin)
            .clearAndSetSemantics { contentDescription = listOfNotNull(spoken(entry), if (online) null else say(R.string.review_offline), menu.failed?.let { "${it.label}: ${it.failure}" }).joinToString(", "); onClick(say(R.string.review_open_action)) { open(); true }; onLongClick(say(R.string.review_more)) { menu.open(); true } }
            .graphicsLayer { alpha = if (menu.busy) 0.45f else 1f }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.title, Vita.type.row, Modifier.weight(1f).menuPart(origin, OriginPart.Title), maxLines = 2)
            Text(ago(entry.updatedAt), Vita.type.small, Modifier.padding(top = 2.dp).menuPart(origin, OriginPart.Aside), color = Vita.colors.faint)
        }
        NameAndValue(
            name = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${entry.repository.substringAfterLast('/')} #${entry.number}", Vita.type.small, color = Vita.colors.muted, maxLines = 1)
                    if (entry.additions + entry.deletions > 0) LineCounts(entry.additions, entry.deletions)
                }
            },
            value = { Text(word, Vita.type.small, color = Vita.colors.of(tone), maxLines = 1) },
        )
        menu.failed?.let { Text("${it.label}: ${it.failure}", Vita.type.small, color = Vita.colors.rose, maxLines = 2) }
    }
}

@Composable
internal fun PullSkeletons(count: Int = 6) {
    if (!lasting(true)) return
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().listCard(CardPlace(first = true, last = true)).padding(vertical = 4.dp)) {
        repeat(count) { index ->
            Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Skeleton(Modifier.fillMaxWidth(if (index % 2 == 0) 0.86f else 0.64f).height(16.dp))
                Skeleton(Modifier.width(150.dp).height(12.dp))
            }
        }
    }
}

@Composable
private fun PullsEmpty(none: Boolean, serving: List<EnvironmentConnection>, connected: List<Boolean>, controls: PullListControls, query: String, model: PullListModel, onReset: () -> Unit) {
    val navigator = LocalNavigator.current
    val filtered = controls != PullListControls() || query.isNotBlank()
    val (message, action) = when {
        none -> say(R.string.review_pulls_no_computer) to R.string.review_add_computer
        serving.isEmpty() -> say(R.string.review_pulls_old_server) to null
        connected.none { it } -> say(R.string.review_pulls_unreachable) to null
        model.errors.isNotEmpty() && !model.answered -> say(R.string.review_pulls_failed) to R.string.review_try_again
        model.signInNeeded.isNotEmpty() -> model.signInNeeded.first() to R.string.review_open_settings
        !filtered && model.unhosted -> return Empty(say(R.string.review_no_remote), say(R.string.review_no_remote_pulls))
        model.claim == ListClaim.Unsure && connected.any { it } -> say(R.string.review_list_unsure) to R.string.review_try_again
        filtered -> return Empty(say(R.string.review_nothing_matches), say(R.string.review_pulls_filtered), action = say(R.string.review_reset_filters), onAction = onReset)
        else -> return Empty(say(R.string.review_nothing_open), say(R.string.review_pulls_empty))
    }
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(message, Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        if (action != null) QuietAction(say(action), Modifier.padding(start = 12.dp, top = 8.dp)) {
            when (action) {
                R.string.review_add_computer -> navigator.open(Route.Pair())
                R.string.review_try_again -> model.refresh()
                R.string.review_open_settings -> navigator.open(Route.Settings("code-hosts", serving.firstOrNull()?.id))
            }
        }
    }
}

/** What a long press on a row offers. Changes read the pull request afresh before they are sent. */
internal class PullMenu(val busy: Boolean, /** The last change that did not happen. */ val failed: PendingAct?, private val onOpen: () -> Unit) {
    fun open() = onOpen()
}

@Composable
private fun rememberPullMenu(row: PlacedPull, connection: EnvironmentConnection?, model: PullListModel, origin: Origin): PullMenu {
    val menus = LocalMenus.current
    val colors = Vita.colors
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val store = review()
    val scope = LocalGraph.current.scope
    val entry = row.entry
    // Shared with its page, so that nothing is asked for in both at once, and kept when the row scrolls away.
    val running = remember(row.key) { store.running(ReviewStore.key(row.environmentId, entry.ref)) }
    val busy = running.isNotEmpty()
    val pending = remember(row.key) { store.pending(ReviewStore.key(row.environmentId, entry.ref)) }
    val failed = pending.lastOrNull { it.stage == PendingAct.Stage.Failed }
    val online = connection.online()
    val allowed = connection.may(Scope.SourceControlWrite)
    val mayWrite = allowed && online
    val forge = Forge.of(entry.provider)
    fun route() = Route.PullRequest(row.environmentId, entry.projectId, entry.repository, entry.number, entry.title, entry.host)
    fun perform(action: String) {
        val machine = connection ?: return
        if (running.isNotEmpty()) return
        running += action
        val act = pending.begin(PendingAct(if (action == "request-review") say(R.string.review_request_review) else actionLabel(action, forge), "${entry.repository.substringAfterLast('/')} #${entry.number}  ·  ${machine.saved.label}"))
        act.send()
        scope.launch {
            val problem = attempt {
                val detail = machine.ask("pullRequests.detail", entry.ref.json(), PullDetail.serializer())
                if (action == "request-review") {
                    if (detail.state != "open" || !detail.capabilities.reviewers.request || !detail.viewerPermissions.requestReviewers) error(say(R.string.review_no_review_requests))
                    navigator.sheet { close -> ReviewersSheet(machine, entry.ref, detail, close) { model.touch(row.environmentId) } }
                } else {
                    if (!canRun(detail, action)) error(say(R.string.review_changed_meanwhile))
                    machine.request("pullRequests.runAction", entry.ref.json("action" to JsonPrimitive(action)))
                    model.edit(row) { when (action) { "close" -> it.copy(state = "closed"); "reopen" -> it.copy(state = "open"); else -> it.copy(isDraft = action == "draft") } }
                }
            }
            running -= action
            if (problem == null) pending -= act else act.fail(problem)
            if (problem != null) navigator.toast(problem)
        }
    }
    fun ask(action: String) = sure(action, entry.number, forge).entry(danger = action == "close", icon = signOf(action)) { perform(action) }
    // Said here already, and not only on the page that could do no more either.
    val waits = when {
        !online -> sayNamed(R.string.review_action_waits, R.string.review_action_waits_unnamed, connection?.saved?.label)
        !allowed -> ReviewWords.current.blockReadOnly()
        else -> null
    }
    return PullMenu(busy, failed) {
        menus.open(
            Menu(
                MenuHead(
                    entry.title, buildAnnotatedString { append("${entry.repository.substringAfterLast('/')} #${entry.number}  "); append(changedLines(entry.additions, entry.deletions, colors)) }, aside = { Text(ago(entry.updatedAt), Vita.type.small, color = Vita.colors.faint) },
                ),
                addressStrip(entry.url, forge.label, context, navigator),
                listOf(
                    listOfNotNull(
                        if (mayWrite && entry.state == "open") Act(say(R.string.review_request_review), icon = Icons.RequestReview) { perform("request-review") } else null,
                        if (mayWrite && entry.state == "open") ask(if (entry.isDraft) "ready" else "draft") else null,
                        if (mayWrite && entry.state == "closed") ask("reopen") else null,
                        if (waits == null) null else when (entry.state) {
                            "open" -> Act(say(R.string.review_request_review), icon = Icons.RequestReview, enabled = false, note = waits) {}
                            "closed" -> Act(actionLabel("reopen", forge), icon = signOf("reopen"), enabled = false, note = waits) {}
                            else -> null
                        },
                    ),
                    if (mayWrite && entry.state == "open") listOf(ask("close")) else emptyList(),
                    listOfNotNull(failed?.let { act -> Act(say(R.string.review_dismiss), act.label, Icons.Close) { pending -= act } }),
                ),
            ),
            origin,
        )
    }
}

internal val pullStates get() = listOf("open" to say(R.string.review_open), "closed" to say(R.string.review_closed), "merged" to say(R.string.review_merged), "all" to say(R.string.review_all_states))
internal val involvements get() = listOf("all" to say(R.string.review_seg_all), "reviewing" to say(R.string.review_seg_to_review), "authored" to say(R.string.review_seg_yours))
