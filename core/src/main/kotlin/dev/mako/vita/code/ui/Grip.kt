package dev.mako.vita.code.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Whether a finger is on something, or two on a trackpad. A list scrolls for a wheel, a key and a screen reader as it does for
 * them, but those never let go, so nothing may be pulled by them that has to be let go again.
 */
internal class Grip { var on = false }

internal fun Modifier.feels(grip: Grip): Modifier = pointerInput(grip) {
    coroutineScope {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.PanStart || event.type == PointerEventType.PanMove || event.changes.any { it.pressed }) grip.on = true
                // The last of its way may still be about to reach the list.
                else if (grip.on) this@coroutineScope.launch { grip.on = false }
            }
        }
    }
}
