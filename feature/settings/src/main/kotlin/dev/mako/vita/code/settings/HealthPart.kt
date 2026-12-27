package dev.mako.vita.code.settings

import dev.mako.vita.protocol.connectedWords
import androidx.compose.ui.semantics.heading
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.StrainedAgent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Load
import dev.mako.vita.protocol.PressureKind
import dev.mako.vita.protocol.Strain
import dev.mako.vita.protocol.TraceGapMs
import dev.mako.vita.protocol.TraceMs
import kotlinx.coroutines.delay

/** Marks one number with everything that belongs to it. */
internal val HealthKey = SemanticsPropertyKey<Unit>("Health")

/** A number that a part of a page is about, below the headline of that page. */
internal val Vita.amount: TextStyle
    @Composable get() = type.headline.let { it.copy(fontSize = it.fontSize * 0.84f, lineHeight = it.lineHeight * 0.87f, letterSpacing = (-0.6).sp) }

/** Narrower than that two numbers have no room beside each other. */
private val TwoFit = 300.dp

/** So many disks stand on the page. All others are behind a touch. */
private const val MostDisks = 4

/** How [connection] is doing, asked for as long as its page is seen. The page holds it, since a list forgets what is scrolled away. */
@Composable
internal fun rememberHealth(connection: EnvironmentConnection): State<Health?> {
    val resources = LocalResources.current
    WatchHealth(connection, PageEveryMs)
    return remember(connection, resources) { connection.health(resources) }.collectAsStateWithLifecycle(null)
}

/**
 * How [connection] is doing now: its processor, memory and disks, and what it is short of. Nothing where the computer can't
 * say. It comes in once and then has its height, so that nothing below it ever moves under a finger.
 */
@Composable
internal fun HealthPart(connection: EnvironmentConnection, state: State<Health?>) {
    val health by state
    Reveal(health != null) {
        val now = health ?: return@Reveal
        Column(Modifier.padding(top = 8.dp)) {
            Gauges(now)
            Below(connection.id, now)
        }
    }
}

/** What there was last, for something that still shows it while it goes. */
@Composable
private fun <T : Any> kept(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}

@Composable
private fun Gauges(health: Health) = BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
    val two = maxWidth / LocalDensity.current.fontScale >= TwoFit
    var all by rememberSaveable { mutableStateOf(false) }
    val old = health.since != null
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        val shown = if (all || health.disks.size <= MostDisks) health.disks else health.disks.take(MostDisks)
        if (two) Beside({ GaugeView(health.processor, old, it, health.trace) }, { GaugeView(health.memory, old, it) }) else {
            GaugeView(health.processor, old, trace = health.trace)
            GaugeView(health.memory, old)
        }
        // One that has nothing beside it gets all of the width, and that is the one T3 works on.
        val alone = if (!two) shown.size else if (shown.size <= 3) shown.size % 2 else 0
        shown.take(alone).forEach { disk -> GaugeView(disk, old) }
        shown.drop(alone).chunked(2).forEach { pair -> Beside({ GaugeView(pair[0], old, it) }, { modifier -> pair.getOrNull(1)?.let { GaugeView(it, old, modifier) } ?: Spacer(modifier) }) }
        if (health.disks.size > MostDisks) Box(Modifier.touchRow(inset = 0.dp) { all = !all }.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(if (all) stringResource(R.string.settings_show_less) else stringResource(R.string.settings_show_all, health.disks.size), Vita.type.label)
        }
    }
}

/** Two columns whose lines are on one height, however many lines their words take. */
@Composable
private fun Beside(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
    first(Modifier.weight(1f).fillMaxHeight())
    second(Modifier.weight(1f).fillMaxHeight())
}

/** Ink and the wave as long as all is well. The other colors are the computer's own word for it. */
@Composable
private fun Strain.ink(calm: Color): Color = when (this) {
    Strain.None -> calm
    Strain.Elevated -> Vita.colors.amber
    Strain.Severe -> Vita.colors.rose
}

