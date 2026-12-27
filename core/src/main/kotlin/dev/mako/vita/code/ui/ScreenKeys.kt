package dev.mako.vita.code.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Keys the app hears first, wherever the focus is, and the screen in front acts on. */
enum class ScreenKey {
    /** Moves a new task to the next computer that can take it. */
    NextMachine,

    /** Puts the cursor into the search over all threads. */
    Search,

    /** Looks for something in the chat, the file or the list that somebody is in. */
    Find,

    /** Shows the agents of the open thread. */
    Agents,
}

/** A part of the window with a page of its own, such as the list or the chat beside it. */
class KeyPart { internal var used = 0 }

/** The part a page is in. Null where the window has only one. */
val LocalKeyPart = staticCompositionLocalOf<KeyPart?> { null }

/** Which of these keys mean something at the moment. The screen in the part that somebody used last gets the key, and there the one that asked last. */
class ScreenKeys {
    private class Entry(val key: ScreenKey, val part: KeyPart?, val act: () -> Unit)

    private val acts = ArrayList<Entry>()
    private var times = 0
    val numbers = ThreadNumbers()

    fun has(key: ScreenKey): Boolean = acts.any { it.key == key }

    fun press(key: ScreenKey): Boolean = acts.filter { it.key == key }.sortedBy { it.part?.used ?: 0 }.lastOrNull()?.act?.invoke() != null

    /** Somebody is in this part of the window now. */
    internal fun used(part: KeyPart) { part.used = ++times }

    internal fun add(key: ScreenKey, part: KeyPart?, act: () -> Unit): () -> Unit {
        val entry = Entry(key, part, act)
        acts += entry
        // Whatever has just opened is what somebody looks at.
        if (key == ScreenKey.Find && part != null) used(part)
        return { acts.removeAll { it === entry } }
    }
}

val LocalScreenKeys = staticCompositionLocalOf { ScreenKeys() }

/** Does [act] when [key] is pressed, for as long as this is shown and [enabled]. */
@Composable
fun OnScreenKey(key: ScreenKey, enabled: Boolean = true, act: () -> Unit) {
    val keys = LocalScreenKeys.current
    val part = LocalKeyPart.current
    val now by rememberUpdatedState(act)
    DisposableEffect(keys, key, part, enabled) {
        val forget = if (enabled) keys.add(key, part) { now() } else ({})
        onDispose(forget)
    }
}

/** Notes that somebody is in [part], with a finger, a mouse or the focus. What is written in its bar counts as well. */
@Composable
fun Modifier.keyPart(part: KeyPart): Modifier {
    val keys = LocalScreenKeys.current
    return onFocusChanged { if (it.hasFocus) keys.used(part) }.pointerInput(keys, part) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            keys.used(part)
        }
    }
}
