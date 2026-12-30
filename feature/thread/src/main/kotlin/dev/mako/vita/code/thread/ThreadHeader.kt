package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.composer.ContextMeter
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.composer.rememberGitStatus
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadReadError
import dev.mako.vita.code.data.asksForUser
import dev.mako.vita.code.data.busy
import dev.mako.vita.code.data.driver
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.chats.LocalChatsBeside
import dev.mako.vita.code.ui.chats.key
import dev.mako.vita.code.ui.chats.pushesChat
import dev.mako.vita.code.ui.chats.switchMenu
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalAside
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.code.ui.tour.LightShape
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.code.ui.tour.tourSpot
import dev.mako.vita.protocol.ThreadOrigin
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.mergeBack
import dev.mako.vita.protocol.runtimeStatus
import dev.mako.vita.protocol.status
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.threadOrigin
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the thread is about and where it runs, or what the user had [asked] for the text they read further up, which leads
 * there. While its agent works or waits the tile has the ring it has on Home. Touched anywhere else, it opens all that can
 * be done with the thread, and pushed aside it brings the next chat. While it still waits for its computer, [first] is the message that
 * starts it, and the tile is the one it will have, at rest.
 */
@Composable
internal fun ThreadHeader(host: ThreadHost, screen: Route.Thread, shell: ThreadShell?, first: OutgoingMessage?, status: ThreadStatus?, title: String, unlisted: Boolean, quiet: String?, asked: Asked?, onAsked: (Asked) -> Unit, feed: State<FeedView>, now: NowState, onBack: (() -> Unit)?, onFind: () -> Unit) {
    val colors = Vita.colors
    val project = (shell?.projectId ?: first?.place?.projectId)?.let { id ->
        key(host, id) {
            remember { host.connection.shell.map { it.projects[id] }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(host.connection.shell.value.projects[id]).value
        }
    }
    val metadata by host.parts.metadata.collectAsStateWithLifecycle()
    val origin = remember(shell?.lineage, shell?.forkedFrom, shell?.delegatedFrom, metadata) {
        threadOrigin(shell, metadata)
    }
    val launcher = origin?.takeIf { it.kind == ThreadOrigin.Kind.Launched }?.thread
    val from = shell?.delegatedFrom?.let { say(R.string.thread_subagent_of, it.title) } ?: launcher?.let { say(R.string.thread_started_by, rememberName(it)) }
    // Where it is now counts more than the computer it was moved from.
    val before = shell?.linkOrigin?.get("label").str()?.ifEmpty { null }?.takeIf { from == null }?.let { say(R.string.thread_from_computer, it) }
    val archived = unlisted && shell?.archivedAt != null && !shell.lineage.sideChat
    val place = listOfNotNull(say(R.string.thread_archived).takeIf { archived }, from, if (project == null) null else if (project.isScratch) say(R.string.thread_no_project) else project.title, host.machine, before).joinToString(" · ")
    // Nothing is known of it yet, and then it is not a new one.
    val name = title.ifEmpty { if (unlisted) "" else say(R.string.thread_new_thread) }
    // The menu says how the branch stands the moment it opens, so that is known before.
    val git = rememberGitStatus(host.connection, host.cwd.takeIf { project?.isScratch != true && LocalOnTop.current }, withRemote = false)
    // So is what runs in its terminals.
    if (LocalOnTop.current) host.parts.terminals.collectAsStateWithLifecycle()
    if (LocalOnTop.current) ThreadPictures(host, shell?.activeRunId)
    val menus = LocalMenus.current
    val ground = rememberOrigin(26.dp, 12.dp)
    val gallery = rememberOrigin(24.dp, 12.dp)
    val switcher = rememberOrigin(24.dp, 12.dp)
    val choices = host.graph.chatChoices.collectAsStateWithLifecycle()
    val hasOthers by remember(choices, screen.key) { derivedStateOf { choices.value.any { it.key != screen.key } } }
    val sign = remember(project) { project?.tile(host.environmentId) }
    val agent = shell?.let { host.connection.driver(it) } ?: first?.model?.instanceId?.let { own -> host.connection.config.value.providers().find { it.instanceId == own }?.driver ?: own }
    val doing = if (shell == null && first == null) null else TileThread(status, agent, threadKey(host.environmentId, host.threadId))
    val bare = LocalGraph.current.tiles.look.show == TileShow.Nothing
    fun switch() = switchMenu(choices.value, screen.key, bare) { host.navigator.replace(it) }
    menus.Follow(switcher, confirmationKey = null) {
        val rows = choices.value
        if (!hasOthers) SideEffect { menus.close() }
        remember(rows, bare, screen.key) { switch() }
    }
    fun menu(): Menu {
        val tile: (@Composable () -> Unit)? = project?.let { { ThreadTile(sign, doing, 36.dp) } }
        return host.threadMenu(colors, MenuHead(name.ifEmpty { host.machine }, place.takeIf { name.isNotEmpty() }, host.facts(git, colors), tile = tile), shell, git, feed, ground, onFind)
    }
    menus.Follow(ground, confirmationKey = shell?.activeRunId?.takeUnless { shell.latestRunStopRequested }) {
        val link by host.connection.link.collectAsStateWithLifecycle()
        val scopes by host.connection.scopes.collectAsStateWithLifecycle()
        val agents by host.parts.list.collectAsStateWithLifecycle()
        val earlier by remember(feed) { derivedStateOf { feed.value.earlierSteps } }
        val tasks by remember(feed) { derivedStateOf { feed.value.tasks } }
        remember(
            shell?.activeRunId, shell?.runtimeStatus, shell?.latestRunStopRequested, shell?.archivedAt,
            name, place, link, scopes, agents?.running, agents?.parked, agents?.people?.size, earlier, tasks?.runId, tasks?.done, tasks?.steps?.size,
            host.doing?.text, host.holds, hasOthers,
        ) { menu() }
    }
    val chats = LocalChatsBeside.current
    if (chats != null && LocalOnTop.current) {
        val live = host.graph.liveChats.collectAsStateWithLifecycle().value
        SideEffect { chats.learn(screen, live) }
    }
    val words = quiet ?: asked?.let { say(R.string.thread_you_asked, it.words) } ?: place
    HeadRow(name, words, sign.takeIf { project != null && !bare }, project != null && !bare, doing, ground, onBack, {
        menus.open(Menu(MenuHead(say(dev.mako.vita.code.core.R.string.core_chat_gallery)), content = { close ->
            HeaderGallery(host, close)
        }), gallery)
    }, asked?.takeIf { quiet == null }?.let { { onAsked(it) } }, galleryOrigin = gallery,
        switcher = switcher.takeIf { hasOthers }, onSwitch = { menus.open(switch(), switcher) },
        memory = { ContextMeter(now, it) }) { menus.open(menu(), ground) }
}

/** The tile, the name and the line of a chat. All of it goes aside with a finger, and brings the chat beside it. */
@Composable
private fun HeadRow(name: String, line: String, sign: TileProject?, tiled: Boolean, doing: TileThread?, ground: Origin, onBack: (() -> Unit)?, onPictures: () -> Unit, /** Where the line leads by itself. */ onLine: (() -> Unit)? = null, galleryOrigin: Origin? = null, switcher: Origin? = null, onSwitch: () -> Unit = {}, /** How full the agent's memory is, told whether the name leaves it room. */ memory: @Composable (Boolean) -> Unit = {}, onOpen: () -> Unit): Unit = CompositionLocalProvider(LocalOrigin provides ground) {
    val chats = LocalChatsBeside.current
    val ahead: @Composable (Route.Thread) -> Unit = { HeadAhead(it) }
    val ways = listOf(1 to R.string.thread_next_chat, -1 to R.string.thread_previous_chat).filter { chats?.beside(it.first) != null }
        .map { (side, words) -> CustomAccessibilityAction(say(words)) { chats?.go(side, ahead); true } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val roomForMeter = maxWidth >= 320.dp
        val named = NameRoom * LocalDensity.current.fontScale
        val roomy = maxWidth - HeadTaken >= named
        // The tools are always in sight. The gallery is among them too, so it is what gives way to a name.
        val pictures = maxWidth - HeadTaken - 48.dp >= named
        Row(Modifier.fillMaxWidth().tourSpot(TourSpot.Push, LightShape(26.dp, sides = 8.dp)).tourAccess(TourSpot.Push, TourSpot.Tools, name = name).pushesChat(chats, ahead).menuOrigin(ground).padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            // Where the tour is about the tools, only they can be used, and the name still says which chat this is.
            val rest = Modifier.tourAccess(TourSpot.Push)
            if (onBack != null) IconButton(Icons.Back, say(R.string.thread_back), rest, onClick = onBack) else Spacer(Modifier.width(16.dp))
            val direct = tiled && roomy && switcher != null
            if (direct) {
                val label = say(dev.mako.vita.code.core.R.string.core_switch_chat)
                Box(
                    rest.size(48.dp).menuOrigin(switcher).touchRow(inset = 0.dp, onClick = onSwitch)
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    ThreadTile(sign, doing, 34.dp, Modifier.menuPart(OriginPart.Tile), on = Vita.colors.ground)
                    Icon(Icons.Chevron, Modifier.align(Alignment.BottomEnd).padding(2.dp).background(Vita.colors.ground, CircleShape), size = 16.dp)
                }
            }
            Row(
                Modifier.weight(1f).tourAccess(TourSpot.Push, name = name).touchRow(label = say(R.string.thread_details), inset = 0.dp) { onOpen() }.semantics { if (ways.isNotEmpty()) customActions = ways }.heightIn(min = 52.dp).padding(start = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tiled && roomy && !direct) ThreadTile(sign, doing, 34.dp, Modifier.menuPart(OriginPart.Tile), on = Vita.colors.ground)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(name, Vita.type.row.copy(fontWeight = FontWeight(600)), Modifier.menuPart(OriginPart.Title, weight = FontWeight(600)), maxLines = 1)
                    Box(if (onLine == null) Modifier else Modifier.leads(onLine)) { Sentence(line, Modifier.menuPart(OriginPart.Detail), color = Vita.colors.muted) }
                }
            }
            Box(rest) { memory(roomForMeter) }
            if (pictures) IconButton(Icons.Pictures, say(dev.mako.vita.code.core.R.string.core_chat_gallery), modifier = galleryOrigin?.let { rest.menuOrigin(it) } ?: rest, onClick = onPictures)
            IconButton(Icons.More, say(R.string.thread_tools), Modifier.tourSpot(TourSpot.Tools, LightShape(24.dp)), onClick = onOpen)
        }
    }
}

