package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.data.TerminalAccess
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.resume
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TerminalGrid
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.TerminalLifecycle
import dev.mako.vita.protocol.TerminalState
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.putTerminalCursor
import dev.mako.vita.protocol.reduce
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A terminal's text and place in its stream, so a second visit carries on instead of loading again. */
internal class TerminalMemory {
    val emulator = TerminalEmulator()
    val state = MutableStateFlow(TerminalState())

    /** How it was started. A different launch must not be taken for a return to this one. */
    var launch: TerminalLaunch? = null

    private var viewers = 0

    companion object {
        private data class Key(val owner: TerminalAccess, val threadId: String, val terminalId: String)
        private const val Kept = 6
        private val all = LinkedHashMap<Key, TerminalMemory>(8, 0.75f, true)

        init {
            Spare.add { discard { _, memory -> memory.viewers == 0 } }
            TerminalAccess.onForget { owner, threadId ->
                discard { key, _ -> key.owner === owner && (threadId == null || threadId == key.threadId) }
            }
        }

        @Synchronized
        fun of(owner: TerminalAccess, threadId: String, terminalId: String): TerminalMemory {
            val memory = all.getOrPut(Key(owner, threadId, terminalId)) { TerminalMemory() }
            if (all.size > Kept) discard { _, old -> all.size > Kept && old !== memory && old.viewers == 0 }
            return memory
        }

        @Synchronized
        private fun discard(remove: (Key, TerminalMemory) -> Boolean) {
            val entries = all.entries.iterator()
            while (entries.hasNext()) {
                val (key, memory) = entries.next()
                if (remove(key, memory)) {
                    entries.remove()
                    memory.emulator.close()
                }
            }
        }

        @Synchronized
        fun hold(memory: TerminalMemory) { memory.viewers++ }

        @Synchronized
        fun release(memory: TerminalMemory) { memory.viewers-- }
    }
}

/**
 * One terminal on screen: attached to be operated, or only observed. Leaving it detaches at once,
 * because the machine sizes the shell to the smallest screen that is attached.
 */
