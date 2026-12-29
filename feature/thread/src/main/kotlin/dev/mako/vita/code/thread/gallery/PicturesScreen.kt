package dev.mako.vita.code.thread

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadReadError
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.ui.BackToTop
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalPane
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.PictureMemory
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.WithoutHero
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ThreadState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The pictures of one thread, or of all of them. */
@Composable
fun PicturesScreen(route: Route.Pictures) {
    val environmentId = route.environmentId
    val threadId = route.threadId
    if (environmentId == null || threadId == null) AllPictures(LocalNavigator.current::back)
    else ChatPictures(ThreadKey(environmentId, threadId), route.title)
}

/** The all-chats wall in the navigation bar. Keep its scroll position but stop inspecting hidden pictures. */
@Composable
fun GalleryPane() {
    val frame = LocalHomeFrame.current
    val shown = LocalTabShown.current
    val list = rememberLazyListState()
    WithoutHero(list)
    BackToTop(frame, shown, list)
    val visible = shown && !frame.covered && !frame.under && LocalOnTop.current
    CompositionLocalProvider(LocalOnTop provides visible) {
        AllPictures(onBack = null, list = list)
    }
}

/** A chat that is on screen or right below, so that its pictures need no second line to its computer. */
internal class OpenChat(val session: ThreadSession, val jump: (String) -> Unit) {
    companion object {
        /** Main thread only. */
        private val open = HashMap<ThreadKey, OpenChat>()

        fun of(key: ThreadKey): OpenChat? = open[key]

        @Composable
        fun Known(host: ThreadHost, jump: (String) -> Unit) = DisposableEffect(host) {
            val key = ThreadKey(host.environmentId, host.threadId)
            val chat = OpenChat(host.session, jump)
            open[key] = chat
            onDispose { if (open[key] === chat) open.remove(key) }
        }
    }
}

private class Viewing(val host: ThreadHost, val call: GalleryCall, val chats: Set<ThreadKey>)

/** What the wall and the viewer over it share. */
@Stable
private class Scene(val graph: Graph, val navigator: Navigator, val scope: CoroutineScope, private val make: (ThreadKey) -> ThreadHost?, val leaveFor: (WallPicture) -> Unit) {
    private val hosts = HashMap<ThreadKey, ThreadHost?>()
    lateinit var menus: Menus
    var call by mutableStateOf<Viewing?>(null)
    val made: List<ThreadHost> get() = hosts.values.filterNotNull()
    var count by mutableIntStateOf(0)
        private set

    fun of(key: ThreadKey): ThreadHost? = hosts.getOrPut(key) { make(key)?.also { it.menus = menus; count++ } }
}

/**
 * The lazy list can see a new wall before the parent recomposes. A tap must use the exact
 * snapshot that produced the row, including when a cached picture appears on the first frame.
 */
private class GalleryActions(private val scene: Scene, private val wall: Wall) : WallActs {
    override fun host(picture: WallPicture): ThreadHost? = scene.of(picture.thread)

    private fun note(picture: WallPicture, earlier: WallPicture?): PictureNote? = host(picture)?.let { host ->
        PictureNote(host, host.shell?.title?.ifEmpty { null } ?: host.machine, PictureCopy(scene.graph, picture.thread, picture.picture), earlier?.let { note(it, null) }) { scene.leaveFor(picture) }
    }

    override fun open(picture: WallPicture, origin: Rect) {
        val owner = host(picture) ?: return
        // Do not create a chat session or a media player for every item on the wall.
        val images = WallPages(wall, { host(it)?.held(it.picture) == false }) { one, earlier ->
            GalleryImage(one.picture.target(one.thread.environmentId)).also { it.note = note(one, earlier) }
        }
        val at = images.position(picture)
        if (at < 0) return
        picture.picture.size?.let { owner.mediaParts.sizes[images[at].target.key] = it }
        scene.call = Viewing(owner, GalleryCall(images, at, origin.takeIf { it.width > 1f && it.height > 1f }), wall.chats)
    }

