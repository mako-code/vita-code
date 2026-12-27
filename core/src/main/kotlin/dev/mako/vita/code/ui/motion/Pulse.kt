package dev.mako.vita.code.ui.motion

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus

private object Forms {
    val still = RoundedPolygon.circle(numVertices = 10)
    val busy = RoundedPolygon.star(7, innerRadius = 0.74f, rounding = CornerRounding(0.32f), innerRounding = CornerRounding(0.3f))
    val asks = RoundedPolygon.star(4, innerRadius = 0.5f, rounding = CornerRounding(0.42f), innerRounding = CornerRounding(0.3f))
    val hurt = RoundedPolygon(numVertices = 3, rounding = CornerRounding(0.36f))
    val done = RoundedPolygon(numVertices = 6, rounding = CornerRounding(0.3f))
}

private fun form(status: ThreadStatus): RoundedPolygon = when (status) {
    ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> Forms.asks
    ThreadStatus.Preparing, ThreadStatus.Working, ThreadStatus.Waiting -> Forms.busy
    ThreadStatus.Failed, ThreadStatus.Limited -> Forms.hurt
    ThreadStatus.Done -> Forms.done
    ThreadStatus.Connecting, ThreadStatus.Offline, ThreadStatus.Ready -> Forms.still
}

/**
 * A thread's state as a living shape: a turning blossom while it works, a star when it asks for you,
 * a hexagon when it is done. Changing state morphs one into the next.
 *
 * All motion is read while drawing, so a screen full of these never recomposes.
 */
@Composable
fun Pulse(status: ThreadStatus, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val color by animateColorAsState(Vita.of(status), tween(260), label = "pulse color")
    var from by remember { mutableStateOf(form(status)) }
    val target = form(status)
    val morph = remember(from, target) { Morph(from, target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target === from) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, Springs.bouncy())
        from = target
    }
    val busy = target === Forms.busy
    val turn = if (busy) rememberLoop(7_000, rest = 0f) else remember { mutableFloatStateOf(0f) }
    val hollow = status == ThreadStatus.Ready || status == ThreadStatus.Offline || status == ThreadStatus.Connecting
    val path = remember { android.graphics.Path() }
    val shape = remember { Path() }
    val matrix = remember { Matrix() }
    Spacer(
        modifier.size(size).drawBehind {
            path.rewind()
            morph.toPath(if (target === from) 1f else progress.value.coerceIn(0f, 1.15f), path)
            shape.rewind()
            shape.addPath(path.asComposePath())
            matrix.reset()
            matrix.translate(this.size.width / 2, this.size.height / 2)
            matrix.rotateZ(if (target === Forms.hurt) -90f else turn.value * 360f)
            val scale = this.size.minDimension / 2 * if (hollow) 0.62f else 0.96f
            matrix.scale(scale, scale)
            shape.transform(matrix)
            if (hollow) drawPath(shape, color, style = Stroke(1.6.dp.toPx())) else drawPath(shape, color)
        },
    )
}
