package dev.mako.vita.code.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.PreviewStream
import dev.mako.vita.code.data.TerminalList
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.deviceState
import dev.mako.vita.code.data.devicesEnabled
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.media
import dev.mako.vita.code.data.previewTabs
import dev.mako.vita.code.data.runsBrowser
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.data.terminals
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.PreviewTabs
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TerminalSummary
import dev.mako.vita.protocol.devicesOf
import dev.mako.vita.protocol.folderName
import dev.mako.vita.protocol.loopbackAddress
import dev.mako.vita.protocol.nextTerminalId
import dev.mako.vita.protocol.projectScripts
import dev.mako.vita.protocol.scriptLaunch
import dev.mako.vita.protocol.scriptTerminal
import dev.mako.vita.protocol.terminalOrder
import dev.mako.vita.protocol.terminalStatusLabel
import java.util.UUID
import kotlinx.coroutines.flow.flowOf

/** Whether a thread's screen should offer terminals at all. */
fun EnvironmentConnection.offersTerminals(project: ProjectShell?): Boolean =
    !project?.workspaceRoot.isNullOrEmpty() && (may(Scope.TerminalRead) || may(Scope.TerminalOperate))

/**
 * The way to the terminals of a thread, for its menu: what runs, the saved scripts and a new one. With nothing
 * to choose from it leads straight into a new terminal, and to nothing for somebody who may only read. [sessions] is null while they are not known.
 */
fun Navigator.terminalEntry(name: String, connection: EnvironmentConnection, threadId: String, project: ProjectShell, worktree: String?, sessions: List<TerminalSummary>?): Entry? {
    val operates = connection.may(Scope.TerminalOperate)
    val text = Language.resources
    val running = sessions.orEmpty().filter { it.live }.sortedWith(compareBy(terminalOrder) { it.terminalId })
    val scripts = if (operates) projectScripts(connection.config.value.settings(), project) else emptyList()
    fun go(terminalId: String) = open(Route.Terminal(connection.id, threadId, terminalId))
    fun new() = go(nextTerminalId(sessions.orEmpty().map { it.terminalId }, if (sessions == null) UUID.randomUUID().toString() else null))
    if (running.isEmpty() && scripts.isEmpty()) return Act(name, icon = Icons.Terminal) { new() }.takeIf { operates }
    return Page(name, icon = Icons.Terminal) {
        listOf(
            running.map { session -> Act(session.title, listOf(terminalStatusLabel(session.status, session.hasRunningSubprocess), folderName(session.cwd)).filter { it.isNotEmpty() }.joinToString(" · "), Icons.Terminal) { go(session.terminalId) } },
            scripts.map { script ->
                Act(script.name, script.command, Icons.Play) {
                    val terminalId = scriptTerminal(sessions, UUID.randomUUID().toString())
                    connection.terminalAccess.value.put(threadId, terminalId, scriptLaunch(script, project.workspaceRoot, worktree))
                    go(terminalId)
                }
            },
            listOfNotNull(Act(text.getString(R.string.core_live_new_terminal), folderName(worktree ?: project.workspaceRoot), Icons.NewTerminal) { new() }.takeIf { operates }),
        ).filter { it.isNotEmpty() }
    }
}

/** The browser tabs, devices and terminals a thread has open, by the names to show for them. */
@Immutable
data class ThreadLive(val browser: String? = null, val device: String? = null, val terminals: List<TerminalSummary> = emptyList()) {
    val empty: Boolean get() = browser == null && device == null && terminals.isEmpty()
}

/** Follows what a thread has open. The terminals only [withTerminals], since they cost a subscription of their own. */
@Composable
fun rememberThreadLive(connection: EnvironmentConnection, threadId: String, withTerminals: Boolean = false): ThreadLive {
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val config by connection.config.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val browser = remember(descriptor) { connection.runsBrowser() }
    val support = config.devicesEnabled()
    val reads = withTerminals && scopes.allow(Scope.TerminalRead)
    val tabs by remember(connection, threadId, browser) { if (browser) connection.previewTabs(threadId) else flowOf(PreviewTabs.State()) }.collectAsStateWithLifecycle(PreviewTabs.State())
    val state by remember(connection, support) { if (support) connection.deviceState() else flowOf(null) }.collectAsStateWithLifecycle(null)
    val terminals by remember(connection, reads) { if (reads) connection.terminals() else flowOf(TerminalList()) }.collectAsStateWithLifecycle(TerminalList())
    val devices = remember(state, threadId) { state.devicesOf(threadId) }
    return ThreadLive(
        if (tabs.tabs.isEmpty()) null else tabs.tabs.singleOrNull()?.title?.ifEmpty { null } ?: pluralStringResource(R.plurals.core_live_tabs_open, tabs.tabs.size, tabs.tabs.size),
        if (devices.isEmpty()) null else devices.singleOrNull()?.name ?: pluralStringResource(R.plurals.core_live_devices_open, devices.size, devices.size),
        remember(terminals, threadId) { terminals.of(threadId).orEmpty().filter { it.live }.sortedWith(compareBy(terminalOrder) { it.terminalId }) },
    )
}

