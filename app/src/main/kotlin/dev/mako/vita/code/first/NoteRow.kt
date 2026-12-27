package dev.mako.vita.code.first

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.settings.AppUpdateMode
import dev.mako.vita.code.settings.LocalUpdates
import dev.mako.vita.code.settings.R as Words
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateStage
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.WhileSeen
import kotlinx.coroutines.delay
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** What the app says under Home's headline: once that there is a tour, and what an update has brought. */
@Composable
internal fun Note(modifier: Modifier) {
    val examples = LocalExamples.current
    val prefs = LocalGraph.current.prefs
    // That these are examples stands below every page of them, see [Sample].
    if (examples != null) return Offer(examples.offersTour, modifier, { examples.takeTour() }, examples::refuseTour)
    val gone by prefs.state(FirstPrefs.tourGone)
    val navigator = LocalNavigator.current
    val updates = LocalUpdates.current
    if (updates != null) {
        val state by updates.state.collectAsStateWithLifecycle()
        val mode by prefs.state(AppUpdateMode)
        val ready = state.stage == UpdateStage.Ready || state.stage == UpdateStage.Permission
        if (state.updated || ready && mode != UpdateMode.Off) return Column(modifier) {
            if (state.updated && LocalTabShown.current && !LocalHomeFrame.current.covered) WhileSeen(updates) {
                delay(20_000)
                updates.seen()
            }
            val words = if (state.updated) stringResource(Words.string.vita_updated, state.installed) else stringResource(Words.string.vita_ready)
            Line(words, if (state.updated) stringResource(Words.string.vita_notes) else state.available.orEmpty(), {
                navigator.open(Route.Settings(SettingsPages.Updates), it, it.height / 2)
                if (state.updated) updates.seen()
            })
        }
    }
    Offer(!gone, modifier, { navigator.open(Route.Examples(tour = true), it, it.height / 2) }) { prefs[FirstPrefs.tourGone] = true }
}

@Composable
private fun Offer(open: Boolean, modifier: Modifier, onTake: (Rect) -> Unit, onAway: () -> Unit) {
    // Most of the time there was nothing to offer, and then there is nothing here at all.
    val shown = remember { open }
    if (shown || open) AnimatedVisibility(open, modifier, exit = shrinkVertically(Springs.spatial()) + fadeOut(Springs.quick())) {
        Line(stringResource(R.string.first_tour_offer), stringResource(R.string.first_tour_take), onTake, onAway)
    }
}

/** One quiet line with one thing to touch. With [onAway] it can be pushed aside or closed, and does not come back. */
@Composable
private fun Line(words: String, action: String, onAction: (Rect) -> Unit, onAway: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val aside = remember { Animatable(0f) }
    val at = remember { arrayOf(Rect.Zero) }
    val density = LocalDensity.current
    val (far, fast) = with(density) { 72.dp.toPx() to 600.dp.toPx() }
    val push = if (onAway == null) Modifier else Modifier.draggable(
        rememberDraggableState { by -> scope.launch(start = CoroutineStart.UNDISPATCHED) { aside.snapTo(aside.value + by) } }, Orientation.Horizontal,
        onDragStopped = { speed -> if (abs(aside.value) > far || abs(speed) > fast) onAway() else aside.animateTo(0f, Springs.spatial(), speed) },
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp).graphicsLayer { translationX = aside.value; alpha = 1f - (abs(aside.value) / (far * 2.4f)).coerceIn(0f, 1f) }.then(push)
            .onGloballyPositioned { at[0] = it.boundsInRoot() }.background(Vita.colors.raised, Shapes.field).heightIn(min = 48.dp).padding(start = 12.dp, end = if (onAway == null) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(words, Vita.type.label, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 4)
        Box(Modifier.press { onAction(at[0]) }.heightIn(min = 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { Text(action, Vita.type.label, maxLines = 2) }
        if (onAway != null) IconButton(Icons.Close, stringResource(R.string.first_not_now), tint = Vita.colors.muted, onClick = onAway)
    }
}
