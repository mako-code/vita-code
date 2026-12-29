package dev.mako.vita.code.composer

import dev.mako.vita.code.ui.motion.LocalWaveVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.PolishState
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockOutline
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.FieldWords
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.polishEdge
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.strand.SignWidth
import dev.mako.vita.code.ui.strand.WorkSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.protocol.ContextWindow
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadState
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** The one thing to say about now. Its [kind] sets the color of the dot, and whether the open box says it too. */
@Immutable
data class NowLine(
    val kind: Kind,
    val text: String,
    /** When it began, in the computer's time. */
    val since: Long? = null,
    val agents: Int = 0,
) {
    /** [Told] is the summary of the turn that runs, which only Live progress knows. */
    enum class Kind(
        /** Said in the open box too. What the agent does stands at the end of the conversation, so the box says that only while the end is out of sight. */
        val stays: Boolean = false,
    ) { Working, Told(true), Waiting(true), Trouble(true), Queued(true), Settled, Asleep, Awake }
}

/** How a thread stands that nobody works on. The box rests with it as one line until somebody writes. */
@Immutable
internal class Rest(val line: NowLine, val action: String?, val run: () -> Unit)

/** The agents of a chat, working or done: how many there are, how many work and how many wait for the user. */
@Immutable
data class DockAgents(val total: Int, val running: Int = 0, val asks: Int = 0, val parked: Int = 0)

/** The current turn's plan and localized labels shared with the thread. */
@Immutable
data class DockSteps(val plan: TaskList, val heading: String, val label: String, val count: String)

/** What the conversation tells the dock under it, and the other way round. */
@Stable
class NowState {
    /** What the box says about now, or null while the conversation shows it itself. */
    var line by mutableStateOf<NowLine?>(null)

    /** Somebody reads, so the dock may rest as a slim bar. */
    var reading by mutableStateOf(false)

    /** A finger moves the conversation, or it still runs on from one. */
    var led: () -> Boolean by mutableStateOf({ false })

    /** Much has happened here since the user was last here. The empty field offers to tell. */
    var missed by mutableStateOf(false)

    /** Brings what the agent said last into view. */
    var showLast: () -> Unit by mutableStateOf({})

    /** The agents that work or worked for this chat, or null while it has none. */
    var agents by mutableStateOf<DockAgents?>(null)

    /** Opens the list of [agents]. */
    val agentsOrigin = Origin(24.dp, 12.dp)
    var openAgents: () -> Unit by mutableStateOf({})

    /** How full the agent's memory is, for the header. */
    internal var memory by mutableStateOf<ContextWindow?>(null)
    internal var compacts by mutableStateOf(false)
    internal var allowance by mutableStateOf<dev.mako.vita.protocol.UsageLeft?>(null)
    internal val modelUsed get() = allowance?.let { 1f - it.left }
    internal val memoryOrigin = Origin(24.dp, 12.dp)
    internal var openMemory: () -> Unit by mutableStateOf({})

    /** Direct access to real steps requires no writing helper. */
    var steps by mutableStateOf<DockSteps?>(null)
    var openSteps: (Origin) -> Unit by mutableStateOf({})

    /** How many messages wait their turn. */
    var queued by mutableIntStateOf(0)
        internal set

    /** Opens the waiting messages. */
    var openQueue: () -> Unit by mutableStateOf({})
        internal set
}

/** Whether a sentence or a card lies in the dock, which is a card itself. */
internal val LocalDocked = staticCompositionLocalOf { false }

/** Lets the parts of the dock know which shape it has. */
@Stable
internal class DockShape(val now: NowState) {
    /** Nothing above the field needs the user. */
    var free by mutableStateOf(true)
    var slim by mutableStateOf(false)

    var focused by mutableStateOf(false)

    /** Whether a keyboard is there or on its way, so that the box changes with it and not after it. */
    var keyboard: State<Boolean>? by mutableStateOf(null)
    val keyboardOpen: Boolean get() = keyboard?.value == true

    /** Somebody writes the message, with the keyboard open. */
    val typing: Boolean get() = focused && keyboardOpen

    /** What stands in the field, to be lifted out of it when it is sent. */
    val words = FieldWords()
    val settings = RunSettings()
}

private val Slim = 54.dp

