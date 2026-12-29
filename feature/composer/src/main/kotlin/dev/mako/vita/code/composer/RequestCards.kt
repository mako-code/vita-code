package dev.mako.vita.code.composer

import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.MoveBlockedException
import dev.mako.vita.code.data.ThreadMove
import dev.mako.vita.code.data.UploadRefusedException
import dev.mako.vita.code.data.Uploads
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalLifted
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.thread.Destination
import dev.mako.vita.code.ui.thread.destinationsOf
import dev.mako.vita.code.ui.thread.foldersOn
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.DraftAnswer
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.MdLink
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.SecretUse
import dev.mako.vita.protocol.Question
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.answerFiles
import dev.mako.vita.protocol.answerText
import dev.mako.vita.protocol.answers
import dev.mako.vita.protocol.approvalParts
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.canSkip
import dev.mako.vita.protocol.classifyLink
import dev.mako.vita.protocol.commandRisk
import dev.mako.vita.protocol.hostOf
import dev.mako.vita.protocol.isGrave
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.shortHost
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.toggle
import dev.mako.vita.protocol.type
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** How far the words of a request stand in from the frame around it. */
internal val RequestInset = staticCompositionLocalOf { 12.dp }

/**
 * Something the agent waits for. It takes the composer's place, where the thumb already is. There a long one scrolls
 * above its [actions], which always stay in sight. On a page that scrolls itself it has its whole height.
 */
@Composable
internal fun RequestSurface(modifier: Modifier = Modifier, actions: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // Somebody else's card needs no second one inside.
    val framed = RequestInset.current > 0.dp
    val docked = LocalDocked.current
    val gap = Arrangement.spacedBy(12.dp)
    Column(
        modifier.fillMaxWidth().then(if (docked) (if (actions != null) Modifier.leavesRoom() else Modifier).padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 10.dp) else if (framed) Modifier.padding(horizontal = 12.dp).background(Vita.colors.raised, Shapes.card).padding(12.dp) else Modifier.padding(horizontal = 12.dp)).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = gap,
    ) {
        if (docked && actions != null) {
            val scroll = rememberScrollState()
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().softEdges(scroll, Vita.colors.sheet).verticalScroll(scroll), verticalArrangement = gap, content = content)
        } else content()
        actions?.invoke(this)
    }
}

/** How long a request that follows another has to have stood there before a tap answers it. */
private const val ReadMs = 600

/** How long after a request left its place the next one still follows it. A second tap can be on its way for that long. */
private const val FollowsMs = 2_000

/** So long an answer waits for its computer. */
internal const val ComesMs = 5_000L

/** Where the requests of a thread stand, one after the other. */
internal class RequestPlace {
    private var key: Any? = null
    private var left: Long? = null
    private var opens = 0L

    /**
     * [next] stands here now, or nothing does. The first that comes can be answered at once. One that follows
     * another can lie under a finger that was meant for the one before, so it has to stand there for a moment first.
     */
    fun shows(next: Any?) {
        val now = android.os.SystemClock.uptimeMillis()
        if (key != null && key != next) left = now
        key = next
        if (left?.let { now - it < FollowsMs } == true) opens = now + ReadMs
    }

    /** Whether a tap answers what stands here. It is asked when the finger comes, since a place can change under a card. */
    fun open(answeredLeft: Long): Boolean =
        android.os.SystemClock.uptimeMillis().let { it >= opens && it - answeredLeft >= ReadMs }
}

/** The place the cards over one message box share, whoever shows them. */
internal val LocalRequestPlace = staticCompositionLocalOf<RequestPlace?> { null }

@Composable
private fun rememberAnswerStates(): AnswerStates {
    val graph = LocalGraph.current
    return remember(graph) { graph.kept(AnswerStates::class.java) { AnswerStates() } }
}

/** A card that leaves with its answer says so, because the tap that answered it may be followed by a second. */
@Composable
internal fun LeavesAnswered(answering: Answering) {
    val states = rememberAnswerStates()
    DisposableEffect(answering, states) {
        onDispose { if (answering.here && (answering.busy != null || answering.done != null)) states.answeredLeft = android.os.SystemClock.uptimeMillis() }
    }
}

/** How far an answer is, on every page that shows it. */
@androidx.compose.runtime.Stable
internal class AnswerState {
    var busy by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
    var done by mutableStateOf<String?>(null)

    /** On how many cards it stands. */
    var shown = 0
}

/** The answers that are on screen or on their way, by what they answer. Only the main thread uses them. */
private class AnswerStates {
    // All pages of this app share the guard, including the card that moves up under the finger.
    var answeredLeft = -ReadMs.toLong()
    val elsewhere = RequestPlace()
    private val all = HashMap<String, AnswerState>()

    fun find(name: String?): AnswerState = name?.let(all::get) ?: AnswerState()
    fun keep(name: String, state: AnswerState) { all[name] = state }

    /** Whoever comes back to one that is over begins anew. */
    fun tidy(name: String, state: AnswerState) { if (state.shown == 0 && state.busy == null && all[name] === state) all -= name }
}

/**
 * Runs one answer at a time and says in words why one did not arrive. A tap is only taken while [open] permits it.
 * [scope] outlives the card where leaving it is no way to take an answer back. [tell] then says what went wrong.
 */
@androidx.compose.runtime.Stable
internal class Answering(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val machine: String,
    private val open: () -> Boolean = { true },
    private val state: AnswerState = AnswerState(),
    /** Waits a little for a computer that is only on its way. */
    private val comes: suspend () -> Unit = {},
    private val onOver: () -> Unit = {},
    private val tell: (String) -> Unit = {},
) {
    val busy: String? get() = state.busy
    var problem: String?
        get() = state.problem
        set(said) { state.problem = said }

    /** What was answered. The request itself goes once the computer says so. */
    val done: String? get() = state.done

    /** Whether it was given on this card. The same request can stand on another page too. */
    var here = false
        private set

    fun run(key: String, block: suspend () -> Unit) {
        if (busy != null || !open()) return
        state.busy = key
        here = true
        problem = null
        scope.launch {
            try {
                comes()
                block()
                state.done = key
            } catch (error: RpcException) {
                problem = error.message
            } catch (error: UploadRefusedException) {
                problem = error.message
            } catch (error: MoveBlockedException) {
                problem = error.message
            } catch (error: HttpStatusException) {
                problem = if (error.status == 403) Language.resources.getString(R.string.composer_this_phone_may_not_do_that_there) else error.message
            } catch (_: IOException) {
                problem = Language.resources.getString(if (state.shown > 0) R.string.composer_isnt_connected_your_answer_is_still_here else R.string.composer_isnt_connected, machine)
            } finally {
                state.busy = null
                onOver()
            }
            if (state.shown == 0) problem?.let(tell)
        }
    }
}