/**
 * A small live view of a tab the agent has just brought up. Tabs that were open before the thread
 * was opened stay quiet.
 */
@Composable
fun ThreadBrowserFloat(connection: EnvironmentConnection, threadId: String, modifier: Modifier = Modifier) {
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    if (!remember(descriptor) { connection.runsBrowser() }) return
    val tabs by remember(connection, threadId) { connection.previewTabs(threadId) }.collectAsStateWithLifecycle(PreviewTabs.State())
    var seen by remember { mutableStateOf<Map<String, String?>?>(null) }
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tabs) {
        if (!tabs.loaded) return@LaunchedEffect
        val before = seen
        seen = tabs.tabs.associate { it.tabId to it.revealRequest?.id }
        if (before == null) return@LaunchedEffect
        tabs.tabs.lastOrNull { tab ->
            tab.reveal == true && if (tab.revealRequest != null) before[tab.tabId] != tab.revealRequest?.id else tab.tabId !in before
        }?.let { shown = it.tabId }
    }
    val tab = tabs.tabs.find { it.tabId == shown }
    // It stays the same while it fades.
    val last = remember { arrayOf(tab) }
    if (tab != null) last[0] = tab
    val current = last[0]
    val navigator = LocalNavigator.current
    val onTop = LocalOnTop.current
    AnimatedVisibility(tab != null && onTop, modifier, fadeIn() + scaleIn(Springs.spatial(), 0.8f), fadeOut() + scaleOut(targetScale = 0.9f)) {
        if (current != null) key(current.tabId) {
            Player(connection, threadId, current.tabId, current.title, onClose = { shown = null }) {
                shown = null
                navigator.open(Route.Browser(connection.id, threadId, current.tabId))
            }
        }
    }
}

@Composable
private fun Player(connection: EnvironmentConnection, threadId: String, tabId: String, title: String, onClose: () -> Unit, onOpen: () -> Unit) {
    val media = LocalGraph.current.media
    val density = LocalDensity.current
    val stream = remember(tabId) { PreviewStream(connection, media, threadId, tabId, interactive = false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val watched = LocalOnTop.current && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(stream, watched) {
        if (!watched) return@LaunchedEffect
        stream.resize(PlayerSide, PlayerSide, density.density)
        stream.run()
    }
    val phase by stream.phase.collectAsStateWithLifecycle()
    LaunchedEffect(phase) { if (phase == PreviewStream.Phase.Gone) onClose() }
    val page by stream.viewport.collectAsStateWithLifecycle()
    val aspect = page?.let { it.width.toFloat() / it.height }?.coerceIn(0.5f, 2f) ?: 1.6f
    val width = if (aspect >= 1) PlayerSide.toFloat() else PlayerSide * aspect
    val frame = stream.frame.collectAsState()
    val shape = RoundedCornerShape(16.dp)
    val open = stringResource(R.string.core_live_open_browser, title)
    val close = stringResource(R.string.core_live_close_float)
    Box(Modifier.size(width.dp, (width / aspect).dp)) {
        Spacer(
            Modifier.fillMaxSize().semantics { contentDescription = open }.press(label = stringResource(R.string.core_live_open_full_screen), onClick = onOpen)
                .shadow(12.dp, shape).clip(shape).background(Vita.colors.raised)
                .drawBehind { frame.value?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.toInt(), size.height.toInt())) } },
        )
        Box(Modifier.align(Alignment.TopEnd).size(48.dp).semantics { contentDescription = close }.press(onClick = onClose), contentAlignment = Alignment.Center) {
            Box(Modifier.size(26.dp).background(OnPicture.veil, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Close, size = 14.dp, color = Color.White) }
        }
    }
}

private const val PlayerSide = 184

/** The address a link to the machine's own localhost opens on this phone, or null when it is not one or is not shared. */
fun EnvironmentConnection.localAddress(url: String): String? = loopbackAddress(url)?.takeIf { sharesLocalhost() }
