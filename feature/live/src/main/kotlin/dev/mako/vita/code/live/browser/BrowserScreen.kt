package dev.mako.vita.code.live.browser

import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.live.lasting
import dev.mako.vita.code.live.awayWords
import dev.mako.vita.code.live.StandstillRow
import dev.mako.vita.code.live.Standstill
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import dev.mako.vita.protocol.hostOf
import androidx.compose.ui.semantics.heading
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.dockPadding
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PreviewStream
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.media
import dev.mako.vita.code.data.previewTabs
import dev.mako.vita.code.live.ConnectionNotice
import dev.mako.vita.code.live.LiveIcons
import dev.mako.vita.code.live.Notice
import dev.mako.vita.code.live.Sight
import dev.mako.vita.code.live.showAgent
import dev.mako.vita.code.live.Offer
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.Waiting
import dev.mako.vita.code.live.appInFront
import dev.mako.vita.code.live.clipboardText
import dev.mako.vita.code.live.copyText
import dev.mako.vita.code.live.failure
import dev.mako.vita.code.live.mimeTypeOf
import dev.mako.vita.code.live.offerFile
import dev.mako.vita.code.live.rememberConnection
import dev.mako.vita.code.live.rememberTouchExploration
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.PaneButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.PreviewChooser
import dev.mako.vita.protocol.PreviewControl
import dev.mako.vita.protocol.PreviewInput
import dev.mako.vita.protocol.PreviewTab
import dev.mako.vita.protocol.PreviewTabs
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.previewPdf
import dev.mako.vita.protocol.webAddress
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

/** The browser tabs a machine runs for a thread. */
@Composable
fun BrowserScreen(route: Route.Browser) {
    val navigator = LocalNavigator.current
    val connection = rememberConnection(route.environmentId)
    val onTop = LocalOnTop.current
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        if (connection == null) return@Box Notice(stringResource(R.string.live_browser_unavailable), stringResource(R.string.live_unpaired), action = stringResource(R.string.live_close), onAction = navigator::back)
        val tabs by remember(connection, route.threadId) { connection.previewTabs(route.threadId) }.collectAsStateWithLifecycle(PreviewTabs.State())
        val link by connection.link.collectAsStateWithLifecycle()
        var chosen by rememberSaveable { mutableStateOf(route.tabId) }
        val tab = tabs.tabs.find { it.tabId == chosen } ?: tabs.latest
        LaunchedEffect(tab?.tabId) { if (tab != null) chosen = tab.tabId }
        LaunchedEffect(onTop, tabs.loaded, tabs.tabs.isEmpty()) { if (onTop && tabs.loaded && tabs.tabs.isEmpty()) navigator.back() }
        if (tab != null) {
            key(tab.tabId) { StreamedTab(connection, tab, tabs.tabs) { chosen = it } }
        } else {
            if (link == Link.Online) Waiting(stringResource(R.string.live_connecting_browser)) else ConnectionNotice(connection, Modifier.padding(dockPadding(0.dp)))
            PageDock { BrowserBar("", true, {}, false, false, navigator::back, {}, {}, {}) }
        }
    }
}