/** Answers to [key], whichever page they are given on. One on its way arrives although its card or sheet is left. */
@Composable
internal fun rememberAnswering(connection: EnvironmentConnection, key: String?, place: RequestPlace? = null): Answering =
    rememberAnswering(connection.saved.label, key?.let { "${connection.id}/$it" }, place) { withTimeoutOrNull(ComesMs) { connection.link.first { it == Link.Online } } }

@Composable
private fun rememberAnswering(machine: String, name: String?, place: RequestPlace?, comes: suspend () -> Unit = {}): Answering {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val states = rememberAnswerStates()
    val state = remember(states, name) { place?.shows(name); states.find(name) }
    fun over() { if (name != null) states.tidy(name, state) }
    DisposableEffect(state) {
        state.shown++
        if (name != null) states.keep(name, state)
        onDispose { state.shown--; over() }
    }
    return remember(state, place) {
        Answering(graph.scope + Dispatchers.Main.immediate, machine, { place?.open(states.answeredLeft) != false }, state, comes, { over() }) { navigator.toast(it) }
    }
}

@Composable
private fun Problem(answering: Answering, reveal: Boolean = false) {
    val problem = answering.problem ?: return
    val modifier = if (reveal && LocalDocked.current) {
        val place = remember { BringIntoViewRequester() }
        LaunchedEffect(problem) { place.bringIntoView() }
        Modifier.bringIntoViewRequester(place)
    } else Modifier
    Text(problem, Vita.type.small, modifier.padding(horizontal = RequestInset.current).semantics { liveRegion = LiveRegionMode.Assertive }, color = Vita.colors.rose)
}

/** The one line that names what is asked, with the risk under it when there is one to name. */
@Composable
private fun Ask(title: String?, detail: String?, risk: String? = null, grave: Boolean = false, more: String? = null, reading: Boolean = false) {
    val colors = Vita.colors
    Column(Modifier.padding(start = RequestInset.current, end = RequestInset.current, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (more != null) Text(more, Vita.type.small, color = colors.muted)
        if (title != null) Text(title, if (reading || RequestInset.current == 0.dp) Vita.type.row else Vita.type.title, Modifier.semantics { heading() })
        if (risk != null) Text(risk, Vita.type.label, color = if (grave) colors.rose else colors.amber)
        if (!detail.isNullOrBlank()) {
            if (reading) Text(detail, Vita.type.body, color = colors.muted)
            else Folded(132.dp, colors.raised) { Text(detail, Vita.type.small, color = colors.muted) }
        }
    }
}

/**
 * Long content at a height that leaves room for the answer, with its lower edge fading while there is more.
 * At the thumb it scrolls. On a page that scrolls itself it opens instead, because nothing may be decided unseen.
 */
@Composable
private fun Folded(max: Dp, ground: Color, shape: Shape = RectangleShape, more: @Composable () -> Unit = {}, onWhole: () -> Unit = {}, content: @Composable () -> Unit) {
    val framed = RequestInset.current > 0.dp
    val lifted = LocalLifted.current
    var whole by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column {
        Box(
            (if (whole) Modifier else Modifier.heightIn(max = max)).graphicsLayer {
                // What fits has this shape itself, and cutting it anew in every frame of the wave above costs more than all the rest here.
                clip = scroll.maxValue in 1..<Int.MAX_VALUE
                this.shape = shape
            }.then(if (whole) Modifier else Modifier.drawWithContent {
                drawContent()
                if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, ground), size.height - 36.dp.toPx(), size.height))
            }.verticalScroll(scroll, enabled = framed)),
        ) { content() }
        // At the thumb the rest is below the edge, so the card says how much there is.
        if (framed && !lifted && scroll.maxValue in 1..<Int.MAX_VALUE) more()
        if (!framed && !whole && !lifted && scroll.maxValue in 1..<Int.MAX_VALUE) {
            Text(stringResource(R.string.composer_show_all), Vita.type.label, Modifier.press { whole = true; onWhole() }.heightIn(min = 48.dp).padding(vertical = 14.dp), color = Vita.colors.ink)
        }
    }
}

/** How much of a request a card shows before somebody asks for all of it, and the most it can show at all. */
private const val MostShown = 20_000
private const val MostWhole = 200_000

/** What is asked for, exactly: a character that would not show, or would hide others, is written out by its name. */
fun exactText(text: String, colors: VitaColors, limit: Int = MostShown): AnnotatedString = buildAnnotatedString {
    approvalParts(text, limit).forEach { part ->
        if (part.named) withStyle(SpanStyle(color = colors.rose, background = colors.rose.copy(alpha = 0.14f))) { append(part.text) } else append(part.text)
    }
}

/** Whether a part of [text] has not been on the screen. A long one leaves its middle out until it is opened, and the longest cannot be. */
private fun unread(text: String, opened: Boolean) = text.length > MostShown && !(opened && text.length <= MostWhole)

/** What stands under a text that has to be read whole before its answer. */
@Composable
private fun Unread(text: String) {
    Text(stringResource(if (text.length > MostWhole) R.string.composer_too_long_to_allow_here else R.string.composer_open_all_to_allow), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.muted)
}

/** [text] as it is. A long one leaves its middle out until it is [opened], which [onOpen] asks for. */
@Composable
private fun Exactly(text: String, opened: Boolean = false, preview: ReadThrough? = null, onOpen: (() -> Unit)? = null) {
    val colors = Vita.colors
    val whole = opened && text.length <= MostWhole
    val canOpen = onOpen != null && !opened && text.length in MostShown + 1..MostWhole
    val exact = remember(text, colors, whole) { exactText(text, colors, if (whole) MostWhole else MostShown) }
    var lines by remember(text) { mutableIntStateOf(0) }
    val words: @Composable () -> Unit = {
        SelectionContainer {
            BasicText(
                exact,
                Modifier.fillMaxWidth().readThrough(preview).background(colors.lifted, Shapes.tile).padding(12.dp),
                style = Vita.type.code.copy(color = colors.ink),
                onTextLayout = { lines = it.lineCount },
            )
        }
    }
    if (LocalRequestDock.current != null || opened) {
        if (canOpen && !LocalLifted.current) Text(stringResource(R.string.composer_show_all), Vita.type.label, Modifier.press { onOpen?.invoke() }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 14.dp))
        words()
        if (lines > 8 && !canOpen) Text(pluralStringResource(R.plurals.composer_lines, lines, lines), Vita.type.small, Modifier.padding(horizontal = 12.dp))
        return
    }
    Folded(
        168.dp, colors.lifted, Shapes.tile, onWhole = { onOpen?.invoke() },
        more = {
            if (lines > 0 && !canOpen) Text(pluralStringResource(R.plurals.composer_lines, lines, lines), Vita.type.small, Modifier.padding(start = 12.dp, top = 8.dp))
            if (canOpen) Text(stringResource(R.string.composer_show_all), Vita.type.label, Modifier.press { onOpen?.invoke() }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 14.dp), color = colors.ink)
        },
        content = words,
    )
}

