package dev.mako.vita.code.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.BackToTop
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.CardSurface
import dev.mako.vita.code.ui.FollowsHero
import dev.mako.vita.code.ui.HomeWish
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalHomeSlots
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.NumberThreads
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.cardPlaces
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.opening.HoldsOpening
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.rememberVisibleListState
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.signEntry
import dev.mako.vita.code.ui.tour.LocalTour
import dev.mako.vita.code.ui.tour.TourReaches
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.SettledFirstCount
import dev.mako.vita.protocol.SettledPageCount
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.rememberSearch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** What the agents need from the user and what they do now, and below it every other thread there is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomePane(padding: PaddingValues) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val frame = LocalHomeFrame.current
    val front = LocalTabShown.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val store = remember(graph) { HomeStore.of(graph) }
    val ui = remember { HomeUi() }
    val stored by graph.prefs.state(DevicePrefs.threadRowLayout)
    val layout = remember(stored) { ThreadRowLayout.resolve(stored) }
    val menus = LocalMenus.current
    val colors by rememberUpdatedState(Vita.colors)
    val parts = remember(store, layout, navigator, view, menus) {
        val actions = HomeActions(store, ui, navigator, frame, view, scope)
        HomeParts(store, ui, actions, MenuMaker(actions, navigator, menus, { colors }), navigator, layout)
    }
    // Rows are put together away from here, so a new language has to reach them.
    val locales = LocalConfiguration.current.locales
    LaunchedEffect(store, locales) { store.locales.value = locales }
    // A page made anew begins with the list, whatever an earlier one was asked for.
    LaunchedEffect(store) { store.query.value = "" }
    val list = rememberVisibleListState()
    val found = rememberVisibleListState()
    LaunchedEffect(store, frame) { snapshotFlow { frame.covered }.collect { store.covered.value = it } }
    LaunchedEffect(store, frame) { snapshotFlow { frame.openThread to frame.returnTo }.collect { (beside, returning) -> store.follow(beside, returning) } }
    LaunchedEffect(list, found) { snapshotFlow { list.isScrollInProgress || found.isScrollInProgress }.collect { if (it) ui.openSwipe = null } }

    val calm = rememberCalm(list, over = Tools)
    val typing by rememberUpdatedState(WindowInsets.isImeVisible)
    val held = { calm.near || calm.touched || list.isScrollInProgress || typing || menus.isOpen || ui.openSwipe != null || ui.selected != null }
    val flights = remember { Flights() }
    val page = pacedPage(store.state.collectAsStateWithLifecycle(), list, flights, awake = front && !frame.covered, held)
    val state = page.state
    HoldsOpening(front && !(state.stands && store.warm))
    SideEffect { store.shownAtWork = page.rows.mapNotNull { row -> row.key.takeIf { row.section == BoardSection.Now } } }
    LaunchedEffect(state.newIn, front) { if (front) frame.newThread = state.newIn?.let { (environmentId, projectId) -> Route.NewThread(environmentId, projectId) } ?: Route.NewThread() }
    LaunchedEffect(state.machine, state.project) { store.settledLimit.value = SettledFirstCount }
    // Select visible uses just the rows. A heading can explicitly add its hidden threads.
    val keys = if (ui.searching) store.search.collectAsStateWithLifecycle().value.items.let { items -> remember(items) { items.mapNotNull { item -> (item as? HomeItem.Row)?.row?.takeIf { !it.launching }?.key } } } else page.keys
    // Threads that left the page leave the selection with it.
    val eligible = if (ui.selected == null || ui.searching) null else page.selectable
    LaunchedEffect(keys, eligible) { ui.selected?.let { now -> ui.selected = now.intersect(eligible ?: keys.toSet()) } }
    OnScreenKey(ScreenKey.Search, enabled = front) { ui.search() }
    OnScreenKey(ScreenKey.Find, enabled = front && !frame.covered) { ui.search() }
    NumberThreads(front) {
        val rows = if (ui.searching && store.query.value.isNotBlank()) store.search.value.items.mapNotNull { (it as? HomeItem.Row)?.row } else page.threads
        rows.map { Route.Thread(it.environmentId, it.threadId, it.title, it.messageId) }
    }
    SideEffect {
        if (front) frame.busy = ui.selected != null || ui.searching
        ui.awake = front && !frame.covered
    }
    // Scrolled away, or beneath something else, the warning is not here, and the bar has to say it.
    val strained by rememberUpdatedState(state.pressure.isNotEmpty())
    val glimpse = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(frame, list, front, glimpse) {
        snapshotFlow {
            front && strained && !ui.searching && !frame.covered && list.layoutInfo.let { laid ->
                laid.visibleItemsInfo.any { it.key == "notice" && it.offset + it.size >= glimpse && it.offset + glimpse <= laid.viewportEndOffset }
            }
        }.collect { frame.warns = it }
    }
    DisposableEffect(frame) { onDispose { frame.busy = false; frame.warns = false } }
    BackToTop(frame, front, list)
    BackHandler(front && ui.openSwipe != null && !frame.under) { ui.openSwipe = null }
    BackHandler(front && ui.selected != null && !frame.under) { ui.selected = null }
    val latest = rememberUpdatedState(page)
    val returning = frame.returnTo
    LaunchedEffect(returning, front, frame.covered, ui.searching) {
        if (returning == null || !front || frame.covered || ui.searching) return@LaunchedEffect
        val at = snapshotFlow { latest.value.takeIf { it.state.openThread == returning }?.placeOf(returning) }.first { it != null } ?: return@LaunchedEffect
        val shown = list.layoutInfo.visibleItemsInfo.find { it.key == returning }
        if (shown == null || shown.offset < ui.toolsHeight || shown.offset + shown.size > list.layoutInfo.viewportEndOffset) {
            // Opening a link can also replace the board in this composition. Forcing a measure
            // from this effect re-enters a row before Compose applies it. Anchor the next layout.
            list.requestScrollToItem(at, if (at > (latest.value.placeOf(Tools) ?: at)) -ui.toolsHeight else 0)
        }
    }
    LaunchedEffect(frame.wish, front) {
        val wish = frame.wish?.takeIf { front } ?: return@LaunchedEffect
        // Below another page nothing moves here yet.
        snapshotFlow { frame.covered }.first { !it }
        frame.returnTo = null
        grant(wish, store, ui, list) { latest.value }
        frame.wish = null
    }

    Box(
        Modifier.fillMaxSize().tourAccess(TourSpot.Thread, TourSpot.Answer).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            shortcut(event.key, event.isCtrlPressed, parts, page)
        }.focusable(),
        contentAlignment = Alignment.TopCenter,
    ) {
        // An action covered by the selection bar must not be a keyboard or TalkBack stop.
        val bar = if (ui.selected != null) with(LocalDensity.current) { ui.barHeight.toDp() } else 0.dp
        AnimatedContent(
            ui.searching, Modifier.padding(bottom = bar),
            transitionSpec = { fadeIn(Springs.settle()).togetherWith(fadeOut(Springs.quick())) },
            contentAlignment = Alignment.TopCenter, label = "search",
        ) { searching ->
            if (searching) {
                // The field goes from its place on the list to the top, and back there.
                val away = transition.animateFloat({ Springs.spatial() }, label = "field") { if (it == EnterExitState.Visible) 0f else 1f }
                SearchPage(parts, found, padding) { away.value }
            } else {
                HomeList(parts, page, flights, list, padding, calm)
            }
        }
        AnimatedVisibility(
            ui.selected != null, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(Springs.spatial()) { it }, exit = slideOutVertically(Springs.settle()) { it },
        ) { SelectionBar(parts, keys) }
    }
}

