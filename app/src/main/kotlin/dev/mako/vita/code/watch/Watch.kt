package dev.mako.vita.code.watch

import kotlinx.coroutines.flow.drop
import dev.mako.vita.code.data.alertChoice
import dev.mako.vita.code.data.Language
import android.os.LocaleList
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.AlertChange
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.AlertRules
import dev.mako.vita.code.connect.CardRows
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.Around
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.data.alertness
import dev.mako.vita.code.thread.AloudService
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.onStart
import dev.mako.vita.code.connect.activityCard
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.protocol.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import dev.mako.vita.code.data.Link
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import dev.mako.vita.code.push.push
import dev.mako.vita.code.vita
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import dev.mako.vita.code.push.PushNotice

/** An alert on its way into the shade. [stands] is over once it is there, and [job] once it says all it will say. */
internal class Telling(val alert: Alert, val job: Job, val stands: Job)

/** What the ongoing notification shows. A null card means there is only the connection itself to mention. */
data class OngoingState(
    val card: ActivityCard? = null,
    /** The computers that are connected now. */
    val here: List<String> = emptyList(),
    /** Those that are looked for. */
    val away: List<String> = emptyList(),
    private val spoken: LocaleList? = null,
    /** What the only working agent does right now, when the app writes such lines. */
    val progress: String? = null,
) {
    internal fun progressSource(): ProgressSource? {
        val row = card?.rows?.singleOrNull()?.takeIf { it.phase == Phase.Running } ?: return null
        return ProgressSource(ThreadKey(row.environmentId, row.threadId), row.runId, row.since)
    }

    /** Source and text can change on separate turns of the event loop. Never attach the last
     * line from one chat to another chat or to a request for approval. */
    internal fun withProgress(line: OngoingLine?): OngoingState =
        if (line == null || line.source != progressSource()) this else copy(progress = line.text)
}

internal data class ProgressSource(val thread: ThreadKey, val runId: String?, val since: Long?)
internal data class OngoingLine(val source: ProgressSource, val text: String)