/** One number with its name and its line: how full it is, or its [trace]. It is composed anew only for what is new about itself. */
@Composable
private fun GaugeView(gauge: Gauge, old: Boolean, modifier: Modifier = Modifier, trace: List<Load>? = null) {
    val ink by animateColorAsState(gauge.strain.ink(if (old) Vita.colors.muted else Vita.colors.ink), Springs.settle(), label = "number")
    val color = animateColorAsState(gauge.strain.ink(if (old) Vita.colors.faint else Vita.light.body), Springs.settle(), label = "line")
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = gauge.said; this[HealthKey] = Unit }) {
        val at = gauge.words.indexOf(gauge.number)
        val before = gauge.words.take(at.coerceAtLeast(0)).trim()
        val after = gauge.words.drop(at + gauge.number.length).trim()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (before.isNotEmpty()) Text(before, Vita.type.value, Modifier.alignByBaseline(), color = Vita.colors.muted)
            // One figure more or less moves the words behind it with it, and does not make them leap.
            Figures(gauge.number, Vita.amount.copy(fontFeatureSettings = "tnum"), Modifier.alignByBaseline().animateContentSize(Springs.settle()), color = ink, align = Alignment.Start)
            if (after.isNotEmpty()) Text(after, Vita.type.value, Modifier.alignByBaseline(), color = Vita.colors.muted)
        }
        Text(gauge.name, Vita.type.small, Modifier.padding(top = 1.dp, bottom = 10.dp), color = Vita.colors.muted)
        // The name beside it may take more lines, or the line below it more room.
        Spacer(Modifier.weight(1f))
        if (trace == null) Level(gauge.share) { color.value } else Trace(trace) { color.value }
    }
}

/** In a language that is read from the right everything is drawn the other way round. */
private inline fun DrawScope.read(crossinline draw: DrawScope.() -> Unit) = scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) { draw() }

/** How full something is. */
@Composable
private fun Level(share: Float, color: () -> Color) {
    val level = remember { Animatable(share) }
    LaunchedEffect(share) { level.animateTo(share, Springs.settle()) }
    val track = Vita.colors.line
    Spacer(Modifier.fillMaxWidth().height(3.dp).drawWithCache {
        val round = CornerRadius(size.height / 2)
        onDrawBehind {
            read {
                drawRoundRect(track, cornerRadius = round)
                if (level.value > 0.002f) drawRoundRect(color(), size = Size((size.width * level.value).coerceIn(size.height, size.width), size.height), cornerRadius = round)
            }
        }
    })
}

/** The end of a curve, which goes after the last measurement. */
private class TraceEnd {
    private var last: Load? = null

    /** So much later than what is seen at the end the last measurement was. */
    var behind by mutableFloatStateOf(0f)

    /** The curve has become longer. In that same frame it still ends where it did. */
    fun aim(trace: List<Load>) {
        val next = trace.lastOrNull()
        val before = last
        behind = if (next == null || before == null || trace.size < 2) 0f else (behind + (next.at - before.at)).coerceIn(0f, (next.at - trace.first().at).toFloat())
        last = next
    }
}

/** Flat at every measurement, so that the next one changes nothing of what is there already. */
private fun List<Load>.shareAt(at: Float): Float {
    val end = last().at
    val next = indexOfFirst { it.at - end >= at }
    if (next < 0) return last().share
    if (next == 0) return first().share
    val from = (this[next - 1].at - end).toFloat()
    val way = (at - from) / ((this[next].at - end) - from)
    return lerp(this[next - 1].share, this[next].share, way * way * (3 - 2 * way))
}

/**
 * The load of the last minute, as far as somebody has looked. Now is always at its end, and what was before goes away from
 * it. A single measurement is no curve, and the number says it already, so until the second one there is only the line.
 */