@Composable
private fun StreamedTab(connection: EnvironmentConnection, tab: PreviewTab, tabs: List<PreviewTab>, onTab: (String) -> Unit) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val stream = remember { PreviewStream(connection, graph.media, tab.threadId, tab.tabId, interactive = true) }
    val watched = LocalOnTop.current && appInFront()
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(stream, watched, attempt) { if (watched) stream.run() }

    val phase by stream.phase.collectAsStateWithLifecycle()
    val control by stream.control.collectAsStateWithLifecycle()
    val chooser by stream.chooser.collectAsStateWithLifecycle()
    val select by stream.select.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val online by graph.environments.online.collectAsStateWithLifecycle()
    val mine = control?.mine == true
    // Kept while nobody has control because the stream starts over. The page would change its size and back again.
    var watching by remember { mutableStateOf(false) }
    control?.let { if (watching == it.mine) watching = !it.mine }
    val ready = phase == PreviewStream.Phase.Live && mine
    val pdf = remember(tab.url) { previewPdf(tab.url, connection.baseUrl) }
    // The phone draws a document itself, so it has to fetch it anew along with the page.
    var reloads by remember { mutableIntStateOf(0) }

    BackHandler(enabled = watched && ready && link == Link.Online && tab.canGoBack && control?.dialog == null) {
        if (!stream.send(PreviewInput.history(-1))) navigator.back()
    }

    fun paste() {
        scope.launch {
            val text = context.clipboardText()
            if (text == null) navigator.toast(resources.getString(R.string.live_clipboard_empty)) else stream.send(PreviewInput.text(text))
        }
    }

    var sending by remember { mutableStateOf(emptySet<String>()) }
    suspend fun answer(chooser: PreviewChooser, files: List<Uri>) {
        sending += chooser.id
        try {
            stream.upload(chooser, files.map { uri -> uri.fileName(context) to UriBody(context, uri) })
        } catch (error: IOException) {
            // The page's picker stays open after a refusal, so the offer does too.
            navigator.toast(context.failure(context.getString(R.string.live_cannot_send_files), error))
        } finally {
            sending -= chooser.id
        }
    }
    // Android's picker covers the app, which ends the stream and the page's question with it. Once the stream is back
    // the page asks again under a new id, and that is the question the files answer. It comes together with control.
    // One that comes later is another question, which these files were not chosen for.
    fun picked(files: List<Uri>) {
        if (files.isEmpty()) return
        scope.launch {
            val asked = withTimeoutOrNull(BackAgainMs) {
                stream.control.first { it?.mine == true }
                withTimeoutOrNull(AskedAgainMs) { stream.chooser.filterNotNull().first() }
            }
            if (asked == null) navigator.toast(resources.getString(R.string.live_cannot_send_files)) else answer(asked, files)
        }
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked(it) }

    var expanded by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf(false) }
    val exploring by rememberTouchExploration()
    val view = remember {
        PageView(context, stream).apply {
            onTouched = { if (stream.control.value?.mine == true) expanded = false }
            onScrolled = { down -> expanded = !down }
            onPaste = { paste() }
        }
    }
    LaunchedEffect(view) { stream.frame.collect(view::show) }
    LaunchedEffect(view) { stream.viewport.collect(view::setPage) }
    // Control comes back before the first new picture. Until that is there a finger would act on an old one.
    LaunchedEffect(view, ready) { view.setMine(ready) }
    LaunchedEffect(view) {
        stream.events.collect { event ->
            when (event) {
                is PreviewStream.Event.Clipboard -> context.copyText(event.text)
                is PreviewStream.Event.Pointer -> view.point(event.pointer, stream.control.value?.controller == "agent")
                is PreviewStream.Event.Probe -> view.answered(event.probe)
                is PreviewStream.Event.Download -> navigator.offerFile(
                    context, scope, event.file.fileName, mimeTypeOf(event.file.fileName), Formatter.formatShortFileSize(context, event.file.sizeBytes), saving = graph.scope,
                ) { out -> stream.download(event.file.id).use { response -> withContext(Dispatchers.IO) { response.body.byteStream().copyTo(out) } } }
            }
        }
    }
    LaunchedEffect(select?.id) { select?.let { navigator.chooseOption(stream, it.id) } }

    // A picture that was there stays while the stream starts over. It gives way only where the user has to do something first.
    val picture by stream.frame.collectAsStateWithLifecycle()
    var bare by remember { mutableStateOf(true) }
    LaunchedEffect(phase, link, picture != null) {
        bare = when {
            phase != PreviewStream.Phase.Connecting -> false
            picture == null -> true
            link is Link.Off || link is Link.Blocked -> { delay(600); true }
            else -> false
        }
    }
    val starting = phase == PreviewStream.Phase.Connecting
    val still = lasting(picture != null && !bare && (starting || link != Link.Online && phase == PreviewStream.Phase.Live))
    val light = animateFloatAsState(if (still && starting) 0.45f else 1f, Springs.settle(), label = "page light")

    var room by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(room) {
        if (room == IntSize.Zero) return@LaunchedEffect
        // Turning the phone and opening the keyboard pass through many sizes. The page only needs the last one.
        if (stream.viewport.value != null) delay(150)
        with(density) { stream.resize(room.width.toDp().value.toInt(), room.height.toDp().value.toInt(), density.density) }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .then(if (editing || control?.dialog != null) Modifier else Modifier.imePadding())
                .padding(bottom = if (watching) Watching else Resting).onSizeChanged { room = it },
        ) {
            AndroidView({ view }, Modifier.fillMaxSize().graphicsLayer { alpha = light.value })
            if (pdf != null) PdfPages(pdf, graph.environments.http, PaddingValues(bottom = 48.dp), round = reloads)
            when (val now = phase) {
                PreviewStream.Phase.Live -> Unit
                PreviewStream.Phase.Connecting -> if (bare) Cover { if (link == Link.Online) Waiting(stringResource(R.string.live_connecting_browser)) else ConnectionNotice(connection) }
                PreviewStream.Phase.Gone -> Cover { Notice(stringResource(R.string.live_tab_closed), stringResource(R.string.live_tab_closed_detail, connection.saved.label)) }
                is PreviewStream.Phase.Broken -> Cover { Notice(stringResource(R.string.live_cannot_show_tab), now.detail ?: stringResource(now.trouble.sentence), action = stringResource(R.string.live_reconnect)) { attempt++ } }
                is PreviewStream.Phase.Setup -> Cover {
                    Notice(stringResource(R.string.live_needs_setup, connection.saved.label), now.need.message, action = stringResource(R.string.live_try_again), extra = { Command(now.need.command) }) { attempt++ }
                }
            }
        }
    }
    val menus = LocalMenus.current
    val origin = rememberOrigin(30.dp, 0.dp)
    PageDock {
        Column(Modifier.menuOrigin(origin)) {
            val dialog = control?.dialog
            Asked(dialog) { PageDialog(it, mine) { accept, text, password -> stream.send(PreviewInput.dialog(it, accept, text, password)) } }
            Asked(chooser.takeIf { dialog == null && mine }) {
                FileCard(it, busy = it.id in sending, onCancel = { scope.launch { answer(it, emptyList()) } }) { types -> if (it.multiple) many.launch(types) else one.launch(types) }
            }
            val pause = if (!still) null else Standstill(
                if (link == Link.Online) stringResource(R.string.live_reconnecting) else awayWords(link, online, connection.saved.label),
                // Until the stream itself is gone the page still hears what is done to it.
                if (starting) stringResource(R.string.live_input_paused) else null, retries = link != Link.Online && online,
            )
            Asked(pause, scrolls = false) { StandstillRow(it, connection::wake) }
            Asked(control.takeIf { phase == PreviewStream.Phase.Live && !mine }, scrolls = false) { ControlRow(it) { stream.send(PreviewInput.TakeControl) } }
            BrowserBar(
                url = tab.url, expanded = expanded || !ready || still || editing || exploring, onExpand = { expanded = true },
                editable = ready, canGoBack = tab.canGoBack, onClose = navigator::back,
                onBack = { stream.send(PreviewInput.history(-1)) }, onReload = { reloads++; stream.send(PreviewInput.Reload) },
                onSubmit = { typed ->
                    val address = webAddress(typed)
                    if (address == null) navigator.toast(resources.getString(R.string.live_not_an_address)) else stream.send(PreviewInput.navigate(address))
                },
                onEditing = { editing = it },
            ) {
                if (tabs.size > 1) IconButton(LiveIcons.Tabs, pluralStringResource(R.plurals.live_tabs_count, tabs.size, tabs.size)) {
                    view.hideKeyboard()
                    menus.open(Menu(MenuHead(resources.getString(R.string.live_tabs)), groups = listOf(tabs.map { tabChoice(it, tab.tabId, onTab) })), origin)
                }
                PaneButton()
                IconButton(Icons.More, stringResource(R.string.live_tab_options)) {
                    view.hideKeyboard()
                    menus.open(
                        tabMenu(
                            TabActions(connection, navigator, resources, graph.scope, tab.threadId, tab.tabId), tab, live = phase == PreviewStream.Phase.Live, canOperate = scopes.allow(Scope.PreviewOperate),
                            onPaste = if (ready) ({ paste() }) else null, onRelease = if (ready) ({ stream.send(PreviewInput.ReleaseControl) }) else null, onReload = { reloads++ },
                            onShow = picture?.let { { navigator.showAgent(graph, connection, tab.threadId, resources, Sight(it, hostOf(tab.url).ifEmpty { "page" }, tab.url)) } },
                        ),
                        origin,
                    )
                }
            }
        }
    }
}