/** Between the way to the agents and the button that sends, so that each is a thing of its own to the eye and to the finger. */
private val MarkGap = 8.dp

/** The main button travels over the bar with a page that goes, and what stood beside it is gone before it comes there. */
internal fun besideKnob(page: Float): Float = ((page - 0.75f) / 0.25f).coerceIn(0f, 1f)

/** The share of its room at which the line about now can't be seen any more. */
private const val LineGone = 0.4f

/** Where text starts inside the dock. */
internal val DockText = 20.dp

/** Words that take each other's place in the dock. */
internal val HandedOver = Handover()

/**
 * Everything at the bottom of a conversation, in the one bar of the app: what happens now, what the agent
 * waits for, and the message being written. In its place on the page it leaves as much room as the bar takes,
 * which includes the gap below it, the keyboard and the navigation bar.
 */
@Composable
fun ChatDock(
    environmentId: String,
    threadId: String,
    states: Flow<ThreadState>,
    now: NowState,
    modifier: Modifier = Modifier,
    /** The line about now was touched. It is what the menu about it grows out of. */
    onNow: (Origin) -> Unit = {},
    above: @Composable () -> Unit = {},
) {
    // The dock can stay mounted when navigation changes its chat. Scope remembered lines,
    // interrupted animations and the lifetime of the old collector to their conversation.
    PageDock {
        key(environmentId, threadId) { ThreadComposer(environmentId, threadId, states, now, onNow, above) }
    }
    DockRoom(modifier)
}

