package dev.mako.vita.code.composer

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.icon.MovingIcon
import dev.mako.vita.code.ui.icon.rememberIconPlay
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus
import java.text.NumberFormat
import kotlinx.coroutines.flow.collectLatest

internal enum class Tool { Add, Model, Agents, Dictate, Stop, Help }

/** The least room for the model, which is its sign alone. */
private val ModelLeast = 41.dp
private val GlyphWidth = 44.dp
private val StopWidth = 48.dp

/**
 * The controls beside the send button. The agents keep their place next to the model, whose name gives way first: the
 * effort goes, then the name, and its sign stays. Where even that finds no room, as with very large text while an agent
 * works, the microphone is not shown.
 *
 * With [stops] the button that stops an agent comes beside Send with the first word. Its room is kept free until then, so
 * that the name of the model does not change under somebody who begins to write.
 */
@Composable
internal fun DockTools(stops: Boolean = false, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { parts, constraints ->
        val width = constraints.maxWidth
        fun find(tool: Tool) = parts.find { it.layoutId == tool }
        val fixed = listOf(Tool.Add, Tool.Stop, Tool.Help).mapNotNull { tool -> find(tool)?.let { tool to it.measure(Constraints()) } }.toMap().toMutableMap()
        val model = find(Tool.Model)
        val least = if (model == null) 0 else ModelLeast.roundToPx()
        val glyph = GlyphWidth.roundToPx()
        var left = width - fixed.values.sumOf { it.width }
        val agents = find(Tool.Agents)?.measure(Constraints(maxWidth = left.coerceAtLeast(glyph)))
        left -= agents?.width ?: 0
        // Its width is known, so it need not be asked for one and then be left out, which would ask for another pass, forever.
        if (left - glyph >= least) find(Tool.Dictate)?.measure(Constraints())?.let { fixed[Tool.Dictate] = it; left -= it.width }
        val kept = StopWidth.roundToPx().takeIf { stops && Tool.Stop !in fixed && left - it >= least } ?: 0
        val chip = model?.takeIf { left >= least }?.measure(Constraints(maxWidth = left - kept))
        val height = maxOf(fixed.values.maxOfOrNull { it.height } ?: 0, chip?.height ?: 0, agents?.height ?: 0)
        layout(width, height) {
            val first = fixed[Tool.Add]
            first?.placeRelative(0, (height - first.height) / 2)
            chip?.placeRelative(first?.width ?: 0, (height - chip.height) / 2)
            agents?.placeRelative((first?.width ?: 0) + (chip?.width ?: 0), (height - agents.height) / 2)
            var end = width
            for (tool in listOf(Tool.Stop, Tool.Dictate, Tool.Help)) fixed[tool]?.let { end -= it.width; it.placeRelative(end, (height - it.height) / 2) }
        }
    }
}

/**
 * Count requests first, then active agents. History keeps the same button without a live badge.
 */
@Composable
internal fun AgentsButton(agents: DockAgents, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Vita.colors
    val play = rememberIconPlay()
    val status = when {
        agents.asks > 0 -> ThreadStatus.Input
        agents.running > 0 -> ThreadStatus.Working
        agents.parked > 0 -> ThreadStatus.Waiting
        else -> null
    }
    val count = when (status) {
        ThreadStatus.Input -> agents.asks
        ThreadStatus.Working -> agents.running
        else -> agents.parked
    }
    val number = remember(count, LocalConfiguration.current.locales) { NumberFormat.getIntegerInstance().format(count) }
    val state = when (status) {
        ThreadStatus.Input -> pluralStringResource(CoreR.plurals.core_thread_agents_need_you, agents.asks, agents.asks)
        ThreadStatus.Working -> pluralStringResource(CoreR.plurals.core_thread_agents_working, agents.total, agents.total, agents.running)
        ThreadStatus.Waiting -> stringResource(CoreR.string.core_thread_waiting_named, number)
        else -> stringResource(CoreR.string.core_thread_agents_in_history, agents.total)
    }
    Box(
        modifier.namedPress("${stringResource(CoreR.string.core_thread_agents)}, $state") { play.play(); onClick() }.widthIn(min = 48.dp).heightIn(min = 48.dp).padding(start = 4.dp, end = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(colors.lifted, CircleShape).heightIn(min = 38.dp).padding(start = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box {
                MovingIcon(Icons.Agents, play, size = 19.dp) { colors.ink }
                // It lies on the corner, so nothing moves when the work begins or ends.
                if (status != null) Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).background(colors.lifted, CircleShape).padding(1.dp)) {
                    if (status == ThreadStatus.Waiting) Icon(Icons.Pause, size = 10.dp, color = colors.amber, stroke = 3.2f)
                    else Pulse(status, size = 9.dp)
                }
            }
            if (count > 0) Text(number, Vita.type.label.copy(fontFeatureSettings = "tnum"), color = colors.ink, maxLines = 1)
        }
    }
}

/** Something that finds room or does not. It gives way over a moment, and so it comes back. */
@Stable
private class Fits {
    /** Whether it has room now, which is only known while measuring. */
    var fits by mutableStateOf(true)

    /** How far it still reaches over its room while it gives way, in pixels. */
    var over by mutableIntStateOf(0)
    private val at = Animatable(-1f)

    /** From 0 to 1, how far it is there. The first time it is simply so. */
    val seen: Float get() = if (at.value < 0f) (if (fits) 1f else 0f) else at.value.coerceIn(0f, 1f)

