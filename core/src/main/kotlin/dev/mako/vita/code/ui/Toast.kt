package dev.mako.vita.code.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Stable
class ToastState {
    internal class Toast(val message: String, val action: String?, val onAction: () -> Unit)

    internal var current by mutableStateOf<Toast?>(null)

    fun show(message: String, action: String?, onAction: () -> Unit) {
        current = Toast(message, action, onAction)
    }

    /** Takes a message back once it is no longer true. A newer one stays. */
    fun withdraw(message: String) {
        if (current?.message == message) current = null
    }
}

@Composable
fun ToastHost(state: ToastState, modifier: Modifier = Modifier) {
    val toast = state.current
    val manager = LocalAccessibilityManager.current
    val context = LocalContext.current
    LaunchedEffect(toast) {
        if (toast != null) {
            // Whoever moves from thing to thing by swiping has to get to its button first.
            val reads = toast.action != null && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
            val time = if (reads) 15_000L else 5_000L
            delay(manager?.calculateRecommendedTimeoutMillis(time, containsText = true, containsControls = toast.action != null) ?: time)
            if (state.current === toast) state.current = null
        }
    }
    AnimatedContent(
        // Always there, for a screen reader only speaks up for a place it knew before the words came into it.
        toast, modifier.semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = { (slideInVertically(Springs.bouncy()) { it } + fadeIn()).togetherWith(slideOutVertically(Springs.quick()) { it } + fadeOut()) },
        label = "toast",
    ) { shown ->
        val scope = rememberCoroutineScope()
        val aside = remember(shown) { Animatable(0f) }
        val far = with(LocalDensity.current) { 90.dp.toPx() }
        if (shown == null) {
            Spacer(Modifier)
        } else {
            Row(
                Modifier
                    .graphicsLayer {
                        translationX = aside.value
                        alpha = 1f - (abs(aside.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    }
                    .draggable(
                        rememberDraggableState { delta -> scope.launch { aside.snapTo(aside.value + delta) } }, Orientation.Horizontal,
                        onDragStopped = { velocity ->
                            if (abs(aside.value) > far || abs(velocity) > 1_200f) {
                                aside.animateTo(if (aside.value + velocity / 4 < 0) -2_000f else 2_000f, Springs.settle(), velocity)
                                if (state.current === shown) state.current = null
                            } else {
                                aside.animateTo(0f, Springs.bouncy(), velocity)
                            }
                        },
                    )
                    .padding(horizontal = 16.dp).widthIn(max = 480.dp).semantics { dismiss { if (state.current === shown) state.current = null; true } }
                    .clip(RoundedCornerShape(24.dp)).background(Vita.colors.ink).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(shown.message, Vita.type.label, Modifier.weight(1f, fill = false).padding(vertical = 15.dp), color = Vita.colors.ground, maxLines = 3)
                if (shown.action != null) {
                    Text(shown.action, Vita.type.label, Modifier.press {
                        state.current = null
                        shown.onAction()
                    }.padding(horizontal = 14.dp, vertical = 15.dp), color = Vita.colors.ground)
                } else {
                    Spacer(Modifier.padding(end = 6.dp))
                }
            }
        }
    }
}