/** What a page writes into the bar. */
@Composable
internal fun DockCard(turn: PolishState? = null, content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(LocalDocked provides true) {
    Column(Modifier.fillMaxWidth().then(if (turn != null) Modifier.polishEdge(turn, DockOutline) else Modifier), content = content)
}

private enum class Part { Now, Strip, Head, Field, Rows, Brief, Tools, Primary, Mark }

/**
 * The line about now, the message and its controls. At rest it is one slim line. Both shapes are one
 * number read while measuring, so the change costs no composition and can be turned around half way.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DockPanel(
    slim: Boolean,
    line: NowLine?,
    strip: (@Composable () -> Unit)?,
    onTouch: () -> Unit,
    now: @Composable (NowLine) -> Unit,
    mark: @Composable () -> Unit,
    tools: @Composable () -> Unit,
    primary: @Composable () -> Unit,
    /** Stands small above the message, for a box that asks for something. */
    head: (@Composable () -> Unit)? = null,
    /** Choices between the message and its controls, and the same on one line for where there is too little height. */
    rows: (@Composable () -> Unit)? = null,
    brief: @Composable () -> Unit = {},
    /** The words in [field], which are told how far the box has come after them. */
    written: FieldWords? = null,
    /** New words form in [field] and make room for themselves over a moment. The edge of the box then goes with them, and not after them. */
    forms: () -> Boolean = { false },
    field: @Composable () -> Unit,
) {
    val rise = remember { Animatable(if (slim) 0f else 1f) }
    val shelf = remember { Animatable(if (strip != null) 1f else 0f) }
    val tell = remember { Animatable(if (line != null) 1f else 0f) }
    LaunchedEffect(slim) { rise.animateTo(if (slim) 0f else 1f, Springs.spatial()) }
    LaunchedEffect(strip != null) { shelf.animateTo(if (strip != null) 1f else 0f, Springs.spatial()) }
    LaunchedEffect(line != null) { tell.animateTo(if (line != null) 1f else 0f, Springs.spatial()) }
    // All of them can close after what they held is already gone.
    val marked by remember { derivedStateOf { rise.value < 0.5f } }
    val last = remember { mutableStateOf(line) }
    if (line != null) last.value = line
    val tall = remember { intArrayOf(0) }
    // The words stand where they belong at once, and the edge of the box goes after them.
    val words = remember { EdgeAfter() }
    val bottom = WindowInsets.navigationBars.union(WindowInsets.ime)
    val destination = WindowInsets.navigationBars.union(WindowInsets.imeAnimationTarget)
    val leads by rememberUpdatedState(forms)
    LaunchedEffect(words) { words.goes = { leads() }; words.follow { leads() } }
    if (written != null) DisposableEffect(written) {
        written.edge = { words.shown(it) }
        onDispose { written.edge = { it } }
    }
    val told = remember { EdgeAfter() }
    val page = LocalWaveVisibility.current
    LaunchedEffect(told) { told.follow { tell.value < 0.01f } }
    Layout(
        modifier = Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { onTouch() } },
        content = {
            Box(Modifier.layoutId(Part.Strip).tourAccess(TourSpot.Send).graphicsLayer { alpha = (shelf.value * 1.5f - 0.5f).coerceIn(0f, 1f) }) { strip?.invoke() }
            // In the slim bar the line about now stands where the message would. Whichever goes is gone before the other comes.
            Box(Modifier.layoutId(Part.Field).tourAccess(TourSpot.Send).graphicsLayer { alpha = maxOf(1f - tell.value / LineGone, rise.value * 2.5f - 1.5f).coerceIn(0f, 1f) }.drawWithContent {
                val hidden = size.height - words.shown(size.height.roundToInt())
                if (hidden <= 0f) drawContent() else clipRect(top = hidden) { this@drawWithContent.drawContent() }
            }) { field() }
            Box(Modifier.layoutId(Part.Head)) { head?.invoke() }
            Box(Modifier.layoutId(Part.Rows)) { rows?.invoke() }
            Box(Modifier.layoutId(Part.Brief)) { if (rows != null) brief() }
            Box(
                Modifier.layoutId(Part.Tools).graphicsLayer {
                    alpha = (rise.value * 1.8f - 0.8f).coerceIn(0f, 1f)
                    translationY = (1f - rise.value) * 10.dp.toPx()
                },
            ) { tools() }
            Box(Modifier.layoutId(Part.Mark).graphicsLayer { alpha = (1f - rise.value * 2f).coerceIn(0f, 1f) * besideKnob(page()) }) { if (slim || marked) mark() }
            Box(Modifier.layoutId(Part.Primary).tourAccess(TourSpot.Send)) { primary() }
            Box(Modifier.layoutId(Part.Now).tourAccess(TourSpot.Send).graphicsLayer { alpha = ((tell.value - LineGone) / (1f - LineGone)).coerceIn(0f, 1f) }.drawWithContent {
                val room = if (rise.value > 0.5f) told.shown(size.height.roundToInt()).toFloat() else size.height
                if (room >= size.height) drawContent() else clipRect(bottom = room) { this@drawWithContent.drawContent() }
            }) { last.value?.takeIf { line != null || tell.value > 0.01f }?.let { now(it) } }
        },
    ) { parts, constraints ->
        val t = rise.value
        val near = t.coerceIn(0f, 1f)
        val width = constraints.maxWidth
        fun part(id: Part) = parts.first { it.layoutId == id }
        val resting = Slim.roundToPx()
        val button = part(Part.Primary).measure(Constraints())
        val glyph = part(Part.Mark).measure(Constraints())
        val gap = if (glyph.width > 0) MarkGap.roundToPx() else 0
        val taken = button.width + gap + glyph.width + 4.dp.roundToPx()
        val start = DockText.roundToPx()
        val end = lerp(taken.toFloat(), start.toFloat(), near).roundToInt()
        val room = (width - start - end).coerceAtLeast(0)
        // Only the words give way. They get the room of what stands beside them once that can't be seen any more.
        val said = part(Part.Now).measure(Constraints(maxWidth = lerp((width - taken).toFloat(), width.toFloat(), (near * 2f - 1f).coerceAtLeast(0f)).roundToInt().coerceAtLeast(0)))
        if (said.height > 0) told.wants = said.height
        val saidTall = if (said.height > 0) (told.shown(said.height) * tell.value).roundToInt() else 0
        val side = 4.dp.roundToPx()
        val toolbar = part(Part.Tools).measure(Constraints.fixedWidth((width - button.width - side * 2).coerceAtLeast(0)))
        val question = part(Part.Head).measure(Constraints(maxWidth = room))
        val whole = part(Part.Rows).measure(Constraints(maxWidth = width))
        val short = part(Part.Brief).measure(Constraints(maxWidth = width))
        // Reserve the toolbar and a line for typing before measuring attachments. In landscape
        // with the keyboard up, a full strip could push both Remove and Send outside the dock.
        val controls = maxOf(toolbar.height, button.height)
        val above = saidTall + question.height + lerp(17.dp.toPx(), 9.dp.toPx(), tell.value).roundToInt()
        val below = 7.dp.roundToPx() + controls + side
        val shelfRoom = if (!constraints.hasBoundedHeight) Constraints.Infinity else
            (constraints.maxHeight - above - below - short.height - resting / 2).coerceAtLeast(0)
        val shelfPart = part(Part.Strip).measure(Constraints(maxWidth = width, maxHeight = shelfRoom))
        if (shelfPart.height > 0) tall[0] = shelfPart.height
        val shelfHeight = (tall[0] * shelf.value).roundToInt().coerceIn(0, shelfRoom)
        val top = above + shelfHeight
        val rest0 = top + below
        // What is left for the message and the choices under it. Two lines of the message come first.
        val left = if (constraints.hasBoundedHeight) (constraints.maxHeight - rest0).coerceAtLeast(0) else Constraints.Infinity
        val field = part(Part.Field)
        val choices = if (whole.height == 0 || left == Constraints.Infinity || whole.height + 64.dp.roundToPx() <= left) whole else short
        val most = when {
            left == Constraints.Infinity -> left
            whole.height > 0 -> (left - choices.height).coerceAtLeast(resting / 2)
            else -> (constraints.maxHeight * 0.4f).roundToInt().coerceIn(minOf(resting, left), maxOf(left, resting / 2))
        }
        val text = field.measure(Constraints(minWidth = room, maxWidth = room, maxHeight = most))
        words.fit(text.height, most, destination.getBottom(this)) { bottom.getBottom(this) }
        val shown = words.shown(text.height).coerceAtMost(if (left == Constraints.Infinity) left else maxOf(left - choices.height, text.height))
        val open = rest0 + shown + choices.height
        val rest = maxOf(resting, text.height + 24.dp.roundToPx())
        val height = lerp(rest.toFloat(), open.toFloat(), t).roundToInt().coerceAtLeast(resting)
        layout(width, height) {
            if (shelfHeight > 0) shelfPart.place(0, saidTall)
            text.placeRelative(start, lerp((rest - text.height) / 2f, (top + shown - text.height).toFloat(), t).roundToInt())
            question.placeRelative(start, top - question.height - 1.dp.roundToPx())
            if (choices.height > 0) choices.placeRelative(0, top + shown + 7.dp.roundToPx())
            if (t > 0.01f) toolbar.placeRelative(side, height - side - controls + (controls - toolbar.height) / 2)
            val line = lerp((rest - controls) / 2f, side.toFloat(), t).roundToInt()
            button.placeRelative(width - button.width - side, height - line - controls + (controls - button.height) / 2)
            if (near < 0.6f) glyph.placeRelative(width - button.width - side - gap - glyph.width, (height - glyph.height) / 2)
            if (tell.value > 0.01f) said.placeRelative(0, lerp((rest - said.height) / 2f - 5.dp.toPx(), 0f, t).roundToInt())
        }
    }
}

