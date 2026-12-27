package dev.mako.vita.code.ui.strand

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.abs
import kotlin.math.sin

/** What there is between the phone and a computer. */
enum class LinkState {
    /** Nothing, because it is switched off. */
    Off,

    /** The phone holds out its line, and nobody has taken it yet. */
    Held,

    /** The line is on its way to the computer. */
    OnItsWay,

    /** Connected. */
    Live,

    /** It has fallen. */
    Broken,
}

/** What the computer at the other end looks like. */
enum class ComputerShape {
    Laptop, Desktop, Server;

    companion object {
        /** By the kind of machine a computer says it is. */
        fun of(kind: String?): ComputerShape = when (kind) {
            "desktop", "mac-mini", "mac-studio" -> Desktop
            "server", "cloud" -> Server
            else -> Laptop
        }
    }
}

/** Moves the line towards what is true now. Caught on its way, it goes on from where it is. */
class LinkMotion {
    val pose = LinkPose()
    val stage = StrandStage()
    private val first = StrandLight()
    private val second = StrandLight()
    private var state = LinkState.Held
    private var delay: Int? = null
    private var there = true
    private var fresh = true
    private var falling = 0f
    private var way = 0f
    private var pause = 0f
    private var seen = 1f

    /** [there] is false while no computer has been found yet. */
    fun aim(next: LinkState, delayMs: Int?, computer: Boolean, still: Boolean) {
        if (next != state) falling = 0f
        // A new try starts at the phone, and not from the floor.
        if (next == LinkState.OnItsWay && state == LinkState.Broken) way = 0f
        state = next
        delay = delayMs
        there = computer
        if (fresh || still) land()
        fresh = false
    }

    fun land() {
        pose.reach = when (state) { LinkState.Live, LinkState.Broken -> 1f; LinkState.OnItsWay -> 0.62f; else -> 0.4f }
        pose.fall = if (state == LinkState.Broken) 1f else 0f
        pose.live = liveness()
        pose.shown = if (state == LinkState.Off) 0f else 1f
        pose.spark = NoSpark
        seen = if (there) 1f else 0f
    }

    private fun liveness() = when (state) { LinkState.Live -> 1f; LinkState.OnItsWay -> 0.5f; LinkState.Held -> 0.26f; else -> 0f }

    /** Answers whether anything still moves. */
    fun go(seconds: Float): Boolean {
        val reach = when (state) {
            LinkState.Live, LinkState.Broken -> 1f
            // It feels its way there and draws back a little, again and again.
            LinkState.OnItsWay -> { way += seconds; 0.6f + 0.3f * sin(way * 1.9f - 1.2f) }
            else -> 0.4f
        }
        pose.reach = pose.reach.toward(reach, if (state == LinkState.Live) 6f else 4f, seconds)
        if (state == LinkState.Broken) {
            // It falls like a thing and settles after a small bounce.
            falling += seconds * 9f
            pose.fall += falling * seconds
            if (pose.fall >= 1f) {
                pose.fall = 1f
                falling = if (falling > 0.7f) -falling * 0.28f else 0f
            }
        } else pose.fall = pose.fall.toward(0f, 7f, seconds)
        pose.live = pose.live.toward(liveness(), 3.4f, seconds)
        pose.shown = pose.shown.toward(if (state == LinkState.Off) 0f else 1f, 5f, seconds)
        seen = seen.toward(if (there) 1f else 0f, 4f, seconds)
        val crossing = delay?.let(::crossing)
        // The strands turn as quickly as words travel.
        pose.turn += seconds * pose.live * if (crossing == null) 0.9f else (1.7f / crossing).coerceIn(0.5f, 2.6f)
        if (state == LinkState.Live && crossing != null && pose.live > 0.7f) {
            if (pause > 0f) pause -= seconds else {
                pose.spark = (if (pose.spark == NoSpark) -0.1f else pose.spark) + seconds * 1.2f / crossing
                if (pose.spark > 1.1f) { pose.spark = NoSpark; pause = 0.9f }
            }
        } else pose.spark = NoSpark
        return when (state) {
            LinkState.Live, LinkState.OnItsWay, LinkState.Held -> true
            LinkState.Broken -> pose.fall < 1f || falling != 0f || pose.live > 0f || pose.reach < 1f
            LinkState.Off -> pose.shown > 0f || seen != (if (there) 1f else 0f)
        }
    }

    /** Puts both devices around [middle] in a picture that is [width] wide. */
    fun DrawScope.place(middle: Offset, width: Float) {
        pose.from = middle.x - width / 2 + 87.dp.toPx()
        pose.to = middle.x + width / 2 - (74 + 48).dp.toPx()
        pose.level = middle.y
        pose.floor = middle.y + 49.dp.toPx()
    }