internal fun tabChoice(tab: PreviewTab, current: String, onTab: (String) -> Unit) =
    Act(tab.title, hostOf(tab.url).ifEmpty { null }, LiveIcons.Tabs, chosen = tab.tabId == current) { onTab(tab.tabId) }

private val PreviewStream.Trouble.sentence: Int
    get() = when (this) {
        PreviewStream.Trouble.TooSlow -> R.string.live_tab_too_slow
        PreviewStream.Trouble.Unavailable -> R.string.live_tab_no_browser
        PreviewStream.Trouble.Refused -> R.string.live_tab_refused
    }

/** Hides what is underneath until there is something to show. */
@Composable
internal fun Cover(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { content() }

@Composable
private fun Command(command: String) {
    val context = LocalContext.current
    Row(
        Modifier.padding(horizontal = 24.dp).press(label = stringResource(R.string.live_copy)) { context.copyText(command) }.background(Vita.colors.raised, Shapes.tile).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(command, Vita.type.code, Modifier.weight(1f, fill = false))
        Icon(Icons.Copy, size = 18.dp, color = Vita.colors.muted)
    }
}

/** What stands in the bar above the address. A long question scrolls, so its answers stay in reach. */
@Composable
private fun Question(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 18.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

@Composable
private fun ControlRow(control: PreviewControl?, onTake: () -> Unit) {
    val busy = control?.controller == "agent"
    Offer(
        { Text(control.label(), Vita.type.label, Modifier.padding(vertical = 8.dp), color = if (busy) Vita.colors.iris else Vita.colors.muted) },
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp),
    ) {
        if (control?.canOperate == true) {
            val free = control.controller != "another-viewer"
            Button(stringResource(R.string.live_take_control), Modifier.padding(vertical = 4.dp), Tone.Primary, enabled = free, onClick = onTake)
        }
    }
}

/** A dialog the page opened. The page stands still until it is answered. */
@Composable
internal fun PageDialog(dialog: PreviewControl.Dialog, canAnswer: Boolean, modifier: Modifier = Modifier, onAnswer: (accept: Boolean, text: String, password: String) -> Unit) = Question(modifier) {
    val id = dialog.authChallengeId ?: dialog.dialogId ?: dialog.message
    var text by remember(id) { mutableStateOf(if (dialog.type == "prompt") dialog.defaultValue else "") }
    var password by remember(id) { mutableStateOf("") }
    Text(dialog.message.ifEmpty { stringResource(R.string.live_page_asks) }, Vita.type.body, Modifier.padding(horizontal = 8.dp))
    if (!canAnswer) return@Question Text(stringResource(R.string.live_take_control_first), Vita.type.small, Modifier.padding(horizontal = 8.dp), color = Vita.colors.muted)
    if (dialog.type == "prompt") TextBox(text, { text = it }, stringResource(R.string.live_response))
    if (dialog.type == "auth") {
        TextBox(text, { text = it }, stringResource(R.string.live_username), keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email))
        SecretBox(password, { password = it }, stringResource(R.string.live_password))
    }
    val accept = stringResource(if (dialog.type == "auth") R.string.live_sign_in else R.string.live_accept)
    if (dialog.type == "alert") Button(accept, Modifier.fillMaxWidth()) { onAnswer(true, text, password) }
    else ButtonPair(
        back = { Button(stringResource(R.string.live_dismiss), it, Tone.Quiet) { onAnswer(false, "", "") } },
        ahead = { Button(accept, it) { onAnswer(true, text, password) } },
    )
}

