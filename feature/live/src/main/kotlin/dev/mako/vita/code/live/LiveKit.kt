package dev.mako.vita.code.live

import kotlin.math.roundToInt
import androidx.compose.ui.util.lerp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.derivedStateOf
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.motion.Springs
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.endOfName
import dev.mako.vita.protocol.loopbackAddress
import dev.mako.vita.protocol.shortHost
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.webAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

internal object LiveIcons {
    const val Keyboard = Icons.Keyboard
    const val KeyboardHide = Icons.KeyboardHide
    const val Paste = Icons.Paste
    const val Home = Icons.Home
    const val Power = Icons.Power
    const val Tabs = Icons.Tabs
    const val Phone = Icons.Phone
    const val Release = Icons.Save
    const val Theme = Icons.Theme
    const val Zoom = Icons.Zoom
    const val Frame = Icons.Frame
    const val Rotate = Icons.Rotate
    const val Info = Icons.Info
    const val Clear = Icons.Clear
    const val Quote = Icons.AddToMessage
    const val Switcher = Icons.Switcher
    const val Left = Icons.Left
    const val Right = Icons.Right
    const val Up = Icons.Up
    const val Down = Icons.Down
    const val Fold = Icons.Fold
}

@Composable
internal fun rememberConnection(environmentId: String): EnvironmentConnection? {
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    return connections?.find { it.id == environmentId }
}

/** Whether the app is in front of the user. Streams that only matter while watched stop without it. */
@Composable
internal fun appInFront(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return state.isAtLeast(Lifecycle.State.STARTED)
}

/** Whether a screen reader explores by touch. Controls must not leave the screen then. */
@Composable
internal fun rememberTouchExploration(): State<Boolean> {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(AccessibilityManager::class.java) }
    val state = remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { state.value = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return state
}

/** A state that fills the screen: what happened, and the way out. */
@Composable
internal fun Notice(title: String, message: String, modifier: Modifier = Modifier, action: String? = null, extra: (@Composable () -> Unit)? = null, onAction: () -> Unit = {}) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // What is to be done comes before the button that tries it.
            Empty(title, message, action = action.takeIf { extra == null }, onAction = onAction)
            if (extra != null) {
                extra()
                if (action != null) Button(action, Modifier.padding(top = 20.dp, bottom = 36.dp), Tone.Quiet, onClick = onAction)
            }
        }
    }
}

/** A line of text with its action beside it, or below it when the text would be squeezed. */
@Composable
internal fun Offer(text: @Composable () -> Unit, modifier: Modifier = Modifier, action: @Composable () -> Unit) = Layout(listOf(text, action), modifier) { (texts, actions), constraints ->
    val width = constraints.maxWidth
    val button = actions.firstOrNull()?.measure(Constraints(maxWidth = width))
    val room = width - (button?.let { it.width + 8.dp.roundToPx() } ?: 0)
    // Two lines are fine beside a button, more are not.
    val beside = texts.first().maxIntrinsicWidth(Constraints.Infinity) <= room * 1.8f
    val line = texts.first().measure(Constraints(maxWidth = if (beside) room else width))
    val height = maxOf(constraints.minHeight, if (beside) maxOf(line.height, button?.height ?: 0) else line.height + (button?.height ?: 0))
    layout(width, height) {
        line.placeRelative(0, if (beside) (height - line.height) / 2 else 0)
        button?.placeRelative(width - button.width, if (beside) (height - button.height) / 2 else line.height)
    }
}

/** Says what is being waited for, but only once the wait is long enough to be noticed. */
@Composable
internal fun Waiting(message: String, modifier: Modifier = Modifier) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(400); shown.animateTo(1f, Springs.settle()) }
    Box(modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentAlignment = Alignment.Center) {
        Text(message, Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.muted)
    }
}

/** Why a machine can't be reached right now, in place of what it would show. */
@Composable
internal fun ConnectionNotice(connection: EnvironmentConnection, modifier: Modifier = Modifier) {
    val link by connection.link.collectAsStateWithLifecycle()
    val online by LocalGraph.current.environments.online.collectAsStateWithLifecycle()
    val name = connection.saved.label
    val problem = (link as? Link.Retrying)?.problem ?: (link as? Link.Blocked)?.problem
    val trace: (@Composable () -> Unit)? = problem?.traceId?.let { id -> { Text(stringResource(R.string.live_trace, id), Vita.type.code, color = Vita.colors.faint) } }
    val retry = connection::wake
    when (val now = link) {
        Link.Online -> Unit
        Link.Connecting -> Waiting(stringResource(R.string.live_connecting_to, name), modifier)
        Link.Off -> Notice(stringResource(R.string.live_switched_off, name), stringResource(R.string.live_switched_off_detail), modifier)
        is Link.Retrying ->
            if (!online) Notice(stringResource(R.string.live_offline), stringResource(R.string.live_offline_detail, name), modifier)
            else Notice(stringResource(R.string.live_reconnecting_to, name), now.reason, modifier, stringResource(R.string.live_retry_now), trace, retry)
        is Link.Blocked -> when (problem?.trouble) {
            LinkTrouble.Approval -> Notice(
                stringResource(R.string.live_waiting_approval), problem.approvalCode?.let { stringResource(R.string.live_waiting_approval_detail, it, name) } ?: now.reason,
                modifier, stringResource(R.string.live_check_again), trace, retry,
            )
            LinkTrouble.MachineOutdated, LinkTrouble.AppOutdated -> Notice(stringResource(R.string.live_update_needed, name), now.reason, modifier, extra = trace)
            else -> Notice(stringResource(R.string.live_cannot_connect, name), now.reason, modifier, stringResource(R.string.live_retry_now), trace, retry)
        }
    }
}