/** What kind of thing an approval is about, as a question. */
@Composable
internal fun approvalTitle(item: TurnItem): String = when {
    item.pushHooks != null -> stringResource(R.string.composer_run_this_repositorys_push_hooks)
    item.requestKind == "command" -> stringResource(R.string.composer_run_this_command)
    item.requestKind == "file-change" -> stringResource(R.string.composer_change_files)
    item.requestKind == "file-read" -> stringResource(R.string.composer_read_this)
    item.requestKind == "mcp-elicitation" -> item.appName?.let { stringResource(R.string.composer_allow, it) } ?: stringResource(R.string.composer_allow_this_tool)
    item.appName != null -> stringResource(R.string.composer_allow, item.appName.orEmpty())
    else -> stringResource(R.string.composer_allow_this)
}

/**
 * A request over the message box. While somebody writes there it is only [line], so that the keyboard leaves
 * the message its room, and all of it again afterwards. The card stays as it was underneath.
 */
@Composable
internal fun FoldsAway(folded: Boolean, line: String, limitAccount: String?, onOpen: () -> Unit, card: @Composable () -> Unit) {
    val colors = Vita.colors
    val away = remember { Animatable(if (folded) 1f else 0f) }
    LaunchedEffect(folded) { away.animateTo(if (folded) 1f else 0f, Springs.spatial()) }
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            Box(Modifier.graphicsLayer { alpha = (1f - away.value * 2.25f).coerceIn(0f, 1f) }) { card() }
            Row(
                Modifier.graphicsLayer { alpha = (away.value * 1.8f - 0.8f).coerceIn(0f, 1f) }.fillMaxWidth().touchRow(inset = 8.dp, onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = DockText),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LiveSign(LiveKind.Waits)
                if (limitAccount == null) Text(line, Vita.type.label, Modifier.weight(1f), maxLines = 2)
                else FoldedLimit(line, limitAccount, Modifier.weight(1f))
                Icon(Icons.Chevron, size = 17.dp, color = colors.faint)
            }
        },
    ) { parts, constraints ->
        val t = away.value.coerceIn(0f, 1f)
        val whole = parts[0].measure(constraints.copy(minHeight = 0))
        val short = parts[1].measure(constraints.copy(minHeight = 0))
        val height = (whole.height + (short.height - whole.height) * t).roundToInt()
        layout(constraints.maxWidth, height) {
            if (t < 1f) whole.place(0, 0)
            if (t > 0f) short.place(0, 0)
        }
    }
}

/** A long account name must not push the reason for the warning off the screen. */
@Composable
private fun FoldedLimit(line: String, account: String, modifier: Modifier) {
    Layout(
        modifier = modifier,
        content = {
            Text(line, Vita.type.label, maxLines = 1)
            Column(Modifier.padding(vertical = 5.dp)) {
                Text(stringResource(CoreR.string.core_thread_usage_limit_reached), Vita.type.tiny, color = Vita.colors.muted, maxLines = 2)
                BasicText(
                    account, style = Vita.type.label.copy(color = Vita.colors.ink),
                    maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
                )
            }
        },
    ) { (sentence, stacked), bounds ->
        val fits = sentence.maxIntrinsicWidth(Constraints.Infinity) <= bounds.maxWidth
        val content = (if (fits) sentence else stacked).measure(bounds)
        layout(content.width, content.height) { content.place(0, 0) }
    }
}

