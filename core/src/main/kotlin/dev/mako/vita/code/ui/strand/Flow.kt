package dev.mako.vita.code.ui.strand

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.exp
import kotlinx.coroutines.flow.collectLatest
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.opening.LocalWindowLife

/** Moves strands from frame to frame for as long as somebody can see them move. */
@Stable
class Flow internal constructor(
    /** Animations are off, so everything stands where it belongs and nothing runs. */
    val still: Boolean,
) {
    private var frame by mutableLongStateOf(0L)
    private var asleep by mutableStateOf(false)
    internal var seen by mutableStateOf(true)
    internal val runs get() = seen && !asleep

    /** Frames are going by. */
    internal var moves = false
        private set

    /** Whatever the strands measure has changed. */
    fun wake() {
        asleep = false
        frame++
    }

    /** Read while drawing, it draws again with every step. */
    fun follow() {
        frame
    }

    internal suspend fun run(step: (Float) -> Boolean) {
        var last = -1L
        try {
            Beat.of.go { now ->
                if (last >= 0) {
                    if (!step(((now - last) / 1e9f).coerceIn(0f, 0.05f))) asleep = true
                    frame++
                }
                moves = true
                last = now
                true
            }
        } finally {
            moves = false
        }
    }
}

/**
 * [step] gets the seconds since the last frame and answers whether anything still moves. When nothing does it
 * is not asked again before [Flow.wake]. It also rests while [awake] says no, out of sight, in a place that is not
 * shown, under another page and behind other apps.
 */
@Composable
fun rememberFlow(awake: () -> Boolean = { true }, step: (seconds: Float) -> Boolean): Flow {
    val context = LocalContext.current
    val flow = remember { Flow(Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) }
    // Strands go on while the page around them is held.
    val lifecycle = (LocalWindowLife.current ?: LocalLifecycleOwner.current).lifecycle
    val may by rememberUpdatedState(awake)
    val shown by rememberUpdatedState(LocalTabShown.current && LocalOnTop.current)
    val covered by rememberUpdatedState(LocalCovered.current)
    val move by rememberUpdatedState(step)
    if (!flow.still) LaunchedEffect(flow, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { shown && flow.runs && may() && !covered() }.collectLatest { if (it) flow.run { seconds -> move(seconds) } }
        }
    }
    return flow
}

/** Tells the flow whether the place its strands are drawn in can be seen. */
fun Modifier.flows(flow: Flow): Modifier = onGloballyPositioned { flow.seen = !it.boundsInWindow().isEmpty }

/** Sets the stage to the size of what is drawn, and draws. */
fun DrawScope.drawStrands(strands: Strands, form: StrandForm, stage: StrandStage) {
    stage.width = size.width
    stage.height = size.height
    stage.dp = density
    stage.mirrored = layoutDirection == LayoutDirection.Rtl
    drawIntoCanvas { strands.draw(it.nativeCanvas, form, stage) }
}

/** Goes from this value towards [target], quicker the larger [speed] is, and stays there once it is near. */
fun Float.toward(target: Float, speed: Float, seconds: Float): Float {
    val next = this + (target - this) * (1f - exp(-seconds * speed))
    return if (kotlin.math.abs(target - next) < 0.0005f) target else next
}

/** Soft light behind strands. A gradient is only made again when its color changes. */
class StrandLight {
    private var color = Color.Unspecified
    private var brush: Brush? = null

    /** An ellipse around [x] and [y], all in shares of the picture. */
    fun DrawScope.draw(next: Color, x: Float, y: Float, wide: Float, tall: Float, alpha: Float) {
        if (alpha < 0.004f) return
        val light = brush.takeIf { next == color } ?: Brush.radialGradient(
            0f to next, 0.4f to next.copy(alpha = 0.42f), 0.72f to next.copy(alpha = 0.1f), 1f to next.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
        ).also { brush = it; color = next }
        translate(size.width * x, size.height * y) {
            scale(size.width * wide, size.height * tall, Offset.Zero) { drawCircle(light, 1f, Offset.Zero, alpha.coerceAtMost(1f)) }
        }
    }
}
