package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.live.FoldingBar
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.TerminalAccess
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.TerminalList
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.terminals
import dev.mako.vita.code.live.ConnectionNotice
import dev.mako.vita.code.live.ConnectionStrip
import dev.mako.vita.code.live.Notice
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.RestingDock
import dev.mako.vita.code.live.ThreadPlace
import dev.mako.vita.code.live.Waiting
import dev.mako.vita.code.live.appInFront
import dev.mako.vita.code.live.clipboardText
import dev.mako.vita.code.live.copyText
import dev.mako.vita.code.live.openAddress
import dev.mako.vita.code.live.rememberConnection
import dev.mako.vita.code.live.rememberThreadPlace
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.NumberDial
import dev.mako.vita.code.ui.PaneButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.halfPoints
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.DefaultTerminalId
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.ModifiedInput
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TerminalGrid
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.TerminalModifier
import dev.mako.vita.protocol.TerminalSummary
import dev.mako.vita.protocol.fallbackTerminal
import dev.mako.vita.protocol.firstTerminal
import dev.mako.vita.protocol.folderName
import dev.mako.vita.protocol.hostPlatform
import dev.mako.vita.protocol.modifiedInput
import dev.mako.vita.protocol.nextTerminalId
import dev.mako.vita.protocol.terminalOrder
import dev.mako.vita.protocol.terminalRecord
import dev.mako.vita.protocol.terminalStatusLabel
import dev.mako.vita.protocol.terminalTitle
import java.text.NumberFormat
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** A terminal of a thread: the running one, or the one asked for. */
@Composable
fun TerminalScreen(route: Route.Terminal) {
    val navigator = LocalNavigator.current
    val connection = rememberConnection(route.environmentId)
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        if (connection == null) {
            Bare(navigator::back) { Notice(stringResource(R.string.live_thread_unavailable), stringResource(R.string.live_unpaired)) }
            return@Box
        }
        val scopes by connection.scopes.collectAsStateWithLifecycle()
        val access by connection.terminalAccess.collectAsStateWithLifecycle()
        val link by connection.link.collectAsStateWithLifecycle()
        val place = rememberThreadPlace(connection, route.threadId)
        val canRead = scopes.allow(Scope.TerminalRead)
        val canOperate = scopes.allow(Scope.TerminalOperate)
        val list by remember(connection, canRead) { if (canRead) connection.terminals() else flowOf(TerminalList()) }
            .collectAsStateWithLifecycle(TerminalList())
        val sessions = if (canRead) list.of(route.threadId) else null

        // Chosen once. What is shown must not change under the user because another terminal came or went.
        var terminalId by rememberSaveable { mutableStateOf(route.terminalId) }
        if (terminalId == null && scopes != null) {
            if (sessions != null) terminalId = firstTerminal(sessions, canOperate) ?: DefaultTerminalId.takeIf { canOperate }
            else if (canOperate && (!canRead || list.error != null)) terminalId = DefaultTerminalId
        }
        // Put away once, the keys stay away for the other terminals as well, until somebody types.
        var folded by rememberSaveable { mutableStateOf(false) }
        val shown = terminalId
        val root = (place as? ThreadPlace.Found)?.project?.workspaceRoot
        when {
            scopes == null && link != Link.Online -> Bare(navigator::back) { ConnectionNotice(connection) }
            scopes == null -> Bare(navigator::back) { Waiting(stringResource(R.string.live_checking_access)) }
            !canRead && !canOperate -> Bare(navigator::back) {
                Notice(stringResource(R.string.live_no_terminal_access), stringResource(R.string.live_no_terminal_access_detail, connection.saved.label))
            }
            place == ThreadPlace.Loading -> Bare(navigator::back) { if (link == Link.Online) Waiting(stringResource(R.string.live_opening_terminal)) else ConnectionNotice(connection) }
            place == ThreadPlace.Missing -> Bare(navigator::back) { Notice(stringResource(R.string.live_thread_unavailable), stringResource(R.string.live_thread_deleted, connection.saved.label)) }
            root == null -> Bare(navigator::back) { Notice(stringResource(R.string.live_terminal_unavailable), stringResource(R.string.live_no_folder)) }
            shown == null && list.error != null -> Bare(navigator::back) { Notice(stringResource(R.string.live_cannot_load_terminals), list.error.orEmpty()) }
            shown == null && sessions == null -> Bare(navigator::back) { if (link == Link.Online) Waiting(stringResource(R.string.live_loading_terminals)) else ConnectionNotice(connection) }
            shown == null -> Bare(navigator::back) { Notice(stringResource(R.string.live_no_terminals), stringResource(R.string.live_no_terminals_detail)) }
            else -> key(access, route.threadId, shown) {
                val found = place as ThreadPlace.Found
                ActiveTerminal(
                    connection, access, route.threadId, shown, sessions, listKnown = sessions != null || !canRead || list.error != null,
                    canOperate = canOperate, root = root, worktree = found.worktree, project = found.project?.title.orEmpty(),
                    onSwitch = { terminalId = it }, folded = folded, onFold = { folded = it },
                )
            }
        }
    }
}