@Composable
private fun FileCard(chooser: PreviewChooser, busy: Boolean, onCancel: () -> Unit, onChoose: (types: Array<String>) -> Unit) = Question(Modifier) {
    val types = remember(chooser.accept) { acceptedTypes(chooser.accept) }
    Text(if (busy) stringResource(R.string.live_sending) else if (chooser.multiple) stringResource(R.string.live_page_asks_files) else stringResource(R.string.live_page_asks_file), Vita.type.body, Modifier.padding(horizontal = 8.dp))
    ButtonPair(
        back = { Button(stringResource(R.string.live_cancel), it, Tone.Quiet, enabled = !busy, onClick = onCancel) },
        ahead = { Button(stringResource(if (chooser.multiple) R.string.live_choose_files else R.string.live_choose_file), it, enabled = !busy) { onChoose(types) } },
    )
}

/** A web page's list of accepted files as the types Android's picker knows. */
internal fun acceptedTypes(accept: String): Array<String> = accept.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    .map { if (it.startsWith('.')) mimeTypeOf("file$it") else it }.filter { '/' in it && it != "application/octet-stream" }.distinct()
    .toTypedArray().ifEmpty { arrayOf("*/*") }

private fun Uri.fileName(context: android.content.Context): String =
    context.contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"

/** Reads a picked file while it is being sent, so its size does not matter. */
private class UriBody(private val context: android.content.Context, private val uri: Uri) : RequestBody() {
    override fun contentType() = (context.contentResolver.getType(uri) ?: "application/octet-stream").toMediaTypeOrNull()
    override fun writeTo(sink: BufferedSink) {
        (context.contentResolver.openInputStream(uri) ?: throw IOException(context.getString(R.string.live_cannot_read_file))).source().use(sink::writeAll)
    }
}

