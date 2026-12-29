package dev.mako.vita.code.thread

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.composer.ChatDock
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.ReadLine
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadReadError
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.firstMessageId
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.data.steps
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalBesideList
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.ThreadBrowserFloat
import dev.mako.vita.code.ui.chats.LocalChatsBeside
import dev.mako.vita.code.ui.chats.key
import dev.mako.vita.code.ui.dock.LocalLift
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.motion.Follow
import dev.mako.vita.code.ui.motion.LocalAside
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.opening.HoldsOpening
import dev.mako.vita.code.ui.opening.pageWorkOwner
import dev.mako.vita.code.ui.rememberVisibleListState
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.rememberBubblePaint
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One conversation: what was said and done, and the place to say the next thing. */
@Composable
fun ThreadScreen(screen: Route.Thread) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val connection = connections?.find { it.id == screen.environmentId }
    if (connection == null) {
        if (connections != null) Unavailable(say(R.string.thread_this_computer_isnt_added), say(R.string.thread_add_it_on_this_phone_to), say(R.string.thread_add_computer)) { navigator.open(Route.Pair()) }
        return
    }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val context = LocalContext.current
    val host = remember(connection, screen.threadId) { ThreadHost(ThreadSession(connection, screen.threadId, ThreadCache.of(context)), graph, navigator, scope, view) }
    Conversation(host, screen)
}

