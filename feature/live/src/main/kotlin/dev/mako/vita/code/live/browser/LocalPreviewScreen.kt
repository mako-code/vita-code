package dev.mako.vita.code.live.browser

import android.net.Uri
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
fun LocalPreviewScreen(route: Route.LocalPreview) {
    val navigator = LocalNavigator.current
    val connection = rememberConnection(route.environmentId)
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        if (connection == null) return@Box Notice(stringResource(R.string.live_preview_unavailable), stringResource(R.string.live_unpaired), action = stringResource(R.string.live_close), onAction = navigator::back)
        Preview(connection, route.threadId, remember { localPreviewAddress(route.url).orEmpty() })
    }
}

@Composable
private fun Preview(connection: EnvironmentConnection, threadId: String?, first: String) {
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

    fun show(element: PickedElement? = null, withErrors: Boolean = false) {
        val picture = shown?.picture() ?: return navigator.toast(context.getString(R.string.live_show_failed))
        pointing = null
        navigator.showAgent(graph, connection, threadId, context.resources, Sight(picture, portOf(url)?.let { "localhost-$it" } ?: "page", url, element, errors, withErrors))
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

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(bottom = Resting)) {
            if (shown != null && !shown.crashed) key(shown) { AndroidView({ shown.view }, Modifier.fillMaxSize()) }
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
