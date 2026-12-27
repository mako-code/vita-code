package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/**
 * The first nine threads of the list, which Ctrl and a digit open. Their numbers show while Ctrl is held, and until it
 * is let go each number stays with its thread, whatever happens in the list.
 */
@Stable
class ThreadNumbers {
    private val lists = ArrayList<() -> List<Route.Thread>>()

    /** Ctrl is down and nothing else. */
    var held by mutableStateOf(false)
    private var shown by mutableStateOf<List<Route.Thread>>(emptyList())

    /** Null while no list is there. */
    fun threads(): List<Route.Thread>? = shown.ifEmpty { lists.lastOrNull()?.invoke()?.take(Most) }

    fun of(environmentId: String, threadId: String): Int? =
        shown.indexOfFirst { it.threadId == threadId && it.environmentId == environmentId }.takeIf { it >= 0 }?.plus(1)

    fun show() {
        shown = threads().orEmpty()
    }

    fun hide() {
        shown = emptyList()
    }

    internal fun add(list: () -> List<Route.Thread>): () -> Unit {
        lists += list
        return { lists.removeAll { it === list } }
    }

    companion object {
        private const val Most = 9

        /** Whoever knows the number is done before that, and sees none. */
        const val After = 200L
    }
}

/** Gives the threads of a list their numbers, for as long as it is shown and [enabled]. */
@Composable
fun NumberThreads(enabled: Boolean, threads: () -> List<Route.Thread>) {
    val numbers = LocalScreenKeys.current.numbers
    val now by rememberUpdatedState(threads)
    DisposableEffect(numbers, enabled) {
        val forget = if (enabled) numbers.add { now() } else ({})
        onDispose(forget)
    }
}
