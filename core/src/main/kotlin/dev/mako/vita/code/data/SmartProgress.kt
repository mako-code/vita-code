package dev.mako.vita.code.data

import androidx.compose.runtime.mutableStateMapOf
import dev.mako.vita.protocol.ProgressLines
import dev.mako.vita.protocol.ProgressPacer
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WritingPrompt
import dev.mako.vita.protocol.WritingPrompts
import dev.mako.vita.protocol.str
import java.lang.ref.WeakReference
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
    /** Home waits until a row settles before following it. Preserve an answer across that short
     * gap, including one already on its way, without starting more work while nobody is looking. */
    private class Handoff

    // Retain a bounded prompt log and the displayed lines, never a helper session or
    // a screen. A different connection, even with the same ID, starts fresh.
    private class Recent(computer: EnvironmentConnection, val updates: ProgressUpdates, val pacer: ProgressPacer) {
        val source = WeakReference(computer)
    }

    // Home reads these snapshots without taking the writer's lock. Only count
    // fully retired entries toward the limit, as a handoff may still get a reply.
    private val cached = mutableStateMapOf<ThreadKey, Recent>()
    private val retired = LinkedHashSet<ThreadKey>()

    private class Follow(val thread: ThreadKey, var computer: EnvironmentConnection?, val pacer: ProgressPacer) {
        var handoff: Handoff? = null
        var screens = 0
        var background = 0

        /** States of screens that already read the thread, so that it isn't read twice. */
        val fed = ArrayList<StateFlow<ThreadState>>()

        /** The thread's row when it was last looked at, and when it may be again. */
        var seen: ThreadShell? = null
        var lookAgain = 0L
        var asking: Job? = null
        var slot: ProgressSlot? = null

        /** What the line that stands was written from. */
        var told: Told? = null

        /** The turn whose agent keeps reaching for tools. It gets no more lines. */
        @Volatile var given: String? = null
    }

    private class Told(val runId: String, val request: String, val entries: List<String>)

    private val lines = mutableStateMapOf<ThreadKey, ProgressUpdates>()
    private val follows = HashMap<ThreadKey, Follow>()
    private var loop: Job? = null
    private var enabled = false

    /** A screen shows a line again, so nobody waits for the slow pace. */
    private val seen = Channel<Unit>(Channel.CONFLATED)

    private val help get() = prefs[DevicePrefs.writingHelp]

    // An overview only knows the chat. The run can change before the next writer tick.
    fun line(thread: ThreadKey, runId: String?): ProgressLine? {
        val updates = lines[thread] ?: return null
        val active = runId ?: computers.find(thread.environmentId)?.shell?.value?.threads?.get(thread.threadId)?.activeRunId
        return updates.forRun(active)?.line
    }

    fun earlier(thread: ThreadKey, runId: String): List<String> = lines[thread]?.forRun(runId)?.earlier.orEmpty()

    // Predictive Back reveals Home before its rows subscribe. Read without consuming the
    // handoff, extending its lifetime or resetting the interval between helper requests.
    fun cachedLine(thread: ThreadKey, runId: String): ProgressLine? {
        val saved = cached[thread] ?: return null
        val computer = computers.find(thread.environmentId) ?: return null
        if (saved.source.get() !== computer || computer.shell.value.threads[thread.threadId]?.activeRunId != runId) return null
        return saved.updates.forRun(runId)?.line
    }

    @Synchronized
    fun follow(thread: ThreadKey, background: Boolean, state: StateFlow<ThreadState>?): () -> Unit {
        val first = follows.isEmpty()
        val follow = attach(thread, state)
        if (background) follow.background++ else follow.screens++
        if (!background || first) seen.trySend(Unit)
        if (state != null) follow.fed += state
        updateLoop()
        val open = AtomicBoolean(true)
        return { if (open.getAndSet(false)) leave(follow, background, state) }
    }

    /** The same observations that publish helper availability invalidate the cache first. */
    @Synchronized
    fun allowProgress(on: Boolean) {
        if (enabled == on) return
        enabled = on
        if (!on) {
            cached.clear()
            retired.clear()
            follows.values.forEach(::stop)
        }
        updateLoop()
    }

    @Synchronized
    fun retain(computers: List<EnvironmentConnection>) {
        // A removed computer's visible rows can outlive it during an exit animation.
        follows.values.removeAll { follow ->
            val gone = follow.computer != null && computers.none { it === follow.computer }
            if (gone) stop(follow)
            gone
        }
        cached.values.removeAll { saved -> computers.none { it === saved.source.get() } }
        retired.retainAll(cached.keys)
        updateLoop()
    }

    private fun updateLoop() {
        if (!enabled || follows.isEmpty()) {
            loop?.cancel()
            loop = null
        } else if (loop?.isActive != true) loop = scope.launch(Dispatchers.Default) { pace() }
    }

    private fun attach(thread: ThreadKey, state: StateFlow<ThreadState>?): Follow {
        val computer = computers.find(thread.environmentId)
        val existing = follows[thread]
        if (existing != null && existing.handoff == null && existing.computer === computer) return existing
        val screen = state?.value?.takeIf { it.belongsTo(thread) }
        val runId = if (screen != null) screen.activeRun?.id else computer?.shell?.value?.threads?.get(thread.threadId)?.activeRunId
        val canResume = runId != null && computer != null && help.allows(SmartFeature.Progress)
        val resume = existing?.takeIf {
            it.handoff != null && canResume && it.slot?.runId == runId && computer === it.computer
        }
        existing?.handoff = null
        if (existing != null && resume == null) stop(existing)
        // Publish the live value before removing the preview so a frame can never miss both.
        val saved = cached[thread]?.takeIf { canResume && it.source.get() === computer && it.updates.runId == runId }
        if (saved != null) lines[thread] = saved.updates
        cached.remove(thread)
        retired.remove(thread)
        return resume ?: Follow(thread, computer, saved?.pacer ?: ProgressPacer()).also { follows[thread] = it }
    }

    @Synchronized
    private fun leave(follow: Follow, background: Boolean, state: StateFlow<ThreadState>?) {
        if (follows[follow.thread] !== follow) return
        if (background) follow.background-- else follow.screens--
        if (state != null) follow.fed.remove(state)
        if (follow.screens + follow.background > 0) return
        val slot = follow.slot
        val computer = computers.find(follow.thread.environmentId)
        if (!background && slot != null && computer != null && computer === follow.computer && !computers.away() && help.allows(SmartFeature.Progress) &&
            computer.shell.value.threads[follow.thread.threadId]?.activeRunId == slot.runId &&
            (follow.asking?.isActive == true || lines.containsKey(follow.thread))) {
            val gap = Handoff()
            follow.handoff = gap
            lines[follow.thread]?.let { cached[follow.thread] = Recent(computer, it, follow.pacer) }
            lines.remove(follow.thread)
            scope.launch(Dispatchers.Default) {
                delay(HandoffMs)
                synchronized(this@SmartProgress) { if (follow.handoff === gap) remove(follow) }
            }
        } else remove(follow)
    }

    private fun remove(follow: Follow) {
        val thread = follow.thread
        if (follows[thread] !== follow) return
        val updates = cached[thread]?.updates ?: lines[thread]
        val computer = follow.computer
        if (updates != null && computer != null && computer === computers.find(thread.environmentId) &&
            computer.shell.value.threads[thread.threadId]?.activeRunId == updates.runId && help.allows(SmartFeature.Progress)) {
            if (thread !in cached) cached[thread] = Recent(computer, updates, follow.pacer)
            retired.add(thread)
            if (retired.size > MostRecent) {
                val oldest = retired.first()
                retired.remove(oldest)
                cached.remove(oldest)
            }
        } else cached.remove(thread)
        stop(follow)
        follows.remove(thread, follow)
        updateLoop()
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
                if (!context.isActive || !enabled || follows.isEmpty()) return
                follows.values.toList().forEach(::tick)
            }
            if (computers.away()) withTimeoutOrNull(AwayPaceMs) { seen.receive() } else delay(PaceMs)
        }
    }

    /** What a screen reads of the thread. Out of sight it soon reads no further, and what it has then stands still. */
    private fun fed(follow: Follow): ThreadState? = follow.fed.lastOrNull()?.value?.takeIf {
        it.belongsTo(follow.thread) && (it.live || !computers.away())
    }

    // Navigation and a subscription can advance independently. Until they agree, read the
    // requested chat from the computer, never the previous screen's log.
    private fun ThreadState.belongsTo(key: ThreadKey) = thread["id"].str() == key.threadId

    private fun tick(follow: Follow) {
        if (follow.handoff != null) return
        val computer = computers.find(follow.thread.environmentId) ?: return
        if (follow.computer == null) follow.computer = computer
        if (follow.computer !== computer) return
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
                    if (follow.handoff != null || !help.allows(SmartFeature.Progress) || follows[follow.thread] !== follow ||
                        runNow(follow) != runId) return@synchronized
                    // A shared copy can already be old enough to miss the newest step. Wait out
                    // its short lifetime instead of spending this update on the previous work.
                    if (glance.sharedUntilNanos != null && glance.row != row) {
                        follow.lookAgain = glance.sharedUntilNanos
                        return@synchronized
                    }
                    if (!glance.state.belongsTo(follow.thread) || glance.state.activeRun?.id != runId) return@synchronized
                    consider(follow, glance.state, now, every)
                    // Still due after that, so there was nothing new in it.
                    follow.seen = glance.row.takeIf { follow.pacer.due(now, runId, startedAt, every) }
                }
            }
        }
    }

    /** Has a line written if [state] tells of something new. */
    private fun consider(follow: Follow, state: ThreadState, now: Long, every: Int) {
        val run = state.activeRun ?: return
        val offer = follow.pacer.reserve(now, state, every) ?: return
        val previous = line(follow.thread, run.id)?.at(offer.position)
        // An agent that polls or tries the same again does nothing that the line does not say yet. The look counts as one, or a thread that polls would be read all the time.
        val request = progressRequest(state, run.id)
        val last = follow.told
        if (previous != null && last?.runId == run.id && last.request == request && onlyRepeats(offer.entries, last.entries)) return
        val prompt = WritingPrompts.progress(request, repeatsOnce(offer.entries), previous)
        val slot = follow.slot?.takeIf { it.runId == run.id } ?: ProgressSlot(run.id).also { closeSlot(follow); follow.slot = it }
        follow.asking = scope.launch(Dispatchers.Default) { ask(follow, slot, prompt, previous, offer, request) }
    }

    /** The turn that runs now, as whoever knows it best has it. */
    private fun runNow(follow: Follow): String? {
        if (follow.computer !== computers.find(follow.thread.environmentId)) return null
        val fed = fed(follow) ?: return follow.computer?.shell?.value?.threads?.get(follow.thread.threadId)?.activeRunId
        return fed.activeRun?.id
    }

    private fun closeSlot(follow: Follow) {
        follow.slot?.let(helper::close)
        follow.slot = null
    }

    /** Nothing was sent if another chat took the writer first. The same activity remains eligible. */
    private fun notSent(follow: Follow, offer: ProgressPacer.Offer) = synchronized(this) {
        offer.notSent()
        follow.seen = null
        follow.lookAgain = 0L
    }

    private suspend fun ask(
        follow: Follow, slot: ProgressSlot, prompt: WritingPrompt, previous: ProgressLine?, offer: ProgressPacer.Offer, request: String,
    ) {
        val computer = helper.computer(follow.thread.environmentId, SmartFeature.Progress) ?: return notSent(follow, offer)
        try {
            withTimeout(LineMs) {
                // Shown once it is whole. Words that grow while they are read are what makes it restless.
                val reply = helper.write(computer, SmartFeature.Progress, prompt, slot) { }
                val line = ProgressLines.after(reply, previous)?.telling() ?: previous
                show(follow, slot, line?.copy(position = offer.position), Told(slot.runId, request, offer.entries))
            }
        } catch (_: SmartBusy) {
            notSent(follow, offer)
        } catch (error: SmartException) {
            if (error is SmartHopeless || error is SmartActed) follow.given = slot.runId
        } catch (error: CancellationException) {
            if (error !is TimeoutCancellationException) throw error
        } catch (_: Exception) {
            // A line that failed is skipped. The next one comes at the usual pace.
        }
    }

    private fun show(follow: Follow, slot: ProgressSlot, line: ProgressLine?, told: Told) = synchronized(this) {
        // The user can turn off progress, leave the chat or start a different run during a request.
        val runId = slot.runId
        val computer = follow.computer ?: return@synchronized
        if (line == null || !help.allows(SmartFeature.Progress) || follows[follow.thread] !== follow ||
            follow.slot !== slot || runNow(follow) != runId) return@synchronized
        follow.told = told
        val last = (cached[follow.thread]?.updates ?: lines[follow.thread])?.forRun(runId)
        if (last?.line == line) return@synchronized
        val next = last?.next(line) ?: ProgressUpdates(runId, line)
        if (follow.handoff == null) lines[follow.thread] = next
        else cached[follow.thread] = Recent(computer, next, follow.pacer)
    }

    private companion object {
        const val MostRecent = 16
        const val HandoffMs = 1_500L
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
    fun forRun(id: String?) = takeIf { id == runId }

    fun next(update: ProgressLine): ProgressUpdates {
        val history = if (line.current == update.current) earlier else
            (listOf(line.current) + earlier).filterNot { it == update.current }.take(2)
        return ProgressUpdates(runId, update, history)
    }
}