@Composable
private fun Trace(trace: List<Load>, color: () -> Color) {
    val end = remember { TraceEnd() }
    remember(trace) { end.aim(trace) }
    LaunchedEffect(trace) { animate(end.behind, 0f, 0f, Springs.passage()) { value, _ -> end.behind = value.coerceAtLeast(0f) } }
    val track = Vita.colors.line
    val glow = if (Vita.colors.dark) 0.26f else 0.16f
    Spacer(Modifier.fillMaxWidth().height(TraceHigh).drawWithCache {
        val line = Path()
        val area = Path()
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val dot = 3.dp.toPx()
        val floor = size.height - 1.dp.toPx()
        val now = size.width - dot
        val scale = now / TraceMs
        fun y(share: Float) = floor - (floor - dot) * share
        onDrawBehind {
            read {
                drawLine(track, Offset(0f, size.height - 0.5.dp.toPx()), Offset(size.width, size.height - 0.5.dp.toPx()), 1.dp.toPx())
                if (trace.size < 2) return@read
                val last = trace.last().at
                val shift = end.behind
                // The second measurement brings the curve, which comes up as it grows.
                val seen = if (trace.size > 2) 1f else (1f - shift / (last - trace[0].at)).coerceIn(0f, 1f)
                fun x(at: Long) = now + (at - last + shift) * scale
                val ink = color()
                line.rewind()
                area.rewind()
                var from = 0
                for (i in trace.indices) {
                    val here = trace[i]
                    // Where nobody looked there is a hole.
                    if (i == 0 || here.at - trace[i - 1].at > TraceGapMs) {
                        line.moveTo(x(here.at), y(here.share))
                        area.moveTo(x(here.at), floor); area.lineTo(x(here.at), y(here.share))
                        from = i
                    } else {
                        val before = trace[i - 1]
                        val half = (x(before.at) + x(here.at)) / 2
                        line.cubicTo(half, y(before.share), half, y(here.share), x(here.at), y(here.share))
                        area.cubicTo(half, y(before.share), half, y(here.share), x(here.at), y(here.share))
                    }
                    if (i == trace.lastIndex || trace[i + 1].at - here.at > TraceGapMs) { area.lineTo(x(here.at), floor); area.lineTo(x(trace[from].at), floor); area.close() }
                }
                clipRect(0f, -dot, now, size.height) {
                    drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = glow), ink.copy(alpha = 0f)), dot, floor), alpha = seen)
                    drawPath(line, ink, alpha = seen, style = stroke)
                }
                drawCircle(ink, dot, Offset(now, y(trace.shareAt(-shift))), alpha = seen)
            }
        }
    })
}

private val TraceHigh = 26.dp

/** What the line below the numbers says: of a computer that is away how old they are, else what it is short of. */
private data class Sentence(val words: String, val strain: Strain)

/** One line for whatever there is to say. It has the room of the longest of its sentences from the start, and stays empty while all is well. */
@Composable
private fun Below(environmentId: String, health: Health) {
    val navigator = LocalNavigator.current
    val since = health.since
    var now by remember(since) { mutableLongStateOf(System.currentTimeMillis()) }
    if (since != null) WhileSeen(since) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - (now - since).mod(60_000L))
        }
    }
    val said = if (since != null) Sentence(stringResource(R.string.health_measured, agoInWords(since, now)), Strain.None) else health.remark?.let { Sentence(it.words, it.strain) }
    val about = health.remark?.about.takeIf { since == null }
    val all = PressureKind.entries.map { stringResource(it.short) } + stringResource(R.string.health_short_over) + stringResource(R.string.health_measured, agoInWords(0, 59 * 60_000L))
    val touch = if (about == null) Modifier else Modifier.touchRow(inset = 0.dp) { navigator.sheet { close -> StrainSheet(environmentId, about, close) } }
    Layout({
        Box(touch.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            AnimatedContent(said, Modifier, { Words.come.togetherWith(Words.leave).using(null) }, Alignment.CenterStart, label = "below the numbers") { shown ->
                if (shown != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val ink = shown.strain.ink(Vita.colors.muted)
                    Text(shown.words, Vita.type.value, Modifier.weight(1f, fill = false), color = ink)
                    if (shown.strain != Strain.None) Icon(Icons.Chevron, size = 16.dp, color = ink)
                }
            }
        }
        all.forEach { Text(it, Vita.type.value, Modifier.clearAndSetSemantics { }) }
    }, Modifier.fillMaxWidth().padding(horizontal = 24.dp)) { parts, constraints ->
        // The sign beside them takes its part of the width.
        val room = parts.drop(1).maxOf { it.minIntrinsicHeight((constraints.maxWidth - 22.dp.roundToPx()).coerceAtLeast(0)) }
        val line = parts[0].measure(constraints.copy(minHeight = 0).let { Constraints.fixed(it.maxWidth, maxOf(room + 12.dp.roundToPx(), 48.dp.roundToPx())) })
        layout(line.width, line.height) { line.placeRelative(0, 0) }
    }
}

