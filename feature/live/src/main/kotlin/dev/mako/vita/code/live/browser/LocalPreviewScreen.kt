package dev.mako.vita.code.live.browser

import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import dev.mako.vita.code.ui.Shapes
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import dev.mako.vita.code.ui.Chip
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filterNotNull
import android.text.format.Formatter
import android.webkit.ValueCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withStarted
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.media
import dev.mako.vita.code.data.runsBrowser
import dev.mako.vita.code.live.Notice
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.Sight
import dev.mako.vita.code.live.Standstill
import dev.mako.vita.code.live.StandstillRow
import dev.mako.vita.code.live.Waiting
import dev.mako.vita.code.live.awayWords
import dev.mako.vita.code.live.lasting
import dev.mako.vita.code.live.offerFile
import dev.mako.vita.code.live.rememberConnection
import dev.mako.vita.code.live.rememberTouchExploration
import dev.mako.vita.code.live.showAgent
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.PaneButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.PickedElement
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.allowsPreviewTunnel
import dev.mako.vita.protocol.hostOf
import dev.mako.vita.protocol.localPreviewAddress
import dev.mako.vita.protocol.loopbackAddress
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.portOf
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.webAddress
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A page that nobody looks at goes on through the tunnel. It ends after so long, which is time enough to look something up elsewhere. */
private const val StaysMs = 5 * 60_000L

/** Returns once the app has been out of sight for [millis] in a row in which it was not [needed]. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun Lifecycle.awaitAway(millis: Long, needed: () -> Boolean) {
    combine(currentStateFlow, snapshotFlow(needed)) { state, needs -> needs || state.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged().transformLatest { stays -> if (!stays) { delay(millis); emit(Unit) } }.first()
}

/** A page of a machine's localhost, loaded by this phone itself. */
@Composable
fun LocalPreviewScreen(route: Route.LocalPreview, chat: (@Composable (Route.Thread) -> Unit)? = null) {
    val navigator = LocalNavigator.current
    val connection = rememberConnection(route.environmentId)
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        if (connection == null) return@Box Notice(stringResource(R.string.live_preview_unavailable), stringResource(R.string.live_unpaired), action = stringResource(R.string.live_close), onAction = navigator::back)
        Preview(connection, route.threadId, remember { localPreviewAddress(route.url).orEmpty() }, chat)
    }
}