/** What Back, the tile, the ring, the tools and the gaps between them take of the header. */
private val HeadTaken = 210.dp

/** The room a name needs before the ring may stand beside it, at the usual size of text. */
private val NameRoom = 120.dp

/**
 * A touch on the line, or below it down to the edge of the header, leads to [there]. What lies above it is the name, so
 * nothing of that counts as the line, however close a finger comes.
 */
@Composable
private fun Modifier.leads(there: () -> Unit): Modifier {
    val now by rememberUpdatedState(there)
    val label = say(R.string.thread_go_to_question)
    return layout { measurable, constraints ->
        // It reaches down without taking any room there.
        val line = measurable.measure(constraints)
        layout(line.width, line.height - LineReach.roundToPx()) { line.place(0, 0) }
    }.fillMaxWidth().semantics(mergeDescendants = true) { onClick(label) { now(); true } }.pointerInput(Unit) {
        awaitEachGesture {
            // Before the row hears of it, which would open the menu.
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (down.position.y < 0f) return@awaitEachGesture
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: return@withTimeoutOrNull null
                    // A finger that moves on pushes the header aside.
                    if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull null
                    if (change.changedToUp()) return@withTimeoutOrNull change
                }
                @Suppress("UNREACHABLE_CODE") null
            } ?: return@awaitEachGesture
            up.consume()
            now()
        }
    }.padding(bottom = LineReach)
}