@Composable
internal fun Conversation(host: ThreadHost, screen: Route.Thread) {
    val graph = host.graph
    val navigator = host.navigator
    val colors = Vita.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = remember(host) { FeedGuard.of(host.environmentId, host.threadId) }
    val chats = LocalChatsBeside.current
    // Somebody comes back to a chat they had gone on from, and to where they had read.
    val left = remember(host) { chats?.take(screen.key) }
    // What a link or a search leads to counts more, but only the first time.
    val item = remember(host) { screen.itemId.takeIf { left == null } }
    val returns = remember(host) {
        val kept = graph.places.of(host.environmentId, host.threadId).takeIf { item == null }
        val line = (guard.resume ?: left)?.line
        ReturnPlace(host, if (line == null) kept else (kept ?: ReadPlace()).copy(lines = listOf(ReadLine(line.first, line.second))), answers = item == null, atAsked = graph.prefs[DevicePrefs.openAtLastMessage])
    }
    val model = remember(host) { FeedModel(host, returns) }
    val links = remember(host) { ThreadLinks(host, model) }
    val find = remember(host) { FindState(host, model) }
    val list = rememberVisibleListState()
    val lift = LocalLift.current
    val scroll = remember(host) { FeedScroll(list) { lift.flying }.also { page -> if (item == null) page.opensAt { returns.at(model.view.value) } } }
    val requests = remember(host) { RequestMap(host, model, scroll) }
    DisposableEffect(requests) {
        host.requestMap = requests
        onDispose { host.requestMap = null }
    }
    remember(model, list) { model.inSight = { list.layoutInfo.visibleItemsInfo.map { it.key } } }
    // Nothing is read aloud out of a folded turn, and none folds while it is read.
    LaunchedEffect(model) { snapshotFlow { graph.aloud.messageId }.filterNotNull().collect { if (graph.aloud.isFrom(host)) model.hold(it) } }
    // Prepare the requested rows while the launch wave finishes. Only the list
    // follows every word. The rest of the window keeps its normal launch delay.
    val owner = pageWorkOwner()
    val view = model.view.collectAsStateWithLifecycle(lifecycleOwner = owner)
    val here by remember(host) { derivedStateOf { view.value.lines.isNotEmpty() } }
    // Nobody is shown the end first, to be taken from there to where they had read.
    val seeks by remember(host) { derivedStateOf { scroll.opens && returns.awaits(view.value) } }
    val ready by remember(host) { derivedStateOf { here && !seeks } }
    LaunchedEffect(host) { host.seek(returns, model) { ready } }
    LaunchedEffect(host) { snapshotFlow { scroll.opens }.first { !it }; returns.settle(view.value) }
    val readError by host.session.error.collectAsStateWithLifecycle()
    HoldsOpening(!ready && readError == null)
    val loaded by remember(host) { derivedStateOf { view.value.loaded } }
    val now = remember(host) { NowState() }
    val words = rememberLinkWords(host, loaded, here)
    val phase by host.session.phase.collectAsStateWithLifecycle()
    val link by host.connection.link.collectAsStateWithLifecycle()
    val shell by host.parts.shell.collectAsStateWithLifecycle()
    // What is archived is in no list. Before the list is there this would be older than it.
    val unlisted by remember(host) {
        val missing = host.connection.shell.map { it.live && host.threadId !in it.threads }.distinctUntilChanged()
        combine(host.parts.metadata, missing) { thread, absent -> if (absent) host.unlisted(thread) else null }
            .distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val unsent by remember(host) { graph.outbox.unseen(host.environmentId, host.threadId) }.collectAsStateWithLifecycle(emptyList())
    var lit by remember(host) { mutableStateOf<String?>(null) }

    // A thread that is still being created is not there yet, so it is asked for again once it is listed.
    val starting = unsent.any { it.message?.place != null }
    LaunchedEffect(host, shell != null || !starting) { host.session.run() }
    // What its first message asked for says where it belongs until its computer lists it.
    val first = remember(host) { arrayOf<OutgoingMessage?>(null) }
    unsent.firstNotNullOfOrNull { entry -> entry.message?.takeIf { it.place != null } }?.let { first[0] = it }
    // One that was refused, or taken back, never began. Its message went back to a draft.
    val began = remember(host) { booleanArrayOf(false) }
    if (starting) began[0] = true
    val refused = if (starting || shell != null || !began[0] && phase != ThreadPhase.Missing) null else remember(host) { graph.drafts.open(Drafts.task(firstMessageId(host.threadId))) }.takeIf { !it.blank }
    val hand = LocalView.current
    LaunchedEffect(refused != null) {
        if (refused == null) return@LaunchedEffect
        // Whoever has taken it back wants to go on writing it.
        if (refused.notes.any { it.failure }) Haptics.reject(hand) else PageTrail.because("its message was taken back") { navigator.replace(Route.NewThread(host.environmentId, draftId = refused.key)) }
    }
    val covered = LocalCovered.current
    // The session goes on beneath another page. Its lines are for eyes only.
    LaunchedEffect(host, colors, owner, covered) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { model.run(context, colors, covered) } }
    LaunchedEffect(host, links) { host.connection.config.map { it.providers() }.distinctUntilChanged().collect { links.learn(it) } }

    suspend fun show(key: String, share: Float = 0f) {
        requests.stop()
        if (model.view.value.indexOf(key) != null) scroll.show(key, share)
    }
    fun jump(entryId: String) = scope.launch {
        requests.stop()
        val key = model.reveal(entryId)
        if (key == null) {
            navigator.toast(say(R.string.thread_that_message_isnt_in_this_thread))
        } else {
            show(key)
            lit = model.view.value.ownerOf(key)
            delay(1_600)
            lit = null
        }
    }
    fun jumpTo(line: String) = scope.launch {
        val owner = view.value.ownerOf(line) ?: return@launch
        show(line)
        lit = owner
        delay(1_600)
        lit = null
    }
    links.jump = { jump(it) }
    OpenChat.Known(host) { scroll.letGo(); jump(it) }
    LaunchedEffect(host, screen.itemId) { if (left == null) screen.itemId?.let { scroll.letGo(); jump(it) } }

    // Where a thread opens that nobody comes back to: at its end, or at the last thing the user said.
    val again = remember(host) { left != null || guard.resume != null || returns.reads != null }
    LaunchedEffect(host, ready) {
        if (ready) guard.resumed()
        val key = view.value.lastSentKey
        if (ready && key != null && screen.itemId == null && !again && graph.prefs[DevicePrefs.openAtLastMessage]) scroll.rest(key, animate = false)
    }
    // What was just sent moves to the top, and the answer grows below it.
    val newest = unsent.lastOrNull { entry -> entry.message?.let { !waitsItsTurn(it, link == Link.Online) } == true }?.message?.messageId
    var sent by remember(host) { mutableStateOf(newest) }
    LaunchedEffect(newest) {
        if (newest == null || newest == sent) return@LaunchedEffect
        sent = newest
        requests.forget()
        scroll.rest(newest, animate = true)
    }

    host.menus = LocalMenus.current
    TellNow(host, now, view, scroll, words.trouble) { host.openNow() }
    now.showLast = { requests.forget(); scroll.toEnd() }
    // Whoever is at the end again has gone on, and Back leaves the chat.
    LaunchedEffect(requests) { snapshotFlow { scroll.following }.collect { if (it) requests.arrived() } }
    TellMissed(host, now)
    Visits(host) { ready && loaded && scroll.beyond <= 0 }
    DisposableEffect(host, chats, owner) {
        fun keep() {
            // Whoever leaves before it has opened has read nothing.
            if (ready && !(scroll.opens && returns.reads != null)) graph.places.keep(host.environmentId, host.threadId, placeOf(view.value, scroll, model.openInSight()))
        }
        // Android can end the app any time after this, and tells nobody.
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) keep() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            keep()
            chats?.keep(screen.key, scroll.place())
        }
    }
    Deleted(host, phase, shell, screen, starting, unsent)
    BackHandler(requests.canReturn && LocalOnTop.current && !find.open) { requests.restore() }
    BackHandler(find.open) { find.stop() }
    OnScreenKey(ScreenKey.Find, enabled = LocalOnTop.current) { find.start() }
    // The list it was chosen from is there, so there is nothing to go back to.
    val beside = LocalBesideList.current(screen)
    val aside = LocalAside.current
    val asked by rememberAsked(view, scroll)
    // The lists know of a question of a subagent, too. A chat that is in none of them speaks for itself.
    val listed by remember(host) { graph.liveChats.map { all -> all.find { it.key == screen.key }?.status }.distinctUntilChanged() }.collectAsStateWithLifecycle(null)
    val status = listed ?: (shell ?: unlisted)?.status(link == Link.Online, link == Link.Connecting)

    val bubbles by graph.prefs.state(DevicePrefs.chatBubbles)
    val bubblePaint = rememberBubblePaint(graph.prefs)
    val close by graph.prefs.state(DevicePrefs.closeReplies)
    val large by graph.prefs.state(DevicePrefs.largeReplies)
    val compact by graph.prefs.state(DevicePrefs.compactAgents)
    CompositionLocalProvider(LocalThread provides host, LocalMarkdown provides links, LocalThreadLinks provides links,
        LocalChatBubbles provides bubbles, LocalCompactAgents provides compact,
        LocalReplyStyle provides ReplyStyle(bubblePaint, close, large)) {
        Box(Modifier.fillMaxSize().background(colors.ground)) {
            val wave = chats?.wave ?: remember(host) { WaveBody() }
            if (LocalOnTop.current) wave.Follow(remember(host) { host.connection.shell.steps(host.threadId) })
            WorkWave(doingOf(status, shell), wave)
            // A scrolling row can draw beyond its measured bounds while predictive Back
            // scales the page. The wave owns the inset, including during cancellation.
            Column(Modifier.fillMaxSize().statusBarsPadding().clipToBounds(), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedContent(find.open, Modifier.besideHead(aside), transitionSpec = { fadeIn(Springs.settle()) togetherWith fadeOut(Springs.quick()) }, label = "header") { finding ->
                    if (finding) FindBar(find, view.value) { show(it, find.share) }
                    else ThreadHeader(host, screen, shell ?: unlisted, first[0], status, (shell ?: unlisted)?.title ?: screen.title, shell == null && !starting, words.quiet, asked, { scroll.letGo(); jumpTo(it.line) }, view, now, if (requests.canReturn) ({ requests.restore() }) else (navigator::back).takeIf { !beside }) { find.start() }
                }
                OverDock(
                    Modifier.weight(1f).fillMaxWidth().tourAccess().besideWords(aside),
                    feed = {
                        Box(Modifier.fillMaxSize()) {
                            if (ready && refused == null) {
                                FeedList(host, model, links, view, scroll, find, lit, under = UnderDock)
                                if (!find.open && lift.flying == null) RequestHandle(requests, UnderDock)
                                FollowReadAloud(host, scroll, view)
                            } else if (seeks && refused == null && readError == null) {
                                Waiting()
                            } else {
                                Box(Modifier.verticalScroll(rememberScrollState()).padding(bottom = UnderDock)) {
                                    Nothing(host, link, phase, readError, starting, refused, loaded = loaded)
                                }
                            }
                            ThreadBrowserFloat(host.connection, host.threadId, Modifier.align(Alignment.TopEnd).padding(12.dp))
                        }
                    },
                ) {
                    val gone = shell?.handoff?.state == "departing" || shell?.handoff?.state == "departed" || (phase == ThreadPhase.Missing && !starting) || refused != null
                    val above = @Composable {
                        ReadAloudBar(host)
                        ThreadNotices(host)
                    }
                    // OverCardHost uses its own position when there's no shared bar. Keep all
                    // three origins on the upper edge of the composer, including in read-only chats.
                    Column {
                        NowCard(host, view, now)
                        StepsCard(host, view)
                        if (gone || shell?.isProviderSubagent == true) {
                            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                                above()
                                if (!gone) ProviderSubagentBar(host)
                            }
                        } else {
                            AgentsCard(host, now.agentsOrigin)
                            ChatDock(host.environmentId, host.threadId, host.paced, now, onNow = { host.openNow(it) }, above = above)
                        }
                    }
                }
            }
            ThreadAnnouncements(host)
            ReportTheme(host)
        }
    }
}