    suspend fun follow() = snapshotFlow { fits }.collectLatest { if (at.value < 0f) at.snapTo(if (it) 1f else 0f) else at.animateTo(if (it) 1f else 0f, Springs.quick()) }
}

/** The word is gone before the edge that comes after it reaches it. */
private fun faded(seen: Float): Float = ((seen - 0.55f) / 0.45f).coerceIn(0f, 1f)

/**
 * A name, and after it a word that goes where there is no room for both. Its room closes behind it, so that what stands
 * around them moves on without a jump. With [alone] it is the name that goes there. [rest] knows how far that has come.
 */
@Composable
private fun NameAndWord(name: String, word: String, withAccount: Boolean, alone: Boolean, ink: Color, quiet: Color, rest: Fits) {
    LaunchedEffect(rest) { rest.follow() }
    Layout({
        BasicText(name, style = Vita.type.label.copy(color = ink), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
        Text(word, if (withAccount) Vita.type.tiny else Vita.type.label, color = quiet, maxLines = 1)
    }, measurePolicy = remember(rest, alone) { NameAndWordPolicy(rest, alone) })
}

private class NameAndWordPolicy(private val rest: Fits, private val alone: Boolean) : MeasurePolicy {
    private fun Density.gap(word: Int) = if (word == 0) 0 else 6.dp.roundToPx()

    /** Before the words and after them. It goes with them, so that a sign without words stands in the middle. */
    private fun Density.lead() = 7.dp.roundToPx()
    private fun Density.sides() = lead() + 3.dp.roundToPx()

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val name = measurables[0].maxIntrinsicWidth(Constraints.Infinity)
        val effort = measurables[1].maxIntrinsicWidth(Constraints.Infinity)
        val whole = name + gap(effort) + effort
        val room = if (constraints.hasBoundedWidth) (constraints.maxWidth - sides()).coerceAtLeast(0) else Constraints.Infinity
        // Both are measured whether they are shown or not. Asking one for its width and then leaving it out would ask for another pass, forever.
        val first = measurables[0].measure(Constraints(maxWidth = room))
        val second = measurables[1].measure(if (alone) Constraints(maxWidth = room) else Constraints())
        rest.fits = whole <= room
        rest.over = 0
        // Two letters and dots name nothing. The sign says more.
        if (room < minOf(if (alone) effort else name, (NameLeast * fontScale).roundToPx())) return layout(0, first.height) {}
        if (alone && !rest.fits) return layout(minOf(second.width, room) + sides(), second.height) { second.placeRelative(lead(), 0) }
        val width = lerp(first.width, whole, rest.seen)
        rest.over = (width - room).coerceAtLeast(0)
        return layout(width - rest.over + sides(), maxOf(first.height, second.height)) {
            first.placeRelative(lead(), 0)
            if (second.width > 0 && rest.seen > 0f) second.placeRelativeWithLayer(lead() + first.width + gap(second.width), 0) { alpha = faded(rest.seen) }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = 0
    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = measurables.map { it.maxIntrinsicWidth(height) }.let { (name, word) -> name + gap(word) + word } + sides()
}

/** Space for several small glyphs. A single 44sp measurement grows more slowly with large text. */
private val NameLeast = 44.dp

/** The model that answers and how hard it thinks, which is left out where there is no room for both. */
@Composable
internal fun ModelChip(name: String, effort: String, driver: String?, open: Boolean, spoken: String, modifier: Modifier = Modifier, sliding: Boolean = false, account: String? = null, plan: Boolean = false, onClick: () -> Unit) {
    val colors = Vita.colors
    val fill by animateColorAsState(if (open) colors.accent else colors.lifted, Springs.settle(), label = "chip")
    val ink by animateColorAsState(if (open) colors.onAccent else colors.ink, Springs.settle(), label = "chip ink")
    Box(modifier.namedPress(spoken, onClick = onClick).widthIn(min = 48.dp).heightIn(min = 48.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
        // Other words are another matter, and stand there at once.
        val rest = remember(name, account, effort) { Fits() }
        Row(
            Modifier.drawBehind {
                val over = rest.over
                drawRoundRect(fill, Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else -over.toFloat(), 0f), Size(size.width + over, size.height), CornerRadius(size.height / 2))
            }.heightIn(min = 38.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModelMark(driver, 17.dp, ink, turned = open)
            // Keep the account visible when two routes offer the same model. Sliding still previews the effort.
            val primary = account ?: name
            val note = if (account == null || sliding || plan) effort else name
            val quiet = if (open) ink.copy(alpha = 0.66f) else if (sliding) ink else colors.muted
            NameAndWord(primary, note, account != null && !sliding, sliding && effort.isNotEmpty(), ink, quiet, rest)
        }
    }
}

/** A plain sign for each kind of agent, told apart by its shape. [turned] on a ground that is light in the dark theme and dark in the light one. */
@Composable
internal fun ModelMark(driver: String?, size: Dp, ink: Color = Vita.colors.ink, turned: Boolean = false) {
    val sign = AgentSign.of(driver)
    Icon(sign.path, size = size, color = sign.color(dark = Vita.colors.dark != turned) ?: ink)
}

/** A quiet sign in the dock. */
@Composable
internal fun DockGlyph(path: String, label: String, modifier: Modifier = Modifier, tint: Color = Vita.colors.muted, onClick: () -> Unit) {
    val play = rememberIconPlay()
    Box(modifier.size(44.dp, 48.dp).namedPress(label) { play.play(); onClick() }, contentAlignment = Alignment.Center) { MovingIcon(path, play, size = 21.dp) { tint } }
}