    override fun menu(picture: WallPicture, origin: Origin) {
        val host = host(picture) ?: return
        val target = picture.picture.target(picture.thread.environmentId)
        val menu = host.mediaMenu(MenuHead(target.name.ifEmpty { say(R.string.thread_image) }, picture.picture.said), target)
        val inChat = Act(say(R.string.thread_gallery_in_chat), icon = Icons.InChat) { scene.leaveFor(picture) }
        scene.menus.open(Menu(menu.head, menu.strip, listOf(listOf(inChat)) + menu.groups, menu.second, menu.hint), origin)
    }
}

@Composable
private fun rememberScene(computers: List<EnvironmentConnection>, leaveFor: (WallPicture) -> Unit): Scene {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val leave by rememberUpdatedState(leaveFor)
    val scene = remember(graph, computers) {
        Scene(graph, navigator, scope, { key -> graph.environments.find(key.environmentId)?.let { ThreadHost(ThreadSession(it, key.threadId, ThreadCache.of(graph.context)), graph, navigator, scope, view) } }) { leave(it) }
    }
    scene.menus = LocalMenus.current
    return scene
}

/** What stands over the wall: the viewer, and a film that plays. */
@Composable
private fun OverWall(scene: Scene) {
    scene.call?.let { viewer ->
        key(viewer) {
            // The pager is a snapshot. A deleted chat must disappear even if the viewer covers the wall.
            LaunchedEffect(viewer) {
                scene.graph.environments.pictures.known.first { it != null && !it.keys.containsAll(viewer.chats) }
                if (scene.call === viewer) scene.call = null
            }
            GalleryView(viewer.host, viewer.call) { if (scene.call === viewer) scene.call = null }
        }
    }
    if (scene.count > 0) scene.made.forEach { host -> host.mediaParts.film?.let { key(host, it) { FilmView(host, it); OnlySeen(host.mediaParts.playback) } } }
}

/** The wall has no tile a film could go on in, so it is heard only while it is seen. */
@Composable
private fun OnlySeen(playback: Playback) {
    val onTop = LocalOnTop.current
    LaunchedEffect(onTop) { if (!onTop) playback.pause() }
    LifecycleResumeEffect(playback) { onPauseOrDispose { playback.pause() } }
}

private val Widest = 1_080.dp