@Composable
internal fun ApprovalCard(item: TurnItem, request: RuntimeRequest?, waiting: Int, enabled: Boolean, answering: Answering, /** This phone may only read. */ denied: Boolean = !enabled, /** The computer and the folder it happens in. */ target: String? = null, onDecide: suspend (String) -> Unit) {
    val prompt = item.prompt.orEmpty()
    val hooks = item.pushHooks
    val risk = if (item.requestKind == "command") commandRisk(prompt) else null
    val grave = isGrave(risk)
    val title = approvalTitle(item)
    // Another screen has said already what kind of request this is.
    val plain = hooks == null && item.appName == null
    val chat = LocalRequestDock.current?.chat
    val named = title.takeIf { !plain || chat == null && RequestInset.current > 0.dp || prompt.isBlank() }
    val live = request?.responseCapability?.get("type").str().let { it == null || it == "live" }
    val exact = if (hooks != null) {
        (listOf(stringResource(R.string.composer_branch, hooks["branch"].str().orEmpty())) + hooks["files"].arr().orEmpty().mapNotNull { it.str() } +
            hooks["commands"].arr().orEmpty().mapNotNull { it.obj() }.map { "${it["name"].str()}: ${it["command"].str()}" }).joinToString("\n")
    } else prompt
    // Nothing is allowed while a part of it has not been on the screen.
    val read = remember(chat, item) { chat?.reading(item) ?: ReadThrough() }
    // A scrolling page such as Home starts with a short preview. Seeing the tile is not seeing the command.
    val preview = remember(read, exact) { if (chat == null && exact.isNotBlank()) ReadThrough() else null }
    val cut = unread(exact, read.expanded)
    val ready = enabled && answering.busy == null && answering.done == null
    fun seen() = !cut && read.whole && preview?.whole != false
    val canAllow = ready && seen()
    fun decide(decision: String) {
        if (decision == "decline" || seen()) answering.run(decision) { onDecide(decision) }
    }
    RequestPanel(stringResource(R.string.composer_approval_title), title, read = read, lastFirst = true, body = {
        if (named != null || !item.reason.isNullOrBlank() || risk != null || waiting > 1) Ask(named, item.reason, risk, grave, if (waiting > 1) pluralStringResource(R.plurals.composer_1_of, waiting, waiting) else null, reading = true)
        // Where it happens and how long the answer holds, before a command that can be longer than the card.
        val limits = listOfNotNull(target, if (live && !LocalLifted.current) stringResource(R.string.composer_allow_once_covers) else null)
        if (limits.isNotEmpty()) Text(limits.joinToString("\n"), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.muted)
        if (exact.isNotBlank()) Exactly(exact, read.expanded, preview, read::expand)
        if (cut && !LocalLifted.current && live) Unread(exact)
        item.fullAccessOverride?.let {
            Text(
                if (it == "ask_rule") stringResource(R.string.composer_this_thread_has_full_access_but_an) else stringResource(R.string.composer_this_thread_has_full_access_but_the),
                Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.muted,
            )
        }
        Problem(answering)
        if (LocalLifted.current) return@RequestPanel
        if (!live) {
            Text(stringResource(R.string.composer_the_agent_stopped_waiting_for_this_answer), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.muted)
            return@RequestPanel
        }
        val lasting = item.options.filter { it.decision == "acceptForSession" || it.decision == "acceptAlways" }
        if (lasting.isNotEmpty()) Column {
            lasting.forEach { option ->
                Column(Modifier.fillMaxWidth().touchRow(enabled = canAllow, inset = 0.dp) { decide(option.decision) }.heightIn(min = 48.dp).padding(horizontal = RequestInset.current, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
                    Text(option.label, Vita.type.label, color = if (canAllow) Vita.colors.ink else Vita.colors.faint)
                    option.warning?.let { Text(it, Vita.type.small, color = if (canAllow) Vita.colors.amber else Vita.colors.faint) }
                }
            }
        }
        if (denied && answering.done == null) Text(stringResource(R.string.composer_this_phone_may_read_this_thread_but), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.muted)
    }, actions = {
        if (LocalLifted.current || !live) return@RequestPanel
        ButtonPair(
            back = { place ->
                Button(if (answering.done == "decline") stringResource(R.string.composer_declined) else stringResource(R.string.composer_decline), place, if (grave) Tone.Primary else Tone.Quiet, ready) { decide("decline") }
            },
            ahead = { place ->
                Button(if (answering.busy == "accept") stringResource(R.string.composer_allowing) else if (answering.done?.startsWith("accept") == true) stringResource(R.string.composer_allowed) else stringResource(R.string.composer_allow_once), place, if (grave) Tone.Quiet else Tone.Primary, canAllow) { decide("accept") }
            },
        )
    })
}

/** Which question of a request is on screen, for the copy of its card that rises above a menu. */
private val pages = LruCache<String, Int>(16)

/** Each answer is a draft of its own, with what was ticked and typed, so that it outlives the page and is the same on every one. */
@Composable
internal fun QuestionCard(
    connection: EnvironmentConnection,
    threadId: String,
    item: TurnItem,
    request: RuntimeRequest?,
    enabled: Boolean,
    answering: Answering,
    /** Sent along when the answer starts the agent again with another account. */
    model: ModelSelection?,
) {
    val graph = LocalGraph.current
    val view = LocalView.current
    val colors = Vita.colors
    val requestId = item.requestId ?: item.id
    val questions = item.questions
    if (LocalLifted.current) {
        val index = pages[requestId] ?: 0
        val question = questions.getOrNull(index) ?: return
        return RequestSurface { Ask(question.question, question.header.takeIf { it.isNotBlank() && it != question.question }, more = if (questions.size > 1) stringResource(R.string.composer_of_2, index + 1, questions.size) else null) }
    }
    val typed = remember(requestId, questions) { questions.associate { it.id to graph.drafts.open(Drafts.question(connection.id, threadId, requestId, it.id)) } }
    val first = questions.firstOrNull()?.let { typed.getValue(it.id) } ?: return
    LaunchedEffect(requestId) {
        graph.drafts.awaitLoaded()
        questions.forEach { question ->
            val draft = typed.getValue(question.id)
            if (question.initialAnswer != null && question.allowCustomAnswer && draft.blank && draft.chosen.isEmpty()) draft.setText(question.initialAnswer.orEmpty())
        }
    }
    fun answerOf(question: Question): DraftAnswer {
        val draft = typed.getValue(question.id)
        return DraftAnswer(draft.chosen, answerText(draft.string), draft.liveFiles().size)
    }
    val at = first.page.coerceIn(questions.indices)
    SideEffect { pages.put(requestId, at) }
    val message = item.responseMode == "message" || request?.responseCapability?.get("type").str() == "message"

    fun send() = answering.run("answer") {
        val body = answers(questions, questions.associate { it.id to answerOf(it) }) ?: return@run
        val files = coroutineScope {
            questions.map { question ->
                question.id to typed.getValue(question.id).liveFiles().map { file -> async { Uploads.wire(file, graph.uploads.upload(connection.id, file)) } }.awaitAll()
            }.filter { it.second.isNotEmpty() }
        }
        if (questions.any { answerOf(it).typed.isNotBlank() }) graph.growth.note(requestId, How.Words)
        connection.dispatch("runtime-request.respond") {
            put("threadId", threadId)
            put("requestId", requestId)
            put("answers", body)
            if (message && model != null) put("modelSelection", dev.mako.vita.protocol.WireJson.encodeToJsonElement(ModelSelection.serializer(), model))
            if (files.isNotEmpty()) putJsonObject("attachmentsByQuestionId") { files.forEach { (id, all) -> put(id, JsonArray(all)) } }
        }
        Haptics.commit(view)
        typed.values.forEach { graph.drafts.release(it.key) }
    }

    val question = questions[at]
    val draft = typed.getValue(question.id)
    val title = if (questions.size > 1) stringResource(R.string.composer_question_number, at + 1, questions.size) else stringResource(R.string.composer_question_title)
    val answer = answerOf(question)
    val skip = question.canSkip && answer.empty
    val ready = skip || question.answer(answer) != null
    val last = at == questions.lastIndex
    val all = !last || answers(questions, questions.associate { it.id to answerOf(it) }) != null
    val may = enabled && answering.busy == null && answering.done == null
    val ahead = may && ready && all
    fun next() {
        if (!ahead || first.page.coerceIn(questions.indices) != at) return
        if (last) send() else first.page = at + 1
    }
    val back: (@Composable () -> Unit)? = if (at == 0 && !message) null else ({
        val label = stringResource(if (at > 0) R.string.composer_back else R.string.composer_dismiss_2)
        Text(label, Vita.type.label, Modifier.press(at > 0 || may) {
            if (at > 0) first.page = at - 1
            else answering.run("dismiss") {
                connection.dispatch("thread.user-input.dismiss") { put("threadId", threadId); put("requestId", requestId) }
            }
        }.heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 14.dp), maxLines = 1)
    })
    RequestPanel(title, question.header.ifBlank { question.question }, question.id, back = back, body = {
        if (LocalRequestDock.current == null) {
            if (questions.size > 1) Text(title, Vita.type.small, color = colors.muted)
            back?.invoke()
        }
        val prompt = if (question.canSkip) stringResource(R.string.composer_optional_field, question.question) else question.question
        Text(prompt, Vita.type.body, Modifier.padding(horizontal = RequestInset.current).semantics { heading() })
        if (question.options.isNotEmpty()) Column {
            question.options.forEach { option ->
                val value = option.answer()
                val on = value in draft.chosen && answerText(draft.string).isBlank()
                Choice(option.label, option.description.takeIf { it.isNotBlank() && it != option.label }, option.preview.takeIf { on }, on, question.multiSelect, may) {
                    Haptics.tick(view)
                    draft.chosen = question.toggle(answerOf(question), value).chosen
                    if (answerText(draft.string).isNotBlank()) draft.setText(answerFiles(draft.string))
                    if (!last && !question.multiSelect && question.answer(answerOf(question)) != null) first.page = at + 1
                }
            }
        }
        Problem(answering)
    }, actions = {
        val label = when {
            !last && skip -> R.string.composer_skip_question
            !last -> R.string.composer_next
            answering.busy == "answer" -> R.string.composer_sending
            answering.done == "answer" -> R.string.composer_answer_sent
            else -> R.string.composer_send_answer
        }
        AnswerActions(question.allowCustomAnswer, last, field = {
            key(draft) {
                AnswerField(connection, draft, stringResource(R.string.composer_answer_field), may, Modifier.fillMaxWidth(), { next() }) {
                    draft.chosen = question.type(DraftAnswer(draft.chosen), it).chosen
                }
            }
        }) {
            Button(stringResource(label), Modifier.fillMaxWidth(), enabled = ahead) { next() }
        }
    })
}

