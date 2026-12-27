package dev.mako.vita.code.ui

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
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

/**
 * When a focused AndroidView leaves, Android asks the window for focus synchronously.
 * Let the content frame take that request. Searching descendants at that point can
 * remeasure a lazy list while Compose is still applying the removal (e.g. moving an
 * interactive HTML page to full screen). Children can still request focus directly.
 */
internal fun Activity.keepWindowFocus() {
    requireViewById<ViewGroup>(android.R.id.content).apply {
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // The frame only holds focus while views are being removed. On the first
        // keyboard event it is safe to enter Compose and deliver that very key.
        setOnKeyListener { _, _, event ->
            if (!isFocused || event.action != KeyEvent.ACTION_DOWN || event.isSystem) return@setOnKeyListener false
            val child = getChildAt(0) ?: return@setOnKeyListener false
            child.requestFocus() && child.dispatchKeyEvent(event)
        }
    }
}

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