/** Gives [body] the measures of the wall, and has the viewer stand over it. */
@Composable
private fun Roomy(scene: Scene, body: @Composable (WallRoom, Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val density = LocalDensity.current
    val wide = minOf(maxWidth, Widest)
    val room = remember(wide, density) { with(density) { WallRoom((wide - WallSide * 2).roundToPx(), WallGap.roundToPx(), (if (wide > 600.dp) 270.dp else 216.dp).roundToPx()) } }
    // A timestamp alongside the project icon can squeeze the title down to a single word.
    // Use the scaled type size here so both gallery views make the same choice at any zoom.
    val timeBelow = wide - 48.dp < with(density) { Vita.type.row.fontSize.toDp() } * 15
    body(room, timeBelow)
    OverWall(scene)
}

private fun metered(graph: Graph) = graph.context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true

@Composable
private fun rememberLayout(graph: Graph): WallLayout {
    val memory = PictureMemory.of(graph.context)
    return remember(graph) {
        WallLayout({ item ->
            val key = item.thread
            val tag = graph.environments.find(key.environmentId)?.let { ThreadRead(it, key.threadId).cacheTag }
            memory.look(copyName(key, item.picture.id, tag))
        })
    }
}

/** Of a thread that an agent sent off, the one the user started. */
internal fun rootOf(key: ThreadKey, known: Map<ThreadKey, KnownPictures>): ThreadKey {
    var at = key
    repeat(4) { at = known[at]?.parent?.let { ThreadKey(key.environmentId, it) } ?: return at }
    return at
}

@Composable
private fun InspectPictures(shelf: PictureShelf, computers: List<EnvironmentConnection>, chat: ThreadKey? = null) {
    val owner = LocalLifecycleOwner.current
    val onTop = LocalOnTop.current
    LaunchedEffect(shelf, computers, chat, owner, onTop) {
        if (onTop) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { shelf.inspect(computers, chat) }
    }
}

@Composable
private fun EnvironmentConnection.galleryEnabled(): Boolean = key(this) {
    remember { record.map { it.enabled }.distinctUntilChanged() }.collectAsStateWithLifecycle(saved.enabled).value
}

@Composable
private fun EnvironmentConnection.galleryReadable(): Boolean = key(this) {
    remember { scopes.map { it.canReadChats() }.distinctUntilChanged() }.collectAsStateWithLifecycle(scopes.value.canReadChats()).value
}

@Composable
private fun AllPictures(onBack: (() -> Unit)?, list: LazyListState = rememberLazyListState()) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val shelf = remember(graph) { PictureShelf.of(graph) }
    // A one-row placeholder would reset a restored list to its beginning before the wall arrives.
    val restoring = remember(list) { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 }
    val everything by graph.environments.connections.collectAsStateWithLifecycle()
    val enabled = everything.orEmpty().filter { it.galleryEnabled() }
    val (connections, blocked) = enabled.partition { it.galleryReadable() }
    val known by shelf.known.collectAsStateWithLifecycle()
    val looking by shelf.looking.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val onTop = LocalOnTop.current
    var older by remember { mutableStateOf(false) }
    var incomplete by remember(connections) { mutableStateOf(false) }
    var looked by remember { mutableStateOf(false) }
    val scene = rememberScene(connections) { navigator.open(Route.Thread(it.thread.environmentId, it.thread.threadId, itemId = it.picture.entry)) }
    LaunchedEffect(shelf, connections, everything != null, onTop, owner) {
        if (!onTop || everything == null) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // On mobile data only what is seen is loaded, and what is asked for.
            val careful = metered(graph)
            while (true) {
                shelf.open(connections)
                val complete = shelf.lookThrough(connections, if (looked) 3 else if (careful) 4 else 12, recent = true)
                if (!complete) incomplete = true
                looked = true
                delay(if (careful) 60_000 else 20_000)
            }
        }
    }
    if (older && onTop) LifecycleResumeEffect(shelf, connections) {
        val scan = scene.scope.launch {
            incomplete = !shelf.lookThrough(connections, 24, recent = false)
            older = false
        }
        onPauseOrDispose {
            scan.cancel()
            older = false
        }
    }
    InspectPictures(shelf, connections)
    val away by remember(connections) { if (connections.isEmpty()) flowOf(emptyList()) else combine(connections.map { one -> one.link.map { one to it } }) { all -> all.filter { (_, link) -> link is Link.Retrying || link is Link.Blocked }.map { it.first } } }.collectAsStateWithLifecycle(emptyList())
    val layout = rememberLayout(graph)
    Roomy(scene) { room, timeBelow ->
        // Drop the previous wall immediately if a computer no longer grants access.
        val wall by key(shelf, connections) {
            remember(known, room, onTop) {
                val all = known
                if (!onTop || all == null) emptyFlow() else wallsOf(all, connections, layout, room, restoring)
            }.collectAsStateWithLifecycle(null)
        }
        val left by produceState(0, connections, known, looking, looked, away) {
            value = if (!looked || looking) 0 else shelf.unread(connections, recent = false).count
        }
        if (restoring && wall == null) return@Roomy
        Page(say(dev.mako.vita.code.core.R.string.core_gallery), onBack, state = list, widest = Widest) {
            items(blocked, key = { "blocked ${it.id}" }) { GalleryAccess(it) }
            items(away, key = { "away ${it.id}" }, contentType = { "away" }) { Quiet(say(R.string.thread_gallery_away, it.saved.label)) }
            if (connections.isEmpty() && blocked.isNotEmpty()) return@Page
            val shown = wall
            when {
                shown == null || shown.items.isEmpty() && (looking || !looked) -> item(key = "waits") { WallWaits() }
                shown.items.isEmpty() -> item(key = "none") { Empty(say(R.string.thread_gallery_none), say(R.string.thread_gallery_none_detail)) }
                else -> wall(shown, scene, layout, graph, timeBelow)
            }
            if (looking) item(key = "looking", contentType = "more") { Quiet(say(R.string.thread_gallery_looking)) }
            else if (left > 0 && looked) item(key = "older", contentType = "more") {
                val note = if (incomplete) say(R.string.thread_gallery_incomplete) else null
                More(say(R.string.thread_gallery_older), Icons.Search, "$left", note) { older = true }
            }
        }
    }
}

