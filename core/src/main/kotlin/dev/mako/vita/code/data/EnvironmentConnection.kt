package dev.mako.vita.code.data

import android.os.SystemClock
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.DpopKey
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.HelperThreads
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.SecretUse
import dev.mako.vita.protocol.secretStores
import dev.mako.vita.protocol.ServerClock
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.TextGapException
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.applyConfigEvent
import dev.mako.vita.protocol.applyPressureEvent
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.isPrivateWay
import dev.mako.vita.protocol.isTerminalSubagentStatus
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.learning
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.originText
import dev.mako.vita.protocol.placeIn
import dev.mako.vita.protocol.putPlace
import dev.mako.vita.protocol.reduce
import dev.mako.vita.protocol.runlessRoot
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.subagentStatus
import dev.mako.vita.protocol.usable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal class MediaLifetime(val tag: String = UUID.randomUUID().toString())

@Serializable
data class SavedEnvironment(
    val id: String,
    val label: String,
    /** Every way to reach the machine, in the order they are tried. */
    val routes: List<SavedRoute> = emptyList(),
    val enabled: Boolean = true,
    val pinned: Boolean = false,
    /** The route that connected last. It is tried first when the app starts. */
    val lastRoute: String? = null,
    /** Keep disk images across launches, but never across removing and pairing a computer again. */
    val mediaKey: String = "",
) {
    /** The first address a person could open. Use [EnvironmentConnection.baseUrl] for requests. */
    val baseUrl: String get() = routes.firstNotNullOfOrNull { it.address }.orEmpty()
}

/** Reads what earlier versions saved: one address and its credential, before a machine could have several routes. */
internal object SavedEnvironmentReader : JsonTransformingSerializer<SavedEnvironment>(SavedEnvironment.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        val saved = element.obj() ?: return element
        val address = saved["baseUrl"].str()
        val credential = saved["credential"]
        if ("routes" in saved || address == null || credential == null) return element
        val origin = address.toHttpUrlOrNull()?.originText() ?: return element
        val route = buildJsonObject {
            put("id", "paired:$origin")
            put("address", "$origin/")
            put("credential", credential)
        }
        return JsonObject(saved - "baseUrl" - "credential" + ("routes" to JsonArray(listOf(route))))
    }
}

sealed interface Link {
    data object Connecting : Link
    data object Online : Link

    /** Switched off by the user. Nothing is tried until it is switched on. */
    data object Off : Link

    /** Trying again by itself. [reason] is what went wrong last. */
    data class Retrying(val attempt: Int, val problem: LinkProblem) : Link {
        val reason: String get() = problem.message
    }

    /** Trying again cannot help until the user does something. */
    data class Blocked(val problem: LinkProblem) : Link {
        val reason: String get() = problem.message
    }
}

/**
 * Keeps one environment connected and its thread list current.
 *
 * This is the only place that decides when to reconnect and over which route. Screens ask for calls
 * and streams and never retry on their own, and a call that was in flight when the socket died is
 * reported, not repeated.
 */