/**
 * Listens to every machine for as long as the process lives, posts what the user should know, and
 * keeps the phone connected through [WatchService] only while something needs it.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class Watch(private val app: Context, private val graph: Graph, private val scope: CoroutineScope) {
    private val prefs = graph.prefs
    private val notices = Notices(app, graph)
    private val rules = AlertRules(prefs[AlertPrefs.shown], prefs[AlertPrefs.untold])

    // Alert rules remember what came before, so their input stays in order. Held alerts are told and alerts of seen threads are
    // taken away here too, or an older one could follow a newer one or a look at its thread.
    private val lane = Dispatchers.Default.limitedParallelism(1)

    /** The thread on screen. It needs no alert, whatever happens in it. */
    @Volatile var openThread: Pair<String, String>? = null
        set(value) {
            field = value
            if (value != null && inFront) scope.launch(lane) { settle(value) }
        }

    /** Every coming and going is one of its own, also one that is over before anybody has seen it. */
    private class Front(val there: Boolean)

    private val front = MutableStateFlow(Front(false))
    private val userPresent = CompletableDeferred<Unit>()

    /** Collected only for the lifetime of a service that is already holding the connection. */
    internal suspend fun onReturn(check: () -> Unit) {
        front.drop(1).collect { if (it.there) check() }
    }

    var inFront: Boolean
        get() = front.value.there
        set(value) {
            if (value) {
                graph.outbox.screenShown()
                userPresent.complete(Unit)
            }
            front.value = Front(value)
            held.inFront(value)
            if (value) keepAlive(needed.value)
        }

    /** The screen is back and shows what it showed before, so whoever is there has seen that thread. */
    fun seen() {
        openThread?.let { scope.launch(lane) { settle(it) } }
    }

    /** Long enough to hear at the start what the agents do, and for a glance at another app. */
    internal var asleepMs = 30_000L

    /** How long a machine that went away keeps its last list. */
    internal var listKeptMs = ShellKeptMs

    /** What an agent asked while its thread was on screen. Whoever leaves the app without an answer still has to hear of it. */
    private val held = HeldAlerts<Pair<EnvironmentConnection, Alert>>(scope + lane, LeftMs) { (connection, alert) -> tell(connection, alert) }

    /** Alerts whose words are still being read or shortened, by their thread. */
    private val telling = ConcurrentHashMap<Pair<String, String>, Telling>()

    /** Takes the alert about [thread] away, also one that is only on its way. */
    private suspend fun settle(thread: Pair<String, String>, fromUpdate: Boolean = false) {
        telling.remove(thread)?.let { giveUp(it) }
        notices.clear(thread.first, thread.second, fromUpdate)
    }

    private suspend fun giveUp(telling: Telling) {
        telling.job.cancelAndJoin()
        told(telling.alert)
    }

    /** [alert] stands in the shade, or nobody needs it any more. Until this is saved, a restart tells it again. */
    private fun told(alert: Alert) { if (rules.told(alert.id)) saveUntold() }

    // Alerts end on several threads, and an older list must not be saved over a newer one.
    private fun saveUntold() = synchronized(rules) { prefs[AlertPrefs.untold] = rules.untold }

    private val hidden = MutableStateFlow<Set<String>>(emptySet())
    private val shells: Flow<Map<String, Shell>> = graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptyMap())
        else combine(all.map { connection -> connection.recentShell { listKeptMs }.map { connection.id to it } }) { pairs ->
            pairs.mapNotNull { (id, shell) -> shell?.let { id to it } }.toMap()
        }
    }

    /** What the agents do. Without a computer that was heard lately nobody knows. */
    val overview: StateFlow<Overview> = shells.unhurried(400).map { Overview(activityCard(it, System.currentTimeMillis(), WidgetRows), it.isNotEmpty()) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, Overview(null, false))

    /** The same for a notification, which has room for a few. */
    val card: StateFlow<ActivityCard?> = overview.map { it.card?.few() }.stateIn(scope, SharingStarted.Eagerly, null)

    private val machines: Flow<List<Machine>> = graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptyList()) else combine(all.map { it.reach() }) { reach -> all.zip(reach) { connection, one -> Machine(connection.saved.label, one) }.filter { it.reach != Reach.Off } }
    }.distinctUntilChanged()

    /** Set by the service while its notification is up. Nobody reads a line before, and each costs the user something. */
    val serving = MutableStateFlow(false)

    private val state = combine(overview, hidden, prefs.flow(AlertPrefs.ongoing), machines, Language.locales) { now, hidden, wanted, machines, locales ->
        val shown = now.card?.takeIf { wanted && !hidden.containsAll(it.runs()) }?.few()
        val (here, away) = machines.partition { it.reach == Reach.Here }
        OngoingState(shown, here.map { it.label }, away.map { it.label }, locales)
    }.stateIn(scope, SharingStarted.Eagerly, OngoingState())

    // Follow only the run actually shown in a notification. Swiping the card away releases
    // the background writer, even if the foreground service stays up for the connection.
    private val progress = combine(serving, state) { serving, state ->
        if (serving) state.progressSource() else null
    }.distinctUntilChanged().flatMapLatest { source ->
        if (source == null) flowOf<OngoingLine?>(null) else flow {
            val stop = graph.smart.follow(source.thread, background = true)
            try {
                snapshotFlow { graph.smart.progress(source.thread, source.runId)?.current }.collect { text ->
                    emit(text?.let { OngoingLine(source, it) })
                }
            } finally {
                stop()
            }
        }
    }

    val ongoing: StateFlow<OngoingState> = combine(state, progress.onStart { emit(null) }) { state, line ->
        state.withProgress(line)
    }.stateIn(scope, SharingStarted.Eagerly, OngoingState())

    private val working: Flow<Boolean> = graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(false) else combine(all.map { it.working() }) { working -> true in working }
    }.distinctUntilChanged()

    /** Work, and a few minutes after it, since the next message usually follows soon. */
    private val busy: Flow<Boolean> = working.withIndex().transformLatest { (index, working) ->
        // Only work that ended has something after it. At the start there is nothing to wait for.
        if (!working && index > 0) delay(LingerMs)
        emit(working)
    }

    private val push = app.vita.push

    /** The agents that worked last. A list that was only forgotten says nothing else about them. */
    private val lastRuns: Flow<Set<String>?> = overview.map { it.card?.runs() }.runningFold(null as Set<String>?) { last, runs -> runs ?: last }

    /**
     * An agent works that the ongoing notification shows. No push tells how it gets on, so that needs the connection.
     * A card that was swiped away stays so when its list is forgotten, or the phone would connect only to hide it again.
     */
    private val followed: Flow<Boolean> = combine(working, prefs.flow(AlertPrefs.ongoing), lastRuns, hidden) { working, wanted, runs, hidden ->
        working && wanted && (runs == null || !hidden.containsAll(runs))
    }.distinctUntilChanged()

    private val answers = MutableStateFlow(0)

    /** Sends what somebody answered in the shade. The phone may sleep by then, so the line is held until [send] is through. */
    suspend fun <T> answering(send: suspend () -> T): T {
        userPresent.complete(Unit)
        answers.update { it + 1 }
        try { return send() } finally { answers.update { it - 1 } }
    }

    /** The computers that are switched on. Null before they were read, when nobody knows. */
    private val used = graph.environments.enabledIds

    /** A waiting message should not keep sockets open to unrelated computers. A headless
     * retry takes its own temporary hold in OutboxWork, released even on cancellation. */
    private suspend fun listenForSends() {
        userPresent.await()
        combine(graph.outbox.entries, used.filterNotNull()) { entries, enabled ->
            entries.sendableHeads(enabled).map { it.environmentId }.toSet()
        }.distinctUntilChanged().collectLatest { ids ->
            if (ids.isNotEmpty()) graph.environments.whileListeningTo(ids) { awaitCancellation() }
        }
    }

    internal val wakeComputers = combine(graph.outbox.entries, used.filterNotNull()) { entries, enabled ->
        entries.wakeComputers(enabled)
    }.distinctUntilChanged()

    private suspend fun scheduleDelivery() {
        // A worker-only process must not renew its own retry budget.
        userPresent.await()
        graph.outbox.awaitLoaded()
        var scheduled = false
        var granted = 0
        val budget = WakeBudget()
        val texts = combine(graph.outbox.entries, used.filterNotNull()) { entries, enabled -> entries.wakeTexts(enabled) }.distinctUntilChanged()
        combine(front, texts) { front, waiting -> front.there to waiting }
            .map { (visible, waiting) -> budget.next(visible, waiting) }
            .distinctUntilChanged().collectLatest { (visible, needed, grants) ->
                // The normal case is a quick acknowledgement, with no scheduler or disk work at all.
                if (needed && visible) delay(3_000)
                if (needed || scheduled) {
                    OutboxWork.schedule(app, needed, fresh = grants != granted)
                    scheduled = needed
                    granted = grants
                }
            }
    }

    /** Shared reasons to stay connected. A push holds only the computers it names. */
    private val around: Flow<Around> = combine(untilPushed(), push.pushed, answers.map { it > 0 }, followed) { around, pushed, answering, followed ->
        around.copy(pushed = pushed && !followed, owed = around.owed || answering)
    }.distinctUntilChanged()

    private fun untilPushed(): Flow<Around> = combine(prefs.flow(AlertPrefs.alerts), prefs.flow(AlertPrefs.keep), busy, AloudService.running) { alerts, keep, busy, reading ->
        Around(inFront = false, alerts = alerts, working = busy, always = keep == Keep.Always, owed = reading)
    }

    /** Whether the service has to hold the process. What is only owed never needed it. */
    private val needed: StateFlow<Boolean> = combine(around, machines) { around, machines ->
        machines.isNotEmpty() && alertness(around.copy(owed = false)) == Alertness.Listening
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)

    fun start() {
        notices.makeChannels()
        scope.launch { notices.clearPassing() }
        scope.launch { listenForSends() }
        scope.launch { scheduleDelivery() }
        // Android shows the names of the channels, so they are given again in a new language.
        scope.launch { Language.locales.drop(1).collect { notices.makeChannels() } }
        // The process also starts without a screen, after a restart of the phone or for a widget. It listens until it knows more.
        if (!inFront) graph.environments.alertness = Alertness.Listening
        scope.launch {
            // Only the service can hold a line behind other apps. Without it Android cuts the network off, and whatever is tried
            // then hangs, also when a push comes that has something to tell. So the phone sleeps, and the push wakes it.
            val held = combine(around, push.pushed, serving) { around, pushed, serving -> if (serving) around else around.copy(pushed = pushed) }
            combine(front, held) { front, around -> alertness(around.copy(inFront = front.there, alerts = around.alerts && notices.allowed)) }.distinctUntilChanged().collectLatest { next ->
                if (next == Alertness.Asleep) {
                    // What only a screen would show can rest at once.
                    if (graph.environments.alertness == Alertness.Awake) graph.environments.alertness = Alertness.Listening
                    delay(asleepMs)
                }
                graph.environments.alertness = next
            }
        }
        scope.launch(lane) {
            var known = emptySet<String>()
            graph.environments.connections.filterNotNull().collectLatest { all ->
                val now = all.mapTo(HashSet()) { it.id }
                val gone = known - now
                known = now
                if (gone.isNotEmpty()) withContext(NonCancellable) { gone.forEach { forget(it) } }
                coroutineScope { all.forEach { connection -> launch { follow(connection) } } }
            }
        }
        // Alerts can be turned off while the words of one are still read.
        scope.launch(lane) { prefs.flow(AlertPrefs.alerts).collect { on -> if (!on) stopTelling { true } } }
        scope.launch { needed.collect(::keepAlive) }
        push.start()
        // Whoever opens the app has a network and a phone that is awake, which costs least.
        scope.launch { front.collect { if (it.there) push.tend() } }
        // Turning the switch off and on again brings a hidden card back.
        scope.launch { prefs.flow(AlertPrefs.ongoing).collect { if (!it) hidden.value = emptySet() } }
    }

    private suspend fun stopTelling(which: (Pair<String, String>) -> Boolean) {
        for (thread in telling.keys.filter(which)) telling.remove(thread)?.let { giveUp(it) }
    }

    /** The user has removed this computer. What it said last must not stand there for good. */
    private suspend fun forget(environmentId: String) {
        held.forget(environmentId)
        stopTelling { it.first == environmentId }
        rules.forget(environmentId)
        rules.untold.filter { it.startsWith("$environmentId/") }.forEach(rules::told)
        saveUntold()
        notices.forget(environmentId)
        PushNotice(app).clear(environmentId)
    }

    private suspend fun follow(connection: EnvironmentConnection): Nothing = connection.shell.collect { shell ->
        val news = push.newsSince(connection.id)
        // The previous list and turn timestamps must use the same clock, including after a reconnect.
        val now = connection.serverNow()
        val since = news?.let { it - PushLateMs + now - System.currentTimeMillis() }
        val changes = rules.update(connection.id, shell.withSideChatNews(), now, prefs[AlertPrefs.onlyWhenNeeded], prefs[AlertPrefs.whenNeeded], since, prefs[AlertPrefs.mainSession]) { notices.standing(connection.id) }
        // Before anything is told, so that an end of the app in between loses nothing. It also lets go of what a restart found answered.
        if (prefs[AlertPrefs.untold] != rules.untold) saveUntold()
        // The rules know of these now and never name them again, so a change to the list of computers must not end this halfway.
        if (changes.isNotEmpty()) withContext(NonCancellable) { for (change in changes) when (change) {
            is AlertChange.Clear -> (change.environmentId to change.threadId).let { thread -> held.remove(thread)?.let { told(it.second) }; settle(thread, fromUpdate = true) }
            is AlertChange.Post -> {
                prefs[AlertPrefs.shown] = rules.shown
                val alert = change.alert
                val thread = alert.environmentId to alert.threadId
                val reading = inFront && openThread == thread
                held.remove(thread)?.let { told(it.second) }
                if (reading && !alert.phase.needsUser) told(alert)
                // Whoever left since [reading] was asked does not see it any more.
                else if (!reading || !held.hold(thread, connection to alert)) tell(connection, alert)
            }
        } }
        if (shell.live) push.told(connection.id, news, rules.moved(connection.id), telling.values.filter { it.alert.environmentId == connection.id && it.stands.isActive }.map { it.stands })
    }

    /** Until every alert found so far has its words. Whoever was woken for them may sleep again then. */
    suspend fun finishTelling() = telling.values.map { it.job }.joinAll()

    /**
     * Asked for in its own coroutine, so a slow answer never holds up the next change. What is newer about a thread ends
     * what is older, or late words would take its place.
     */
    private suspend fun tell(connection: EnvironmentConnection, alert: Alert) {
        if (!prefs[AlertPrefs.alerts] || !alert.allowed(prefs.alertChoice)) return told(alert)
        val stands = Job()
        val job = scope.launch {
            notices.post(connection, alert) { told(alert); stands.complete() }
            // Also where Android lets nothing be posted.
            told(alert)
        }
        // Not when the app ends: whatever is not told by then stays untold.
        job.invokeOnCompletion { stands.complete() }
        telling.put(alert.environmentId to alert.threadId, Telling(alert, job, stands))?.let { giveUp(it) }
    }

    /** A dismissed card stays away until an agent starts something new, also one it has no room for. */
    fun hideCard() {
        hidden.value = overview.value.card?.runs().orEmpty()
    }

    val wanted: Boolean get() = needed.value && notices.allowed

    /** As [wanted], but right after a start, when the computers have to be read and heard first. */
    suspend fun wantedSoon(): Boolean = withTimeoutOrNull(HeardMs) { needed.first { it } } != null && notices.allowed

    // From the main thread as well as from others, and what it asks for depends on what was asked for last.
    @Synchronized
    private fun keepAlive(needed: Boolean) {
        val intent = Intent(app, WatchService::class.java)
        if (!needed || !notices.allowed) {
            // Android ends the app if a service is stopped before it has shown its notification. One that
            // is still starting asks by itself whether it is wanted.
            if (WatchService.running && !WatchService.stopping) {
                WatchService.stopping = true
                app.stopService(intent)
            }
            return
        }
        // One that is told to stop still runs for a moment and cannot be kept. Android starts another after it.
        if (WatchService.running && !WatchService.stopping) return
        try {
            app.startForegroundService(intent)
        } catch (_: ForegroundServiceStartNotAllowedException) {
            // Android only allows this while the app is in front. It is tried again then.
        }
    }

    private fun ActivityCard.few() = copy(rows = rows.take(CardRows))

    private fun ActivityCard.runs(): Set<String> = rows.filter { !it.phase.finished }.mapTo(HashSet()) { "${it.environmentId}/${it.threadId}/${it.since}" }

    private companion object {
        const val LingerMs = 3 * 60_000L

        /** How long before its push something can have happened, when the computer had to send it again. */
        const val PushLateMs = 8 * 60_000L

        /** Somebody who only looks something up is back by then. */
        const val LeftMs = 4_000L

        /** Until a computer has said whether its agents work, also on a phone that just woke up. */
        const val HeardMs = 20_000L
    }
}

