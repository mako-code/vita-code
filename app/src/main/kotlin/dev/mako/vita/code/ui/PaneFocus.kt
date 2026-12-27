package dev.mako.vita.code.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

internal enum class PanePart { List, Main, Side }

/** Which pane the keys are in, or were in last. It is read when one closes and never while composing. */
internal class PaneFocus {
    internal val main = FocusRequester()
    internal var at: PanePart? = null
}

/** The keys are in [part] while anything in this has the focus. */
internal fun Modifier.keysIn(focus: PaneFocus, part: PanePart): Modifier {
    val told = onFocusChanged { if (it.hasFocus) focus.at = part }
    // The conversation remembers what the keys left in it.
    return if (part != PanePart.Main) told.focusGroup() else told.focusRequester(focus.main).focusProperties { onExit = { focus.main.saveFocusedChild() } }.focusGroup()
}

/**
 * When [part] closes with the keys in it, they go back to what they left in the conversation, or to its beginning. By
 * hand nothing happens: a field that got the focus back would only bring its keyboard. [free] says whether the
 * conversation is there and nothing lies over it.
 */
@Composable
internal fun KeysReturn(focus: PaneFocus, part: PanePart, shown: Boolean, free: () -> Boolean) {
    val keys = LocalInputModeManager.current
    val may by rememberUpdatedState(free)
    val before = remember { booleanArrayOf(shown) }
    LaunchedEffect(shown) {
        val closed = before[0] && !shown
        before[0] = shown
        if (!closed || focus.at != part || keys.inputMode != InputMode.Keyboard) return@LaunchedEffect
        withFrameNanos { }
        // Meanwhile somebody else may have asked for them.
        if (focus.at == part && may() && !focus.main.restoreFocusedChild()) focus.main.requestFocus()
    }
}