    fun paint(colors: VitaColors, light: LiveLight) {
        stage.paint(colors)
        pose.near = light.body
        pose.far = light.end
        pose.down = colors.rose
    }

    fun DrawScope.light(middle: Offset, width: Float, strength: Float = 1f) {
        val much = pose.live * pose.shown * (1f - pose.fall) * strength * if (stage.dark) 0.3f else 0.13f
        val mirrored = layoutDirection == LayoutDirection.Rtl
        fun x(share: Float) = ((middle.x - width / 2 + width * share) / size.width).let { if (mirrored) 1f - it else it }
        with(first) { draw(pose.near, x(0.38f), middle.y / size.height, width * 0.36f / size.width, 104.dp.toPx() / size.height, much) }
        with(second) { draw(pose.far, x(0.68f), middle.y / size.height, width * 0.34f / size.width, 104.dp.toPx() / size.height, much * 0.9f * (0.3f + 0.7f * pose.reach)) }
    }

    /** The phone and the computer in fine lines. They hide the ends of the strands. */
    fun DrawScope.devices(middle: Offset, width: Float, shape: ComputerShape, colors: VitaColors, ground: Color, alpha: Float = 1f) {
        val mirrored = layoutDirection == LayoutDirection.Rtl
        val stroke = Stroke(1.9.dp.toPx())
        fun box(x: Float, y: Float, wide: Float, tall: Float, corner: Float, color: Color, line: Boolean) {
            val left = (middle.x - width / 2 + x.dp.toPx()).let { if (mirrored) size.width - it - wide.dp.toPx() else it }
            val top = Offset(left, middle.y + y.dp.toPx())
            val whole = Size(wide.dp.toPx(), tall.dp.toPx())
            val round = CornerRadius(corner.dp.toPx())
            if (line) {
                if (ground != Color.Transparent) drawRoundRect(ground, top, whole, round, alpha = alpha)
                drawRoundRect(color, top, whole, round, style = stroke, alpha = alpha)
            } else drawRoundRect(color, top, whole, round, alpha = alpha)
        }
        box(37f, -49f, 50f, 98f, 12f, colors.ink, true)
        box(54f, 38f, 16f, 2.4f, 1.2f, colors.ink, false)
        // A computer nobody has found yet is only hinted at.
        val color = androidx.compose.ui.graphics.lerp(colors.line, colors.ink, seen * if (state == LinkState.Off) 0.35f else 1f)
        val at = width / density - 74f
        when (shape) {
            ComputerShape.Laptop -> {
                box(at - 48f, -39f, 96f, 64f, 9f, color, true)
                box(at - 60f, 31f, 120f, 3.6f, 1.8f, color, false)
            }
            ComputerShape.Desktop -> {
                box(at - 48f, -43f, 96f, 66f, 8f, color, true)
                box(at - 1f, 24f, 2f, 16f, 0f, color, false)
                box(at - 20f, 40f, 40f, 3.2f, 1.6f, color, false)
            }
            ComputerShape.Server -> for (unit in 0..2) {
                box(at - 48f, -44f + unit * 30f, 96f, 26f, 7f, color, true)
                box(at - 38f, -32.2f + unit * 30f, 14f, 2.4f, 1.2f, color, false)
            }
        }
    }
}

/**
 * Phone and computer with the line between them. It lives with the real [delay], lies on the floor when it is
 * broken, and feels its way across while it is being made. The words beside it say the same.
 */
@Composable
fun LinkScene(state: LinkState, modifier: Modifier = Modifier, delay: Int? = null, shape: ComputerShape = ComputerShape.Laptop, there: Boolean = true, height: Dp = 232.dp, ground: Color = Vita.colors.ground) {
    val colors = Vita.colors
    val motion = remember { LinkMotion() }
    val strands = remember { Strands() }
    val form = remember(motion) { LinkForm(motion.pose) }
    val flow = rememberFlow { motion.go(it) }
    val light = Vita.light
    remember(colors, light) { motion.paint(colors, light) }
    remember(state, delay, there) { motion.aim(state, delay, there, flow.still) }
    LaunchedEffect(state, there) { flow.wake() }
    Spacer(
        modifier.fillMaxWidth().height(height).clearAndSetSemantics { }.flows(flow).drawBehind {
            flow.follow()
            val middle = Offset(size.width / 2, size.height / 2)
            val width = minOf(size.width, 440.dp.toPx())
            with(motion) {
                place(middle, width)
                light(middle, width)
                drawStrands(strands, form, stage)
                devices(middle, width, shape, colors, ground)
            }
        },
    )
}