/**
 * What a strain means, then who weighs on it most, and only then the rest. Each agent leads to its thread, and those that
 * several threads share lead nowhere. How the phone reaches the computer is another matter, behind a row of its own. It is how things were when it was opened, so that no other row comes under the finger.
 */
@Composable
private fun StrainSheet(environmentId: String, about: StrainAbout, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val connection = LocalGraph.current.environments.find(environmentId)
    @Composable fun Part(words: String) = Text(words, Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), color = Vita.colors.muted)
    @Composable fun Label(words: String) = Text(words, Vita.type.label, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 2.dp).semantics { heading() }, color = Vita.colors.muted)
    @Composable fun Agent(agent: StrainedAgent) = Column(Modifier.layoutWider(16.dp)) {
        ValueRow(agent.name, agent.usage, onClick = agent.threadId?.let { thread -> { close(); navigator.open(Route.Thread(environmentId, thread, agent.name)) } })
    }
    SheetBody(about.parts.first().first) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Part(about.parts.first().second)
            about.agents.firstOrNull()?.let {
                Label(stringResource(R.string.setup_health_most))
                Agent(it)
            }
            if (about.agents.size > 1) {
                Label(stringResource(R.string.setup_health_others))
                about.agents.drop(1).forEach { Agent(it) }
            }
            about.parts.drop(1).forEach { (title, words) ->
                Text(title, Vita.type.row, Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 4.dp))
                Part(words)
            }
            if (connection != null) Column(Modifier.layoutWider(16.dp).padding(top = 8.dp)) {
                ValueRow(stringResource(R.string.setup_health_connection)) { navigator.sheet { ConnectionSheet(connection) } }
            }
        }
    }
}

/** The way to the computer that is in use, apart from how busy it is. */
@Composable
private fun ConnectionSheet(connection: EnvironmentConnection) {
    val route by connection.route.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    SheetBody(stringResource(R.string.setup_health_connection), scrolls = true) {
        val way = route?.connectedWords?.takeIf { link == Link.Online } ?: stringResource(R.string.settings_link_offline)
        Text(way, Vita.type.row, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp))
        Text(stringResource(R.string.setup_health_connection_about, connection.saved.label), Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), color = Vita.colors.muted)
    }
}

private val Words = Handover()

/** One of all computers: how busy it is while it is connected and can say so, and otherwise how it is connected. */
@Composable
internal fun ComputerRow(machine: Machine, onOpen: (Rect?) -> Unit) {
    val resources = LocalResources.current
    val status = machine.statusText(resources)
    if (machine.link != Link.Online) return OpenRow(machine.label, status, onOpen = onOpen)
    val brief by remember(machine.connection, resources) { machine.connection.healthBrief(resources) }.collectAsStateWithLifecycle(null)
    WatchHealth(machine.connection, ListEveryMs)
    OpenRow(machine.label, modifier = Modifier.semantics { stateDescription = brief?.words ?: status }, trailing = {
        AnimatedContent(brief != null, Modifier.clearAndSetSemantics { }, { Words.come.togetherWith(Words.leave).using(null) }, Alignment.CenterEnd, label = "how it is") { known ->
            val said = kept(brief)
            if (known && said != null) Figures(said.words, Vita.type.value, color = said.strain.ink(Vita.colors.muted)) else Text(status, Vita.type.value, color = Vita.colors.muted)
        }
    }, onOpen = onOpen)
}
