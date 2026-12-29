package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.layout.SubcomposeSlotReusePolicy
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.CompletableDeferred

/** How long a frame may go on composing before the rest waits for the next one. */
private const val SliceNanos = 3_000_000L

/** While nothing moves yet, and for something small that is waited for, such as what the bar holds. */
private const val QuickSliceNanos = 5_500_000L

/** Leave room for applying changes in the same frame as a very short final slice. */
private const val FinalSliceNanos = 1_500_000L

/** After that long the rest is composed in one go, however much changes meanwhile. */
private const val PatienceNanos = 700_000_000L

/**
 * Builds a whole screen without holding up the motion around it. Composing one takes longer than a
 * frame at 120 Hz has, so it is composed in slices and measured in a frame of its own. It fades in, unless
 * the page still waits for it or [fades] says that somebody else brings it in.
 * It fills its place, or takes only the height it needs if it is not a [whole] screen.
 */
@Composable
internal fun Gently(modifier: Modifier = Modifier, whole: Boolean = true, fades: Boolean = true, content: @Composable () -> Unit) {
    val state = remember { SubcomposeLayoutState(SubcomposeSlotReusePolicy(0)) }
    val room = remember { CompletableDeferred<Constraints>() }
    val opening = LocalOpening.current
    val shown = remember { Animatable(0f) }
    var ready by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(content)
    val slot = remember { @Composable { Solid({ shown.value == 1f }) { current() } } }

    LaunchedEffect(state) {
        val constraints = room.await()
        val build = state.createPausedPrecomposition(Unit, slot)
        var began = 0L
        var made = false
        var built: SubcomposeLayoutState.PrecomposedSlotHandle? = null
        while (built == null) built = withFrameNanos { frame ->
            // The first measurement and the initial batch of cached rows can each
            // consume a frame. Let the bar start as soon as the page is free.
            if (!whole && opening != null && (opening.measuredAt == frame || opening.preparingRows)) return@withFrameNanos null
            if (began == 0L) began = frame
            val late = frame - began > PatienceNanos
            if (!build.isComplete) {
                val start = System.nanoTime()
                val end = start + if (opening?.held == true) QuickSliceNanos else SliceNanos
                build.resume { !late && System.nanoTime() >= end }
                // The last slice was long enough for one frame. But once it was all there, only what has changed since is
                // composed here, and it has to go on the screen with that. On a page that never rests the next frame would find it changed again.
                if (!made && !late && (!build.isComplete || System.nanoTime() - start > FinalSliceNanos)) {
                    made = build.isComplete
                    return@withFrameNanos null
                }
            }
            if (build.isComplete) build.apply() else null
        }
        withFrameNanos { frame ->
            if (whole) opening?.measuredAt = frame
            repeat(built.placeablesCount) { built.premeasure(it, constraints) }
        }
        ready = true
        val there = !fades || opening?.held == true
        if (there) shown.snapTo(1f)
        // What it holds is on the screen from here on, and says by itself what it still waits for.
        withFrameNanos { }
        if (whole) opening?.built = true
        if (!there) shown.animateTo(1f, tween(110))
    }
    SubcomposeLayout(state, modifier.graphicsLayer { alpha = shown.value }) { constraints ->
        room.complete(constraints)
        val parts = if (ready) subcompose(Unit, slot).map { it.measure(constraints) } else emptyList()
        layout(constraints.maxWidth, if (whole) constraints.maxHeight else parts.maxOfOrNull { it.height } ?: 0) { parts.forEach { it.place(0, 0) } }
    }
}
