package dev.mako.vita.code.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.SystemBarIcons
import dev.mako.vita.code.ui.theme.Vita

private class CoverLayer(val darkBars: State<Boolean>, val draw: @Composable (front: Boolean) -> Unit)

private val LocalCovers = staticCompositionLocalOf<MutableList<CoverLayer>> { error("Missing MediaHost") }

private fun Modifier.behind(covered: Boolean) =
    if (covered) clearAndSetSemantics { }.focusProperties { canFocus = false } else this

/**
 * Draw viewers in the activity window, above the dock and all panes. A separate full-screen
 * window can obscure the very chat that drives its frames and handles dismissal. Keep lower
 * viewers mounted so a picture opened from an interactive page can return to that same page.
 */
@Composable
fun MediaHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val layers = remember { mutableStateListOf<CoverLayer>() }
    CompositionLocalProvider(LocalCovers provides layers) {
        Box(modifier.fillMaxSize()) {
            val front = layers.lastOrNull()
            SystemBarIcons(front?.darkBars?.value ?: Vita.colors.dark)
            Box(Modifier.fillMaxSize().behind(front != null), content = content)
            for (layer in layers) key(layer) { layer.draw(layer === front) }
        }
    }
}

/** Present in the host's window, retaining the caller's theme, page and navigation context. */
@Composable
fun MediaCover(darkBars: Boolean, onLeave: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val layers = LocalCovers.current
    val dark = rememberUpdatedState(darkBars)
    val leave by rememberUpdatedState(onLeave)
    val locals by rememberUpdatedState(currentCompositionLocalContext)
    val viewer by rememberUpdatedState(content)
    val layer = remember {
        CoverLayer(dark) { front ->
            CompositionLocalProvider(locals) {
                CompositionLocalProvider(LocalOnTop provides front, LocalBelow provides null) {
                    Viewer(front, leave, viewer)
                }
            }
        }
    }
    DisposableEffect(layers, layer) {
        layers += layer
        onDispose { layers -= layer }
    }
}

@Composable
private fun Viewer(front: Boolean, onLeave: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    BackHandler(enabled = front, onBack = onLeave)
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val input = LocalInputModeManager.current
    LaunchedEffect(front) {
        if (front) {
            manager.clearFocus(force = true)
            if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
        }
    }
    Box(
        Modifier.fillMaxSize().behind(!front).semantics { dialog() }
            // The unused margins also shield the chat from touches.
            .pointerInput(Unit) { }
            .focusRequester(focus).focusProperties { onExit = { if (front) cancelFocusChange() } }.focusGroup(),
        content = content,
    )
}