@Composable
private fun Choice(title: String, detail: String?, preview: String?, on: Boolean, many: Boolean, enabled: Boolean, path: Boolean = false, onClick: () -> Unit) {
    if (!many) return Column {
        // The white bar says which one. Only where several can be chosen each one needs a mark of its own.
        ThingRow(title, detail, Modifier.layoutWider(20.dp - RequestInset.current).semantics { role = Role.RadioButton }, enabled, on, path = path, onClick = onClick)
        if (preview != null) Box(Modifier.padding(horizontal = RequestInset.current, vertical = 8.dp)) { Exactly(preview) }
    }
    val colors = Vita.colors
    val fill by animateColorAsState(if (on) colors.lifted else colors.lifted.copy(alpha = 0f), Springs.settle(), label = "choice")
    // Without a frame the words stand at the edge, and what marks a choice reaches past it.
    val out = 12.dp - RequestInset.current
    Column(Modifier.fillMaxWidth().drawBehind {
        drawRoundRect(fill, Offset(-out.toPx(), 0f), Size(size.width + 2 * out.toPx(), size.height), CornerRadius(16.dp.toPx()))
    }.touchRow(enabled, inset = -out, onClick = onClick).semantics { role = Role.Checkbox; selected = on }.padding(horizontal = RequestInset.current, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, Vita.type.row)
                if (detail != null) Text(detail, Vita.type.small, color = colors.muted)
            }
            Mark(on)
        }
        if (preview != null) Box(Modifier.padding(top = 8.dp)) { Exactly(preview) }
    }
}

/** A circle that fills and becomes a check. */
@Composable
private fun Mark(on: Boolean) {
    val colors = Vita.colors
    val fill by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, Springs.bouncy(), label = "mark")
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Spacer(
            Modifier.size(24.dp).mark(colors.line, colors.accent) { fill },
        )
        if (on) Icon(Icons.Check, size = 14.dp, color = colors.onAccent, stroke = 3f)
    }
}

/** In a split pane the attachment control alone can take up almost half a field. Give both rows the
 * whole width when the localized button and a few typed words would no longer fit side by side. */
@Composable
private fun AnswerActions(custom: Boolean, last: Boolean, field: @Composable () -> Unit, send: @Composable () -> Unit) {
    if (!custom) return send()
    Layout({ field(); send() }, Modifier.fillMaxWidth()) { parts, constraints ->
        val gap = 8.dp.roundToPx()
        val fieldMin = 72.dp.roundToPx() + 80.sp.roundToPx()
        val buttonMin = parts[1].maxIntrinsicWidth(Constraints.Infinity)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else fieldMin + gap + buttonMin
        val stack = fieldMin + gap + buttonMin > width
        val buttonWidth = if (stack) width else (width * if (last) 0.48f else 0.34f).roundToInt().coerceIn(buttonMin, width - gap - fieldMin)
        val edit = parts[0].measure(Constraints.fixedWidth(if (stack) width else width - buttonWidth - gap))
        val action = parts[1].measure(Constraints.fixedWidth(buttonWidth))
        val height = if (stack) edit.height + gap + action.height else maxOf(edit.height, action.height)
        layout(width, height) {
            edit.placeRelative(0, if (stack) 0 else height - edit.height)
            action.placeRelative(width - buttonWidth, height - action.height)
        }
    }
}

/** A typed answer, which can carry files just like a message. */
@Composable
private fun AnswerField(connection: EnvironmentConnection, draft: Draft, hint: String, enabled: Boolean, modifier: Modifier, onSubmit: () -> Unit, onTyped: (String) -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    var problem by remember { mutableStateOf<String?>(null) }
    val attacher = remember(draft) { Attacher(graph, draft, { connection.id }) { problem = it } }
    val chips = remember { Chips(emptyMap(), emptyMap()) }
    val pick = rememberPickers(attacher, connection.fileLimit() != null)
    val attaches = connection.descriptor.value?.has("questionAttachments") == true
    LaunchedEffect(draft) { androidx.compose.runtime.snapshotFlow { answerText(draft.string) }.collect { if (it.isNotBlank()) onTyped(it) } }
    Column(modifier.background(Vita.colors.lifted, Shapes.field)) {
        if (draft.files.isNotEmpty() || draft.importing > 0) {
            val uploads by graph.uploads.states.collectAsStateWithLifecycle()
            val files = stripFiles(draft.liveFiles(), uploads, connection.id)
            if (files.isNotEmpty() || draft.importing > 0) AttachmentStrip(
                files, connection.id, uploads, { androidx.compose.ui.geometry.Rect.Zero },
                onOpen = { openLocal(navigator, graph, draft, connection.id, null, it) },
                onRetry = attacher::retry, onReplace = pick.replace, onRemove = attacher::remove, preparing = draft.importing,
            )
        }
        Row(verticalAlignment = Alignment.Bottom) {
            ComposerField(
                draft, chips, hint, connection.id to null, Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp), readOnly = !enabled, maxLines = 2, onSubmit = { onSubmit() },
                onPaste = { paste -> if (attaches && paste.uris.isNotEmpty()) { attacher.addUris(paste.uris); true } else false },
            )
            if (attaches) IconButton(Icons.Plus, stringResource(R.string.composer_add_photos_or_files), tint = Vita.colors.muted) { pick.files() }
        }
        problem?.let { Text(it, Vita.type.small, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), color = Vita.colors.rose) }
    }
}