/** Follow only the roots with pictures. A change to a title or a running chat needn't lay out the wall again. */
private fun wallsOf(
    known: Map<ThreadKey, KnownPictures>, connections: List<EnvironmentConnection>, layout: WallLayout, room: WallRoom, restoring: Boolean,
) = flow<Wall?> {
    val machines = connections.associateBy { it.id }
    val chats = known.entries.asSequence()
        .filter { (key, of) -> key.environmentId in machines && of.shown.isNotEmpty() }
        .groupBy { rootOf(it.key, known) }
    if (chats.isEmpty()) {
        emit(layout.ofAll(emptyMap(), room))
        return@flow
    }
    val visible = chats.keys.groupBy { it.environmentId }.map { (id, roots) ->
        val computer = machines.getValue(id)
        combine(computer.shell, computer.link) { shell, link ->
            // The index can arrive before the saved thread list. A failed connection still gets its away message.
            val waiting = shell.sequence < 0 && !shell.live && shell.threads.isEmpty()
            if (waiting && (link == Link.Connecting || link == Link.Online)) return@combine null
            roots.filter { root ->
                val thread = shell.threads[root.threadId] ?: return@filter false
                thread.deletedAt == null && thread.archivedAt == null
            }
        }.distinctUntilChanged()
    }
    emitAll(combine(visible) { parts ->
        val listed = parts.flatMapTo(HashSet()) { it.orEmpty() }
        // Measuring a partial list would clamp the saved position before the missing rows arrive.
        if ((restoring || listed.isEmpty()) && parts.any { it == null }) return@combine null
        val pictures = chats.filterKeys(listed::contains).mapValues { (_, entries) ->
            buildList<WallPicture> {
                for ((key, of) in entries) of.shown.mapTo(this) { WallPicture(key, it, of.isLost(it.id)) }
            }
        }
        layout.ofAll(pictures, room)
    })
}.flowOn(Dispatchers.Default)

@Composable
private fun GalleryAccess(connection: EnvironmentConnection) {
    val navigator = LocalNavigator.current
    More(say(R.string.thread_open_connection), Icons.Next, note = say(R.string.thread_gallery_read_access, connection.saved.label)) {
        navigator.open(Route.Environment(connection.id))
    }
}