/** A height that goes after the one that is wanted on a spring. It is read while measuring and drawing. */
@Stable
private class EdgeAfter {
    var wants by mutableIntStateOf(0)
    private val at = Animatable(0f)

    /** What it goes after moves on its own just now, and this goes with it. */
    var goes: () -> Boolean by mutableStateOf({ false })

    // The host measures with the final keyboard inset. A second spring on a long field can
    // overshoot the final position, then bounce back. Only that resize follows the keyboard.
    private class Resize(val from: Int, val height: Int, var previous: Int = from)
    private var resize: Resize? = null
    private var destination = -1
    private var constrained = false
    private var synced by mutableIntStateOf(-1)

    fun fit(height: Int, limit: Int, target: Int, bottom: () -> Int) {
        if (destination != target) {
            // Insets can be delivered a measure pass before the new height constraint.
            // Keep the starting point even when the field still has its old height.
            val start = resize?.previous ?: destination
            val follows = constrained || height == limit || wants != height
            resize = if (follows && start >= 0 && start != target && wants != 0 && !goes()) {
                Resize(start, shown(wants))
            } else null
            destination = target
        }
        constrained = height == limit
        if (height != wants) {
            wants = height
            synced = -1
        }
        val moving = resize ?: return
        val now = bottom()
        moving.previous = now
        val fraction = ((now - moving.from).toFloat() / (target - moving.from)).coerceIn(0f, 1f)
        synced = lerp(moving.height, height, fraction)
        if (now == target) resize = null
    }