class EnvironmentConnection internal constructor(
    initial: SavedEnvironment,
    private val http: OkHttpClient,
    private val socketHttp: OkHttpClient,
    private val key: DpopKey,
    private val client: ClientIdentity,
    private val connect: Connect,
    private val online: () -> Boolean,
    private val cache: ShellCache,
    private val scope: CoroutineScope,
    private val onSaved: () -> Unit,
) {
    /** An open connection over one route. */
    private class Live(val route: SavedRoute, val api: EnvironmentApi, val socket: RpcSocket, val descriptor: EnvironmentDescriptor)

    private val _record = MutableStateFlow(initial)

    /** What is saved about this machine, as it changes. */
    val record: StateFlow<SavedEnvironment> = _record.asStateFlow()
    val saved: SavedEnvironment get() = _record.value
    val id: String = initial.id

    private val _link = MutableStateFlow<Link>(if (initial.enabled) Link.Connecting else Link.Off)
    private val _shell = MutableStateFlow(Shell())
    private val _config = MutableStateFlow<ServerConfig?>(null)
    private val _configReady = MutableStateFlow(false)
    private val _pressure = MutableStateFlow<HostPressure?>(null)
    private val _descriptor = MutableStateFlow<EnvironmentDescriptor?>(null)
    private val _socket = MutableStateFlow<RpcSocket?>(null)
    private val _route = MutableStateFlow<SavedRoute?>(null)
    private val _refused = MutableStateFlow<Set<String>>(emptySet())
    private val _scopes = MutableStateFlow<Set<String>?>(null)
    private val _permissionCheck = MutableStateFlow(PermissionCheck.Idle)
    private val _legacy = MutableStateFlow(false)
    val link: StateFlow<Link> = _link.asStateFlow()
    val shell: StateFlow<Shell> = _shell.asStateFlow()

    /** What the app uses of the server's configuration. Null until it has said. Its parts stay the same objects while they say the same. */
    val config: StateFlow<ServerConfig?> = _config.asStateFlow()

    /** The picker can display cached accounts offline. Delivery needs this connection’s first snapshot. */
    internal val configReady: StateFlow<Boolean> = _configReady.asStateFlow()

    /** How strained the machine is, or null while it has not told. */
    val pressure: StateFlow<HostPressure?> = _pressure.asStateFlow()
    val descriptor: StateFlow<EnvironmentDescriptor?> = _descriptor.asStateFlow()

    /** The route in use, or null while there is no connection. */
    val route: StateFlow<SavedRoute?> = _route.asStateFlow()

    /** Ids of routes whose machine turned this phone's sign-in down. */
    val refusedRoutes: StateFlow<Set<String>> = _refused.asStateFlow()

    /** What this session may do, as wire names of [dev.mako.vita.protocol.Scope]. Null until known. */
    val scopes: StateFlow<Set<String>?> = _scopes.asStateFlow()

    enum class PermissionCheck { Idle, Checking, Failed }
    val permissionCheck: StateFlow<PermissionCheck> = _permissionCheck.asStateFlow()

    /** Wake only the failed session read. The socket and any healthy streams stay in place. */
    fun retryPermissions() {
        _permissionCheck.compareAndSet(PermissionCheck.Failed, PermissionCheck.Checking)
    }

    /** The session was paired before permissions were split up, so it lacks the newer ones. Pairing again fixes it. */
    val hasLegacyPermissions: StateFlow<Boolean> = _legacy.asStateFlow()

    /** Whether an agent here may write for the user. */
    internal val hasWriter: Boolean get() = _config.value?.hasWriter == true

    private val clock = ServerClock()

    /** What this machine's clock shows now. Compare its timestamps with this, not with the phone's time. */
    fun serverNow(): Long = clock.at(System.currentTimeMillis())

    @Volatile private var live: Live? = null
    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private val reducer = ShellReducer()
    private val renewing = Mutex()
    private var job: Job? = null

    /** Sockets that were left for a better route and still finish what was under way. */
    private val retiring = CopyOnWriteArrayList<Live>()

    /** Routes that failed after they had answered, by the time until which the others go first. */
    private val cooling = ConcurrentHashMap<String, Long>()

    private fun coolDown(route: SavedRoute) {
        cooling[route.id] = System.nanoTime() + BetterRouteCooldownMs * 1_000_000
    }

    private fun coolingNow(): Set<String> {
        cooling.entries.removeIf { it.value - System.nanoTime() <= 0 }
        return cooling.keys.toSet()
    }

    /** Where requests go right now. */
    val baseUrl: String get() = live?.api?.baseUrl?.toString() ?: saved.baseUrl

    private val _chatAccess = MutableStateFlow<ChatAccess?>(ChatAccess())
    val chatAccess: StateFlow<ChatAccess?> = _chatAccess.asStateFlow()

    private val _terminalAccess = MutableStateFlow(TerminalAccess())
    val terminalAccess: StateFlow<TerminalAccess> = _terminalAccess.asStateFlow()

    /** A provider child may return to idle without a run ID. Keep only the last few observed
     * endings, never prompts or replies. This needs no background subscriptions. */
    private val _childOutcomes = MutableStateFlow<Map<String, ExecutionNode>>(emptyMap())
    val childOutcomes = _childOutcomes.asStateFlow()

    internal fun rememberChild(read: ThreadRead, state: ThreadState) {
        val id = read.threadId
        val root = if (state.runs.isEmpty()) state.runlessRoot() else null
        val ended = root?.takeIf { it.completedAt != null && isTerminalSubagentStatus(subagentStatus(it.status)) }
        if (ended == _childOutcomes.value[id]) return
        _childOutcomes.update { all ->
            if (read.connection !== this || !read.current() || !state.live || state.eventLogId != eventLogId) return@update all
            if (ended == null) return@update all - id
            LinkedHashMap(all).apply {
                remove(id)
                if (size >= 32) remove(keys.first())
                put(id, ended)
            }
        }
    }

    internal val memory = MediaLifetime(initial.mediaKey)
    @Volatile internal var assetLogin = Any()
        private set
    // Opaque identity of the last ready session. A fast reconnect or route upgrade can
    // replace the signing socket without ever exposing an offline state to the UI.
    private val _mediaSession = MutableStateFlow(assetLogin)
    val mediaSession: StateFlow<Any> = _mediaSession.asStateFlow()
    private val deleted = ConcurrentHashMap.newKeySet<String>()
    private val restored = ConcurrentHashMap<String, MediaLifetime>()
    private val changes = MutableStateFlow(0L)

    // Only a restored id needs a separate identity. Reads started before deletion stay invalid.
    internal fun lifetime(threadId: String): MediaLifetime? = if (mayKeep(threadId)) restored[threadId] ?: memory else null

    private fun restore(threadId: String): Boolean {
        if (threadId !in deleted) return false
        restored[threadId] = MediaLifetime()
        return deleted.remove(threadId)
    }

    /** Wake open readers even when deletion and restoration arrive in the same frame. */
    internal fun removed(read: ThreadRead): Flow<Boolean> = changes.map { !read.current() }.distinctUntilChanged()

    fun isDeleted(threadId: String): Flow<Boolean> = removed(ThreadRead(this, threadId))

    @Volatile internal var forgotten = false
        private set

    /** Receivers can outlive a removed computer or chat. Check again at the point of saving. */
    fun mayKeep(threadId: String): Boolean = !forgotten && threadId !in deleted

    internal suspend fun forget() {
        forgotten = true
        _childOutcomes.value = emptyMap()
        _chatAccess.value = null
        Assets.forget(assetLogin, null)
        Spare.forget(this)
        terminalAccess.value.forget()
        changes.update { it + 1 }
        val current = job
        stop()
        current?.join()
    }

    fun start() {
        if (forgotten || job?.isActive == true || !saved.enabled) return
        _link.value = Link.Connecting
        job = scope.launch(Dispatchers.Default) {
            if (reducer.shell.sequence < 0) {
                // A list that can't be used costs only itself. The computer says it all again.
                if (cache.load(id, reducer)) showShell()
            }
            supervise()
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        drop(live)
        retiring.forEach { it.socket.close() }
        reducer.markStale()
        showShell()
    }

    /** Skips the wait before the next attempt: the app came forward or the network changed. */
    fun wake() {
        wakes.trySend(Unit)
    }

    private val _alertness = MutableStateFlow(Alertness.Awake)
    internal val alertnessFlow: StateFlow<Alertness> = _alertness.asStateFlow()

    /** Saves the radio while nobody looks. [Alertness.Asleep] ends the connection, and anything else brings it back. */
    var alertness: Alertness
        get() = _alertness.value
        set(value) {
            val before = _alertness.getAndUpdate { value }
            if (before == value) return
            live?.socket?.quiet = quiet
            retiring.forEach { it.socket.quiet = quiet }
            if (before == Alertness.Awake || value == Alertness.Asleep) cache.saveNow(id)
            // What was held back is there before the first look, and what comes from now on waits no longer than usual.
            if (value == Alertness.Awake) {
                later?.cancel()
                showShell()
            }
        }

    private val quiet: Boolean get() = alertness != Alertness.Awake

    /** Says whether Android keeps the app off the local network now. Set where Android can be asked. */
    internal var localBlocked: () -> Boolean = { false }

    /** Measures the gaps between connections and waits between attempts. Set before [start]. */
    internal var lineTime: LineTime = LineTime.Real

    /** Android lets a forbidden connection run into silence. Without this it would look like the computer's fault. */
    private fun explained(problem: LinkProblem, route: SavedRoute?): LinkProblem {
        val silent = problem.trouble == LinkTrouble.Network || problem.trouble == LinkTrouble.Timeout
        if (!silent || route?.kind != RouteKind.Lan || !localBlocked()) return problem
        return LinkProblem({ localNetworkBlocked(saved.label) }, LinkPart.Phone, LinkTrouble.LocalNetwork, overConnect = problem.overConnect)
    }

    internal fun save(transform: (SavedEnvironment) -> SavedEnvironment) {
        _record.update { before ->
            val after = transform(before)
            if (after == before) return
            after
        }
        onSaved()
    }

    internal suspend fun setEnabled(enabled: Boolean) {
        if (saved.enabled == enabled) return
        save { it.copy(enabled = enabled) }
        if (enabled) start() else {
            val running = job
            stop()
            running?.join()
            _link.value = Link.Off
        }
    }

    /** Takes new routes. The connection moves only when the route it uses is gone or was paired again. */
    internal fun setRoutes(routes: List<SavedRoute>) {
        val before = saved.routes
        save { it.copy(routes = routes) }
        _refused.update { refused -> refused.filterTo(HashSet()) { id -> routes.any { it.id == id && before.contains(it) } } }
        val used = live?.route
        // Pairing the same address again replaces the session even when the computer id is unchanged.
        // Moving an address, refreshing a token or changing route order keeps the session.
        val reconnect = used != null && mustReconnect(used, before, routes)
        val replaced = before.any { old -> old.credential != null && routes.none { it.credential == old.credential } }
        if (replaced && (used == null || reconnect)) {
            _terminalAccess.getAndUpdate { TerminalAccess() }.forget()
            _chatAccess.value = ChatAccess()
            _scopes.value = null
        }
        if (reconnect) live?.socket?.close()
        retiring.filter { mustReconnect(it.route, before, routes) }.forEach { it.socket.close() }
        cooling.clear()
        wake()
    }

    /** One after another, so that an older list never takes the place of a newer one. */
    private fun showShell() = synchronized(reducer) {
        val log = _shell.value.eventLogId
        if (log != null && reducer.shell.eventLogId != log) _childOutcomes.value = emptyMap()
        _shell.value = reducer.shell
    }

    @Volatile private var later: Job? = null

    /**
     * An agent that writes changes its row many times a second, in ways no list shows. Such changes are told once a
     * second, together, or seldom while nobody looks, and everything else at once.
     */
    private fun showShellLater() {
        if (later?.isActive == true) return
        later = scope.launch(Dispatchers.Default) {
            delay(if (quiet) QuietMurmurMs else MurmurMs)
            showShell()
        }
    }

    private fun drop(live: Live?) {
        live?.socket?.close()
        if (this.live === live) {
            this.live = null
            _configReady.value = false
            _socket.value = null
            _route.value = null
        }
    }

    /** From here on nothing new goes over [live], which stays open for what is under way. */
    private fun leave(live: Live) {
        this.live = null
        _configReady.value = false
        _socket.value = null
        _route.value = null
        reducer.markStale()
        showShell()
        retire(live)
    }

    /** Stop accepting new work before letting a socket close as soon as its last call finishes. */
    private fun retire(previous: Live) {
        retiring += previous
        previous.socket.quiet = quiet
        previous.socket.closed.invokeOnCompletion { retiring -= previous }
        previous.socket.retire()
    }

    private suspend fun supervise() {
        var failures = 0
        var approvals = 0
        var lostAt = lineTime.nanos()
        var rechecking = false
        var next: Live? = null
        var last = saved.lastRoute
        try {
            while (true) {
                if (next == null && alertness == Alertness.Asleep) {
                    failures = 0
                    _link.value = Link.Connecting
                    _alertness.first { it != Alertness.Asleep }
                }
                var connectedAt = 0L
                val upgraded = next != null
                var used: Live? = null
                val failure: Throwable? = try {
                    if (failures == 0 && next == null && !rechecking) _link.value = Link.Connecting
                    // Only the first attempt after a session leads with its route. Later ones keep the saved order.
                    val opened = next ?: last.let { first -> last = null; startingOver { open(first, failures) } }
                    next = null
                    used = opened
                    next = hold(opened) {
                        connectedAt = lineTime.nanos()
                        rechecking = false
                        last = opened.route.id
                        if (saved.lastRoute != opened.route.id) save { it.copy(lastRoute = opened.route.id) }
                    }
                    // Sleep disconnects here. On an upgrade, hold installs the replacement before retiring this socket.
                    if (next == null) leave(opened)
                    continue
                } catch (error: TimeoutCancellationException) {
                    error
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    error
                }
                drop(used)
                reducer.markStale()
                showShell()
                val problem = explained(problemOf(failure, used?.route, saved.label), used?.route)
                if (connectedAt != 0L) lostAt = lineTime.nanos()
                if (problem.lasting) {
                    if (!rechecking || (_link.value as? Link.Blocked)?.problem?.trouble != problem.trouble) _link.value = Link.Blocked(problem)
                    // What is put right at the computer is noticed while somebody looks. Nothing flickers meanwhile.
                    rechecking = lineTime.pause(if (problem.trouble in MendedElsewhere && !quiet) BlockedRecheckMs else Long.MAX_VALUE, wakes)
                    failures = 0
                    continue
                }
                val stable = connectedAt != 0L && lineTime.nanos() - connectedAt > StableNanos
                // One that opens and drops right away would otherwise be the first choice again and again.
                used?.route?.let { if (!stable && connectedAt != 0L && saved.routes.usable().size > 1 && (upgraded || failures >= 1)) coolDown(it) }
                // Repeated short sessions still cost a handshake and a full resubscription.
                failures = if (stable) 0 else failures + 1
                val waiting = problem.trouble == LinkTrouble.Approval && ++approvals <= ApprovalFastRetries
                val wait = when {
                    waiting -> ApprovalRetryMs
                    stable -> SessionLossDelayMs
                    // With no network there is nothing to try. The next one wakes this at once, and so does the app when it
                    // comes forward. Only while it is in front a computer on the phone's own hotspot is worth another look.
                    !online() -> if (quiet) Long.MAX_VALUE else OfflineDelayMs
                    !quiet && failures == 1 && problem.trouble in Fleeting -> SessionLossDelayMs
                    else -> retryDelay(failures, if (quiet) QuietRetryMs else RetryMs)
                }
                // A short gap, such as a restart of the server, is over before anyone needs to hear of it.
                val passing = problem.trouble in Fleeting && online() && lineTime.nanos() - lostAt < PassingNanos
                rechecking = false
                if (failures > 0 && !(passing && _link.value !is Link.Retrying)) _link.value = Link.Retrying(failures, problem) else if (passing) _link.value = Link.Connecting
                lineTime.pause(wait, wakes)
            }
        } finally {
            next?.socket?.close()
        }
    }

    /** Goes on while the phone sleeps. */
    internal var sinceBoot: () -> Long = SystemClock::elapsedRealtime
    private val rouses = Channel<Unit>(Channel.CONFLATED)

    /** The phone wakes up, has another network, or somebody opens the app: like [wake], and an attempt under way begins anew. */
    fun rouse() {
        rouses.trySend(Unit)
        wake()
    }

    /**
     * An attempt that was under way when the phone fell asleep or lost its network can hang on for half a minute after both are
     * back, longer than a push keeps the phone awake. One that has only just begun goes on.
     */
    private suspend fun startingOver(attempt: suspend () -> Live): Live {
        while (true) {
            rouses.tryReceive()
            val begun = sinceBoot()
            coroutineScope {
                val trying = async { attempt() }
                val roused = async { do rouses.receive() while (sinceBoot() - begun < YoungMs) }
                try {
                    select { trying.onAwait { it }; roused.onAwait { null } } ?: run {
                        trying.cancel()
                        // One that has come through in the same moment is as good as a new one.
                        runCatching { trying.await() }.getOrNull()
                    }
                } finally {
                    roused.cancel()
                }
            }?.let { return it }
            // The other computers let go of their lines in the same moment, and none of those is to be used again.
            delay(LetGoMs)
            http.connectionPool.evictAll()
        }
    }

    /** Connects over whichever route is there first in the order that [last] and the saved list give. */
    private suspend fun open(last: String?, turn: Int): Live {
        val routes = saved.routes.usable()
        if (routes.isEmpty()) {
            throw LinkException(LinkProblem({ machineNoRoute(saved.label) }, LinkPart.Phone, LinkTrouble.SignIn, lasting = true))
        }
        if (routes.size == 1) return attempt(routes.single(), null)
        val failures = ArrayList<Pair<SavedRoute, LinkProblem>>()
        val cooling = coolingNow()
        val answered = ConcurrentHashMap.newKeySet<String>()
        val race = RouteRace<EnvironmentDescriptor, Live>(
            check = { route -> check(route)?.also { answered += route.id } },
            connect = { route, descriptor ->
                try {
                    Tried.Connected(attempt(route, descriptor))
                } catch (error: LinkException) {
                    // The same machine is just as outdated on every other route.
                    if (error.problem.trouble == LinkTrouble.MachineOutdated || error.problem.trouble == LinkTrouble.AppOutdated) throw error
                    failures += route to error.problem
                    Tried.Failed(soon = !error.problem.lasting)
                }
            },
        )
        race.run(routes.leadingWith(last, cooling), cooling, turn)?.let { return it }
        val (heard, unheard) = failures.partition { (route, _) -> route.isRelay || route.id in answered }.let { (one, two) -> one.map { it.second } to two.map { it.second } }
        throw LinkException(
            heard.firstOrNull { !it.lasting } ?: heard.firstOrNull { it.part == LinkPart.Machine || it.part == LinkPart.Phone }
                // A relay refusal says nothing about a direct address that may answer again.
                ?: unheard.firstOrNull() ?: heard.first(),
        )
    }

    /** The descriptor is public, so nothing secret is sent to whatever answers at a saved address. */
    private suspend fun check(route: SavedRoute): EnvironmentDescriptor? = withTimeoutOrNull(RouteCheckMs) {
        try {
            EnvironmentApi(http, route.url ?: return@withTimeoutOrNull null, key).descriptor().takeIf { it.environmentId == id }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /**
     * How long a word takes over [route] and back now, in milliseconds. The route in use is asked over its own
     * socket. Any other direct one is asked twice, because the first answer also pays for opening the way. Null
     * when nothing comes back, and for the relay while it is not in use, since its address comes with a session.
     */
    suspend fun delayOver(route: SavedRoute): Int? {
        // A settings page can outlive a change of address, disabling or removal.
        fun current(): Boolean {
            val computer = saved
            return !forgotten && computer.enabled && computer.routes.any { it.id == route.id && it.address == route.address }
        }
        if (!current()) return null
        live?.takeIf { it.route.id == route.id && it.route.address == route.address }?.let { return it.socket.roundTrip(RouteCheckMs) }
        if (route.url == null || check(route) == null || !current()) return null
        val asked = System.nanoTime()
        return if (check(route) == null) null else ((System.nanoTime() - asked) / 1_000_000).toInt().coerceAtLeast(1)
    }

    private suspend fun attempt(route: SavedRoute, checked: EnvironmentDescriptor?): Live = try {
        dial(route, checked, null).also { _refused.update { refused -> refused - route.id } }
    } catch (error: TimeoutCancellationException) {
        val slow = LinkProblem({ machineSlow(saved.label) }, if (route.isRelay) LinkPart.Tunnel else LinkPart.Machine, LinkTrouble.Timeout, overConnect = route.signsInThroughConnect)
        throw LinkException(explained(slow, route), error)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        val problem = explained(problemOf(error, route, saved.label), route)
        if (problem.trouble == LinkTrouble.Refused) _refused.update { it + route.id }
        throw LinkException(problem, error)
    }

    private suspend fun dial(route: SavedRoute, checked: EnvironmentDescriptor?, rejected: String?): Live {
        suspend fun ask(api: EnvironmentApi) = withTimeout(if (route.kind == RouteKind.Lan) RouteCheckMs else DescriptorTimeoutMs) { api.descriptor() }
        // At a direct address nothing is signed, renewed or redeemed before it is known who answers there.
        val known = checked ?: route.url?.let { ask(EnvironmentApi(http, it, key)) }?.also(::sameMachine)
        val access = access(route, rejected)
        val api = access.api
        val descriptor = known ?: ask(api)
        sameMachine(descriptor)
        if (descriptor.orchestrationProtocolVersion != OrchestrationProtocolVersion) {
            _descriptor.value = descriptor
            val outdated = descriptor.orchestrationProtocolVersion < OrchestrationProtocolVersion
            throw LinkException(
                LinkProblem(
                    { if (outdated) machineOutdated(descriptor.label) else machineNewer(descriptor.label) },
                    LinkPart.Machine, if (outdated) LinkTrouble.MachineOutdated else LinkTrouble.AppOutdated, lasting = true,
                ),
            )
        }
        val socket = try {
            withTimeout(HandshakeTimeoutMs) {
                api.openSocket(socketHttp, access.credential, scope, descriptor.ackWindow)
                    .also { opened -> try { opened.awaitOpen() } catch (error: Throwable) { opened.close(); throw error } }
            }
        } catch (error: HttpStatusException) {
            // A relay sign-in the machine turns down early, such as after it restarted, is replaced once.
            if (error.status != 401 || rejected != null || !route.signsInThroughConnect) throw error
            return dial(route, descriptor, access.credential.token)
        }
        return Live(route, api, socket, descriptor)
    }

    /** A saved LAN address can belong to another machine on another network. */
    private fun sameMachine(descriptor: EnvironmentDescriptor) {
        if (descriptor.environmentId != id) throw LinkException(LinkProblem({ machineOther() }, LinkPart.Machine, LinkTrouble.WrongMachine, lasting = true))
    }

    private class Access(val api: EnvironmentApi, val credential: Credential)

    /** The address and a live credential for a route, renewed first when it is about to end. */
    private suspend fun access(route: SavedRoute, rejected: String? = null): Access {
        if (route.signsInThroughConnect) {
            val session = connect.session(id, rejected, direct = route.url.takeIf { !route.isRelay })
            val address = if (route.isRelay) session.baseUrl.toHttpUrl() else requireNotNull(route.url)
            return Access(EnvironmentApi(http, address, key), Credential.Dpop(session.token, session.expiresAtMs))
        }
        val api = EnvironmentApi(http, requireNotNull(route.url), key)
        return renewing.withLock {
            val owner = saved.routes.firstOrNull { it.id == (route.borrows ?: route.id) }
            val credential = owner?.credential
                ?: throw LinkException(LinkProblem({ routeNoSignIn() }, LinkPart.Phone, LinkTrouble.SignIn, lasting = true))
            val due = credential is Credential.Dpop && credential.expiresAtMs - System.currentTimeMillis() < RenewSkewMs
            if (credential !is Credential.Dpop || !due) return@withLock Access(api, credential)
            val renewed = api.renew(credential, client)
            save { it.copy(routes = it.routes.map { saved -> if (saved.id == owner.id) saved.copy(credential = renewed) else saved }) }
            Access(api, renewed)
        }
    }

    /**
     * Runs one connection until it is lost, which throws, or until a better route has been opened, which it returns.
     * Null when the phone may sleep.
     */
    private suspend fun hold(live: Live, onOnline: () -> Unit): Live? = coroutineScope {
        val previous = this@EnvironmentConnection.live
        this@EnvironmentConnection.live = live
        live.socket.quiet = quiet
        _descriptor.value = live.descriptor
        val previousLogin = assetLogin
        assetLogin = Any()
        Assets.forget(previousLogin, null)
        _configReady.value = false
        _socket.value = live.socket
        if (previous != null) retire(previous)
        if (live.descriptor.label != saved.label) save { it.copy(label = live.descriptor.label) }
        val work = listOf(
            launch { followShell(live.socket, live.descriptor) },
            launch { followConfig(live) },
            launch { keepCredentialFresh(live) },
            launch { readScopes(live) },
        )
        val lost = async { throw live.socket.closed.await() }
        _shell.first { it.live }
        onOnline()
        // Link stays Online across upgrades. Route observers (including awaitDirect) can send immediately.
        _route.value = live.route
        _link.value = Link.Online
        _mediaSession.value = assetLogin
        val looking = async { watchRoutes(live) }
        val sleep = async { _alertness.first { it == Alertness.Asleep } }
        val better = select { looking.onAwait { it }; sleep.onAwait { null } }
        // One that was opened in the same moment is of no use to a phone that sleeps.
        if (better == null) looking.apply { cancel(); join() }.let { if (!it.isCancelled) it.await().socket.close() }
        sleep.cancel()
        lost.cancel()
        work.forEach { it.cancel() }
        better
    }

    /**
     * Waits for a reason to look again: the app came forward, the network changed, or a while passed on a
     * second-choice route. The first look comes at once, since the route that worked last may not be the best one
     * any more. A dead address is asked half as often each time.
     */
    private suspend fun watchRoutes(live: Live): Live {
        var pause = FirstRouteCheckMs
        while (true) {
            val before = betterThan(live.route)
            val woken = if (before.isEmpty()) wakes.receive().let { true } else withTimeoutOrNull(pause) { wakes.receive() } != null
            if (woken) {
                pause = BetterRouteCheckMs
                if (!live.socket.answers(SignOfLifeMs)) throw SocketClosedException(ConnectWords.current.serverStopped())
            }
            coroutineScope {
                val resting = coolingNow()
                betterThan(live.route).filter { it.id !in _refused.value && it.id !in resting }.map { route -> route to async { if (route.isRelay) null else check(route) } }
                    .firstNotNullOfOrNull { (route, checking) -> checking.await().let { if (it != null || route.isRelay) better(route, it) else null } }
                    .also { coroutineContext.cancelChildren() }
            }?.let { return it }
            if (!woken) pause = (maxOf(pause, BetterRouteCheckMs / 2) * 2).coerceAtMost(BetterRouteMaxPauseMs)
        }
    }

    private fun betterThan(route: SavedRoute) = saved.routes.usable().takeWhile { it.id != route.id }

    /** Opens a better route beside the live one. It has to answer before anything is moved to it. */
    private suspend fun better(route: SavedRoute, descriptor: EnvironmentDescriptor?): Live? {
        val opened = try {
            attempt(route, descriptor)
        } catch (_: LinkException) {
            null
        }
        try {
            if (opened?.socket?.answers(SignOfLifeMs) == true) return opened
        } catch (error: CancellationException) {
            opened?.socket?.close()
            throw error
        }
        opened?.socket?.close()
        coolDown(route)
        return null
    }

    /** Waits a moment for a route with nothing in between, for something large. Answers whether one is in use. */
    suspend fun awaitDirect(withinMs: Long): Boolean {
        fun direct() = uploadLimit()?.let { it.bytes > UsualFileBytes } == true
        if (direct()) return true
        if (saved.routes.usable().none { it.isDirect(false) }) return false
        return withTimeoutOrNull(withinMs) {
            // The phone may be on its way into the home network just now, so one look is not enough.
            val looking = launch { while (true) { cooling.clear(); wake(); delay(DirectLookMs) } }
            combine(_route, _config) { _, _ -> direct() }.first { it }.also { looking.cancel() }
        } == true
    }

    private suspend fun readScopes(live: Live) {
        val owner = terminalAccess.value
        val chats = chatAccess.value
        _permissionCheck.value = PermissionCheck.Checking
        while (true) {
            val session = try {
                live.api.get("/api/auth/session", access(live.route).credential).obj()
            } catch (_: IOException) {
                null
            }
            if (forgotten || this.live !== live || terminalAccess.value !== owner) return
            if (session == null) {
                // A failed check tells us nothing about the grants. Wait for a user retry or
                // cancellation by this connection, without repeatedly waking the radio.
                _permissionCheck.value = PermissionCheck.Failed
                _permissionCheck.first { it == PermissionCheck.Checking }
                continue
            }
            val scopes = grantedScopes(session)
            val sessionId = session["sessionId"].str()
            val next = when {
                scopes != null && !scopes.allow(Scope.OrchestrationRead) -> null
                chats == null || sessionId != null && sessionId != chats.sessionId -> ChatAccess(sessionId)
                else -> chats
            }
            // A re-pair while this request was in flight owns its own access and permissions.
            if (!_chatAccess.compareAndSet(chats, next)) return
            val previous = _scopes.getAndUpdate { scopes }
            fun lost(scope: Scope) = previous.allow(scope) && !scopes.allow(scope)
            if (lost(Scope.TerminalRead) || lost(Scope.TerminalOperate)) {
                if (_terminalAccess.compareAndSet(owner, TerminalAccess())) owner.forget()
            }
            _legacy.value = legacyPermissions(session)
            _permissionCheck.value = PermissionCheck.Idle
            return
        }
    }

    private suspend fun followShell(socket: RpcSocket, descriptor: EnvironmentDescriptor) {
        while (true) {
            var resync = false
            val from = reducer.ask(descriptor.serverVersion)
            val stream = socket.stream("orchestration.subscribeShell", buildJsonObject {
                putPlace(from)
                put("requestCompletionMarker", true)
                put("acceptShellDeltas", true)
                if (descriptor.has("shellThreadFamilies")) put("omitIdleSubagents", true)
                if (descriptor.has("shellOlderSettled")) put("omitOlderSettled", true)
            })
            try {
                stream.collect { item ->
                    val update = item.obj() ?: return@collect
                    // While catching up, stamps can be from before the machine's clock was corrected.
                    if (reducer.shell.live) {
                        val stamp = update["thread"].obj()?.get("updatedAt").str() ?: update["patch"].obj()?.get("updatedAt").str()
                        stamp?.let(::millis)?.let { clock.observe(it, System.currentTimeMillis()) }
                    }
                    val outcome = reducer.apply(update)
                    if (outcome == ShellReducer.Outcome.SnapshotRequired) {
                        resync = true
                        throw ResyncException()
                    }
                    if (outcome == ShellReducer.Outcome.ThreadDeleted) {
                        val threadId = checkNotNull(update["threadId"].str())
                        if (deleted.add(threadId)) changes.update { it + 1 }
                        _childOutcomes.update { it - threadId }
                        Assets.forget(assetLogin, threadId)
                        Spare.forget(this@EnvironmentConnection, threadId)
                        terminalAccess.value.forget(threadId)
                        // Finish before the shell cursor can be saved, even if the socket goes away.
                        withContext(NonCancellable) { cache.onThreadDeleted(id, threadId) }
                    } else if (deleted.isNotEmpty()) {
                        // A computer restored from a backup can bring an old chat back.
                        val restored = when (update["kind"].str()) {
                            "snapshot" -> {
                                val back = deleted.filter { it in reducer.shell.threads }
                                back.forEach(::restore)
                                back.isNotEmpty()
                            }
                            "thread.updated" -> update["thread"].obj()?.get("id").str()?.let {
                                it in reducer.shell.threads && restore(it)
                            } == true
                            else -> false
                        }
                        if (restored) changes.update { it + 1 }
                    }
                    if (reducer.murmur) showShellLater() else showShell()
                    cache.save(id, reducer, rarely = quiet, decided = reducer.decided())
                }
            } catch (_: ResyncException) {
                // The rows stay in sight until the whole list is here.
            }
            if (!resync) throw SocketClosedException(ConnectWords.current.closed())
        }
    }

    private suspend fun followConfig(live: Live) {
        val asked = System.currentTimeMillis()
        var first = true
        live.socket.stream("subscribeServerConfig", buildJsonObject {
            put("omitKeybindings", true)
            put("usageLimitSources", true)
            put("hostPressure", true)
            // Without these every look at an account brings all agents whole, with all they can do.
            put("providerStatusDeltas", true)
            put("checkStampDeltas", true)
            put("discoveryDeltas", true)
        }).collect { event ->
            val said = event.obj() ?: return@collect
            val config = applyConfigEvent(_config.value, said)
            // Later snapshots may repeat the first one's time.
            if (first && said["type"].str() == "snapshot") {
                first = false
                clock.record(said["config"].obj()?.get("serverTime").str()?.let(::millis), asked, System.currentTimeMillis())
            }
            _pressure.update { applyPressureEvent(it, said) }
            if (config !== _config.value) {
                _config.value = config
                // The folder for threads without a project is only named here.
                reducer.scratch(config?.scratchRoot)
                showShell()
                // The saved list names the folder, too, and the computer may have nothing more to say about the list.
                cache.save(id, reducer, rarely = quiet)
            }
            // Even an identical snapshot confirms which accounts this connection can use.
            if (!_configReady.value && said["type"].str() == "snapshot" && said["config"].obj() != null && this.live === live) {
                _configReady.value = true
            }
            // Asked again even when nothing is new, since this connection may use another route than the last one.
            if (said["type"].str() == "snapshot" || said["type"].str() == "discoveryUpdated") learnRoutes(live, config)
        }
    }

    /** A connected machine names its own addresses, so it is found again on the home network or over Tailscale. */
    private fun learnRoutes(live: Live, config: ServerConfig?) {
        val endpoints = config?.endpoints ?: return
        if (saved.routes.none { it.id == live.route.id }) return
        val next = saved.routes.learning(live.route, endpoints) ?: return
        save { it.copy(routes = next) }
        wake()
    }

    /** Renewing moves the open socket to the new expiry, so a long conversation is never cut off. */
    private suspend fun keepCredentialFresh(live: Live) {
        val overConnect = live.route.signsInThroughConnect
        while (true) {
            val credential = try {
                access(live.route).credential as? Credential.Dpop ?: return
            } catch (error: IOException) {
                // The socket is still healthy. Only a clear refusal ends the attempts.
                if (problemOf(error, live.route, saved.label).lasting) return
                delay(if (overConnect) ConnectRetryMs else RenewRetryMs)
                continue
            }
            val margin = if (overConnect) Connect.SessionMarginMs else RenewSkewMs
            delay((credential.expiresAtMs - System.currentTimeMillis() - margin + 250).coerceAtLeast(ConnectRetryMs))
        }
    }

    /** A settings write stays on the confirmed session even if another address has become faster. */
    fun sharingSession(): SharingSession? {
        val fixed = live ?: return null
        fun current() = live === fixed && link.value == Link.Online && _socket.value === fixed.socket
        if (!current()) return null
        return SharingSession(this, fixed.socket, connect, fixed.api.baseUrl, fixed.route, ::current) { path, body, valid ->
            withContext(Dispatchers.IO) {
                check(current() && valid())
                val target = access(fixed.route)
                check(current() && valid() && target.api.baseUrl == fixed.api.baseUrl)
                if (body == null) target.api.get(path, target.credential)
                else target.api.post(path, target.credential, body)
            }
        }
    }

    /** Capture the current protected connection and the rights of this particular login. */
    fun providerSession(): ProviderSession? {
        val fixed = live ?: return null
        if (!fixed.route.protectsAccount()) return null
        return ProviderSession(fixed.socket) {
            live === fixed && _socket.value === fixed.socket && link.value == Link.Online &&
                scopes.value?.contains(Scope.ProvidersManage.wire) == true
        }.takeIf { it.current }
    }

    /** A check is explicit, never replayed, and returns no secret or upstream diagnostic. */
    suspend fun checkSecretSource(store: SecretStore, path: String): Boolean {
        val fixed = live ?: return false
        fun current(): Boolean {
            val granted = scopes.value.orEmpty()
            return !forgotten && live === fixed && _socket.value === fixed.socket && link.value == Link.Online &&
                Scope.SettingsWrite.wire in granted && Scope.ProvidersManage.wire in granted &&
                store in config.value.secretStores(id)
        }
        if (!store.accepts(path) || !current()) return false
        val answer = fixed.socket.call("server.checkSecretSource", buildJsonObject { put("source", store.reference(path)) })
        return current() && answer.obj()?.get("_tag").str() == "Resolved"
    }

    /** The draft may be older than this socket. Check the pairing, rights and account before sending.
     * An answer from a previous pairing must never insert a file into a new chat. */
    suspend fun callSecret(owner: ChatAccess?, use: SecretUse, store: SecretStore?, payload: JsonObject): JsonElement {
        val fixed = _socket.value ?: throw SocketClosedException(ConnectWords.current.machineOffline(saved.label))
        val method = when (use) {
            SecretUse.Request -> "secrets.answerRequest"
            SecretUse.Paste -> "secrets.storePasted"
            SecretUse.Settings -> error("Use checkSecretSource for settings")
        }
        fun current(): Boolean {
            val granted = scopes.value
            if (owner == null || chatAccess.value !== owner || forgotten || granted?.allow(Scope.OrchestrationOperate) == false) return false
            if (store == null) return true
            val old = use == SecretUse.Paste && descriptor.value?.has("pastedSecretReferences") == true
            return granted.allow(Scope.ProvidersManage) && store in config.value.secretStores(id, use, old)
        }
        if (!current() || fixed !== _socket.value) throw IOException()
        val done = asked?.invoke(method, payload)
        val result = fixed.call(method, payload)
        if (!current()) throw IOException()
        done?.invoke()
        return result
    }

    suspend fun call(method: String, payload: JsonElement = JsonObject(emptyMap())): JsonElement {
        val socket = _socket.value ?: throw SocketClosedException(ConnectWords.current.machineOffline(saved.label))
        val done = asked?.invoke(method, payload)
        return HelperThreads.without(method, socket.call(method, payload), shell.value).also { done?.invoke() }
    }

    /** Hears of every request before it goes out. What it returns runs once the computer has said yes. */
    @Volatile internal var asked: ((method: String, payload: JsonElement) -> (() -> Unit)?)? = null

    /** Archived threads of this app's own writing help. Earlier versions left them behind. */
    suspend fun oldHelperThreads(): List<ThreadShell> {
        val archived = archivedThreads()
        val places = HelperThreads.places(archived, shell.value.scratchProjectId)
        return archived.filter { HelperThreads.looksLeftBehind(it, places) }
    }

    /** Every archived thread, helpers too, which [call] leaves out. */
    suspend fun archivedThreads(): List<ThreadShell> {
        val socket = _socket.value ?: throw SocketClosedException(ConnectWords.current.machineOffline(saved.label))
        return socket.call("orchestration.getArchivedShellSnapshot", JsonObject(emptyMap())).obj()?.get("threads").arr().orEmpty().mapNotNull { row ->
            runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), row) }.getOrNull()
        }
    }

    /** Sends an orchestration command. Its id makes a retry by the caller safe. */
    suspend fun dispatch(type: String, commandId: String = UUID.randomUUID().toString(), build: JsonObjectBuilder.() -> Unit): JsonElement =
        call("orchestration.dispatchCommand", buildJsonObject {
            put("type", type)
            put("commandId", commandId)
            build()
        })

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): JsonElement =
        request { api, credential -> api.get(path, credential, query) }

    /** Sends raw bytes to a route that may take a while to answer. */
    suspend fun post(path: String, body: okhttp3.RequestBody, query: Map<String, String> = emptyMap(), timeoutMs: Long = 30_000): JsonElement =
        request { api, credential ->
            val slow = http.newBuilder().readTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            val patient = EnvironmentApi(slow, api.baseUrl, key)
            val target = patient.url(path).newBuilder().apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
            patient.execute(patient.authorized(okhttp3.Request.Builder().url(target).post(body), "POST", target, credential))
        }

    suspend fun post(path: String, body: JsonElement): JsonElement =
        request { api, credential -> api.post(path, credential, body) }

    /**
     * Runs a plain request over the route in use, with a credential that is good for it. Without a connection it goes over
     * the first saved route where this machine answers, since a saved address can be somebody else's in another network.
     */
    suspend fun <T> request(block: suspend (EnvironmentApi, Credential) -> T): T = withContext(Dispatchers.IO) {
        over(live?.route ?: saved.routes.usable().firstOrNull { answers(it) } ?: throw SocketClosedException(ConnectWords.current.machineOffline(saved.label)), block)
    }

    /**
     * As [request], but only where nobody else can read along, with [vpn] saying whether one runs on the phone: over the
     * route in use when it is such a one, otherwise over the first saved one that answers, beside the open connection.
     * Null, and nothing was sent, when there is none: at home that is a machine with nothing saved but its plain address.
     */
    suspend fun <T : Any> requestPrivately(vpn: Boolean, block: suspend (EnvironmentApi, Credential) -> T): T? = withContext(Dispatchers.IO) {
        val ways = saved.routes.usable().filter { it.isRelay || it.url?.isPrivateWay(vpn) == true }
        val route = live?.route?.let { used -> ways.firstOrNull { it.id == used.id } } ?: ways.firstOrNull { answers(it) } ?: return@withContext null
        over(route, block)
    }

    /** Whether this machine can be asked over [route] now. Only what anybody may ask is sent to find out. */
    private suspend fun answers(route: SavedRoute): Boolean = if (!route.isRelay) check(route) != null else withTimeoutOrNull(2 * RouteCheckMs) {
        try {
            access(route).api.descriptor().environmentId == id
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    } == true

    private suspend fun <T> over(route: SavedRoute, block: suspend (EnvironmentApi, Credential) -> T): T {
        val access = access(route)
        return try {
            block(access.api, access.credential)
        } catch (error: HttpStatusException) {
            // A T3 Connect sign-in that the machine no longer knows is replaced once, as when connecting.
            if (error.status != 401 || !route.signsInThroughConnect) throw error
            access(route, rejected = access.credential.token).let { block(it.api, it.credential) }
        }
    }

    /** A live stream from the server. It ends with an exception when the connection does. */
    fun stream(method: String, payload: JsonElement = JsonObject(emptyMap())): Flow<JsonElement> = flow {
        val socket = _socket.value ?: throw SocketClosedException(ConnectWords.current.machineOffline(saved.label))
        emitAll(socket.stream(method, payload))
    }

    /** An offer to rebuild the database on this exact connection. */
    fun databaseSpace(): Flow<DatabaseOffer?> = databaseOffers(_socket)

    /** A stream that starts again by itself after every reconnect, for state a screen keeps showing. */
    fun follow(method: String, payload: JsonElement = JsonObject(emptyMap())): Flow<JsonElement> = channelFlow {
        _socket.collectLatest { socket ->
            if (socket == null) return@collectLatest
            try {
                socket.stream(method, payload).collect { send(it) }
            } catch (_: SocketClosedException) {
                // The supervisor reconnects and the next socket picks this up.
            }
        }
    }

    /** A ticket for the media sockets: streamed browser tabs, tunnels and device video. */
    suspend fun mediaTicket(): String = request { api, credential -> api.ticket(credential, "media") }

    /** The log the computer writes now. Null while there is no connection, and for a server that names none. */
    internal val eventLogId: String? get() = _shell.value.takeIf { it.live }?.eventLogId

    /** A thread's snapshot over the socket names no log, nor does an answer from the log it was asked with. Both are in the one of this connection. */
    internal fun ThreadState.inLog(): ThreadState = if (eventLogId != null) this else this@EnvironmentConnection.eventLogId?.let { copy(eventLogId = it) } ?: this

    /**
     * One conversation, kept current for as long as it is collected, across reconnects. [read] says what of it is kept.
     * It ends, and never throws, when the computer has no such thread. What else goes wrong there is tried again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun thread(threadId: String, read: (ThreadState, JsonObject) -> ThreadState = ThreadState::reduce): Flow<ThreadState> = channelFlow {
        var state = ThreadState()
        _socket.mapLatest { socket ->
            if (socket == null) {
                state = state.copy(live = false)
                send(state)
                return@mapLatest false
            }
            var failures = 0
            val pauses = StreamPauses()
            val gaps = TextGaps()
            var gone: Boolean? = null
            while (gone == null) {
                // The list says first which log the computer writes now.
                if (state.sequence >= 0) _shell.first { it.live }
                val from = state.placeIn(eventLogId)
                gone = try {
                    pauses.began()
                    socket.stream("orchestration.subscribeThread", buildJsonObject {
                        put("threadId", threadId)
                        putPlace(from)
                        put("requestCompletionMarker", true)
                        put("acceptBoundedSnapshot", true)
                        if (gaps.deltas) put("acceptTextDeltas", true)
                    }).collect {
                        state = read(state, it.obj() ?: return@collect).inLog()
                        failures = 0
                        send(state)
                    }
                    // Only this stream has ended, and the socket would never say that there is more.
                    state = state.copy(live = false)
                    send(state)
                    delay(pauses.next())
                    null
                } catch (_: TextGapException) {
                    state = state.copy(resumes = false)
                    delay(gaps.missed())
                    null
                } catch (_: SocketClosedException) {
                    false
                } catch (error: RpcException) {
                    state = state.copy(resumes = false)
                    if (error.saysMissing || failures > 0 && glances.lacks(threadId)) true
                    else null.also { delay(250L shl failures.coerceAtMost(6)); failures++ }
                }
            }
            if (gone) send(state.copy(live = false))
            gone
        }.first { it }
    }.conflate().flowOn(Dispatchers.Default)

    private val glances = Glances(this, scope)

    /** The recent part of a conversation as it is now, for whoever does not show it. Null when it can't be had. */
    suspend fun look(threadId: String): ThreadState? = glances.look(threadId)

    /** Like [look], with the row of the list whose news it holds for certain. */
    internal suspend fun glance(threadId: String): Glance? = glances.glance(threadId)

    /** Whether this computer has no thread with this id, not even one that is put away. */
    suspend fun lacks(threadId: String): Boolean = shell.value.threads[threadId] == null && glances.lacks(threadId)

    /** The runs and the lists of a working thread and what its agent says, looked at again a few seconds after something happened there. */
    fun work(threadId: String): Flow<Glimpse> = glances.work(threadId)

    suspend fun awaitOnline(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { _socket.filterNotNull().first() } != null

    private fun millis(iso: String): Long? = runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrNull()

    private class ResyncException : Exception()

    private companion object {
        const val DescriptorTimeoutMs = 10_000L
        const val HandshakeTimeoutMs = 20_000L
        const val SessionLossDelayMs = 250L
        const val YoungMs = 1_500L
        const val LetGoMs = 40L
        const val RenewSkewMs = 5 * 60_000L
        const val RenewRetryMs = 60_000L
        const val ConnectRetryMs = 5_000L
        const val RouteCheckMs = 2_500L
        const val SignOfLifeMs = 4_000L
        const val FirstRouteCheckMs = 1_500L
        const val DirectLookMs = 2_000L
        const val BetterRouteCheckMs = 60_000L
        const val BetterRouteCooldownMs = 300_000L
        const val BetterRouteMaxPauseMs = 1_800_000L
        const val ApprovalRetryMs = 4_000L
        const val ApprovalFastRetries = 150
        const val OfflineDelayMs = 60_000L
        /** Somebody is looking at a computer that may be starting again. */
        const val RetryMs = 15_000L
        const val QuietRetryMs = 300_000L
        const val BlockedRecheckMs = 60_000L
        const val MurmurMs = 1_000L
        const val QuietMurmurMs = 20_000L
        const val PassingNanos = 4_000_000_000L
        const val StableNanos = 30_000_000_000L

        val Fleeting = setOf(LinkTrouble.Network, LinkTrouble.Timeout, LinkTrouble.Other)

        /** What somebody can put right without touching this phone. */
        val MendedElsewhere = setOf(LinkTrouble.MachineOutdated, LinkTrouble.AppOutdated, LinkTrouble.WrongMachine, LinkTrouble.Clock)

        fun retryDelay(failures: Int, most: Long): Long {
            val ceiling = minOf(most, 1_000L shl (failures - 1).coerceIn(0, 9))
            return ceiling / 2 + Random.nextLong(ceiling / 2 + 1)
        }
    }
}

/** The time by which [EnvironmentConnection] decides when to try again and when a gap is worth a word. */
internal interface LineTime {
    fun nanos(): Long

    /** Waits for [ms], or until [wakes] has something. True when the time ran out. */
    suspend fun pause(ms: Long, wakes: ReceiveChannel<Unit>): Boolean

    object Real : LineTime {
        override fun nanos() = System.nanoTime()
        override suspend fun pause(ms: Long, wakes: ReceiveChannel<Unit>) = withTimeoutOrNull(ms) { wakes.receive() } == null
    }
}

private val operateChildren = listOf(
    Scope.SettingsWrite, Scope.ProvidersManage, Scope.EnvironmentMaintain, Scope.PreviewOperate, Scope.SourceControlWrite, Scope.FilesystemWrite,
)

/** Servers from before fine-grained permissions grant only the broad ones, which stand for what they covered. */
internal fun grantedScopes(session: JsonObject?): Set<String>? {
    if (session == null) return null
    if (session["authenticated"].bool() == false) return emptySet()
    session["permissions"].arr()?.let { list -> return list.mapNotNullTo(HashSet()) { it.str() } }
    val scopes = session["scopes"].arr().orEmpty().mapNotNullTo(HashSet()) { it.str() }
    if (session["auth"].obj()?.get("serverUpdateScope").str() != null) return scopes
    if (Scope.OrchestrationRead.wire in scopes) scopes += listOf(Scope.FilesystemRead.wire, Scope.DiagnosticsRead.wire)
    if (Scope.OrchestrationOperate.wire in scopes) scopes += operateChildren.map { it.wire }
    if (Scope.TerminalOperate.wire in scopes) scopes += Scope.TerminalRead.wire
    return scopes
}

/** The permissions there were before they were split up, `review:write` among them. */
private val oldScopes = listOf(
    Scope.OrchestrationRead, Scope.OrchestrationOperate, Scope.TerminalOperate, Scope.AccessRead, Scope.AccessWrite, Scope.RelayRead, Scope.RelayWrite,
).mapTo(HashSet()) { it.wire } + "review:write"

/**
 * Whether a session on a current server holds only old permissions, one of which has since been split.
 * A server that doesn't list permissions is old itself, and pairing again would change nothing.
 */
internal fun legacyPermissions(session: JsonObject?): Boolean {
    if (session?.get("authenticated").bool() != true) return false
    val held = session?.get("permissions").arr()?.mapNotNull { it.str() } ?: return false
    return held.all { it in oldScopes } && listOf(Scope.OrchestrationRead, Scope.OrchestrationOperate, Scope.TerminalOperate).any { it.wire in held }
}

/**
 * Whether a connection over [used] has to begin anew: its route is gone, or was paired again. The open
 * session is the old one then, with the old one's permissions. Renewing changes a credential too, but
 * extends the same session and never comes through here.
 */
internal fun mustReconnect(used: SavedRoute, before: List<SavedRoute>, after: List<SavedRoute>): Boolean {
    if (after.none { it.id == used.id && it.address == used.address }) return true
    val owner = used.borrows ?: used.id
    return before.find { it.id == owner }?.credential != after.find { it.id == owner }?.credential
}