private fun shortcut(key: Key, ctrl: Boolean, parts: HomeParts, page: HomePage): Boolean {
    val ui = parts.ui
    if (key == Key.Escape) {
        if (ui.selected != null) ui.selected = null else if (ui.searching) ui.leaveSearch(parts.store) else return false
        return true
    }
    if (!ctrl) return false
    val number = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).indexOf(key)
    when {
        key == Key.K || key == Key.F -> ui.search()
        key == Key.N -> parts.navigator.open(page.state.newIn?.let { Route.NewThread(it.first, it.second) } ?: Route.NewThread())
        number >= 0 -> page.threads.getOrNull(number)?.let { parts.actions.open(it, null, 0f) } ?: return false
        else -> return false
    }
    return true
}

/** Does what a link or another page asked for. */
private suspend fun grant(wish: HomeWish, store: HomeStore, ui: HomeUi, list: LazyListState, page: () -> HomePage) {
    ui.selected = null
    ui.openSwipe = null
    if (wish !is HomeWish.Search) ui.leaveSearch(store)
    when (wish) {
        is HomeWish.Search -> {
            store.query.value = wish.words
            ui.search()
        }
        is HomeWish.Only -> withTimeoutOrNull(4_000) {
            // Projects have their names here only once their computer has told them.
            val project = wish.projectId?.let { id -> snapshotFlow { page().state.projects }.first { it.isNotEmpty() }; store.snapshot.scopes.find { scope -> scope.members.any { it.project.id == id && (wish.environmentId == null || it.environmentId == wish.environmentId) } }?.key }
            store.filter { HomeFilter(wish.environmentId.takeIf { project == null }, project) }
        }
        HomeWish.Threads -> withTimeoutOrNull(4_000) {
            snapshotFlow { page().placeOf(Tools) }.first { it != null }?.let { list.requestScrollToItem(it) }
        }
        HomeWish.Settled -> withTimeoutOrNull(4_000) {
            store.sections { it.copy(shelves = it.shelves + ThreadSection.Settled) }
            val shelf = snapshotFlow { page().items.find { it is HomeItem.Shelf && it.section == ThreadSection.Settled && it.open } }.first { it != null }
            // Below the field, which stays at the upper edge.
            shelf?.let { page().placeOf(it.key) }?.let { list.requestScrollToItem(it, -ui.toolsHeight) }
        }
    }
}

