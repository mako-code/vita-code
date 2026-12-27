package dev.mako.vita.code.ui.icon

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.rememberStill
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt
import kotlinx.coroutines.launch

/** Sets off the one movement of a [MovingIcon]. Call [play] where the touch is handled or when the thing is done. */
@Stable
class IconPlay {
    private val icons = ArrayList<() -> Unit>(1)

    fun play() = icons.forEach { it() }

    internal fun moves(icon: () -> Unit) { icons += icon }
    internal fun rests(icon: () -> Unit) { icons -= icon }
}

@Composable
fun rememberIconPlay(): IconPlay = remember { IconPlay() }

/**
 * An icon that moves once each time [play] is played, if its movement says something, see [Moves]. It never moves by
 * itself when it is first seen. When [sign] becomes another one, such as play and pause or copy and check, the line of
 * the old one goes back into the pen before the new one is drawn. While [busy], what goes round goes on, and then
 * finishes its round.
 *
 * [color] is read while drawing, and so is every step of the movement: nothing is composed for either.
 */
@Composable
fun MovingIcon(
    sign: String, play: IconPlay? = null, modifier: Modifier = Modifier, size: Dp = 22.dp, stroke: Float = iconLine(size), busy: Boolean = false, color: () -> Color,
) {
    val scope = rememberCoroutineScope()
    val motion = remember { Motion(sign) }
    SideEffect { if (!motion.shows(sign)) scope.launch { motion.show(sign) } }
    if (play != null) DisposableEffect(play) {
        val moves: () -> Unit = { scope.launch { motion.play() } }
        play.moves(moves)
        onDispose { play.rests(moves) }
    }
    // Most icons never go on, and those need no effect that waits for it.
    if (busy || motion.went) {
        val goes = busy && !rememberStill() && LocalOnTop.current
        LaunchedEffect(goes) { if (goes) motion.goOn() else motion.finish() }
    }
    val ink by rememberUpdatedState(color)
    Spacer(modifier.size(size).drawBehind { with(motion) { draw(ink(), stroke) } })
}

private const val NudgeDamping = 0.5f
private val Nudge = spring<Float>(NudgeDamping, 260f)
private const val SwingDamping = 0.24f
private val Swing = spring<Float>(SwingDamping, 420f)
private val Draw = spring<Float>(1f, 260f, 0.004f)

/** A pen is already moving when it touches the paper. */
private const val PenSpeed = 5f
private val Round = spring<Float>(0.92f, 170f, 0.002f)

/** How fast a spring must be pushed to come as far as 1. */
private fun push(damping: Float, stiffness: Float) = sqrt(stiffness) * exp(damping * acos(damping) / sqrt(1f - damping * damping))

/** Milliseconds from round to round for something that goes on. */
private const val RoundMs = 1_300f

/** The share of a change in which the old line goes. */
private const val Undone = 0.4f

@Stable
private class Motion(sign: String) {
    private var sign by mutableStateOf(sign)
    private var before by mutableStateOf<String?>(null)

    /** From the old sign to the new one. */
    private val change = Animatable(1f)

    /** Where the movement is. 0 is rest, except while something is [drawing]. */
    private val at = Animatable(0f)
    private var drawing by mutableStateOf(false)

    /** Whether it ever went on without an end. */
    var went = false
        private set

    private val pose = Pose()
    private val matrix = Matrix()
    private val moved = Path()

    fun shows(sign: String) = sign == this.sign

    suspend fun show(next: String) {
        if (next == sign) return
        val turned = next == before && change.value < 1f
        before = sign
        sign = next
        if (at.value != 0f) at.snapTo(0f)
        // Taken back half way, it goes on from where the pen is.
        change.snapTo(if (turned) 1f - change.value else 0f)
        change.animateTo(1f, Draw, PenSpeed)
        before = null
    }

    suspend fun play() {
        val move = Moves[sign] ?: return
        when (move.way) {
            Move.Way.Nudge -> push(Nudge, push(NudgeDamping, Nudge.stiffness))
            Move.Way.Swing -> push(Swing, push(SwingDamping, Swing.stiffness))
            Move.Way.Draw -> if (!drawing) {
                drawing = true
                try {
                    at.snapTo(0f)
                    at.animateTo(1f, Draw, PenSpeed)
                } finally { drawing = false }
                at.snapTo(0f)
            }
            Move.Way.Round -> { at.animateTo(floor(at.value + 0.999f) + if (at.value % 1f == 0f) 1f else 0f, Round); at.snapTo(0f) }
        }
    }

    private suspend fun push(spring: SpringSpec<Float>, speed: Float) {
        at.animateTo(0f, spring, at.velocity.coerceAtLeast(0f) + speed * (1f - abs(at.value)).coerceAtLeast(0f))
    }

    suspend fun goOn() {
        if (Moves[sign]?.way != Move.Way.Round) return
        went = true
        var last = Beat.of.frame { it }
        while (true) {
            val now = Beat.of.frame { it }
            at.snapTo((at.value + (now - last) / 1_000_000f / RoundMs) % 1f)
            last = now
        }
    }

    suspend fun finish() {
        if (at.value == 0f || Moves[sign]?.way != Move.Way.Round) return
        at.animateTo(ceil(at.value), Round, 1_000f / RoundMs)
        at.snapTo(0f)
    }

    fun DrawScope.draw(ink: Color, stroke: Float) {
        val line = Stroke(stroke, cap = IconCap, join = IconJoin)
        val change = change.value.coerceIn(0f, 1f)
        val old = before
        if (old != null && change < Undone) return onGrid(old) { drawn(old, 1f - change / Undone, ink, line) }
        onGrid(sign) {
            val move = Moves[sign]
            when {
                change < 1f -> drawn(sign, (change - Undone) / (1f - Undone), ink, line)
                move == null || at.value == 0f && !drawing -> drawPath(IconLines.of(sign).path, ink, style = line)
                else -> for (piece in move.pieces) drawPiece(piece, at.value, ink, line)
            }
        }
    }

    private fun DrawScope.drawn(sign: String, share: Float, ink: Color, line: Stroke) {
        if (share <= 0.01f) return
        moved.rewind()
        IconLines.of(sign).take(share, moved)
        drawPath(moved, ink, style = line)
    }

    private fun DrawScope.drawPiece(piece: Piece, at: Float, ink: Color, line: Stroke) {
        pose.rest()
        piece.pose(pose, at)
        if (pose.drawn <= 0.01f || pose.wide <= 0.01f || pose.seen <= 0f) return
        moved.rewind()
        val lines = IconLines.of(piece.path)
        if (pose.drawn >= 1f) moved.addPath(lines.path) else lines.take(pose.drawn, moved)
        // The points move and not the drawing, so the line keeps its width.
        matrix.reset()
        matrix.translate(pose.x + pose.pivotX, pose.y + pose.pivotY)
        matrix.rotateZ(pose.turn)
        matrix.scale(pose.wide, pose.high)
        matrix.translate(-pose.pivotX, -pose.pivotY)
        moved.transform(matrix)
        drawPath(moved, ink, alpha = pose.seen.coerceIn(0f, 1f), style = line)
    }
}

/** Draws on the grid of 24, turned round where [sign] shows a direction and people read from the right. */
internal inline fun DrawScope.onGrid(sign: String, draw: DrawScope.() -> Unit) {
    val one = size.width / 24f
    val turned = layoutDirection == LayoutDirection.Rtl && sign in Icons.Turned
    withTransform({ if (turned) translate(size.width, 0f); scale(if (turned) -one else one, one, Offset.Zero) }, draw)
}