/** Why a machine is away, in a few words. */
@Composable
internal fun awayWords(link: Link, online: Boolean, name: String): String = when {
    !online -> stringResource(R.string.live_offline)
    link is Link.Off -> stringResource(R.string.live_switched_off, name)
    link is Link.Blocked -> stringResource(R.string.live_cannot_connect, name)
    else -> stringResource(R.string.live_reconnecting_to, name)
}

/** Whether [away] has lasted long enough to be worth a word. What is back at once never was. */
@Composable
internal fun lasting(away: Boolean): Boolean {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(away) { if (away) { delay(600); long = true } else long = false }
    return away && long
}

/** Something on the page stands still for now: what is wrong, and what that means for the page. */
@Immutable
internal data class Standstill(val title: String, val note: String?, val retries: Boolean)

/** Says in the bar that the page stands still, so it is not taken for one that listens. */
@Composable
internal fun StandstillRow(what: Standstill, onRetry: () -> Unit) = Offer(
    {
        Column(Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(what.title, Vita.type.label)
            if (what.note != null) Text(what.note, Vita.type.small, color = Vita.colors.muted)
        }
    },
    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp),
) {
    if (what.retries) Box(Modifier.press(onClick = onRetry).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.live_reconnect), Vita.type.label)
    }
}

/** The same in one line, where there is still something to read. */
@Composable
internal fun ConnectionStrip(connection: EnvironmentConnection, modifier: Modifier = Modifier) {
    val link by connection.link.collectAsStateWithLifecycle()
    val online by LocalGraph.current.environments.online.collectAsStateWithLifecycle()
    // A connection that is back at once was never worth a word.
    var away by remember { mutableStateOf(false) }
    LaunchedEffect(link == Link.Online) { if (link == Link.Online) away = false else { delay(600); away = true } }
    AnimatedVisibility(away, modifier, expandVertically(Springs.spatial(), Alignment.Bottom) + fadeIn(), shrinkVertically(Springs.spatial(), Alignment.Bottom) + fadeOut()) {
        val name = connection.saved.label
        Offer({
            Text(awayWords(link, online, name), Vita.type.label, Modifier.padding(vertical = 8.dp), color = Vita.colors.muted)
        }, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().background(Vita.colors.raised, Shapes.card).heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp)) {
            if (online && link !is Link.Off) Box(Modifier.press(onClick = connection::wake).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.live_retry_now), Vita.type.label)
            }
        }
    }
}

/**
 * Room for the bar at the place where it comes to rest. It does not change while the keyboard is on its
 * way, or while the bar itself is [moving], so what stands above the bar is laid out once and not in every frame.
 */
@Composable
internal fun RestingDock(guess: Dp = 74.dp, moving: () -> Boolean = { false }) {
    val dock = LocalDockHeight.current
    val bars = WindowInsets.navigationBars
    val ime = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val rest = remember { intArrayOf(0) }
    Spacer(Modifier.fillMaxWidth().layout { measurable, constraints ->
        val now = maxOf(bars.getBottom(this), ime.getBottom(this))
        val tall = (dock.px(this) - now).takeIf { it > 0 } ?: guess.roundToPx()
        if (rest[0] == 0 || !moving()) rest[0] = tall
        val high = rest[0] + maxOf(bars.getBottom(this), target.getBottom(this))
        layout(constraints.maxWidth, high) { measurable.measure(Constraints.fixed(constraints.maxWidth, high)).place(0, 0) }
    })
}

/**
 * A bar that folds to one line and opens again at a tap on that. [open] runs from 0 to 1 and is read while the bar
 * is laid out, so one on its way composes nothing. [show] is what a screen reader says for the line.
 */
