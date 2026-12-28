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

/** While the incoming page is also measuring its first rows. */
private const val SharedSliceNanos = 4_000_000L

/** Time reserved for committing a short last slice in the frame that finished it. */
private const val ApplyNanos = 2_500_000L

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
            if (began == 0L) began = frame
            val late = frame - began > PatienceNanos
            if (!build.isComplete) {
                // The first rows of a conversation are measured in the same frames as its composer.
                val end = System.nanoTime() + when {
                    whole && opening?.held != true -> SliceNanos
                    !whole && opening?.preparingRows == true -> SharedSliceNanos
                    else -> QuickSliceNanos
                }
                build.resume { !late && System.nanoTime() >= end }
                // Use spare time after a short final slice. If changes arrive before the next
                // frame, apply them with the page so a constantly changing screen still opens.
                if (!made && !late) {
                    made = build.isComplete
                    if (!made || System.nanoTime() > end - ApplyNanos) return@withFrameNanos null
                }
            }
            if (build.isComplete) build.apply() else null
        }
        withFrameNanos { repeat(built.placeablesCount) { built.premeasure(it, constraints) } }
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