/** One stable section even when the last agent at work asks a question. */
internal fun sectionName(section: BoardSection, rows: List<BoardRow>): Int = when {
    section == BoardSection.Finished -> R.string.home_board_finished
    rows.all { it.entry.asks } -> R.string.home_board_waiting
    else -> R.string.home_board_working
}

/** The key of the row with the search, which stays at the upper edge once the list is past it. */
internal const val Tools = "tools"

@Composable
internal fun HomeList(parts: HomeParts, page: HomePage, flights: Flights, list: LazyListState, padding: PaddingValues, calm: Calm = rememberCalm(list, over = Tools)) {
    val prefs = parts.store.graph.prefs
    val ui = parts.ui
    val state = page.state
    val fold = rememberFold(page, list)
    val items = fold.items
    val frame = parts.actions.frame
    val showAll = {
        frame.returnTo = null
        parts.store.filter { HomeFilter() }
    }
    fun toggle(item: HomeItem) {
        ui.openSwipe = null
        if (ui.selected != null) page.members[item.key]?.takeIf { it.isNotEmpty() }?.let {
            ui.chooseGroup(it)
            return
        }
        frame.returnTo = null
        parts.store.sections { it.toggle(item) }
    }
    // One question stands open at a time. It stays when others come or are answered, and gives way to the one that is touched.
    var opened by remember { mutableStateOf<String?>(null) }
    val flying = flights.from.toMap()
    val asks = remember(items, page.cards) {
        // The pacer holds the open questions still under a hand even when an answer has already arrived.
        val pinned = items.takeWhile { it.isPinned }.filter { page.cards[it.key]?.entry?.asks == true }
        val waiting = items.filterIsInstance<HomeItem.Board>().filter { it.row.asks }
        (pinned + waiting).map { it.key }
    }
    val question = opened?.takeIf { it in asks } ?: asks.firstOrNull()
    SideEffect { opened = question }
    ForgottenFlights(flights)
    val tinted by prefs.state(DevicePrefs.groupTint)
    val tints = remember(items, tinted) { if (tinted) groupTints(items) else emptyMap() }
    val keys = remember(items) { items.map { it.key } }
    // Cards in flight stand alone. The others close ranks as if those had already gone.
    val all = remember(items, flying) {
        val places = cardPlaces(items) { it.inCard }.toMutableList()
        if (flying.isNotEmpty()) for (section in BoardSection.entries) {
            val own = items.indices.filter { (items[it] as? HomeItem.Board)?.row?.section == section }
            val landed = own.filter { items[it].key !in flying }
            for (at in own) places[at] = if (items[at].key in flying) CardPlace(true, true) else CardPlace(at == landed.first(), at == landed.last())
        }
        places
    }
    // The light belongs to the first card below the wave, whatever the section. A row in flight
    // draws its own background until it lands. Use the same membership for drawing and fading.
    val reflected = remember(keys, all, flying) {
        buildSet {
            for ((index, key) in keys.withIndex()) {
                val place = all[index] ?: continue
                if (key in flying) continue
                add(key)
                if (place.last) break
            }
        }
    }
    val cards = rememberListCards(keys, all, CardRound, animated = !fold.moving)
    val selecting = ui.selected != null
    val bare = bare()
    val place = remember { Place() }
    SideEffect {
        calm.touch = { key ->
            val item = page.entries.find { it.key == key }
            val row = if (item is HomeItem.Board) page.cards[key]?.row else (item as? HomeItem.Row)?.row
            val unsent = (item as? HomeItem.Unsent)?.row
            when {
                row != null -> if (ui.selected == null) ({ parts.actions.open(row, null, 0f) }) else ({ if (!row.launching) ui.toggle(key) })
                item?.expanded != null -> ({ toggle(item) })
                unsent != null -> ({ parts.actions.openUnsent(unsent, null, 0f) })
                else -> null
            }
        }
        calm.covers = { key, y -> flights.covers(key, y + (place.at?.takeIf { it.isAttached }?.positionInRoot()?.y ?: 0f)) }
    }
    val toolsAt by rememberUpdatedState(keys.indexOf(Tools).takeIf { it >= 0 }?.plus(page.begins) ?: Int.MAX_VALUE)
    val upper = remember(list) { UpperEdge(list) { toolsAt } }
    FollowsHero(list, edge = upper::room)
    WaitForNotice(ui, state.notice, state.kept, told = state.trouble != null)
    // The tour shows just the first ordinary card, then the one that needs an answer.
    val dimmed = Modifier.tourAccess()
    val spotlight = if (LocalTour.current?.spot == TourSpot.Thread) items.firstOrNull { it is HomeItem.Board && !it.row.asks }?.key else null
    TourReaches(TourSpot.Thread, list) { items.indexOfFirst { it is HomeItem.Board && !it.row.asks }.let { if (it < 0) it else it + page.begins } }
    TourReaches(TourSpot.Answer, list) { items.indexOfFirst { it is HomeItem.Board && it.row.asks }.let { if (it < 0) it else it + page.begins } }
    // What comes in fades where nothing solid uncovers it, except on the first look.
    val last = remember { arrayOfNulls<Set<String>>(1) }
    val fades = remember(keys, all, reflected) { fading(last[0], keys, all, reflected) }
    SideEffect { if (items.isNotEmpty()) last[0] = keys.toHashSet() }
    val density = LocalDensity.current
    // Asked for while the list measures. So the last action is clear of the bar in the same pass in which that gets its height.
    val room = remember(padding, density, selecting, ui) { ListRoom(padding) { if (selecting) with(density) { ui.barHeight.toDp() } else 0.dp } }
    Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().placed(place).calm(calm).edgeFade(Vita.colors.ground, bottom = 32.dp).cardGround(cards), state = list,
            contentPadding = room,
        ) {
            item(key = "head", contentType = "head") { Head(state, parts.ui) }
            item(key = "notice", contentType = "notice") {
                Column(dimmed.settling(this)) {
                    Notice(ui.notice) { parts.navigator.open(it.environmentId?.let { id -> Route.Environment(id) } ?: Route.Settings("environments")) }
                    PressureRows(state.pressure, parts)
                }
            }
            item(key = "note", contentType = "note") { LocalHomeSlots.current.note(dimmed.settling(this)) }
            if (page.separateFilter) item(key = "narrowed", contentType = "narrowed") { Narrowed(state, dimmed.settling(this), showAll) }
            fun rows(from: Int, end: Int) = itemsIndexed(items.subList(from, end), key = { _, item -> item.key }, contentType = { _, item -> item::class }) { index, item ->
                val at = all[from + index]
                val reflects = item.key in reflected
                val body = fold.body(item.key)
                val card = if (item.isPinned || item is HomeItem.Board) page.cards[item.key] else null
                val access = if (card == null || spotlight != null && item.key != spotlight) dimmed else Modifier
                val modifier = access.then(fold.modifier(this, item.key in fades))
                if (card != null && at != null) {
                    val row = (item as? HomeItem.Board)?.row ?: BoardRow(card.entry, card.entry.section)
                    val folded = row.asks && item.key != question
                    BoardCard(card, row, at, parts, flights, cards, modifier, folded, reflects, body) { opened = item.key }
                } else {
                    val choice = if (selecting) page.members[item.key]?.let { GroupChoice.of(it, ui.selected.orEmpty()) } else null
                    if (item is HomeItem.Label && item.sharesFilter) {
                        Narrowed(state, modifier.then(body), showAll, item, choice) { toggle(item) }
                    } else {
                        val tiled = item is HomeItem.Row && item.row.tiled(parts.layout, selecting, bare)
                        Item(item, fold.place(item.key, at), cards, parts, modifier, tints[item.key], tiled, state, body, choice, reflects) { toggle(item) }
                    }
                }
            }
            val tools = keys.indexOf(Tools)
            if (tools < 0) rows(0, items.size) else {
                rows(0, tools)
                stickyHeader(key = Tools, contentType = Tools) {
                    ListTools(page, parts, upper, dimmed.then(fold.modifier(this, false)))
                }
                rows(tools + 1, items.size)
            }
        }
        // Until there is something to see nothing fades in.
        if (items.isNotEmpty()) CardSurface(cards, list, reflected.firstOrNull(), shine = reflected.isNotEmpty())
    }
}