/** A choice list of the page, shown as one of the phone's own. */
private fun Navigator.chooseOption(stream: PreviewStream, id: String) = sheet { close ->
    val menu by stream.select.collectAsStateWithLifecycle()
    val now = remember { menu }
    LaunchedEffect(menu?.id) { if (menu?.id != id) close() }
    DisposableEffect(Unit) { onDispose { if (stream.select.value?.id == id) stream.closeSelect() } }
    if (now != null) Column(Modifier.padding(top = 8.dp, bottom = 20.dp)) {
        Text(stringResource(R.string.live_choose_option), Vita.type.title, Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp).semantics { heading() })
        LazyColumn(Modifier.weight(1f, fill = false)) {
            itemsIndexed(now.options) { index, option ->
                ValueRow(option.label, enabled = !option.disabled, chosen = index == now.selectedIndex) {
                    stream.send(PreviewInput.select(id, index))
                    stream.closeSelect()
                }
            }
        }
    }
}

/** How long chosen files wait for the stream to come back with control, and then for the page to ask again. */
private const val BackAgainMs = 15_000L
private const val AskedAgainMs = 2_000L

/** What the page always leaves free at the bottom, enough for the bar at its smallest and most of its shade. */
internal val Resting = 68.dp

/** Without control the bar and the offer to take it stay, so the page makes room for both. */
private val Watching = 156.dp