@Composable
private fun Preview(connection: EnvironmentConnection, threadId: String?, first: String, chat: (@Composable (Route.Thread) -> Unit)?) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = connection.saved.label
    val config by connection.config.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val shared = config == null || allowsPreviewTunnel(config)
    val missing = remember { TunnelRoute.missing() }

    var picking by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    fun picked(files: List<Uri>) {
        picking?.onReceiveValue(files.toTypedArray())
        picking = null
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked(it) }

    val exploring by rememberTouchExploration()
    var expanded by remember { mutableStateOf(true) }
    var address by rememberSaveable { mutableStateOf(first) }
    var page by remember { mutableStateOf<LocalPage?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val onTop = LocalOnTop.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val turn = remember { Mutex() }
    // The route applies to every page view of the app, so it is held only while this one is in front.
    LaunchedEffect(onTop, attempt, missing) {
        if (!onTop || missing != null) return@LaunchedEffect
        // The attempt before takes the route down when it ends, which may be only after this one has begun.
        turn.withLock {
            val tunnel = TunnelRoute(connection, graph.media)
            try {
                tunnel.engage()
                val shown = LocalPage(
                    context, "preview-${connection.id}", tunnel,
                    onPickFiles = { accept, several, callback ->
                        picking?.onReceiveValue(null)
                        picking = callback
                        if (several) many.launch(acceptedTypes(accept)) else one.launch(acceptedTypes(accept))
                    },
                    onFile = { file ->
                        navigator.offerFile(context, scope, file.name, file.mimeType, file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }, source = file.source, fetch = file.fetch)
                    },
                    onScrolled = { down -> expanded = !down },
                )
                page = shown
                if (address.isNotEmpty()) shown.load(address)
                lifecycle.awaitAway(StaysMs) { picking != null || shown.fetches > 0 }
            } finally {
                // The page goes first. Without the route its localhost would be this phone's.
                page?.let {
                    if (it.url.isNotEmpty()) address = it.url
                    it.close()
                }
                page = null
                tunnel.close()
            }
        }
        // It opens where it was as soon as somebody looks again.
        lifecycle.withStarted { attempt++ }
    }

    val shown = page
    if (shown != null) LifecycleStartEffect(shown) {
        shown.resume()
        onStopOrDispose { shown.pause() }
    }
    // Kept as the page goes along, so that it opens there again even after Android has ended the app.
    LaunchedEffect(shown) { if (shown != null) snapshotFlow { shown.url }.collect { if (it.isNotEmpty()) address = it } }
    val url = shown?.url?.ifEmpty { address } ?: address
    BackHandler(enabled = shown?.canGoBack == true) { shown?.back() }
    // A page that failed because the machine was away is worth another try once it is back.
    LaunchedEffect(link) { if (link == Link.Online && shown?.failure?.trouble == TunnelTrouble.Machine) shown.reload() }

    val online by graph.environments.online.collectAsStateWithLifecycle()
    val local = loopbackAddress(url) != null
    // The address stays as it is. The effect above loads it again once the computer is there.
    fun reconnect() = if (link == Link.Online) shown?.reload() ?: Unit else connection.wake()

    // A page that crashed has no view left to reload, so another one takes its place.
    fun reload() { if (shown?.crashed == true) attempt++ else shown?.reload() }

    // Somebody points at a part of the page. It takes no touch of its own until that is over.
    var pointing by remember(shown) { mutableStateOf<Pointing?>(null) }
    LaunchedEffect(url, shown?.failure, shown?.crashed) { pointing = null }
    BackHandler(enabled = pointing != null) { pointing = null }
    // Errors that were put away stay away until there are more of them.
    var put by remember(shown, shown?.visit) { mutableIntStateOf(0) }
    val errors = shown?.errors.orEmpty()

    var floating by remember(threadId) { mutableStateOf(false) }
    var automatic by remember(threadId) { mutableStateOf(false) }
    var baseline by remember(shown, url) { mutableStateOf<Bitmap?>(null) }
    var comparison by remember(shown, url) { mutableStateOf<Bitmap?>(null) }
    fun show(element: PickedElement? = null, withErrors: Boolean = false) {
        val picture = shown?.picture() ?: return navigator.toast(context.getString(R.string.live_show_failed))
        pointing = null
        val sight = Sight(picture, portOf(url)?.let { "localhost-$it" } ?: "page", url, element, errors, withErrors)
        val stay = threadId != null && chat != null && (element != null || baseline != null || automatic)
        navigator.showAgent(graph, connection, threadId, context.resources, sight, if (stay) ({ floating = true }) else null)
    }

    fun point(at: Pointing) = shown?.pick(at.x, at.y, at.around) { found ->
        when {
            pointing == null -> Unit
            found != null -> pointing = at.copy(element = found)
            // Nothing further out is no reason to lose what is chosen.
            at.around == 0 -> navigator.toast(context.getString(R.string.live_point_none))
        }
    } ?: Unit

    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    var streaming by remember { mutableStateOf(false) }
    // The computer's own browser can show the page where this phone's web view cannot.
    fun stream() {
        if (threadId == null || streaming) return
        streaming = true
        scope.launch {
            try {
                val tab = connection.call("preview.open", buildJsonObject { put("threadId", threadId); put("url", url); put("runtime", "server"); put("reveal", false) }).obj()?.get("tabId").str()
                navigator.replace(Route.Browser(connection.id, threadId, tab))
            } catch (error: IOException) {
                navigator.toast(context.getString(R.string.live_not_connected_to, name))
            } catch (error: RpcException) {
                navigator.toast(error.message ?: context.getString(R.string.live_preview_unavailable))
            } finally {
                streaming = false
            }
        }
    }

    val miniature = floating && threadId != null && chat != null && shown?.ask == null && shown?.failure == null && shown?.crashed == false
    LaunchedEffect(shown?.ask, shown?.failure, shown?.crashed) {
        if (shown?.ask != null || shown?.failure != null || shown?.crashed == true) {
            comparison = null
            floating = false
        }
    }
    val comparing = comparison != null && baseline != null
    LaunchedEffect(shown, threadId, url, local, shown?.failure, shown?.loaded) {
        if (threadId != null && shown != null && shown.loaded == url && local && shown.failure == null && !shown.crashed) {
            graph.previewReturns.remember(connection, threadId, url)
        }
    }
    LaunchedEffect(automatic, threadId, shown, onTop) {
        if (!automatic || threadId == null || shown == null || !onTop) return@LaunchedEffect
        val refresh = PreviewRefresh()
        connection.shell.map { it.threads[threadId] }.filterNotNull().collect { row ->
            val completed = (row.activityRunStatus ?: row.status) == "completed" &&
                row.latestRunCompletedAt != null && !row.latestRunStopRequested &&
                row.pendingBackgroundTasks.none { it.kind == "subagent" || it.awaited }
            if (refresh.update(row.activeRunId, row.latestRunId, completed) &&
                shown.ask == null && !shown.crashed && shown.failure == null && link == Link.Online &&
                pointing == null && comparison == null && picking == null && loopbackAddress(shown.url) != null) shown.reload()
        }
    }
    if (miniature && threadId != null && chat != null) chat(Route.Thread(connection.id, threadId))
    BackHandler(enabled = miniature || comparing) { floating = false; comparison = null }
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        val panel = if (miniature) Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 10.dp)
            .widthIn(max = 380.dp).fillMaxWidth(.56f).fillMaxHeight(.38f).clip(Shapes.tile)
            .background(Vita.colors.ground) else Modifier.fillMaxSize().padding(bottom = Resting)
        Box(panel) {
            if (shown != null && !shown.crashed) key(shown) { AndroidView({ shown.view }, Modifier.fillMaxSize()) }
            val before = baseline
            val after = comparison
            if (before != null && after != null) {
                PreviewCompare(before, after)
                Chip(stringResource(R.string.live_close), Modifier.align(Alignment.TopEnd).padding(8.dp)) { comparison = null }
            }
            if (miniature) Chip(stringResource(R.string.live_full_page), Modifier.align(Alignment.TopEnd).padding(6.dp)) { floating = false }
            pointing?.let { now -> PointLayer(now) { x, y -> point(Pointing(x, y)) } }
            val failure = shown?.failure
            when {
                missing != null -> Cover {
                    val streams = threadId != null && scopes.allow(Scope.PreviewOperate) && remember(descriptor) { connection.runsBrowser() }
                    Notice(stringResource(R.string.live_no_localhost), stringResource(missing), action = if (streams) stringResource(R.string.live_open_streamed) else null) { stream() }
                }
                local && !shared -> Cover { Notice(stringResource(R.string.live_not_shared, name), stringResource(R.string.live_not_shared_detail)) }
                shown == null -> Waiting(stringResource(R.string.live_opening_page))
                shown.crashed -> Cover { Notice(stringResource(R.string.live_page_crashed), stringResource(R.string.live_page_crashed_detail), action = stringResource(R.string.live_try_again)) { reload() } }
                failure != null -> Cover {
                    when (failure.trouble) {
                        TunnelTrouble.Port -> Notice(
                            stringResource(R.string.live_cannot_reach, hostOf(failure.url)), stringResource(R.string.live_nothing_listening, "${portOf(failure.url)}", name),
                            action = stringResource(R.string.live_try_again), onAction = shown::reload,
                        )
                        TunnelTrouble.Disabled -> Notice(stringResource(R.string.live_not_shared, name), stringResource(R.string.live_not_shared_detail))
                        TunnelTrouble.Outdated -> Notice(
                            stringResource(R.string.live_update_computer, name), stringResource(R.string.live_update_computer_detail), action = stringResource(R.string.live_try_again), onAction = shown::reload,
                        )
                        TunnelTrouble.Machine -> Notice(
                            stringResource(R.string.live_not_connected_to, name), stringResource(R.string.live_not_connected_to_detail), action = stringResource(R.string.live_reconnect), onAction = { reconnect() },
                        )
                        null -> Notice(stringResource(R.string.live_cannot_reach, hostOf(failure.url)), failure.message, action = stringResource(R.string.live_try_again), onAction = shown::reload)
                    }
                }
            }
        }
    }
    if (miniature || comparing) return
    val menus = LocalMenus.current
    val origin = rememberOrigin(30.dp, 0.dp)
    val ready = shown != null && !shown.crashed && shown.failure == null && missing == null
    PageDock {
        Column(Modifier.menuOrigin(origin)) {
            Asked(shown?.ask) { ask -> PageDialog(ask.dialog, canAnswer = true, onAnswer = ask.answer) }
            // Where a notice fills the page, that says it already.
            val away = lasting(link != Link.Online && missing == null && shown != null && shown.failure == null && !shown.crashed)
            val pause = if (!away) null else Standstill(awayWords(link, online, name), portOf(url)?.takeIf { local }?.let { stringResource(R.string.live_port_kept, "$it") }, retries = online && link != Link.Off)
            Asked(pause, scrolls = false) { StandstillRow(it, { reconnect() }) }
            Asked(pointing, scrolls = false) { PointRow(it, onAround = { point(it.copy(around = it.around + 1)) }, onCancel = { pointing = null }) { element -> show(element) } }
            Asked(errors.takeIf { ready && pointing == null && it.size > put }, scrolls = false) { ErrorsRow(it.size, onHide = { put = it.size }) { show(withErrors = true) } }
            BrowserBar(
                url = url, machine = name.takeIf { local }, linked = link == Link.Online, expanded = expanded || pointing != null || away || shown?.failure != null || shown == null || exploring, onExpand = { expanded = true },
                editable = shown != null, canGoBack = shown?.canGoBack == true, onClose = navigator::back,
                onBack = { shown?.back() }, onReload = { reload() },
                onShow = if (!ready) null else ({
                    menus.open(
                        Menu(
                            MenuHead(context.getString(R.string.live_show_agent)),
                            groups = listOf(listOfNotNull(
                                Act(context.getString(R.string.live_show_picture), icon = Icons.Pictures) { show() },
                                Act(context.getString(R.string.live_point), icon = Icons.Frame) { pointing = Pointing() },
                                if (errors.isEmpty()) null else Act(context.resources.getQuantityString(R.plurals.live_page_errors, errors.size, errors.size), icon = Icons.Info) { show(withErrors = true) },
                            ), listOfNotNull(
                                if (threadId == null || chat == null) null else Act(context.getString(R.string.live_float_chat), icon = Icons.Frame) { floating = true },
                                if (threadId == null) null else Act(context.getString(if (automatic) R.string.live_stop_refresh else R.string.live_refresh_task), icon = Icons.Refresh) { automatic = !automatic },
                                Act(context.getString(R.string.live_save_before), icon = Icons.Pictures) {
                                    baseline = shown?.comparisonFrame()
                                    navigator.toast(context.getString(if (baseline == null) R.string.live_show_failed else R.string.live_before_after))
                                },
                                if (baseline == null) null else Act(context.getString(R.string.live_compare_before), icon = Icons.Frame) {
                                    comparison = shown?.comparisonFrame()
                                    if (comparison == null) navigator.toast(context.getString(R.string.live_show_failed))
                                },
                                if (baseline == null) null else Act(context.getString(R.string.live_clear_before), icon = Icons.Close) { baseline = null },
                            )),
                        ),
                        origin,
                    )
                }),
                onSubmit = { typed ->
                    // Another site's address is handed to the phone's browser by the page.
                    val next = webAddress(typed)?.let { loopbackAddress(it) ?: it }
                    if (next == null) navigator.toast(context.getString(R.string.live_not_an_address)) else shown?.load(next)
                    if (next != null && shown?.crashed == true && loopbackAddress(next) != null) reload()
                },
            ) { PaneButton() }
        }
    }
}