internal class TerminalSession(
    private val connection: EnvironmentConnection,
    val threadId: String,
    val terminalId: String,
    private val memory: TerminalMemory,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
    private val onRestart: () -> Unit,
) {
    val emulator get() = memory.emulator
    val state: StateFlow<TerminalState> = memory.state.asStateFlow()

    /** Set when the stream itself was refused. */
    private val _refusal = MutableStateFlow<String?>(null)
    val refusal: StateFlow<String?> = _refusal.asStateFlow()

    private var lifecycle = TerminalLifecycle()
    private val measured = MutableStateFlow<TerminalGrid?>(null)
    private val resizes = Channel<Unit>(Channel.CONFLATED)
    private var attached: String? = null
    private var shell = -1
    private var typed = false
    private var answered = false

    private val writer = TerminalWriter(scope) { part ->
        writes(buildJsonObject {
            target()
            put("data", part.data)
            if (part.phase != null) put(if (part.bracketed) "bracketedPaste" else "plainWrite", part.phase)
        })
    }

    private fun JsonObjectBuilder.target() {
        put("threadId", threadId)
        put("terminalId", terminalId)
    }

    private val thread = ThreadRead(connection, threadId)
    private val owner = connection.terminalAccess.value
    private val current: Boolean get() = owner === connection.terminalAccess.value && thread.current()
    private val operable: Boolean get() = current && connection.may(Scope.TerminalOperate)

    private suspend fun writes(payload: JsonObject): Boolean = state.value.running && call("terminal.write", payload)

    /** False when it did not reach the machine or was turned down. */
    private suspend fun call(method: String, payload: JsonObject): Boolean {
        if (!operable) return false
        return try {
            connection.call(method, payload)
            true
        } catch (_: IOException) {
            false
        } catch (_: RpcException) {
            false
        }
    }

    fun write(data: String) = writer.write(data)

    fun paste(read: suspend () -> String?) = writer.paste(read) { emulator.wantsPasteMarkers() }

    fun measured(grid: TerminalGrid) {
        if (measured.value == grid) return
        measured.value = grid
        resizes.trySend(Unit)
    }

    /** Erases the screen and what is above it, for everyone. The running program keeps going. */
    suspend fun clear(): Boolean = call("terminal.clear", buildJsonObject { target() })

    /** Ends the shell for good. */
    suspend fun close(): Boolean = call("terminal.close", buildJsonObject {
        target()
        put("deleteHistory", true)
    })

    /** Only reads. It never opens a shell and never affects its size. */
    suspend fun observe() = follow("terminal.observe", operating = false) {
        buildJsonObject {
            target()
            putTerminalCursor(state.value)
        }
    }

    /** Runs the terminal until cancelled. */
    suspend fun operate(launch: TerminalLaunch, scripted: Boolean) = coroutineScope {
        val known = state.value
        answered = known.version > 0 && known.status != "closed" && memory.launch == launch && (!scripted || known.running)
        memory.launch = launch
        val grid = measured.filterNotNull().first()
        launch { resize(launch.input) }
        follow("terminal.attach", operating = true, reopen = { reopen(launch) }) {
            buildJsonObject {
                target()
                put("cwd", launch.cwd)
                put("worktreePath", launch.worktreePath)
                put("cols", (measured.value ?: grid).cols)
                put("rows", (measured.value ?: grid).rows)
                environment(launch)
                if (scripted) put("restartIfNotRunning", true)
                // Once answered, a reconnect only comes back to the shell and never starts another.
                if (answered) put("resume", true)
                putTerminalCursor(state.value)
            }
        }
    }

    private fun JsonObjectBuilder.environment(launch: TerminalLaunch) {
        if (launch.env.isNotEmpty()) put("env", JsonObject(launch.env.mapValues { JsonPrimitive(it.value) }))
        if (launch.stopOnSettle != null) put("stopOnSettle", launch.stopOnSettle)
    }

    private suspend fun follow(method: String, operating: Boolean, reopen: suspend () -> Boolean = { false }, payload: () -> JsonObject) {
        _refusal.value = null
        emulator.onReply = { answer ->
            // Every attached screen answers a program's question. The mark lets the machine pass on just one.
            if (operating) scope.launch {
                writes(buildJsonObject {
                    target()
                    put("data", answer)
                    put("reply", true)
                })
            }
        }
        try {
            connection.resume(method) {
                if (!current) throw CancellationException("Terminal session ended")
                payload()
            }.collect { event ->
                if (operating) answered = true
                val step = withContext(Dispatchers.Default) { state.value.reduce(event.obj() ?: JsonObject(emptyMap())) }
                emulator.feed(step.feed)
                memory.state.value = step.state
                if (operating) changed(step.state, reopen) else if (!operable) lifecycle = lifecycle.observed()
            }
        } catch (error: RpcException) {
            _refusal.value = error.message
        } finally {
            emulator.onReply = null
            if (operating) {
                attached = null
                writer.reset(false)
                shell = -1
                lifecycle = lifecycle.detached(operable)
            }
        }
    }

    private fun changed(now: TerminalState, reopen: suspend () -> Boolean) {
        val live = if (now.running) now.shell else -1
        if (live != shell) {
            shell = live
            writer.reset(live >= 0)
            if (live >= 0) onRestart()
        }
        val generation = if (now.version > 0 && now.status == "running") "${now.shell}:${now.attachment}" else null
        if (generation != attached) {
            attached = generation
            if (generation != null) resizes.trySend(Unit)
        }
        val (next, command) = lifecycle.follow(now)
        lifecycle = next
        when (command) {
            TerminalLifecycle.Command.Exit -> if (operable) {
                scope.launch { call("terminal.close", buildJsonObject { target() }) }
                onExit()
            }
            TerminalLifecycle.Command.Reopen -> scope.launch { if (!reopen()) lifecycle = lifecycle.reopenFailed() }
            null -> Unit
        }
    }

    private suspend fun reopen(launch: TerminalLaunch): Boolean = call("terminal.open", buildJsonObject {
        target()
        put("cwd", launch.cwd)
        put("worktreePath", launch.worktreePath)
        measured.value?.let {
            put("cols", it.cols)
            put("rows", it.rows)
        }
        environment(launch)
    })

    /** Sends the size after every change and every new attachment, then types a script once the shell has it. */
    private suspend fun resize(input: String?) {
        for (request in resizes) {
            val generation = attached ?: continue
            val grid = measured.value ?: continue
            if (!operable) continue
            val payload = buildJsonObject {
                target()
                put("cols", grid.cols)
                put("rows", grid.rows)
            }
            val fits = call("terminal.resize", payload) || call("terminal.resize", payload)
            if (!fits || typed || input == null || attached != generation || measured.value != grid) continue
            typed = true
            writer.write(input)
        }
    }
}