/** So long somebody waits for the place they had read to, before the end of the chat is shown. */
private const val SeekMs = 6_000L

/** Brings the part of a long conversation in which somebody had read, where this phone no longer has it. Over once it is [there]. */
private suspend fun ThreadHost.seek(returns: ReturnPlace, model: FeedModel, there: () -> Boolean) {
    val place = returns.reads ?: return
    val entry = place.entry ?: return returns.giveUp()
    session.reading = entry
    try {
        withTimeoutOrNull(SeekMs) {
            if (model.restoredFromMemory) {
                // Memory can satisfy the UI before the session reads the shorter disk
                // copy. Keep the bookmark for the first network snapshot as well.
                session.phase.first { it == ThreadPhase.Live || it == ThreadPhase.Missing }
                return@withTimeoutOrNull
            }
            model.view.first { it.lines.isNotEmpty() }
            // Without a connection nothing more comes.
            combine(snapshotFlow(there), model.view, connection.link) { found, view, link ->
                found || view.live || link != Link.Online && link != Link.Connecting
            }.first { it }
            if (!there() && session.reveal(entry, place.run)) model.opens(entry)
        }
    } finally {
        session.reading = null
    }
    if (!there()) returns.giveUp()
}

/** How far the conversation runs on below the dock's upper edge, fading. */
private val UnderDock = 44.dp