@Composable
internal fun FoldingBar(open: State<Float>, expanded: Boolean, show: String, onExpand: () -> Unit, modifier: Modifier = Modifier, line: @Composable () -> Unit, controls: @Composable () -> Unit) {
    val some by remember(open) { derivedStateOf { open.value > 0.02f } }
    val whole by remember(open) { derivedStateOf { open.value > 0.98f } }
    Layout({
        Box(Modifier.graphicsLayer { alpha = ((open.value - 0.4f) / 0.6f).coerceIn(0f, 1f) }.then(if (expanded) Modifier else Modifier.clearAndSetSemantics { })) {
            if (expanded || some) controls()
        }
        Box(contentAlignment = Alignment.Center) {
            if (!expanded || !whole) Box(
                Modifier.fillMaxWidth().graphicsLayer { alpha = (1f - open.value * 2.5f).coerceIn(0f, 1f) }
                    .then(if (expanded) Modifier.clearAndSetSemantics { } else Modifier.semantics { contentDescription = show }.press(onClick = onExpand)).heightIn(min = 36.dp),
                contentAlignment = Alignment.Center,
            ) { BarWords(line) }
        }
    }, modifier.fillMaxWidth()) { (bar, label), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val all = bar.measure(loose)
        val least = label.measure(loose)
        val rest = 36.dp.roundToPx()
        val high = lerp(rest.toFloat(), maxOf(all.height, rest).toFloat(), open.value.coerceIn(0f, 1f)).roundToInt()
        layout(constraints.maxWidth, high) {
            all.placeRelative(0, high - all.height)
            least.placeRelative(0, (high - least.height) / 2)
        }
    }
}

/** One thing in the bar: a sign, and below it a [word] that fits there. [name] is what a screen reader says. */
@Immutable
internal class BarKey(val icon: String, val word: String, val name: String = word, val enabled: Boolean = true, val run: () -> Unit)

/** The bar keeps its place, so its words grow less than the text people read. */
@Composable
internal fun BarWords(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)), content = content)
}

/** Equal parts of the bar, as its tabs are. */
@Composable
internal fun BarKeys(keys: List<BarKey>, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        keys.forEach { key ->
            Column(
                Modifier.weight(1f).heightIn(min = 60.dp).namedPress(key.name, key.enabled, onClick = key.run),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
            ) {
                Icon(key.icon, size = 22.dp, color = if (key.enabled) colors.ink else colors.faint, stroke = 1.8f)
                BarWords {
                    Text(key.word, Vita.type.tiny.copy(textAlign = TextAlign.Center), color = if (key.enabled) colors.muted else colors.faint, maxLines = 1)
                }
            }
        }
    }
}

/** Where a thread works on its machine. */
internal sealed interface ThreadPlace {
    data object Loading : ThreadPlace
    data object Missing : ThreadPlace
    data class Found(val project: ProjectShell?, val worktree: String?) : ThreadPlace
}

@Composable
internal fun rememberThreadPlace(connection: EnvironmentConnection, threadId: String): ThreadPlace {
    // Deletion and restoration may land before the next frame. The old terminal must stay closed.
    val removed = remember(connection, threadId) { connection.isDeleted(threadId) }
    val gone by removed.collectAsStateWithLifecycle(initialValue = !connection.mayKeep(threadId))
    if (gone) return ThreadPlace.Missing
    val shell by connection.shell.collectAsStateWithLifecycle()
    val row = shell.threads[threadId]
    if (row != null) return ThreadPlace.Found(shell.projects[row.projectId], row.worktreePath)
    // Old and nested threads are left out of the list, so the thread itself has to say.
    val asked by produceState<ThreadPlace>(ThreadPlace.Loading, connection, threadId) {
        val thread = connection.thread(threadId).firstOrNull { it.thread.isNotEmpty() }?.thread
        value = if (thread == null) ThreadPlace.Missing
        else ThreadPlace.Found(connection.shell.first { it.sequence >= 0 }.projects[thread["projectId"].str()], thread["worktreePath"].str())
    }
    return asked
}

internal suspend fun Context.clipboardText(): String? {
    val item = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
    return withContext(Dispatchers.IO) { runCatching { item.coerceToText(this@clipboardText)?.toString() }.getOrNull() }?.takeIf { it.isNotEmpty() }
}

internal fun Context.copyText(text: String) =
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

/**
 * What a link in a terminal opens: a web page as its loader reads it, or a mail. A program on the machine
 * writes these links, so nothing else opens, least of all this app's own links.
 */
internal fun terminalAddress(link: String): String? = webAddress(link) ?: link.trim().takeIf { it.startsWith("mailto:", ignoreCase = true) && it.length > 7 }

/** Whose page or mailbox [terminalAddress] leads to, for the menu. */
internal fun addressName(link: String): String? = terminalAddress(link)?.let { shortHost(it) ?: endOfName(it.substring(7).substringBefore('?')) }

/** Opens what [terminalAddress] makes of a link: the machine's own pages inside the app, everything else in the browser. */
internal fun openAddress(context: Context, navigator: Navigator, connection: EnvironmentConnection, link: String, threadId: String? = null) {
    val url = terminalAddress(link) ?: return navigator.toast(context.getString(R.string.live_no_app_for_link))
    val local = loopbackAddress(url)
    if (local != null && connection.sharesLocalhost()) {
        navigator.open(Route.LocalPreview(connection.id, local, threadId))
        return
    }
    try {
        context.openLink(url)
    } catch (_: ActivityNotFoundException) {
        navigator.toast(context.getString(R.string.live_no_app_for_link))
    }
}