/** So far below its words the line of the header can still be touched. */
private val LineReach = 9.dp

/** The name goes along with the finger, and what is said below it comes last and leaves first. Read while drawing. */
internal fun Modifier.besideHead(aside: () -> Float): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    alpha = 1f - 0.5f * abs(aside()).coerceAtMost(1f)
}

internal fun Modifier.besideWords(aside: () -> Float): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    alpha = 1f - (abs(aside()) * 1.5f).coerceAtMost(1f)
}

/** The header of a chat that comes along, before its page is there: all that the lists know of it. */
@Composable
private fun HeadAhead(route: Route.Thread): Unit = Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
    val graph = LocalGraph.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val connection = connections?.find { it.id == route.environmentId } ?: return@Box
    val list by connection.shell.collectAsStateWithLifecycle()
    val live by graph.liveChats.collectAsStateWithLifecycle()
    val chat = live.find { it.key == route.key }
    val shell = list.threads[route.threadId]
    val project = shell?.let { list.projects[it.projectId] }
    val place = listOfNotNull(if (project == null) null else if (project.isScratch) say(R.string.thread_no_project) else project.title, connection.saved.label).joinToString(" · ")
    val tiled = project != null && graph.tiles.look.show != TileShow.Nothing
    LocalChatsBeside.current?.let { WorkWave(doingOf(chat?.status, shell), it.wave) }
    Box(Modifier.statusBarsPadding().besideHead(LocalAside.current)) {
        HeadRow(shell?.title ?: route.title, place, project?.tile(route.environmentId), tiled, TileThread(chat?.status, chat?.agent, route.key), rememberOrigin(26.dp, 12.dp), onBack = {}, onPictures = {}) { }
    }
}

