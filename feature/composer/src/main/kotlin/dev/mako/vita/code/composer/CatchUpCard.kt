package dev.mako.vita.code.composer

import android.os.SystemClock
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.StrandForm
import dev.mako.vita.code.ui.strand.StrandLine
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Strands
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.strand.drawStrands
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.CatchUp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The share of the page it may take. The rest of it scrolls inside. */
private const val Most = 0.45f

/** A finger that has pulled it this far down closes it, and one that is faster than this, in dp a second. */
private const val Closes = 0.3f
private const val Fast = 900f

/**
 * How the card stands. Everything is read while measuring, so nothing is composed while it moves, and it can be
 * caught anywhere on its way.
 */
@Stable
private class CardMotion(private val scope: CoroutineScope, private val density: Density, shape: CatchingUp.Shape) {
    /** 0 is away, 1 is there. */
    val there = Animatable(if (shape == CatchingUp.Shape.Away) 0f else 1f)

    /** 0 is its first line, 1 all of it. */
    val open = Animatable(if (shape == CatchingUp.Shape.Open) 1f else 0f)

    /** Its height, on the way to the one the words want. 0 until they are measured for the first time. */
    val tall = Animatable(0f)
    var wants by mutableIntStateOf(0)
        private set
    private var line = 0
    private var speed = 0f

    fun measured(whole: Int, line: Int) {
        wants = whole
        this.line = line
    }

    private fun whole(): Float = lerp(line.toFloat(), if (tall.value > 0f) tall.value else wants.toFloat(), open.value)
    fun height(): Int = (whole() * there.value).roundToInt().coerceAtLeast(0)

    suspend fun follow() = snapshotFlow { wants }.collectLatest { if (it > 0) { if (tall.value == 0f) tall.snapTo(it.toFloat()) else tall.animateTo(it.toFloat(), Springs.spatial()) } }

    suspend fun go(shape: CatchingUp.Shape) {
        val thrown = speed.also { speed = 0f }
        if (shape == CatchingUp.Shape.Away) {
            there.animateTo(0f, Springs.spatial(), thrown)
            tall.snapTo(0f)
            wants = 0
            return
        }
        // Built first, so that its edge uncovers words that are there.
        if (there.value == 0f) {
            open.snapTo(if (shape == CatchingUp.Shape.Open) 1f else 0f)
            snapshotFlow { wants }.first { it > 0 }
            // Known from the start, or the next change of the words would be a jump.
            tall.snapTo(wants.toFloat())
        }
        scope.launch { there.animateTo(1f, Springs.spatial()) }
        open.animateTo(if (shape == CatchingUp.Shape.Open) 1f else 0f, Springs.spatial())
    }

    private fun set(value: Float) { scope.launch(start = CoroutineStart.UNDISPATCHED) { there.snapTo(value) } }

    /** A finger moves its upper edge down by [by] pixels. Returns what of that it took. */
    fun pull(by: Float): Float {
        val whole = whole().coerceAtLeast(1f)
        val before = there.value
        val next = (before - by / whole).coerceIn(0f, 1f)
        set(next)
        return (before - next) * whole
    }

    val pulled: Boolean get() = there.value < 1f

    /** The finger is gone, at [velocity] pixels a second. */
    fun letGo(velocity: Float, close: () -> Unit) {
        val fast = with(density) { Fast.dp.toPx() }
        if (velocity > fast || 1f - there.value > Closes && velocity > -fast) {
            speed = -velocity / whole().coerceAtLeast(1f)
            close()
        } else back()
    }

    /** A back gesture that is held gives a little of the way back. */
    fun hold(progress: Float) = set(1f - progress * 0.22f)
    fun back() { scope.launch { there.animateTo(1f, Springs.spatial()) } }
}

/**
 * Where the thread stands, above the message and in the same card. It grows out of the message box and goes back
 * into it, and leaves the field and its tools in their places.
 */
