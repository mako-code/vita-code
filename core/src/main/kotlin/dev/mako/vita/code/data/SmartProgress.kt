package dev.mako.vita.code.data

import androidx.compose.runtime.mutableStateMapOf
import dev.mako.vita.protocol.ProgressLines
import dev.mako.vita.protocol.ProgressPacer
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnRecaps
import dev.mako.vita.protocol.WritingPrompt
import dev.mako.vita.protocol.WritingPrompts
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Writes in one line what a working thread is about that somebody looks at, and only when something happened since. */
internal class SmartProgress(
    private val computers: SmartComputers,
    private val prefs: Prefs,
    private val helper: SmartHelper,
    private val scope: CoroutineScope,
    /** Whether the phone's screen is on. */
    private val awake: () -> Boolean,
) {
    private class Follow(val thread: ThreadKey) {
        var screens = 0
        var background = 0

        /** States of screens that already read the thread, so that it isn't read twice. */
        val fed = ArrayList<StateFlow<ThreadState>>()

        /** The thread's row when it was last looked at, and when it may be again. */
        var seen: ThreadShell? = null
        var lookAgain = 0L
        var asking: Job? = null
        var slot: ProgressSlot? = null
        val pacer = ProgressPacer()

        /** The turn whose agent keeps reaching for tools. It gets no more lines. */
        @Volatile var given: String? = null
    }

    private val lines = mutableStateMapOf<ThreadKey, ProgressUpdates>()
    private val follows = HashMap<ThreadKey, Follow>()
    private var loop: Job? = null

    /** A screen shows a line again, so nobody waits for the slow pace. */
    private val seen = Channel<Unit>(Channel.CONFLATED)

    private val help get() = prefs[DevicePrefs.writingHelp]

    fun line(thread: ThreadKey, runId: String?): ProgressLine? = lines[thread]?.forRun(runId)?.line

    fun earlier(thread: ThreadKey, runId: String): List<String> = lines[thread]?.forRun(runId)?.earlier.orEmpty()

    @Synchronized
    fun follow(thread: ThreadKey, background: Boolean, state: StateFlow<ThreadState>?): () -> Unit {
        val follow = follows.getOrPut(thread) { Follow(thread) }
        if (background) follow.background++ else follow.screens++
        if (!background) seen.trySend(Unit)
        if (state != null) follow.fed += state
        if (loop?.isActive != true) loop = scope.launch(Dispatchers.Default) {
            // While helpers are off, a chat on screen costs no periodic wakeups here.
            prefs.flow(DevicePrefs.writingHelp).map { it.allows(SmartFeature.Progress) }.distinctUntilChanged().collectLatest { enabled ->
                if (enabled) pace() else {
                    val context = currentCoroutineContext()
                    synchronized(this@SmartProgress) { if (context.isActive) follows.values.forEach(::stop) }
                }
            }
        }
        val open = AtomicBoolean(true)
        return { if (open.getAndSet(false)) leave(follow, background, state) }
    }

    @Synchronized
    private fun leave(follow: Follow, background: Boolean, state: StateFlow<ThreadState>?) {
        if (background) follow.background-- else follow.screens--
        if (state != null) follow.fed.remove(state)
        if (follow.screens + follow.background > 0) return
        stop(follow)
        follows.remove(follow.thread, follow)
        if (follows.isEmpty()) {
            loop?.cancel()
            loop = null
        }
    }

    private fun stop(follow: Follow) {
        follow.asking?.cancel()
        closeSlot(follow)
        lines.remove(follow.thread)
    }

    private suspend fun pace() {
        val context = currentCoroutineContext()
        while (context.isActive) {
            synchronized(this) {
                if (!context.isActive || follows.isEmpty()) return
                follows.values.toList().forEach(::tick)
            }
            if (computers.away()) withTimeoutOrNull(AwayPaceMs) { seen.receive() } else delay(PaceMs)
        }
    }

    /** What a screen reads of the thread. Out of sight it soon reads no further, and what it has then stands still. */
    private fun fed(follow: Follow): ThreadState? = follow.fed.lastOrNull()?.value?.takeIf { it.live || !computers.away() }

    private fun tick(follow: Follow) {
        val computer = computers.find(follow.thread.environmentId) ?: return
        val inFront = follow.screens > 0 && !computers.away()
        val writer = helper.computer(computer.id, SmartFeature.Progress)
        val on = (inFront || follow.background > 0 && awake()) && writer != null
        val fed = fed(follow)
        val row = computer.shell.value.threads[follow.thread.threadId]
        if (fed == null && row == null) return
        val run = if (fed != null) fed.activeRun?.let { it.id to it.startedAt } else row?.activeRunId?.let { it to (row.activityRunStartedAt ?: row.latestRunStartedAt) }
        if (run == null) {
            closeSlot(follow)
            lines.remove(follow.thread)
            return
        }
        val (runId, startedAt) = run
        if (lines[follow.thread]?.let { it.runId != runId } == true) lines.remove(follow.thread)
        if (!on || follow.slot?.runId != runId) closeSlot(follow)
        // A line that would have to wait is not begun. Another thread's is on its way, and this one has its turn after it.
        if (!on || follow.asking?.isActive == true || follow.given == runId || !helper.free(writer, SmartFeature.Progress)) return
        val now = computer.serverNow()
        val every = if (inFront) help.progressEvery else ProgressLines.backgroundEvery(help.progressEvery, now - (startedAt ?: now))
        if (!follow.pacer.due(now, runId, startedAt, every)) return
        if (fed != null) consider(follow, fed, now, every)
        // Looked at too early, a row that then stands still would never be looked at again.
        else if (startedAt != null && now - startedAt < ProgressLines.FirstAfterMs) return
        else if (row != follow.seen && System.nanoTime() >= follow.lookAgain) {
            follow.lookAgain = System.nanoTime() + (if (inFront) LookMs else AwayLookMs) * 1_000_000
            follow.asking = scope.launch(Dispatchers.Default) {
                val glance = computer.glance(follow.thread.threadId) ?: return@launch
                synchronized(this@SmartProgress) {
                    follow.asking = null
                    if (!help.allows(SmartFeature.Progress) || follows[follow.thread] !== follow ||
                        runNow(follow) != runId || glance.state.activeRun?.id != runId) return@synchronized
                    consider(follow, glance.state, now, every)
                    // Still due after that, so there was nothing new in it. A shared look can be older than the row is now.
                    follow.seen = glance.row.takeIf { follow.pacer.due(now, runId, startedAt, every) }
                }
            }
        }
    }

    /** Has a line written if [state] tells of something new. */
    private fun consider(follow: Follow, state: ThreadState, now: Long, every: Int) {
        val run = state.activeRun ?: return
        // While the agent waits for the user, the row says so in its own words.
        if (run.id in TurnRecaps.waiting(state)) return
        val log = ProgressLines.log(state, run.id)
        if (!follow.pacer.ask(now, run.id, run.startedAt, log, every)) return
        val previous = line(follow.thread, run.id)
        val prompt = WritingPrompts.progress(ProgressLines.request(state, run.id), log, previous)
        val slot = follow.slot?.takeIf { it.runId == run.id } ?: ProgressSlot(run.id).also { closeSlot(follow); follow.slot = it }
        follow.asking = scope.launch(Dispatchers.Default) { ask(follow, slot, prompt, previous) }
    }

    /** The turn that runs now, as whoever knows it best has it. */
    private fun runNow(follow: Follow): String? {
        val fed = fed(follow) ?: return computers.find(follow.thread.environmentId)?.shell?.value?.threads?.get(follow.thread.threadId)?.activeRunId
        return fed.activeRun?.id
    }

    private fun closeSlot(follow: Follow) {
        follow.slot?.let(helper::close)
        follow.slot = null
    }

    private suspend fun ask(follow: Follow, slot: ProgressSlot, prompt: WritingPrompt, previous: ProgressLine?) {
        val computer = helper.computer(follow.thread.environmentId, SmartFeature.Progress) ?: return
        try {
            withTimeout(LineMs) {
                // Shown once it is whole. Words that grow while they are read are what makes it restless.
                val reply = helper.write(computer, SmartFeature.Progress, prompt, slot) { }
                show(follow, slot, ProgressLines.after(reply, previous))
            }
        } catch (error: SmartException) {
            if (error is SmartHopeless || error is SmartActed) follow.given = slot.runId
        } catch (error: CancellationException) {
            if (error !is TimeoutCancellationException) throw error
        } catch (_: Exception) {
            // A line that failed is skipped. The next one comes at the usual pace.
        }
    }

    private fun show(follow: Follow, slot: ProgressSlot, line: ProgressLine?) = synchronized(this) {
        // The user can turn off progress, leave the chat or start a different run during a request.
        val runId = slot.runId
        if (line == null || !help.allows(SmartFeature.Progress) || follows[follow.thread] !== follow ||
            follow.slot !== slot || runNow(follow) != runId) return@synchronized
        val last = lines[follow.thread]?.forRun(runId)
        if (last?.line != line) lines[follow.thread] = last?.next(line) ?: ProgressUpdates(runId, line)
    }

    private companion object {
        const val LineMs = 90_000L
        const val PaceMs = 1_000L
        const val AwayPaceMs = 10_000L

        /** A thread whose news were not worth a line is not looked at again before, in front and out of sight. */
        const val LookMs = 10_000L
        const val AwayLookMs = 60_000L
    }
}

/** Keep only what the Now card can display. No links back to a helper, a thread or older snapshots. */
internal class ProgressUpdates(val runId: String, val line: ProgressLine, val earlier: List<String> = emptyList()) {
    fun forRun(id: String?) = takeIf { id == null || id == runId }

    fun next(update: ProgressLine): ProgressUpdates {
        val history = if (line.current == update.current) earlier else
            (listOf(line.current) + earlier).filterNot { it == update.current }.take(2)
        return ProgressUpdates(runId, update, history)
    }
}
