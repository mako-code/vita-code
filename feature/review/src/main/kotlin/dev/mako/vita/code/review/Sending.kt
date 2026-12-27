package dev.mako.vita.code.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.ui.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Words on their way to a host. It belongs to the words and not to the sheet they were written in, so that one
 * that is closed and opened again neither stops them nor sends them twice.
 */
@Stable
class Sending(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        internal set
    internal var seen = false

    /** Runs [work], unless it runs already. What goes wrong is said where the words are, or in passing when they are out of sight. */
    fun send(navigator: Navigator, onDone: () -> Unit, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                problem = attempt(work)
            } finally {
                busy = false
            }
            val wrong = problem
            if (wrong == null) onDone() else if (!seen) navigator.toast(wrong)
        }
    }
}

/** What is sent under [key], followed for as long as this is on screen. */
@Composable
internal fun rememberSending(key: String): Sending {
    val sending = review().sending(key)
    DisposableEffect(sending) {
        sending.seen = true
        onDispose { sending.seen = false; if (!sending.busy) sending.problem = null }
    }
    return sending
}