/** The first at once and then the latest after every [pause]. Unlike `sample`, which looks again and again, it rests while nothing comes. */
internal fun <T> Flow<T>.unhurried(pause: Long): Flow<T> = conflate().transform { emit(it); delay(pause) }

/** A widget may be as large as the page of a tablet. */
private const val WidgetRows = 40

/** What is known of all agents. [heard] is false when no computer has said anything for a while. */
data class Overview(val card: ActivityCard?, val heard: Boolean)

private data class Machine(val label: String, val reach: Reach)

private enum class Reach { Off, Away, Here }

/** A connection that comes back within moments was never away. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun EnvironmentConnection.reach(): Flow<Reach> = link.map { if (it == Link.Online) Reach.Here else if (it == Link.Off) Reach.Off else Reach.Away }
    .distinctUntilChanged().withIndex().transformLatest { (index, now) ->
        if (now == Reach.Away && index > 0) delay(15_000)
        emit(now)
    }.distinctUntilChanged()

private const val ShellKeptMs = 10 * 60_000L

/** Long enough for a ride without a network. Waiting costs next to nothing: the phone sleeps, and a network wakes the connection. */
private const val LookedForMs = 60 * 60_000L

/** A machine that went away keeps its last list for [kept]. After that nobody knows what its agents do. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun EnvironmentConnection.recentShell(kept: () -> Long): Flow<Shell?> = shell.transformLatest { shell ->
    emit(shell.takeIf { it.live || it.sequence >= 0 })
    if (!shell.live) {
        delay(kept())
        emit(null)
    }
}

/** Whether agents work there. One that was heard at work and then lost is looked for longer than its list is shown. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
private fun EnvironmentConnection.working(): Flow<Boolean> = flow {
    var heard = false
    emitAll(shell.map { it.live to (activityCard(mapOf(id to it), System.currentTimeMillis()) != null) }.distinctUntilChanged().transformLatest { (live, working) ->
        heard = heard || live
        emit(working)
        if (!live && working) {
            delay(if (heard) LookedForMs else ShellKeptMs)
            emit(false)
        }
    })
}