    /** While it is [away] nobody sees it, so it begins at its end. */
    suspend fun follow(away: () -> Boolean = { false }) = snapshotFlow { wants }.collectLatest {
        if (at.value == 0f || synced >= 0 || away()) at.snapTo(it.toFloat()) else at.animateTo(it.toFloat(), Springs.spatial())
    }

    fun shown(whole: Int): Int = when {
        goes() -> whole
        synced >= 0 -> synced
        at.value == 0f -> whole
        else -> at.value.roundToInt()
    }
}

/** A single line in the collapsed box or when an alert replaces the progress display. */
@Composable
internal fun NowRow(line: NowLine, queued: Int, slim: Boolean, onClick: ((Origin) -> Unit)?) {
    val colors = Vita.colors
    val told = line.kind == NowLine.Kind.Told
    val origin = rememberOrigin(20.dp, 0.dp)
    Row(
        Modifier.fillMaxWidth().menuOrigin(origin)
            .then(if (onClick != null) Modifier.press(label = stringResource(R.string.composer_show_now)) { onClick(origin) } else Modifier)
            .heightIn(min = 34.dp).padding(start = DockText, end = if (slim) 4.dp else 18.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // What the agent is at as a whole flows. The step that runs has its ring in the chat right above.
        if (line.kind == NowLine.Kind.Working || told) WorkSign() else LiveSign(
            when (line.kind) {
                NowLine.Kind.Working, NowLine.Kind.Told -> LiveKind.Works
                NowLine.Kind.Waiting -> LiveKind.Waits
                NowLine.Kind.Trouble -> LiveKind.Trouble
                NowLine.Kind.Queued -> LiveKind.Queued
                NowLine.Kind.Settled -> LiveKind.Settled
                NowLine.Kind.Asleep -> LiveKind.Asleep
                NowLine.Kind.Awake -> LiveKind.Awake
            }, Modifier.width(SignWidth),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            AnimatedContent(
                line, Modifier, { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, Alignment.CenterStart, label = "now",
                contentKey = { it.kind to it.text },
            ) { now ->
                if (now.kind != NowLine.Kind.Told) WholeLine(now.text, if (now.kind == NowLine.Kind.Working) colors.ink else colors.muted, urgent = now.kind == NowLine.Kind.Trouble)
                else Text(now.text, Vita.type.body.hyphenated(), maxLines = 2)
            }
        }
        if (!slim && queued > 0 && line.kind != NowLine.Kind.Queued) Text(pluralStringResource(R.plurals.composer_queued, queued, queued), Vita.type.small, color = colors.muted, maxLines = 1)
    }
}

/** One line of all the words there are. What does not fit is pulled into sight, and the line dissolves where it goes on. */
@Composable
internal fun WholeLine(text: String, color: Color, modifier: Modifier = Modifier, /** Said aloud as soon as it stands there. */ urgent: Boolean = false) {
    val scroll = rememberScrollState()
    val ground = Vita.colors.sheet
    Box(
        // To a screen reader it is its words, and nothing that scrolls.
        modifier.clearAndSetSemantics { this.text = AnnotatedString(text); if (urgent) liveRegion = LiveRegionMode.Polite }.drawWithContent {
            drawContent()
            val wide = 28.dp.toPx()
            val ltr = layoutDirection == LayoutDirection.Ltr
            fun fade(left: Boolean, much: Float) {
                if (much <= 0f) return
                val from = if (left) 0f else size.width - wide
                drawRect(Brush.horizontalGradient(if (left) listOf(ground, ground.copy(alpha = 0f)) else listOf(ground.copy(alpha = 0f), ground), from, from + wide), Offset(from, 0f), Size(wide, size.height), alpha = much.coerceAtMost(1f))
            }
            fade(ltr, scroll.value / wide)
            fade(!ltr, (scroll.maxValue - scroll.value) / wide)
        }.horizontalScroll(scroll),
    ) { BasicText(text, style = Vita.type.label.copy(color = color), softWrap = false, maxLines = 1) }
}
