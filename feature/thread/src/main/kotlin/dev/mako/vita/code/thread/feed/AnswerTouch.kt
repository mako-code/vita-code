package dev.mako.vita.code.thread

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.WordRhythm
import dev.mako.vita.code.ui.motion.LocalOnTop
import kotlinx.coroutines.delay

/** Whether the user has this page in front of them right now. */
@Composable
internal fun inFront(): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return LocalOnTop.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
}

internal data class IncomingReply(val id: String, val text: String, val done: Boolean)

private class SeenReply(var reply: IncomingReply?, var watching: Boolean) {
    /** Every answer that was the newest once. One that is so again has not just come in. */
    val ids = HashSet<String>()
}

/** Return the id to animate. A page being opened, resumed or scrolled back to the
 * bottom takes the current text as its baseline. No timer runs between updates. */
@Composable
internal fun AnswerTouch(
    prefs: Prefs,
    reply: IncomingReply?,
    seesEnd: Boolean,
    wait: suspend (Long) -> Unit = { delay(it) },
): String? {
    val wanted by prefs.state(DevicePrefs.streamingHaptics)
    val view = LocalView.current
    val here = inFront() && seesEnd
    val seen = remember { SeenReply(reply, here) }
    val before = seen.reply
    val visible = here && seen.watching
    val fresh = visible && reply != null && before?.id != reply.id && reply.id !in seen.ids
    val growing = visible && reply != null && before?.id == reply.id && reply.text.length > before.text.length
    SideEffect { seen.reply = reply; seen.watching = here; reply?.let { seen.ids += it.id } }

    // Only changing messages cancels a beat. Finishing the current one flushes its
    // last word, even if it has no trailing punctuation or arrived in one packet.
    val latest by rememberUpdatedState(reply)
    LaunchedEffect(reply?.id, wanted, here) {
        if (!wanted || !here || reply == null) return@LaunchedEffect
        val rhythm = WordRhythm(if (fresh) 0 else reply.text.length)
        snapshotFlow { latest }.collect { current ->
            if (current == null || current.id != reply.id) return@collect
            val beats = rhythm.take(current.text, SystemClock.uptimeMillis(), done = current.done)
            for (beat in beats) {
                val remaining = beat.at - SystemClock.uptimeMillis()
                if (remaining > 0) wait(remaining)
                Haptics.word(view, beat.strength)
            }
        }
    }
    return remember(reply, here) { if (fresh || growing) reply?.id else null }
}