@Composable
private fun ChatPictures(key: ThreadKey, title: String) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val connection = connections?.find { it.id == key.environmentId }?.takeIf { it.galleryEnabled() }
    if (connection == null || !connection.galleryReadable()) {
        Page(say(dev.mako.vita.code.core.R.string.core_gallery), navigator::back, widest = Widest) {
            item {
                when {
                    connections == null -> WallWaits()
                    connection == null -> Quiet(say(R.string.thread_this_phone_cant_reach_the_computer))
                    else -> GalleryAccess(connection)
                }
            }
        }
        return
    }
    val shelf = remember(graph) { PictureShelf.of(graph) }
    LaunchedEffect(connection, key) {
        connection.isDeleted(key.threadId).first { it }
        navigator.back()
    }
    val chat = remember(connection, key) { OpenChat.of(key)?.takeIf { it.session.connection === connection } }
    val session = remember(connection, key) { chat?.session ?: ThreadSession(connection, key.threadId, ThreadCache.of(graph.context)) }
    if (chat == null) LaunchedEffect(session) { session.run() }
    val state = session.state.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val history by session.history.collectAsStateWithLifecycle()
    val phase by session.phase.collectAsStateWithLifecycle()
    val error by session.error.collectAsStateWithLifecycle()
    val fills = LocalPane.current.fillsWindow
    val scene = rememberScene(listOf(connection)) { picture ->
        val open = OpenChat.of(key)?.takeIf { it.session.connection === connection }
        if (picture.thread == key && open != null) {
            if (fills) navigator.back()
            open.jump(picture.picture.entry)
        } else navigator.open(Route.Thread(picture.thread.environmentId, picture.thread.threadId, itemId = picture.picture.entry))
    }
    val known by shelf.known.collectAsStateWithLifecycle()
    LaunchedEffect(shelf, connection) { shelf.open(listOf(connection)) }
    var examined by remember(session) { mutableStateOf(false) }
    LaunchedEffect(shelf, session) {
        shelf.recall(key)
        // Inspect the first snapshot immediately, even when it has no rows. Continuous output
        // must not restart a debounce forever. Only process the latest snapshot after each pause.
        session.state.filter { it.sequence >= 0 }.conflate().collect { now ->
            shelf.tell(session.source, connection.shell.value.threads[key.threadId], now)
            examined = true
            delay(350)
        }
    }
    LaunchedEffect(shelf, session, link == Link.Online) {
        if (link == Link.Online) session.state.map { now -> now.subagents.mapNotNull { it.childThreadId }.distinct() }.distinctUntilChanged().flowOn(Dispatchers.Default).collectLatest { shelf.children(connection, key.threadId, it) }
    }
    InspectPictures(shelf, listOf(connection), key)
    Folded(session, state, link == Link.Online, metered(graph))
    val asked by produceState(emptyMap<String, String>(), session) { session.state.map(::askedOf).distinctUntilChanged().flowOn(Dispatchers.Default).conflate().collect { value = it } }
    val layout = rememberLayout(graph)
    Roomy(scene) { room, timeBelow ->
        val wall by produceState<Wall?>(null, known, asked, room, examined) {
            val all = known.orEmpty()
            if (!examined && key !in all) return@produceState
            value = withContext(Dispatchers.Default) { layout.ofChat(all.filterKeys { it.environmentId == key.environmentId && rootOf(it, all) == key }.flatMap { (thread, of) -> of.shown.map { WallPicture(thread, it, of.isLost(it.id)) } }, asked, room) }
        }
        Page(say(dev.mako.vita.code.core.R.string.core_gallery), navigator::back, widest = Widest) {
            if (title.isNotEmpty()) item(key = "chat", contentType = "chat title") { Quiet(title) }
            if (link is Link.Retrying || link is Link.Blocked || link == Link.Off) item(key = "away", contentType = "away") { Quiet(say(R.string.thread_gallery_away, connection.saved.label)) }
            val shown = wall
            val earlier = state.value.historyCursor
            when {
                shown == null && phase == ThreadPhase.Missing -> item(key = "missing") {
                    Empty(say(R.string.thread_thread_not_found), say(R.string.thread_it_may_be_deleted_or_it, connection.saved.label),
                        action = say(R.string.thread_try_again), onAction = session::retry)
                }
                shown == null && link == Link.Online && error != null -> item(key = "retry") {
                    Empty(say(R.string.thread_cant_open_this_thread),
                        say(if (error == ThreadReadError.Permission) R.string.thread_read_access else R.string.thread_read_sync, connection.saved.label),
                        action = say(R.string.thread_try_again), onAction = session::retry)
                }
                shown == null && (link is Link.Retrying || link is Link.Blocked || link == Link.Off) -> item(key = "connection") {
                    Empty(say(R.string.thread_cant_reach, connection.saved.label), say(R.string.thread_this_conversation_isnt_saved_on_the),
                        action = say(R.string.thread_open_connection)) { navigator.open(Route.Environment(connection.id)) }
                }
                shown == null -> item(key = "waits") { WallWaits() }
                shown.items.isEmpty() && (earlier == null || link != Link.Online) -> item(key = "none") { Empty(say(R.string.thread_gallery_none), say(R.string.thread_gallery_none_detail)) }
                else -> wall(shown, scene, layout, graph, timeBelow)
            }
            if (earlier != null && link == Link.Online) item(key = "earlier", contentType = "more") {
                val auto = remember { intArrayOf(3) }
                LaunchedEffect(earlier) { if (auto[0]-- > 0) session.loadEarlier(scene.scope) }
                if (history.loading) Quiet(say(R.string.thread_gallery_looking))
                else More(say(R.string.thread_gallery_earlier), Icons.Chevron, note = history.error) {
                    session.loadEarlier(scene.scope)
                }
            }
        }
    }
}