@Composable
internal fun SecretCard(connection: EnvironmentConnection, item: TurnItem, enabled: Boolean, answering: Answering, pasted: PastedSecret? = null, onPasted: () -> Unit = {}) {
    val view = LocalView.current
    val context = LocalContext.current
    val colors = Vita.colors
    // Never saved: what is typed here must not outlive the card.
    val owner by connection.chatAccess.collectAsStateWithLifecycle()
    val chat = LocalRequestDock.current?.chat
    val entry = chat?.takeIf { it.owner === owner }?.secrets ?: remember(owner, item.threadId, item.id) { SecretEntry() }
    val values = entry.values
    val sources = secretSources(connection, SecretUse.Request, entry, item.fields.isEmpty())
    val source = entry.store
    val busy = answering.busy != null
    val access = owner
    val fields = item.fields.ifEmpty { listOf(dev.mako.vita.protocol.SecretField("", item.label ?: stringResource(R.string.composer_secret_2), item.placeholder ?: stringResource(R.string.composer_paste_the_secret))) }
    // A key pasted into the message while this waits is meant for it.
    LaunchedEffect(pasted) {
        if (pasted != null) {
            entry.select(null)
            values[fields.first().name] = pasted.value
            onPasted()
        }
    }
    val written = item.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: Regex("https?://[^\\s<>\"'`)\\]]+").findAll(item.reason.orEmpty()).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.distinct().singleOrNull()
    // The agent wrote this address beside a request for a secret. What is named and opened is how a browser reads it.
    val url = (written?.let(::classifyLink) as? MdLink.Web)?.url
    fun answer(key: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        // Snapshot both the selection and text before waiting for a reconnect.
        val selected = source.takeIf { key == "save" }
        val payload = buildJsonObject {
            put("threadId", item.threadId)
            put("turnItemId", item.id)
            putJsonObject("answer", build)
        }
        answering.run(key) {
            connection.sendSecret(access, SecretUse.Request, selected, payload)
            entry.clear()
            if (key == "save") Haptics.commit(view)
        }
    }
    val read = remember(chat, item) { chat?.reading(item) ?: ReadThrough() }
    // The full label stays in the form. Above it show which computer will receive the value.
    val topic = if (chat?.folded == false) connection.saved.label else item.label.orEmpty()
    RequestPanel(stringResource(R.string.composer_secret), topic, read = read, form = true, body = {
        // The single field already says its own name.
        val label = (item.label ?: stringResource(R.string.composer_the_agent_needs_a_secret)).takeUnless { chat != null && item.fields.isEmpty() }
        if (label != null || !item.reason.isNullOrBlank()) Ask(label, item.reason, reading = true)
        if (LocalLifted.current) return@RequestPanel
        if (url != null) Row(
            Modifier.fillMaxWidth().touchRow(inset = 0.dp) { runCatching { context.openLink(url) } }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Link, size = 17.dp, color = colors.iris)
            Text(shortHost(url).orEmpty(), Vita.type.label, color = colors.iris, maxLines = 1)
        }
        SecretPicker(sources, entry, answering)
        key(entry, source) {
            if (source != null) ReferenceInput(source, entry, busy)
            else {
                val targets = remember(fields.size) { List(fields.size) { FocusRequester() } }
                fields.forEachIndexed { index, field ->
                    val title = if (field.optional) stringResource(R.string.composer_optional_field, field.label) else field.label
                    SecretInput(
                        values[field.name].orEmpty(), { if (!busy) values[field.name] = it }, title, field.placeholder.orEmpty(), field.secret,
                        target = targets[index], next = targets.getOrNull(index + 1),
                    )
                }
            }
        }
        Text(
            if (item.delivery == "file") stringResource(R.string.composer_kept_out_of_the_chat_in_a) else stringResource(R.string.composer_stored_on_and_never_shown_to_the, connection.saved.label),
            Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = colors.muted,
        )
        Problem(answering, reveal = true)
    }, actions = {
        if (LocalLifted.current) return@RequestPanel
        val complete = read.whole && access != null && if (source == null) {
            fields.all { it.optional || !values[it.name].isNullOrBlank() } && fields.any { !values[it.name].isNullOrBlank() }
        } else source in sources && source.accepts(entry.path)
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_decline), place, Tone.Quiet, enabled && answering.busy == null) { answer("decline") { put("type", "decline") } }
            },
            ahead = { place ->
                Button(if (answering.busy == "save") stringResource(R.string.composer_saving_2) else if (answering.done == "save") stringResource(R.string.composer_answer_saved) else stringResource(R.string.composer_save_2), place, enabled = enabled && complete && answering.busy == null) {
                    if (read.whole && (source == null || source.accepts(entry.path))) answer("save") {
                        if (source != null) {
                            put("type", "reference")
                            put("reference", source.reference(entry.path))
                        } else {
                            put("type", "save")
                            if (item.fields.isEmpty()) put("secret", values[""].orEmpty().trim())
                            else putJsonObject("values") {
                                fields.forEach { field -> values[field.name]?.trim()?.takeIf(String::isNotEmpty)?.let { put(field.name, it) } }
                            }
                        }
                    }
                }
            },
        )
    })
}

/** A value that stays covered until its owner wants to check it, and that keyboards are told not to learn. */
@Composable
internal fun SecretInput(
    value: String, onChange: (String) -> Unit, label: String, hint: String, secret: Boolean = true,
    target: FocusRequester? = null, next: FocusRequester? = null,
) {
    val colors = Vita.colors
    val folded = LocalRequestDock.current?.chat?.folded == true
    var shown by remember(secret, folded) { mutableStateOf(!secret) }
    if (secret && shown) LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { shown = false }
    var focused by remember { mutableStateOf(false) }
    val field = remember { BringIntoViewRequester() }
    // Text input normally scrolls just the caret into view. Include the label and Show/Hide.
    if (focused) {
        val ime = WindowInsets.ime
        val density = LocalDensity.current
        val window = LocalWindowInfo.current
        LaunchedEffect(field, density, window) {
            snapshotFlow { window.containerSize to ime.getBottom(density) }.collectLatest {
                withFrameNanos { }
                field.bringIntoView()
            }
        }
    }
    Column(Modifier.bringIntoViewRequester(field), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Vita.type.label, Modifier.padding(horizontal = RequestInset.current), color = if (focused) colors.ink else colors.muted)
        Row(Modifier.fillMaxWidth().background(colors.lifted, Shapes.field).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.text.BasicTextField(
                value, onChange,
                Modifier.weight(1f).then(if (target != null) Modifier.focusRequester(target) else Modifier)
                    .onFocusChanged { focused = it.isFocused }.padding(vertical = 14.dp).semantics { contentDescription = label },
                textStyle = Vita.type.body.copy(color = colors.ink), singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                    imeAction = if (next != null) ImeAction.Next else ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onNext = { next?.requestFocus() }),
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                decorationBox = { field -> Box { if (value.isEmpty()) Text(hint, Vita.type.body, color = colors.faint, maxLines = 1); field() } },
            )
            if (secret) Text(
                stringResource(if (shown) R.string.composer_hide else R.string.composer_show), Vita.type.label,
                Modifier.press { shown = !shown }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 15.dp),
                color = colors.ink,
            )
        }
    }
}