private val LineClear = 22.dp

/** A state without a terminal still has a way back. */
@Composable
private fun Bare(onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        IconButton(Icons.Back, stringResource(R.string.live_back), Modifier.padding(start = 6.dp, top = 4.dp), onClick = onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveTerminal(
    connection: EnvironmentConnection,
    access: TerminalAccess,
    threadId: String,
    terminalId: String,
    sessions: List<TerminalSummary>?,
    listKnown: Boolean,
    canOperate: Boolean,
    root: String,
    worktree: String?,
    project: String,
    onSwitch: (String) -> Unit,
    folded: Boolean,
    onFold: (Boolean) -> Unit,
) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val onTop by rememberUpdatedState(LocalOnTop.current)
    val summary = sessions?.find { it.terminalId == terminalId }
    val title = summary?.title ?: terminalTitle(terminalId)
    val latestSessions by rememberUpdatedState(sessions)
    val switch by rememberUpdatedState(onSwitch)

    var ended by remember { mutableStateOf(false) }
    val memory = remember { TerminalMemory.of(access, threadId, terminalId) }
    val session = remember {
        TerminalSession(connection, threadId, terminalId, memory, scope, onExit = { ended = true }, onRestart = { ended = false })
    }
    DisposableEffect(memory) {
        TerminalMemory.hold(memory)
        onDispose { TerminalMemory.release(memory) }
    }
    // A shell that ends behind another screen waits, so that screen is not pulled away.
    LaunchedEffect(ended, LocalOnTop.current) {
        if (!ended || !onTop) return@LaunchedEffect
        val next = fallbackTerminal(latestSessions.orEmpty(), terminalId)
        if (next != null) switch(next) else navigator.back()
    }

    val asked = remember { access.take(threadId, terminalId) }
    // The script is handed over once, and its page is wanted for as long as its terminal is shown.
    val preview by rememberSaveable { mutableStateOf(asked?.preview) }
    val opensPreview = rememberSaveable { asked?.opensPreview == true }
    // Resolved once. A terminal keeps its folder even if the thread moves to another one.
    var place by remember { mutableStateOf(asked) }
    if (place == null && listKnown) {
        place = if (summary != null) TerminalLaunch(summary.cwd.ifEmpty { root }, summary.worktreePath) else TerminalLaunch(worktree ?: root, worktree)
    }
    // A phone that is put away lets go. The computer fits the shell to the smallest screen, and nobody reads this one.
    val front = appInFront()
    LaunchedEffect(session, canOperate, place, front) {
        if (!front) return@LaunchedEffect
        val launch = place
        if (!canOperate) session.observe() else if (launch != null) session.operate(launch, scripted = asked != null)
    }

    val state by session.state.collectAsStateWithLifecycle()
    val refusal by session.refusal.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val host by rememberUpdatedState(remember(descriptor) { hostPlatform(descriptor?.platform?.os, connection.saved.label) })

    var held by remember { mutableStateOf<TerminalModifier?>(null) }
    val room = remember { mutableIntStateOf(Int.MAX_VALUE) }
    var selecting by remember { mutableStateOf(false) }

    fun paste() {
        held = null
        session.paste { context.clipboardText().also { if (it == null) navigator.toast(resources.getString(R.string.live_clipboard_empty)) } }
    }

    fun input(data: String) {
        val modifier = held
        held = null
        when (val next = if (modifier == null) ModifiedInput.Write(data) else modifiedInput(data, modifier, host)) {
            ModifiedInput.Paste -> paste()
            is ModifiedInput.Write -> session.write(next.data)
        }
    }

    val appearance = Vita.appearance
    val textSize = appearance.terminalSize
    val latestSize by rememberUpdatedState(textSize)
    fun stepSize(steps: Int) {
        graph.prefs[AppearancePrefs.terminalSize] = (latestSize + steps * 0.5f).coerceIn(AppearancePrefs.TerminalSizes.first / 2f, AppearancePrefs.TerminalSizes.last / 2f)
    }

    val view = remember {
        TerminalView(context, scope).apply {
            this.host = object : TerminalHost {
                override fun input(data: String) = input(data)
                override fun mouse(data: String) = session.write(data)
                override fun paste() = paste()
                override fun copied(text: String) = context.copyText(text)
                override fun measured(grid: TerminalGrid) = session.measured(grid)
                override fun openLink(url: String) = openAddress(context, navigator, connection, url, threadId)
                override fun stepTextSize(steps: Int) = stepSize(steps)
            }
            onFill = { room.intValue = it }
            onSelecting = { selecting = it }
        }
    }
    BackHandler(selecting && onTop) { view.clearSelection() }
    val colors = Vita.colors
    val meslo = Vita.type.meslo
    val font = remember(appearance.codeFont, meslo) { terminalFont(context.resources, appearance.codeFont, meslo) }
    val textPixels = with(density) { textSize.sp.toPx() }

    val ime = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val bars = WindowInsets.navigationBars
    val keyboardUp by remember(density) { derivedStateOf { target.getBottom(density) > bars.getBottom(density) } }
    val reading by rememberUpdatedState(folded)
    LaunchedEffect(keyboardUp) { if (keyboardUp) onFold(false) }
    val open = animateFloatAsState(if (folded) 0f else 1f, Springs.settle(), label = "terminal keys")
    val broken = state.status == "error" || refusal != null
    LaunchedEffect(canOperate, state.version > 0 && !broken) {
        if (!canOperate || state.version == 0 || broken) return@LaunchedEffect
        // Raised once the screen has finished opening, so the two movements don't fight.
        delay(180)
        // Someone who reads goes on reading in the next terminal. A real keyboard still types there.
        when {
            !onTop -> Unit
            reading -> view.requestFocus()
            else -> view.showKeyboard()
        }
    }
    // Android leaves the keyboard up when the view it types into goes, so the screen below would get it.
    LaunchedEffect(onTop) { if (!onTop) view.hideKeyboard() }

    fun capture() {
        val text = view.visibleText()
        if (text.isBlank()) return navigator.toast(resources.getString(R.string.live_no_output))
        navigator.sheet { close ->
            CaptureSheet(text) { from, to, chosen ->
                // The agent reads this, so it stays English.
                val agentTitle = summary?.title(LiveWords.English) ?: terminalTitle(terminalId, LiveWords.English)
                val record = terminalRecord(UUID.randomUUID().toString(), terminalId, agentTitle, from, to, chosen)
                close()
                if (graph.drafts.open(Drafts.thread(connection.id, threadId)).mention(record)) navigator.back()
                else navigator.toast(resources.getString(R.string.live_message_full))
            }
        }
    }

    fun openNew() {
        val used = sessions.orEmpty().map { it.terminalId } + terminalId
        onSwitch(nextTerminalId(used, if (sessions == null) UUID.randomUUID().toString() else null))
    }

    fun end() = scope.launch { if (session.close()) ended = true else navigator.toast(resources.getString(R.string.live_cannot_close_terminal)) }

    fun clear() {
        held = null
        scope.launch { if (!session.clear()) navigator.toast(resources.getString(R.string.live_cannot_clear_terminal)) }
    }

    /** Everything about this terminal and the others of its thread. It grows out of the title. */
    fun menu(detail: String): Menu {
        val points = resources.getString(R.string.live_text_size_points, NumberFormat.getInstance().format(latestSize))
        val others = sessions.orEmpty().filter { it.live || it.terminalId == terminalId }.sortedWith(compareBy(terminalOrder) { it.terminalId })
        return Menu(
            MenuHead(title, detail),
            strip = listOfNotNull(
                Act(resources.getString(R.string.live_attach_output), icon = Icons.Quote) { capture() }.takeIf { state.version > 0 },
                Act(resources.getString(R.string.live_paste), icon = Icons.Paste) { paste() }.takeIf { canOperate },
                Act(resources.getString(R.string.live_clear), icon = Icons.Clear) { clear() }.takeIf { canOperate },
            ),
            groups = listOf(
                if (others.size < 2) emptyList() else others.map { one ->
                    Act(one.title, listOf(terminalStatusLabel(one.status, one.hasRunningSubprocess), folderName(one.cwd)).filter { it.isNotEmpty() }.joinToString(" · "), Icons.Terminal, chosen = one.terminalId == terminalId) { if (one.terminalId != terminalId) onSwitch(one.terminalId) }
                },
                listOfNotNull(Act(resources.getString(CoreR.string.core_live_new_terminal), folderName(root), Icons.NewTerminal) { openNew() }.takeIf { canOperate }, Panel(resources.getString(R.string.live_text_size), points, Icons.TextSize) { TextSize(latestSize) { graph.prefs[AppearancePrefs.terminalSize] = it } }),
                if (!canOperate) emptyList() else listOf(
                    Ask(
                        resources.getString(R.string.live_close_terminal), resources.getString(R.string.live_failure_and_reason, resources.getString(R.string.live_close_terminal_question, title), resources.getString(R.string.live_close_terminal_detail)),
                        resources.getString(R.string.live_close), enabled = link == Link.Online, icon = Icons.Close, note = if (link == Link.Online) null else detail,
                    ) { end() },
                ),
            ).filter { it.isNotEmpty() },
        )
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        val menus = LocalMenus.current
        val origin = rememberOrigin(30.dp, 12.dp)
        val detail = when {
            link != Link.Online -> stringResource(R.string.live_not_connected, connection.saved.label)
            !canOperate -> stringResource(R.string.live_read_only)
            else -> listOf(terminalStatusLabel(state.status.takeIf { state.version > 0 } ?: summary?.status, summary?.hasRunningSubprocess == true), project).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        Head(title, detail, origin, onBack = navigator::back) { menus.open(menu(detail), origin) }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val problem = refusal ?: state.error.takeIf { state.status == "error" || !canOperate }
            AndroidView(
                { view },
                Modifier.fillMaxSize().graphicsLayer {
                    val sliding = maxOf(target.getBottom(this), bars.getBottom(this)) - maxOf(ime.getBottom(this), bars.getBottom(this))
                    translationY = if (problem != null) size.height * 2 else if (room.intValue > 0) 0f else sliding.toFloat()
                },
            ) {
                it.show(session.emulator)
                it.setColors(terminalColors(colors))
                it.setFont(font, textPixels)
                it.setSharedGrid(state.grid)
                it.setTyping(canOperate)
            }
            if (problem != null) Notice(stringResource(R.string.live_terminal_unavailable), problem)
            else if (state.version == 0 && link == Link.Online) Waiting(stringResource(R.string.live_opening_terminal))
            else if (state.version == 0) ConnectionNotice(connection)
            if (state.version > 0) ConnectionStrip(connection, Modifier.align(Alignment.BottomCenter))
        }
        // The bar's shade would lie on the last line, which is the one being typed.
        Spacer(Modifier.height(LineClear))
        // The shell is told of one new size when the keys have come or gone, and not of every one between.
        RestingDock(moving = { open.value != if (folded) 0f else 1f })
    }
    if (!canOperate) {
        val readOnly = stringResource(R.string.live_read_only)
        val attach = stringResource(R.string.live_attach_output)
        val take by rememberUpdatedState { capture() }
        PageDock(remember(readOnly, attach) { DockForm.Actions(DockAct(readOnly, false) {}, DockAct(attach) { take() }, null) })
    } else PageDock {
        PageReady(connection, threadId, terminalId, preview, opensPreview, { navigator.open(Route.LocalPreview(connection.id, it, threadId)) }) {
            val show = stringResource(R.string.live_show_keys)
            FoldingBar(
                open, !folded, show, { onFold(false) },
                line = { Text(show, Vita.type.small, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted, maxLines = 1) },
            ) {
                KeyBar(
                    host, held, keyboardUp,
                    onHold = { held = if (held == it) null else it },
                    onKey = {
                        view.forgetComposing()
                        view.toEnd()
                        input(it)
                    },
                    onClear = { clear() },
                    onPaste = {
                        view.forgetComposing()
                        paste()
                    },
                    onAttach = { capture() },
                    onKeyboard = { if (keyboardUp) view.hideKeyboard() else view.showKeyboard() },
                    onFold = {
                        held = null
                        view.hideKeyboard()
                        onFold(true)
                    },
                )
            }
        }
    }
}

/** The size of the text on a ruler. It is saved once the ruler rests, since the shell is told of every new size. */
@Composable
internal fun TextSize(size: Float, onSize: (Float) -> Unit) {
    val resources = LocalResources.current
    val sizes = AppearancePrefs.TerminalSizes
    var shown by remember { mutableIntStateOf((size * 2).roundToInt().coerceIn(sizes)) }
    val save by rememberUpdatedState(onSize)
    var settled by remember { mutableIntStateOf(shown) }
    LaunchedEffect(shown) {
        if (shown == settled) return@LaunchedEffect
        delay(280)
        settled = shown
        save(settled / 2f)
    }
    DisposableEffect(Unit) { onDispose { if (shown != settled) save(shown / 2f) } }
    fun say(half: Int) = NumberFormat.getInstance().format(half / 2.0)
    NumberDial(
        stringResource(R.string.live_text_size), remember { halfPoints(sizes) }, shown - sizes.first, say(shown), unit = stringResource(R.string.live_point_unit),
        describe = { resources.getString(R.string.live_text_size_points, say(it)) }, onType = { shown = (it * 2).roundToInt().coerceIn(sizes) },
    ) { shown = sizes.first + it }
}

/** One slim line that is always there: what this is, the way back and everything else. The text begins below it. */
@Composable
internal fun Head(title: String, detail: String, origin: Origin, onBack: () -> Unit, onMore: () -> Unit) =
    Row(Modifier.menuOrigin(origin).fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Back, stringResource(R.string.live_back), onClick = onBack)
        Row(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Vita.type.label, Modifier.weight(1f, fill = false).alignByBaseline().menuPart(origin, OriginPart.Title), maxLines = 1)
            if (detail.isNotEmpty()) Text(detail, Vita.type.small, Modifier.weight(1f, fill = false).alignByBaseline().menuPart(origin, OriginPart.Detail), color = Vita.colors.muted, maxLines = 1)
        }
        PaneButton()
        IconButton(Icons.More, stringResource(R.string.live_terminal_options), onClick = onMore)
    }
