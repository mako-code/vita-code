package dev.mako.vita.code.thread

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.Streams
import dev.mako.vita.code.ui.motion.drifts
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.strand.Round
import dev.mako.vita.code.ui.strand.Runner
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaType

/** Where the words of a step start, from the edge of the screen. */
internal val StepStart = 54.dp

/** The line and its dots stand this far from the edge. */
private val RailAt = 33.5.dp
/** Steps stand close, as lines of one text. The area that can be touched is larger and overlaps. */
private val StepHeight = 37.dp

/** How far a step is. Of all that runs at once only the newest is [Now], so there is one light in the conversation. */
internal enum class Going { Over, Beside, Now }

/** Whether the work goes on above and below a step, so that the line between the dots does too, and how far the step is. */
@Immutable
internal data class StepRail(val above: Boolean = false, val below: Boolean = false, val going: Going = Going.Over)

internal enum class Dot { Done, Beside, Running, Waiting, Failed }

internal fun dotOf(going: Going, failed: Boolean): Dot = when (going) {
    Going.Now -> Dot.Running
    Going.Beside -> Dot.Beside
    Going.Over -> if (failed) Dot.Failed else Dot.Done
}

internal val VitaType.step: TextStyle get() = body.copy(fontSize = body.fontSize * 0.90625f, lineHeight = body.fontSize * 1.3125f)
internal val VitaType.stepNow: TextStyle get() = body.copy(fontSize = body.fontSize * 0.96875f, lineHeight = body.fontSize * 1.3125f, fontWeight = FontWeight(500))

/** The space above the words of a step, which puts a single line in the middle of its row. */
@Composable
internal fun stepTop(): Dp = with(LocalDensity.current) { ((StepHeight - Vita.type.step.lineHeight.toDp()) / 2).coerceAtLeast(8.dp) }

/** The line alone, running on beside something that belongs to the step above it. */
@Composable
internal fun Modifier.railBeside(rail: StepRail): Modifier {
    val color = Vita.colors.line
    if (!rail.below) return this
    return drawBehind {
        val x = RailAt.toPx().let { if (layoutDirection == LayoutDirection.Rtl) size.width - it else it }
        drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
    }
}

/** A slow breath between 0 and 1, or a still 1 where nothing should move. Read it while drawing. */
@Composable
internal fun rememberBreath(active: Boolean): State<Float> = rememberLoop(1_500, active, back = true)

/** What of the line beside an agent is drawn, from [from] to [to], and the height [bend] at which its branch leaves it. */
internal data class Trunk(val from: Float, val to: Float, val bend: Float)

/** Null for an agent alone, which has no line to stand beside. One that comes first branches off the line below it. */
internal fun trunkOf(rail: StepRail, y: Float, height: Float, bend: Float): Trunk? = when {
    rail.above -> Trunk(0f, if (rail.below) height else y - bend, y - bend)
    rail.below -> Trunk(minOf(y + bend, height), height, minOf(y + bend, height))
    else -> null
}

/** The line at the left of the work, with the dot of this step on it. An agent's dot stands on a [branch] of its own while the line goes on. */
@Composable
internal fun Modifier.rail(rail: StepRail, dot: Dot, branch: Boolean = false, symbol: String? = null): Modifier {
    val colors = Vita.colors
    val top = stepTop()
    val light = Vita.light
    val turn = rememberLoop(Round, dot == Dot.Running)
    val density = LocalDensity.current.density
    val runner = remember(light, density) { Runner(light, density) }
    val line = Vita.type.step.lineHeight
    val asks = Vita.asks
    val sign = when (dot) {
        Dot.Done -> symbol
        Dot.Failed -> Icons.Warning
        else -> null
    }
    val icon = remember(sign) { sign?.let { PathParser().parsePathString(it).toPath() } }
    // Resolve the moving ring into the final glyph in the draw pass. No layout or list animation
    // is needed for a step that only changed status. Rows entering already complete start at rest.
    val settled = animateFloatAsState(if (icon != null) 1f else 0f, Springs.quick(), label = "Step outcome")
    val drawing: DrawScope.() -> Unit = {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val trunk = RailAt.toPx().let { if (rtl) size.width - it else it }
        val x = if (!branch) trunk else trunk + 11.dp.toPx() * if (rtl) -1 else 1
        val y = top.toPx() + line.toPx() / 2
        // Leave air on both sides of the glyph, including transparent interiors and the live ring.
        val gap = (if (icon == null) 9.dp else 12.dp).toPx()
        val width = 1.5.dp.toPx()
        val running = dot == Dot.Running
        if (branch) trunkOf(rail, y, size.height, 9.dp.toPx())?.let { line ->
            drawLine(colors.line, Offset(trunk, line.from), Offset(trunk, line.to), width)
            val out = Path().apply {
                moveTo(trunk, line.bend)
                quadraticTo(trunk, y, trunk + (x - trunk) * 0.32f, y)
            }
            drawPath(out, colors.line, style = Stroke(width, cap = StrokeCap.Round))
        }
        if (!branch && rail.above && y > gap) {
            val from = Offset(x, 0f)
            val to = Offset(x, y - gap)
            if (running) drawLine(Brush.verticalGradient(listOf(colors.line, light.start), 0f, to.y), from, to, width) else drawLine(colors.line, from, to, width)
        }
        if (!branch && rail.below && size.height > y + gap) drawLine(colors.line, Offset(x, y + gap), Offset(x, size.height), width)
        val radius = 4.5.dp.toPx()
        if (icon != null) {
            val progress = settled.value.coerceIn(0f, 1f)
            if (progress < 1f) drawCircle(light.body, radius * (1f - 0.3f * progress), Offset(x, y),
                alpha = 1f - progress, style = Stroke(1.6.dp.toPx()))
            val side = (13f + 5f * progress) * density
            withTransform({
                translate(x - side / 2, y - side / 2)
                scale(side / 24f, side / 24f, Offset.Zero)
            }) {
                drawPath(icon, if (dot == Dot.Failed) colors.rose else colors.muted, alpha = progress, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        } else when (dot) {
            Dot.Done -> drawCircle(colors.faint, radius - 0.8.dp.toPx(), Offset(x, y), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
            Dot.Beside -> drawCircle(light.body, radius - 0.8.dp.toPx(), Offset(x, y), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
            Dot.Failed -> { drawCircle(colors.rose, radius, Offset(x, y), style = Stroke(1.6.dp.toPx())); drawCircle(colors.rose, radius * 0.4f, Offset(x, y)) }
            Dot.Waiting -> { drawCircle(asks, radius + 1.dp.toPx(), Offset(x, y), style = Stroke(1.6.dp.toPx())); drawCircle(asks, radius * 0.5f, Offset(x, y)) }
            Dot.Running -> with(runner) { draw(Offset(x, y), radius + 1.2.dp.toPx(), turn.value, colors.line) }
        }
    }
    return if (dot == Dot.Running) drifts(Streams, colors.ground, mark = { turn.value.toBits() }, runs = { true }, draw = drawing) else drawBehind(drawing)
}