/** Loads what long turns had folded away, the newest first and only so many. */
@Composable
private fun Folded(session: ThreadSession, state: State<ThreadState>, online: Boolean, careful: Boolean) = LaunchedEffect(session, online) {
    if (!online) return@LaunchedEffect
    val tried = HashSet<String>()
    repeat(if (careful) 2 else 6) {
        delay(600)
        val fold = state.value.rows.lastOrNull { it.item.deferredWork != null && it.sourceItemId !in tried }?.sourceItemId ?: return@LaunchedEffect
        tried += fold
        session.loadWork(fold)
    }
}

/** What the user asked for, by the turn that came of it. */
private fun askedOf(state: ThreadState): Map<String, String> = buildMap {
    for (row in state.rows) {
        val item = row.item
        val run = item.runId ?: continue
        if (item.type == "user_message" && run !in this) item.text.orEmpty().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let { put(run, it.take(240)) }
    }
}

private fun LazyListScope.wall(wall: Wall, scene: Scene, layout: WallLayout, graph: Graph, timeBelow: Boolean) = items(wall.items, key = { it.key }, contentType = { it.javaClass }) { item ->
    when (item) {
        is WallItem.Day -> Text(dayName(item.day), Vita.type.title, Modifier.fillMaxWidth().semantics { heading() }.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 4.dp))
        is WallItem.Chat -> ChatHead(item, scene, graph, timeBelow)
        is WallItem.Turn -> TurnHead(item, timeBelow)
        is WallItem.Row -> WallRow(item, remember(scene, wall) { GalleryActions(scene, wall) }, layout::seen)
        is WallItem.Said -> SaidLine(item, scene)
        is WallItem.Lost -> LostLine(item, scene, layout, graph)
        is WallItem.All -> More(many(R.plurals.thread_gallery_all, item.count), Icons.Next) { openChat(scene, item.thread, null) }
    }
}

/** What the computer no longer had. A touch asks it once more, since a file can come back. */
@Composable
private fun LostLine(item: WallItem.Lost, scene: Scene, layout: WallLayout, graph: Graph) {
    fun again() {
        layout.again(item.pictures)
        scene.scope.launch {
            for ((thread, pictures) in item.pictures.groupBy { it.thread }) {
                val connection = graph.environments.find(thread.environmentId) ?: continue
                PictureShelf.of(graph).askAgain(ThreadRead(connection, thread.threadId), pictures.mapTo(HashSet()) { it.picture.id })
            }
        }
    }
    Column(Modifier.fillMaxWidth().touchRow(inset = 0.dp, onClick = { again() }).padding(horizontal = 24.dp, vertical = 10.dp)) {
        Text(many(R.plurals.thread_gallery_lost, item.count), Vita.type.small, color = Vita.colors.muted)
        Text(say(R.string.thread_try_again), Vita.type.label, color = Vita.colors.ink)
    }
}

private fun openChat(scene: Scene, thread: ThreadKey, origin: Rect?) =
    scene.navigator.open(Route.Pictures(thread.environmentId, thread.threadId, scene.of(thread)?.shell?.title.orEmpty()), origin)