private fun accessLevels() = listOf("read-only" to Language.resources.getString(R.string.composer_read_only)) + RuntimeModeChoice.all.map { it.mode to it.label }

/** Machines this phone can speak for: they are connected, and other computers can reach their address. */
private fun reachable(machine: EnvironmentConnection, link: Link): Boolean {
    val host = Uri.parse(machine.baseUrl).host.orEmpty()
    return link == Link.Online && host != "localhost" && !host.startsWith("127.") && host != "10.0.2.2"
}

private suspend fun linkCode(machine: EnvironmentConnection, access: String): String {
    if (machine.descriptor.value?.has("peerLinkPairingCodes") != true) throw UploadRefusedException(Language.resources.getString(R.string.composer_update_t3_code_on_to_link_it, machine.saved.label))
    val made = machine.post("/api/auth/pairing-token", buildJsonObject { put("label", "T3 Code link"); put("access", access); put("purpose", "peer-link") }).obj()
    if (made?.get("purpose").str() != "peer-link" || made?.get("access").str() != access) throw UploadRefusedException(Language.resources.getString(R.string.composer_gave_no_pairing_code, machine.saved.label))
    return made?.get("credential").str() ?: throw UploadRefusedException(Language.resources.getString(R.string.composer_gave_no_pairing_code, machine.saved.label))
}

/** An agent wants to work on another computer too. The user picks which one and how far it may go. */
@Composable
internal fun LinkCard(connection: EnvironmentConnection, item: TurnItem, enabled: Boolean, answering: Answering) {
    val graph = LocalGraph.current
    val colors = Vita.colors
    val machines = remember(item.id) { graph.environments.connections.value.orEmpty().filter { it.id != connection.id } }
    val asked = item.url
    var target by rememberSaveable(item.id) {
        val hint = item.hint?.lowercase()?.removePrefix("my ")?.removePrefix("the ")
        mutableStateOf(
            when {
                asked != null -> hostOf(asked).takeIf { it.isNotEmpty() }?.let { host -> machines.singleOrNull { hostOf(it.baseUrl) == host } }?.id
                item.environmentId != null -> item.environmentId
                hint != null -> machines.firstOrNull { it.saved.label.lowercase().contains(hint) || hint.contains(it.saved.label.lowercase()) }?.id
                else -> null
            },
        )
    }
    // How far a stranger's computer may go is chosen by a hand, never by the agent that asks. Its wish is named below.
    var access by rememberSaveable(item.id) { mutableStateOf("approval-required") }
    val wished = remember(item.id) { accessLevels().find { it.first == item.requestedAccess }?.second }
    var code by remember(item.id) { mutableStateOf("") }
    val machine = machines.find { it.id == target }
    val choices = if (asked != null) listOfNotNull(machine) else machines
    val links = choices.associateWith { key(it) { it.link.collectAsStateWithLifecycle().value } }
    fun answer(key: String, build: suspend () -> JsonObject) = answering.run(key) {
        val body = build()
        connection.call("peerLinks.answerRequest", buildJsonObject { put("threadId", item.threadId); put("turnItemId", item.id); put("answer", body) })
    }
    val lifted = LocalLifted.current
    RequestSurface(actions = if (lifted) null else ({
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_decline), place, Tone.Quiet, enabled && answering.busy == null) { answer("decline") { buildJsonObject { put("type", "decline") } } }
            },
            ahead = { place ->
                val ready = if (machine != null) reachable(machine, links.getValue(machine)) else asked != null && code.isNotBlank()
                Button(if (answering.busy == "link") stringResource(R.string.composer_linking_2) else stringResource(R.string.composer_link_3), place, enabled = enabled && ready && answering.busy == null) {
                    answer("link") {
                        val pairing = if (machine != null) linkCode(machine, access) else code.trim()
                        buildJsonObject {
                            put("type", "link")
                            if (machine != null) { put("environmentId", machine.id); put("label", machine.saved.label) }
                            putJsonArray("urls") { add(machine?.baseUrl ?: asked.orEmpty()) }
                            put("access", access)
                            put("pairingCode", pairing)
                        }
                    }
                }
            },
        )
    })) {
        // The computer is named as the parser reads it that connects to it, which can differ from how the words look.
        val address = asked?.let { hostOf(it).ifEmpty { it } }.orEmpty()
        Ask(if (asked != null && machine == null) stringResource(R.string.composer_link_2, address) else stringResource(R.string.composer_link_another_computer), item.reason)
        if (lifted) return@RequestSurface
        if (asked == null || machine != null) Column {
            choices.forEach { option ->
                val link = links.getValue(option)
                Choice(option.saved.label, if (reachable(option, link)) null else if (link == Link.Online) stringResource(R.string.composer_has_no_address_other_computers_can_reach) else stringResource(R.string.composer_not_connected_2), null, option.id == target, false, enabled && asked == null) { target = option.id }
            }
            if (machines.isEmpty()) Text(stringResource(R.string.composer_pair_another_computer_with_this_phone_first), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = colors.muted)
        }
        Column {
            Text(stringResource(R.string.composer_what_agents_may_do_there), Vita.type.label, Modifier.padding(horizontal = RequestInset.current, vertical = 6.dp), color = colors.muted)
            if (wished != null) Text(stringResource(R.string.composer_the_agent_asked_for, wished), Vita.type.small, Modifier.padding(start = RequestInset.current, end = RequestInset.current, bottom = 6.dp), color = colors.muted)
            accessLevels().forEach { (id, label) -> Choice(label, null, null, access == id, false, enabled) { access = id } }
        }
        if (asked != null && machine == null) SecretInput(code, { code = it }, stringResource(R.string.composer_pairing_code), stringResource(R.string.composer_from_the_other_computer))
        Problem(answering, reveal = true)
    }
}