/** One thing of the list below the search. */
@Composable
private fun Item(
    item: HomeItem, at: CardPlace?, cards: ListCards, parts: HomeParts, settling: Modifier, tint: String?, tiled: Boolean,
    state: HomeState, body: Modifier, choice: GroupChoice?, reflects: Boolean, toggle: () -> Unit,
) {
    val card = settling.onCard(cards, item.key, at, item !is HomeItem.Row || tiled, clear = reflects).then(body).groupTint(tint)
    when (item) {
        is HomeItem.Label -> SectionHead(item.text, item.count, item.open, settling.then(body), choice, toggle)
        HomeItem.Room -> Spacer(settling.height(16.dp))
        HomeItem.Gap -> Spacer(settling.height(6.dp))
        HomeItem.Next -> NextCard(state, parts, settling.then(body))
        HomeItem.Empty -> state.empty?.let { empty ->
            if (empty.loading) LoadingRows() else Begin(empty, settling) {
                when (empty.action) {
                    EmptyHome.Action.Project -> parts.navigator.open(Route.AddProject())
                    EmptyHome.Action.Thread -> parts.navigator.open((state.newIn ?: empty.place?.let { it.environmentId to it.projectId })?.let { Route.NewThread(it.first, it.second) } ?: Route.NewThread())
                    EmptyHome.Action.Reconnect -> parts.actions.reconnect(empty.environmentId)
                    EmptyHome.Action.Computers -> parts.navigator.open(empty.environmentId?.let { Route.Environment(it) } ?: Route.Settings("environments"))
                    EmptyHome.Action.Computer, null -> parts.navigator.open(Route.Pair())
                }
            }
        }
        HomeItem.Search, is HomeItem.Board -> Unit
        is HomeItem.Unsent -> UnsentItem(item.row, parts, card, at)
        is HomeItem.Row -> ThreadItem(item.row, parts, card, at)
        is HomeItem.Shelf -> SectionHead(stringResource(item.section.words), item.news, item.open, settling.then(body), choice, toggle)
        is HomeItem.Heading -> GroupHead(
            item.row, card, at, choice = choice, onToggle = toggle,
            onMenu = { from -> parts.menus.open(item.row, from) },
        )
        is HomeItem.Folder -> FolderHead(
            item.row, card, at, choice = choice,
            onHold = item.row.newIn?.let { (environmentId, projectId) -> { signEntry(parts.store.graph, parts.navigator, environmentId, projectId)?.run?.invoke() } },
            onToggle = toggle,
            onNew = { item.row.newIn?.let { (environmentId, projectId) -> parts.navigator.open(Route.NewThread(environmentId, projectId)) } },
        )
        is HomeItem.FolderMore -> MoreLine(if (item.hidden > 0) pluralStringResource(R.plurals.home_show_more, item.hidden, item.hidden) else stringResource(R.string.home_show_less), card, at = at) {
            parts.store.fullFolders.update { if (item.hidden > 0) it + item.folder else it - item.folder }
        }
        is HomeItem.MoreSettled -> MoreLine(
            when (item.state) {
                HomeItem.MoreSettled.State.Loading -> stringResource(R.string.home_loading)
                HomeItem.MoreSettled.State.Failed -> stringResource(R.string.home_older_failed)
                HomeItem.MoreSettled.State.Ready -> minOf(item.hidden, SettledPageCount).let { pluralStringResource(R.plurals.home_show_more, it, it) }
            },
            card, enabled = item.state != HomeItem.MoreSettled.State.Loading, at = at,
        ) {
            if (item.state == HomeItem.MoreSettled.State.Failed) parts.store.older.retry() else parts.store.settledLimit.update { it + SettledPageCount }
        }
    }
}

/** The room around the list: what the frame [around] it takes, without what the bar for chosen threads has [taken] from the page already. */
internal class ListRoom(private val around: PaddingValues, private val taken: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = around.calculateLeftPadding(layoutDirection)
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = around.calculateRightPadding(layoutDirection)
    override fun calculateTopPadding() = around.calculateTopPadding()
    override fun calculateBottomPadding() = (around.calculateBottomPadding() - taken()).coerceAtLeast(0.dp) + 16.dp
}

/** The words go with the search. As long as there are any, the list takes itself for one and reads no older threads. */
internal fun HomeUi.leaveSearch(store: HomeStore) {
    store.remember(store.query.value)
    store.query.value = ""
    searching = false
}

/** Keeps a search that led somewhere, or was sent off, for next time. */
internal fun HomeStore.remember(query: String) {
    graph.prefs[HomePrefs.searches] = rememberSearch(graph.prefs[HomePrefs.searches], query)
}