/** What the wave has to measure in a chat: its agent and those that work for it, or that it waits for the user. */
internal fun doingOf(status: ThreadStatus?, shell: ThreadShell?): Doing =
    Doing(if (status?.busy == true) 1 + (shell?.runningSubagentCount ?: 0) else 0, status?.asksForUser == true)

/** What stands between the reader and a current conversation. [trouble] is worth the dock's line, [quiet] passes by itself. */
internal data class LinkWords(val trouble: String? = null, val quiet: String? = null)

/** Short hiccups never show. */
@Composable
internal fun rememberLinkWords(host: ThreadHost, loaded: Boolean, hasMessages: Boolean): LinkWords {
    val link by host.connection.link.collectAsStateWithLifecycle()
    val phase by host.session.phase.collectAsStateWithLifecycle()
    val error by host.session.error.collectAsStateWithLifecycle()
    val now = when (val state = link) {
        is Link.Blocked -> LinkWords(trouble = state.reason)
        Link.Off -> LinkWords(trouble = say(R.string.thread_is_switched_off, host.machine))
        is Link.Retrying -> LinkWords(trouble = say(R.string.thread_cant_reach, host.machine))
        Link.Connecting -> LinkWords(quiet = say(R.string.thread_connecting_to, host.machine))
        Link.Online -> when {
            error != null && !hasMessages -> LinkWords() // The empty state already explains the problem and offers recovery.
            error == ThreadReadError.Permission -> LinkWords(trouble = say(R.string.thread_read_access, host.machine))
            error != null -> LinkWords(trouble = say(R.string.thread_could_not_sync_messages))
            phase != ThreadPhase.Live && phase != ThreadPhase.Missing -> LinkWords(quiet = if (loaded) say(R.string.thread_syncing_messages) else say(R.string.thread_loading_messages))
            else -> LinkWords()
        }
    }
    var shown by remember { mutableStateOf(LinkWords()) }
    LaunchedEffect(now) {
        if (now != LinkWords() && link !is Link.Blocked && link != Link.Off) delay(if (link is Link.Retrying) 5_000 else 900)
        shown = now
    }
    return if (now == LinkWords()) now else shown
}

/** Hands the work of a fork to the thread it came from. */
internal fun ThreadHost.mergeBack() {
    val (parent, run) = states.value.mergeBack() ?: return navigator.toast(say(R.string.thread_there_is_no_finished_work_to))
    act {
        connection.dispatch("thread.merge_back") {
            put("createdBy", "user")
            put("creationSource", "mobile")
            put("sourceThreadId", threadId)
            put("targetThreadId", parent)
            put("sourcePoint", buildJsonObject { put("type", "run"); put("runId", run) })
        }
        navigator.toast(say(R.string.thread_merged_back), say(R.string.thread_open)) { navigator.open(Route.Thread(environmentId, parent)) }
    }
}