/** Whose pictures follow, and what was said with the newest of them. */
@Composable
private fun ChatHead(item: WallItem.Chat, scene: Scene, graph: Graph, timeBelow: Boolean) {
    val connection = remember(item.thread) { graph.environments.find(item.thread.environmentId) } ?: return
    val shell by connection.shell.collectAsStateWithLifecycle()
    val thread = shell.threads[item.thread.threadId]
    val project = thread?.let { shell.projects[it.projectId] }
    val time = clockTime(item.at)
    val bounds = remember { arrayOf(Rect.Zero) }
    Row(
        Modifier.fillMaxWidth().onGloballyPositioned { bounds[0] = it.boundsInRoot() }.touchRow { openChat(scene, item.thread, bounds[0]) }.heightIn(min = 56.dp).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (project != null) ThreadTile(remember(project) { project.tile(item.thread.environmentId) }, null, 30.dp)
        Column(Modifier.weight(1f)) {
            Text(thread?.title.orEmpty().ifEmpty { connection.saved.label }, Vita.type.row, maxLines = 2)
            item.said?.let { Text(it, Vita.type.small, color = Vita.colors.muted, maxLines = 1) }
            if (timeBelow) GalleryTime(time)
        }
        if (!timeBelow) GalleryTime(time)
    }
}

@Composable
private fun GalleryTime(time: String, modifier: Modifier = Modifier) {
    Text(time, Vita.type.small.copy(fontFeatureSettings = "tnum"), modifier, color = Vita.colors.muted, maxLines = 1)
}

@Composable
private fun TurnHead(item: WallItem.Turn, timeBelow: Boolean) {
    val today = remember { LocalDate.now() }
    val day = remember(item.at) { Instant.ofEpochMilli(item.at).atZone(ZoneId.systemDefault()).toLocalDate() }
    val time = if (day == today) clockTime(item.at) else dayName(day)
    val line = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }.padding(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 10.dp)
    val words = item.words
    when {
        words == null -> Text(time, Vita.type.label, line, maxLines = 3)
        timeBelow -> Column(line) {
            Text(words, Vita.type.label, maxLines = 3)
            GalleryTime(time)
        }
        else -> Row(line, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(words, Vita.type.label, Modifier.weight(1f).alignByBaseline(), maxLines = 3)
            GalleryTime(time, Modifier.alignByBaseline())
        }
    }
}

/** The words to the pictures above them. A touch leads to where they were said. */
@Composable
private fun SaidLine(item: WallItem.Said, scene: Scene) =
    Text(item.words, Vita.type.small, Modifier.fillMaxWidth().touchRow(label = say(R.string.thread_gallery_in_chat)) { scene.leaveFor(item.of) }.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp), color = Vita.colors.muted, maxLines = 4)

@Composable
private fun Quiet(words: String) = Text(words, Vita.type.small, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp), color = Vita.colors.muted)

/** The one way on at the end of a part of the wall. */
@Composable
private fun More(words: String, icon: String, count: String? = null, note: String? = null, onClick: () -> Unit) {
    Rows(Modifier.padding(vertical = 6.dp)) {
        ValueRow(
            name = words, value = count, note = note,
            trailing = { Icon(icon, size = 20.dp, color = Vita.colors.muted) },
            onClick = onClick,
        )
    }
}

private fun dayName(day: LocalDate): String = when (day) {
    LocalDate.now() -> say(R.string.thread_gallery_today)
    LocalDate.now().minusDays(1) -> say(R.string.thread_gallery_yesterday)
    else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day)
}

/** The shape of the wall, for the moment before it is there. */
@Composable
private fun WallWaits() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(150); late = true }
    if (late) Column(Modifier.fillMaxWidth().padding(horizontal = WallSide), verticalArrangement = Arrangement.spacedBy(WallGap)) {
        Skeleton(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).width(180.dp).height(18.dp))
        for (row in listOf(listOf(1f, 1f, 1f), listOf(1.78f, 0.6f))) Row(horizontalArrangement = Arrangement.spacedBy(WallGap)) { row.forEach { Skeleton(Modifier.weight(it).height(180.dp)) } }
    }
}