/** An agent suggests going on with this thread on another computer. */
@Composable
internal fun HandoffCard(connection: EnvironmentConnection, item: TurnItem, enabled: Boolean, waiting: Boolean, answering: Answering) {
    val colors = Vita.colors
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    var options by remember(item.id) { mutableStateOf<List<Destination>?>(null) }
    var target by rememberSaveable(item.id) { mutableStateOf(item.environmentId) }
    var project by rememberSaveable(item.id, target) { mutableStateOf<String?>(null) }
    val lifted = LocalLifted.current
    fun selectable(option: Destination) = option.reason == null || option.projects.isNotEmpty() || (option.asksProject && graph.environments.find(option.id) != null)
    /** Null when the line broke before the answer. */
    suspend fun ask(): List<Destination>? = try {
        destinationsOf(connection.call("threadHandoff.options", buildJsonObject { put("threadId", item.threadId) })).map { to ->
            if (to.asksProject) to.copy(projects = foldersOn(to, graph.environments.find(to.id), null).first) else to
        }
    } catch (_: IOException) {
        null
    } catch (error: RpcException) {
        answering.problem = error.message
        emptyList()
    }
    LaunchedEffect(item.id) {
        if (lifted) return@LaunchedEffect
        // Every new line asks again until there is an answer.
        combine(connection.link, connection.route) { link, _ -> link }.takeWhile { options == null }.collectLatest {
            if (it == Link.Online) {
                options = ask()
                if (target == null) target = options?.singleOrNull(::selectable)?.id
            }
        }
    }
    val all = options
    val picked = all?.find { it.id == target }
    RequestSurface(actions = if (lifted) null else ({
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_stay_here), place, Tone.Quiet, enabled && answering.busy == null) {
                    answering.run("decline") { connection.call("threadHandoff.cancel", buildJsonObject { put("threadId", item.threadId); put("turnItemId", item.id) }) }
                }
            },
            ahead = { place ->
                if (picked != null && picked.asksProject && picked.projects.isEmpty()) {
                    Button(stringResource(R.string.composer_add_a_project), place, enabled = enabled && !waiting && answering.busy == null) {
                        val thread = connection.shell.value.threads[item.threadId]
                        val repository = connection.shell.value.projects[thread?.projectId]?.repositoryIdentity?.webUrl
                        navigator.open(Route.AddProject(picked.id, repository, move = ThreadMove(connection.id, item.threadId, thread?.title.orEmpty(), item.id)))
                    }
                } else {
                    val ready = picked != null && !waiting && (if (picked.projects.isNotEmpty()) project != null else picked.reason == null)
                    Button(if (answering.busy == "move") stringResource(R.string.composer_moving_2) else stringResource(R.string.composer_move_3), place, enabled = enabled && ready && answering.busy == null) {
                        val to = checkNotNull(picked)
                        answering.run("move") {
                            connection.call("threadHandoff.start", buildJsonObject {
                                put("threadId", item.threadId)
                                put("environmentId", to.id)
                                put("turnItemId", item.id)
                                (project ?: item.projectId?.takeIf { to.id == item.environmentId })?.let { put("projectId", it) }
                            })
                        }
                    }
                }
            },
        )
    })) {
        Ask(stringResource(R.string.composer_move_this_thread_to_another_computer), item.continuationPrompt ?: item.reason)
        if (lifted) return@RequestSurface
        if (all == null) Box(Modifier.padding(horizontal = RequestInset.current, vertical = 16.dp)) { Dots() }
        else Column {
            all.forEach { option ->
                Choice(option.label, option.reason, null, option.id == target, false, enabled && selectable(option)) { target = option.id }
            }
            if (all.isEmpty() && answering.problem == null) Text(stringResource(R.string.composer_no_linked_computer_can_take_this_thread), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = colors.muted)
        }
        if (picked != null && picked.projects.isNotEmpty()) Column {
            Text(stringResource(R.string.composer_project_on, picked.label), Vita.type.label, Modifier.padding(horizontal = RequestInset.current, vertical = 6.dp), color = colors.muted)
            picked.projects.forEach { (id, title, path) ->
                Choice(title.ifEmpty { path }, path.takeIf { title.isNotEmpty() && it.isNotEmpty() }, null, id == project, false, enabled, path = true) { project = id }
            }
        }
        if (waiting) Text(stringResource(R.string.composer_messages_on_this_phone_still_have_to), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = colors.muted)
        Problem(answering, reveal = true)
    }
}

/** A report the agent wrote for the makers of its server. Exactly this text is sent, or nothing. */
@Composable
internal fun ReportCard(connection: EnvironmentConnection, item: TurnItem, enabled: Boolean, answering: Answering) {
    val preview = item.preview.obj()
    fun answer(value: String) = answering.run(value) {
        connection.call("agentFeedback.answerRequest", buildJsonObject { put("threadId", item.threadId); put("turnItemId", item.id); put("answer", value) })
    }
    val report = listOf("expected" to stringResource(R.string.composer_expected), "actual" to stringResource(R.string.composer_happened), "workaround" to stringResource(R.string.composer_workaround)).mapNotNull { (key, label) -> preview?.get(key).str()?.takeIf { it.isNotBlank() }?.let { "$label\n$it" } }.joinToString("\n\n")
    var opened by rememberSaveable(item.id) { mutableStateOf(false) }
    val unread = unread(report, opened)
    val lifted = LocalLifted.current
    RequestSurface(actions = if (lifted) null else ({
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_dont_send), place, Tone.Quiet, enabled && answering.busy == null) { answer("decline") }
            },
            ahead = { place ->
                Button(stringResource(R.string.composer_send_report), place, enabled = enabled && !unread && answering.busy == null) { answer("send") }
            },
        )
    })) {
        Ask(stringResource(R.string.composer_send_this_report_to_t3), preview?.get("subject").str())
        Exactly(report, opened) { opened = true }
        if (lifted) return@RequestSurface
        if (unread) Unread(report)
        Problem(answering, reveal = true)
    }
}

/** A child's approval, for the screen of its parent, which sends the answer itself. */
@Composable
fun RequestCard(item: TurnItem, machine: String, onDecide: suspend (String) -> Unit) {
    val answering = rememberAnswering(machine, "child/${item.threadId}/${item.id}", LocalRequestPlace.current ?: rememberAnswerStates().elsewhere)
    LeavesAnswered(answering)
    val chat = remember(item.threadId, item.id) { WaitingChat(dev.mako.vita.code.data.ThreadKey(machine, item.threadId), item.id, item.type, item.requestId) }
    CompositionLocalProvider(LocalRequestDock provides RequestDock(chat) {}) {
        ApprovalCard(item, null, 1, true, answering, target = stringResource(R.string.composer_request_on, machine), onDecide = onDecide)
    }
}

private fun Modifier.mark(line: Color, fill: Color, amount: () -> Float): Modifier = drawBehind {
    val radius = size.minDimension / 2
    drawCircle(line, radius - 1.dp.toPx(), style = Stroke(1.6.dp.toPx()))
    drawCircle(fill, radius * amount().coerceAtLeast(0f))
}