@Composable
internal fun CatchUpCard(about: CatchingUp, place: CatchUpPlace?, /** Nothing was opened after it that Back has to close first. */ last: Boolean, onStep: (CatchUp.Step) -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val colors = Vita.colors
    val motion = remember(about, density) { CardMotion(scope, density, about.shape) }
    LaunchedEffect(motion) { motion.follow() }
    LaunchedEffect(motion, about.shape) { motion.go(about.shape) }
    val built by remember(motion) { derivedStateOf { about.shape != CatchingUp.Shape.Away || motion.there.value > 0f } }
    if (!built) return
    val open = about.shape == CatchingUp.Shape.Open
    PredictiveBackHandler(open && last) { events ->
        try {
            events.collect { motion.hold(it.progress) }
            about.close()
        } catch (_: CancellationException) {
            motion.back()
        }
    }
    Learn(about)
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds().drawBehind { rule(colors.line, size.height - 0.5.dp.toPx(), motion.there.value) },
        content = {
            Panel(about, place, motion, onStep, Modifier.graphicsLayer { alpha = (motion.open.value * 1.8f - 0.8f).coerceIn(0f, 1f) * (motion.there.value * 2.2f - 0.2f).coerceIn(0f, 1f) }.then(if (open) Modifier else Modifier.clearAndSetSemantics { }))
            FirstLine(about, !open, Modifier.graphicsLayer { alpha = (1f - motion.open.value * 2.25f).coerceIn(0f, 1f) * (motion.there.value * 2.2f - 0.2f).coerceIn(0f, 1f) }.then(if (open) Modifier.clearAndSetSemantics { } else Modifier))
        },
    ) { (panel, line), constraints ->
        val width = constraints.maxWidth
        val most = if (constraints.hasBoundedHeight) (constraints.maxHeight * Most).roundToInt() else Constraints.Infinity
        val whole = panel.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = most))
        val first = line.measure(Constraints(minWidth = width, maxWidth = width))
        motion.measured(whole.height, first.height)
        layout(width, motion.height()) {
            if (motion.open.value > 0f) whole.place(0, 0)
            if (motion.open.value < 1f) first.place(0, 0)
        }
    }
}

/** A line across the card, from where its words begin to where they end. */
private fun DrawScope.rule(color: Color, y: Float, alpha: Float = 1f) {
    val side = DockText.toPx()
    drawLine(color, Offset(side, y), Offset(size.width - side, y), 0.75.dp.toPx().coerceAtLeast(1f), alpha = alpha.coerceIn(0f, 1f))
}

@Composable
private fun Panel(about: CatchingUp, place: CatchUpPlace?, motion: CardMotion, onStep: (CatchUp.Step) -> Unit, modifier: Modifier) {
    val scroll = rememberScrollState()
    val close by rememberUpdatedState { about.close() }
    val drag = rememberDraggableState { motion.pull(it) }
    // A finger that has moved the words is reading, also when it comes back to where they begin.
    val reads = remember { booleanArrayOf(false) }
    val pull = remember(motion) {
        object : NestedScrollConnection {
            // On its way down it comes up again before its words scroll.
            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (source == NestedScrollSource.UserInput && available.y < 0f && motion.pulled) Offset(0f, motion.pull(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (consumed.y != 0f) reads[0] = true
                return if (available.y > 0f && !reads[0]) Offset(0f, motion.pull(available.y)) else Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!motion.pulled) return Velocity.Zero
                motion.letGo(available.y) { close() }
                return available
            }
        }
    }
    LaunchedEffect(about.reading) { if (about.reading) scroll.scrollTo(0) }
    Column(
        modifier.semantics { isTraversalGroup = true }
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); reads[0] = false } }
            .nestedScroll(pull)
            .draggable(drag, Orientation.Vertical, enabled = about.shape == CatchingUp.Shape.Open, onDragStopped = { motion.letGo(it) { close() } }),
    ) {
        Head(about)
        if (!about.reading) Column(Modifier.weight(1f, fill = false).goesOn(scroll, Vita.colors.sheet, Vita.colors.faint).verticalScroll(scroll)) { Body(about, place, onStep) }
        Announce(about)
    }
}

/** Lets words that go on beyond an edge dissolve there, with a sign for more below, so that nobody takes the cut for the end. */
private fun Modifier.goesOn(scroll: ScrollState, ground: Color, sign: Color): Modifier = drawWithCache {
    val more = PathParser().parsePathString(Icons.Chevron).toPath()
    val icon = 17.dp.toPx()
    val tall = 30.dp.toPx()
    val above = Brush.verticalGradient(listOf(ground, ground.copy(alpha = 0f)), 0f, tall)
    val below = Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), size.height - tall, size.height)
    onDrawWithContent {
        drawContent()
        val left = scroll.maxValue - scroll.value
        if (scroll.value > 0) drawRect(above, size = Size(size.width, tall), alpha = (scroll.value / tall).coerceAtMost(1f))
        if (left > 0) {
            val seen = (left / tall).coerceAtMost(1f)
            drawRect(below, Offset(0f, size.height - tall), Size(size.width, tall), alpha = seen)
            // In line with the close above it.
            val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 28.dp.toPx() - icon / 2 else 28.dp.toPx() - icon / 2
            translate(x, size.height - icon - 5.dp.toPx()) { scale(icon / 24f, Offset.Zero) { drawPath(more, sign, alpha = seen, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
        }
    }
}

@Composable
private fun Head(about: CatchingUp) {
    val context = LocalGraph.current.context
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = DockText, end = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(about.reading, Modifier.weight(1f), { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, Alignment.CenterStart, label = "head") { reading ->
            if (reading) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.composer_catch_up_reading), Vita.type.label, Modifier.padding(vertical = 8.dp), color = Vita.colors.muted, maxLines = 2)
                ReadingStrand(about.since, Modifier.weight(1f).height(26.dp))
            } else Text(stringResource(if (about.error == null) R.string.composer_where_it_stands else R.string.composer_catch_me_up), Vita.type.tiny, Modifier.semantics { heading() }.padding(vertical = 8.dp), color = Vita.colors.muted, maxLines = 2)
        }
        val quiet = Vita.colors.faint
        if (!about.writing && about.error == null) {
            val words = about.words
            DockGlyph(Icons.Copy, stringResource(R.string.composer_copy), tint = quiet) { context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(null, words.text())) }
            DockGlyph(Icons.Refresh, stringResource(R.string.composer_write_again), tint = quiet) { about.write() }
        }
        DockGlyph(Icons.Close, stringResource(R.string.composer_close), tint = Vita.colors.muted) { about.close() }
    }
}

