package dev.mako.vita.code.live.terminal

import dev.mako.vita.protocol.PasteEnd
import dev.mako.vita.protocol.chunkTerminalWrite
import dev.mako.vita.protocol.encodeTerminalPaste
import dev.mako.vita.protocol.terminalWritePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One `terminal.write`. [phase] is set when it is part of a longer one. */
internal data class WritePart(val data: String, val phase: String? = null, val bracketed: Boolean = false)

/**
 * Sends what is typed, in order. Long input goes out in parts and everything after it waits, except
 * Ctrl+C and Ctrl+D, which jump the queue and stop whatever has not been sent yet. Runs on one thread.
 */
internal class TerminalWriter(private val scope: CoroutineScope, private val send: suspend (WritePart) -> Boolean) {
    private var shell: Any? = null
    private var last: Job? = null
    private var interrupts = 0
    private var pastes = 0

    /** Tells the writer that a shell started ([live]) or ended. Input meant for another shell is dropped. */
    fun reset(live: Boolean) {
        shell = if (live) Any() else null
    }

    fun write(data: String) {
        val target = shell
        val interrupt = data.length < 64 && data.any { it == '\u0003' || it == '\u0004' }
        if (interrupt) {
            interrupts++
            // Also gives up a paste that is still waiting for the clipboard.
            pastes++
        }
        val queue = last?.takeIf { it.isActive }
        val parts = parts(data, bracketed = false)
        if (parts.size <= 1 && (queue == null || interrupt)) {
            // Started right here, so single keys leave in the order they were pressed.
            scope.launch(start = CoroutineStart.UNDISPATCHED) { deliver(parts) { shell === target } }
        } else {
            enqueue(queue, parts) { shell === target }
        }
    }

    /** Types the text [read] returns, with markers around it when the program asked for them. */
    fun paste(read: suspend () -> String?, bracketed: suspend () -> Boolean) {
        val target = shell ?: return
        val request = ++pastes
        scope.launch {
            val text = read() ?: return@launch
            val marked = bracketed()
            if (shell !== target || pastes != request) return@launch
            enqueue(last?.takeIf { it.isActive }, parts(encodeTerminalPaste(text, marked), marked)) { shell === target && pastes == request }
        }
    }

    private fun parts(data: String, bracketed: Boolean): List<WritePart> {
        val chunks = chunkTerminalWrite(data)
        return chunks.mapIndexed { index, chunk -> WritePart(chunk, terminalWritePhase(index, chunks.size), bracketed && chunks.size > 1) }
    }

    private fun enqueue(queue: Job?, parts: List<WritePart>, wanted: () -> Boolean) {
        val generation = interrupts
        last = scope.launch {
            queue?.join()
            deliver(parts) { wanted() && generation == interrupts }
        }
    }

    private suspend fun deliver(parts: List<WritePart>, wanted: () -> Boolean) {
        var open = false
        try {
            for (part in parts) {
                if (!wanted()) return
                if (part.phase == "start") open = true
                if (!send(part)) return
            }
            open = false
        } finally {
            // The machine holds everyone's input behind a write that was started and never ended.
            if (open) withContext(NonCancellable) {
                val marked = parts.first().bracketed
                send(WritePart(if (marked) PasteEnd else "", "abort", marked))
            }
        }
    }
}