/**
 * The conversation with the dock on it. The dock is measured first and the conversation gets the rest in
 * the same pass, so its end follows the keyboard and every change of the dock without being drawn again.
 */
@Composable
private fun OverDock(modifier: Modifier, feed: @Composable () -> Unit, dock: @Composable () -> Unit) {
    Layout(listOf(feed, dock), modifier) { (above, below), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val docks = below.map { it.measure(loose) }
        val taken = docks.maxOfOrNull { it.height } ?: 0
        val height = if (taken == 0) constraints.maxHeight else (constraints.maxHeight - taken + UnderDock.roundToPx()).coerceIn(0, constraints.maxHeight)
        val feeds = above.map { it.measure(Constraints.fixed(constraints.maxWidth, height)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            feeds.forEach { it.place(0, 0) }
            docks.forEach { it.place(0, constraints.maxHeight - it.height) }
        }
    }
}

/** So long the end of an answer has to be in sight before it counts as read. */
private const val ReadsMs = 4_000L

/** Tells the machine what of the thread was on screen, for as long as it is, and the pets when a turn was read to its [end]. */
@Composable
private fun Visits(host: ThreadHost, end: () -> Boolean) {
    val onTop = LocalOnTop.current
    val lifecycle = LocalLifecycleOwner.current
    val visits = remember(host) { ThreadVisits(host) }
    LaunchedEffect(visits) { visits.follow() }
    DisposableEffect(visits) { onDispose { visits.stop() } }
    LaunchedEffect(visits, onTop, lifecycle) {
        if (!onTop) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                visits.show(true)
                snapshotFlow { visits.fresh.takeIf { end() } }.collectLatest { turn ->
                    if (turn == null) return@collectLatest
                    delay(ReadsMs)
                    visits.read(turn)
                }
                awaitCancellation()
            } finally {
                visits.show(false)
            }
        }
    }
}