@Composable
private fun Body(about: CatchingUp, place: CatchUpPlace?, onStep: (CatchUp.Step) -> Unit) {
    val colors = Vita.colors
    val words = about.words
    val side = Modifier.padding(horizontal = DockText)
    about.error?.let {
        Text(it, Vita.type.body, side.padding(bottom = 4.dp), color = colors.rose)
        if (about.inSettings) LocalNavigator.current.let { navigator -> StepRow(stringResource(R.string.composer_settings), colors.ink, null, first = true) { navigator.open(Route.Settings(WritingHelpPage)) } }
        else StepRow(stringResource(R.string.composer_try_again), colors.ink, null, first = true) { about.write() }
        if (!words.empty) Part(stringResource(R.string.composer_where_it_stands))
    }
    if (words.now.isNotEmpty()) Text(words.now, Vita.type.body, side.padding(bottom = 6.dp))
    if (words.rest.isNotEmpty()) Text(words.rest, Vita.type.body, side.padding(bottom = 6.dp), color = if (words.now.isEmpty()) colors.ink else colors.muted)
    if (words.changed.isNotEmpty()) {
        Part(stringResource(R.string.composer_what_changed))
        words.changed.forEach { ChangeRow(it, place) }
    }
    if (words.next.isNotEmpty() || words.asks != null) {
        Part(stringResource(R.string.composer_what_to_do_next))
        words.asks?.let { StepRow(it, Vita.asks, stringResource(R.string.composer_show_question), first = true) { about.fold(); place?.onAsked?.invoke() } }
        words.next.forEachIndexed { index, step -> StepRow(step.words, colors.ink, stringResource(R.string.composer_into_the_message), first = index == 0 && words.asks == null) { onStep(step) } }
    }
    Spacer(Modifier.height(4.dp))
}

/** The line between two parts, which is the heading of the one below for a screen reader. */
@Composable
private fun Part(name: String) {
    val line = Vita.colors.line
    Spacer(Modifier.fillMaxWidth().height(15.dp).semantics { heading(); contentDescription = name }.drawBehind { rule(line, size.height / 2) })
}

@Composable
private fun ChangeRow(change: CatchUp.Change, place: CatchUpPlace?) {
    val colors = Vita.colors
    val file = remember(change.name, place?.files) { CatchUp.file(change.name, place?.files.orEmpty()) }
    val name = change.name?.let { if (file != null) file.substringAfterLast('/') else short(it, 44) }
    val said = buildAnnotatedString {
        if (name != null) withStyle(SpanStyle(color = if (file != null) colors.ink else colors.muted, fontWeight = FontWeight(500))) { append(name) }
        if (name != null && change.what.isNotEmpty()) append("   ")
        append(change.what)
    }
    BasicText(
        said,
        Modifier.fillMaxWidth().then(if (file == null || place == null) Modifier else Modifier.touchRow(label = stringResource(R.string.composer_open_changes), inset = 8.dp) { place.onFile(file) })
            .padding(horizontal = DockText, vertical = 5.dp),
        Vita.type.value.copy(color = colors.muted),
    )
}

