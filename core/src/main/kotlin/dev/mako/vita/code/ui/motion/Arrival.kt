package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout

/** Lets a list compose its first rows over a few frames, see [arriving]. */
@Stable
class Arrival internal constructor(private val opening: Opening? = null) {
    /** At 0 the list itself is made, without any rows. */
    internal var step by mutableIntStateOf(0)
    internal val shown = Animatable(0f)

    // Rows supplied with a screen can be revealed with its edge. An asynchronous
    // page that turns up after measurement mustn't restart the wait for that edge.
    private var waited = opening?.let { it.held && !it.built } == true

    init { if (waited) opening?.expect() }

    internal suspend fun run() {
        while (step < Steps) {
            withFrameNanos { }
            // With nothing on the move yet a frame may take longer, and the page sets out sooner.
            step = minOf(step + if (waited && opening?.held == true) 2 else 1, Steps)
        }
        // The last step fills the viewport. Only a page waiting for these rows
        // needs a frame to place them before releasing its edge.
        if (opening?.held == true) shown.snapTo(1f)
        if (waited) {
            withFrameNanos { }
            leave()
        }
        if (shown.value < 1f) shown.animateTo(1f, tween(110))
    }

    /** The page no longer has to wait for this. */
    internal fun leave() {
        if (waited) opening?.arrived()
        waited = false
    }

    internal companion object {
        const val Steps = 6
    }
}

@Composable
fun rememberArrival(key: Any?): Arrival {
    val opening = LocalOpening.current
    val arrival = remember(key) { Arrival(opening) }
    LaunchedEffect(arrival) { arrival.run() }
    DisposableEffect(arrival) { onDispose { arrival.leave() } }
    return arrival
}

/** First visits build lists while the page is still hidden. A restored or already visible tab needs no entrance. */
@Composable
fun Modifier.prepareFirstRows(): Modifier {
    val opening = LocalOpening.current ?: return this
    if (!remember(opening) { opening.held }) return this
    return arriving(rememberArrival(opening))
}

/** A lazy list composes what fits, so it starts low and grows to its full height, unseen. It fades in if its page is already on the move. */
fun Modifier.arriving(arrival: Arrival): Modifier = this
    .graphicsLayer { alpha = arrival.shown.value }
    .layout { measurable, constraints ->
        val full = constraints.maxHeight
        val height = if (constraints.hasBoundedHeight) full * arrival.step / Arrival.Steps else full
        val placed = measurable.measure(if (constraints.hasBoundedHeight) constraints.copy(minHeight = height, maxHeight = height) else constraints)
        layout(placed.width, if (constraints.hasBoundedHeight) full else placed.height) { placed.place(0, (if (constraints.hasBoundedHeight) full else placed.height) - placed.height) }
    }