/** A thread that disappears while it is open leaves a fresh task in its place. */
@Composable
private fun Deleted(host: ThreadHost, phase: ThreadPhase, shell: ThreadShell?, screen: Route.Thread, starting: Boolean, unsent: List<Outgoing>) {
    var last by remember(host) { mutableStateOf<ThreadShell?>(null) }
    if (shell != null) last = shell
    val gone = shell?.deletedAt != null || (phase == ThreadPhase.Missing && shell == null)
    LaunchedEffect(gone) {
        val before = last ?: return@LaunchedEffect
        if (!gone || starting || unsent.isNotEmpty()) return@LaunchedEffect
        delay(300)
        PageTrail.because(if (shell?.deletedAt != null) "the thread was deleted" else "the computer knows no such thread") { host.navigator.back() }
        host.navigator.toast(say(R.string.thread_was_deleted, before.title.ifEmpty { screen.title }), say(R.string.thread_new_task)) { host.navigator.open(Route.NewThread(host.environmentId, before.projectId)) }
    }
}

/** What to say while there is nothing to show, and what to do about it. */
@Composable
private fun Nothing(host: ThreadHost, link: Link, phase: ThreadPhase, error: ThreadReadError?, starting: Boolean, refused: Draft?, loaded: Boolean) {
    val navigator = host.navigator
    val connections = { navigator.open(Route.Environment(host.environmentId)) }
    when {
        starting -> Waiting()
        refused != null -> Empty(say(R.string.thread_this_task_didnt_start), (refused.notes.filter { it.failure }.map { it.text } + say(R.string.thread_your_message_is_saved_change_what)).joinToString("\n\n"), action = say(R.string.thread_edit_task)) {
            navigator.back()
            navigator.open(Route.NewThread(host.environmentId, draftId = refused.key))
        }
        phase == ThreadPhase.Missing -> Empty(say(R.string.thread_thread_not_found), say(R.string.thread_it_may_be_deleted_or_it, host.machine), action = say(R.string.thread_try_again), onAction = host.session::retry)
        link == Link.Online && error != null -> Empty(
            say(R.string.thread_cant_open_this_thread),
            say(if (error == ThreadReadError.Permission) R.string.thread_read_access else R.string.thread_read_sync, host.machine),
            action = say(R.string.thread_try_again), onAction = host.session::retry,
        )
        loaded && phase == ThreadPhase.Live -> Empty(say(R.string.thread_no_conversation_yet), say(R.string.thread_what_you_and_the_agent_say))
        link == Link.Off -> Empty(say(R.string.thread_is_switched_off, host.machine), say(R.string.thread_turn_it_on_to_load_the), action = say(R.string.thread_turn_on)) { host.act { host.graph.environments.setEnabled(host.environmentId, true) } }
        link is Link.Blocked -> Empty(say(R.string.thread_cant_open_this_thread), link.reason, action = say(R.string.thread_open_connection), onAction = connections)
        link is Link.Retrying -> Late(1_000) { Empty(say(R.string.thread_cant_reach, host.machine), say(R.string.thread_this_conversation_isnt_saved_on_the), action = say(R.string.thread_try_again)) { host.connection.wake() } }
        else -> Waiting()
    }
}

@Composable
private fun Late(after: Long, content: @Composable () -> Unit) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(after)
        late = true
    }
    if (late) content()
}

/** Give a local page the opening window before flashing a loading placeholder over it. */
@Composable
private fun Waiting() = Late(240) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Skeleton(Modifier.align(Alignment.End).fillMaxWidth(0.62f).height(46.dp))
        for (share in listOf(0.4f, 0.96f, 0.9f, 0.98f, 0.7f)) Skeleton(Modifier.fillMaxWidth(share).height(16.dp))
    }
}

@Composable
private fun Unavailable(title: String, message: String, action: String, onAction: () -> Unit) {
    val navigator = LocalNavigator.current
    Column(Modifier.fillMaxSize().background(Vita.colors.ground).statusBarsPadding()) {
        IconButton(Icons.Back, say(R.string.thread_back), Modifier.padding(6.dp), onClick = navigator::back)
        Empty(title, message, Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()), action = action, onAction = onAction)
    }
}