/** Something to do. The white bar lies under the finger, as on every row. */
@Composable
private fun StepRow(words: String, color: Color, label: String?, first: Boolean, onClick: () -> Unit) {
    val line = Vita.colors.line
    val glide = rememberGlide()
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(source, glide) {
        var focused = false
        source.interactions.collectLatest { event ->
            if (event is FocusInteraction) focused = event is FocusInteraction.Focus
            if (event is PressInteraction.Press || focused) glide.touch(source)
            else if (event is PressInteraction.Release || event is PressInteraction.Cancel || event is FocusInteraction.Unfocus) {
                // Even the quickest tap is answered.
                if (event is PressInteraction.Release) delay(90)
                glide.touch(null)
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().drawBehind { if (!first) rule(line, 0f) }.glideOver(glide).clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 8.dp).glideStop(glide, source).heightIn(min = 48.dp).padding(horizontal = DockText - 8.dp, vertical = 11.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(words, Vita.type.row.hyphenated(), color = color) }
}

/** What is left of it while the user writes. */
@Composable
private fun FirstLine(about: CatchingUp, enabled: Boolean, modifier: Modifier) {
    val words = about.words
    val said = if (about.reading) stringResource(R.string.composer_catch_up_reading) else about.error ?: words.now.ifEmpty { words.rest }.ifEmpty { stringResource(R.string.composer_catch_me_up) }
    Row(
        modifier.fillMaxWidth().touchRow(enabled, stringResource(R.string.composer_show_all), inset = 8.dp) { about.unfold() }.heightIn(min = 48.dp).padding(start = DockText, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(said, Vita.type.label, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 1)
        Icon(ComposerIcons.Up, size = 17.dp, color = Vita.colors.faint)
    }
}

/** Says for a screen reader that it reads, and then the whole answer once. It draws nothing. */
@Composable
private fun Announce(about: CatchingUp) {
    val reads = stringResource(R.string.composer_catch_up_reading)
    var said by remember { mutableStateOf("") }
    LaunchedEffect(about.reading, about.writing) {
        said = if (about.reading) reads else if (about.writing) "" else about.error ?: about.words.text()
        // Nobody should meet it a second time while going through the card.
        delay(1_500)
        said = ""
    }
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said })
}

/** Remembers how long the first words took, which is what the strand measures the next wait against. */
@Composable
private fun Learn(about: CatchingUp) {
    val prefs = LocalGraph.current.prefs
    val waited = remember(about) { booleanArrayOf(false) }
    LaunchedEffect(about, about.reading) {
        if (about.reading) waited[0] = true
        else if (waited[0]) {
            waited[0] = false
            if (about.error == null) prefs[ComposerPrefs.catchUpMs] = (prefs[ComposerPrefs.catchUpMs] + (SystemClock.elapsedRealtime() - about.since).coerceIn(1_000, 120_000)) / 2
        }
    }
}

/** How far the reading has come after [ms], when it [usually] takes that long. It never says that it is done. */
internal fun readShare(ms: Long, usually: Long): Float = 1f - exp(-1.7f * ms.coerceAtLeast(0) / usually.coerceAtLeast(1))

/** A few strands that run along a line as far as they have [reach]ed, and lie flat at both ends. */
private class ReadForm : StrandForm() {
    var reach = 0f
    var color = Color.Unspecified

    override fun strands(family: Int) = 5

    override fun lay(line: StrandLine, family: Int, strand: Int, stage: StrandStage) {
        val m = strand / 4f - 0.5f
        for (i in 0 until line.points) {
            val u = i / (line.points - 1f)
            val lies = sin(u * PI.toFloat())
            line.x[i] = u * reach * stage.width
            line.y[i] = stage.height / 2 + 3.6f * stage.dp * lies * sin(line.x[i] / (15f * stage.dp) - stage.time * 2.6f + m * 2.4f) * (0.45f + 0.55f * cos(stage.time * 0.9f + m * 3f))
            line.veil[i] = (u / 0.12f).coerceAtMost(1f)
            line.paint(i, color)
        }
        line.reach = maxOf(1.1f, 0.6f * stage.dp)
        line.alpha = if (strand == 2) 0.95f else 0.4f
    }
}

/** Runs from the words to the end of the line, as far as the time the last ones took has passed. */
@Composable
private fun ReadingStrand(since: Long, modifier: Modifier) {
    val colors = Vita.colors
    val usually = LocalGraph.current.prefs.let { prefs -> remember { prefs[ComposerPrefs.catchUpMs] } }
    val onTop by rememberUpdatedState(LocalOnTop.current)
    val strands = remember { Strands() }
    val stage = remember { StrandStage() }
    val form = remember { ReadForm() }
    val light = Vita.light
    remember(colors, light) {
        stage.paint(colors)
        form.color = light.body
    }
    val flow = rememberFlow({ onTop }) { seconds ->
        stage.time += seconds
        form.reach = readShare(SystemClock.elapsedRealtime() - since, usually)
        true
    }
    // One that stands still would measure nothing.
    Spacer(if (flow.still) modifier else modifier.flows(flow).graphicsLayer().drawBehind {
        flow.follow()
        // Large words may leave it no room to measure anything in.
        if (size.width < 28.dp.toPx()) return@drawBehind
        val from = size.width * form.reach
        val (a, b) = if (layoutDirection == LayoutDirection.Ltr) from to size.width else 0f to size.width - from
        drawLine(colors.line, Offset(a, size.height / 2), Offset(b, size.height / 2), 0.75.dp.toPx().coerceAtLeast(1f))
        drawStrands(strands, form, stage)
    })
}
