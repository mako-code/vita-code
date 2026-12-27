package dev.mako.vita.code.composer

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Smart
import dev.mako.vita.code.data.SmartTask
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.CatchUp

/** What a thread gives to "Catch me up". */
internal class CatchUpPlace(
    /** Names what has happened so far. Once something new has, it is another one, and the answer is written anew. */
    val key: String,
    /** Files whose changes can be opened. */
    val files: List<String>,
    val onFile: (String) -> Unit,
    /** Leads to what the agent asked. */
    val onAsked: () -> Unit,
)

/**
 * "Catch me up" in the message box of one thread. It lives as long as the draft does, and the answer belongs to
 * the app: closing the card does not end it, and opening it again shows it at once.
 */
@Stable
internal class CatchingUp(private val smart: Smart, private val thread: ThreadKey) {
    /** Folded shows only the first line, while the user writes. */
    enum class Shape { Away, Folded, Open }

    var shape by mutableStateOf(Shape.Away)
        private set
    private var task by mutableStateOf<SmartTask?>(null)

    /** The answer from before, which is still in the task until the new one has its first words. */
    private var old by mutableStateOf("")

    /** When it was asked for, in the time since the phone started. */
    var since = 0L
        private set

    val writing: Boolean get() = task?.running == true

    /** Asked for, and nothing has been written yet. */
    val reading: Boolean get() = task?.let { it.running && (it.text.isEmpty() || it.text == old) } == true
    val error: String? get() = task?.error

    /** Whether [error] says that the user can pick a computer that steps in, in the settings. */
    val inSettings: Boolean get() = task?.inSettings == true
    val words: CatchUp by derivedStateOf { task?.let { CatchUp.read(it.text, complete = !it.running) } ?: CatchUp.Nothing }

    /** A step's message that was put into the field, so that the next one takes its place. */
    private var put = ""

    fun open(key: String) {
        val now = smart.task(key)
        if (now !== task) {
            task = now
            old = ""
        }
        shape = Shape.Open
        if (!now.running && now.finished == 0) write()
    }

    fun write() {
        val now = task ?: return
        old = now.text
        since = SystemClock.elapsedRealtime()
        smart.catchUp(now.key, thread)
    }

    fun unfold() { if (shape == Shape.Folded) shape = Shape.Open }
    fun fold() { if (shape == Shape.Open) shape = Shape.Folded }
    fun close() { shape = Shape.Away }

    /** The thread is shown again. What was said about it goes if something has happened there since. */
    fun enter(key: String) { if (!writing && task?.key != key) close() }

    /** What the field holds once [message] is in it. Words of the user's own stay. */
    fun with(message: String, field: String): String {
        val whole = if (field.isBlank() || field == put) message else field.trimEnd() + "\n\n" + message
        put = whole
        return whole
    }
}
