package dev.mako.vita.code.data

import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.DeviceState
import dev.mako.vita.protocol.LocalServer
import dev.mako.vita.protocol.PreviewTabs
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.TerminalSummary
import dev.mako.vita.protocol.allowsPreviewTunnel
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.decodeDeviceState
import dev.mako.vita.protocol.localServers
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reduceTerminals
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient

fun Set<String>?.allow(scope: Scope): Boolean = this != null && scope.wire in this

/** Whether this session may do [scope] right now. Read it before every command, not once. */
fun EnvironmentConnection.may(scope: Scope): Boolean = scopes.value.allow(scope)

/**
 * A stream that starts again after every reconnect with a payload made for that moment, so it can
 * carry on from where it was. Nothing is acknowledged before the collector is done with it.
 */
fun EnvironmentConnection.resume(method: String, payload: () -> JsonElement): Flow<JsonElement> = flow {
    while (true) {
        link.first { it == Link.Online }
        try {
            emitAll(stream(method, payload()))
            return@flow
        } catch (_: SocketClosedException) {
            // The link can say online for a moment after its socket died.
            delay(50)
        }
    }
}

/** The terminals of a machine, or why they can't be listed. Null until the first answer. */
data class TerminalList(val all: List<TerminalSummary>? = null, val error: String? = null) {
    fun of(threadId: String): List<TerminalSummary>? = all?.filter { it.threadId == threadId }
}

fun EnvironmentConnection.terminals(): Flow<TerminalList> = flow {
    var all: List<TerminalSummary>? = null
    follow("subscribeTerminalMetadata").collect { event ->
        all = all.reduceTerminals(event.obj() ?: return@collect)
        emit(TerminalList(all))
    }
}.catch { error ->
    if (error is RpcException) emit(TerminalList(error = error.message ?: Language.resources.getString(R.string.core_text_the_computer_didnt_say_why))) else throw error
}.conflate().flowOn(Dispatchers.Default)

/** Browser tabs the machine itself runs for a thread. */
fun EnvironmentConnection.previewTabs(threadId: String): Flow<PreviewTabs.State> = channelFlow {
    val tabs = PreviewTabs(threadId)
    val refresh = Channel<Unit>(Channel.CONFLATED)
    val updates = Mutex()
    launch {
        follow("subscribePreviewEvents").catch { if (it !is RpcException) throw it }.collect { event ->
            val change = event.obj()?.takeIf { it["threadId"].str() == threadId } ?: return@collect
            updates.withLock {
                // Until list() replays the early events, publishing a partial set can discard
                // the viewer that owns an Android file picker result.
                if (tabs.event(change)) refresh.trySend(Unit)
                else tabs.state.takeIf { it.loaded }?.let { send(it) }
            }
        }
    }
    link.map { it == Link.Online }.distinctUntilChanged().collectLatest { online ->
        if (!online) return@collectLatest
        while (true) {
            try {
                val list = call("preview.list", buildJsonObject { put("threadId", threadId) }).obj()
                if (list != null) updates.withLock {
                    tabs.list(list)
                    send(tabs.state)
                }
                refresh.receive()
            } catch (_: IOException) {
                return@collectLatest
            } catch (_: RpcException) {
                return@collectLatest
            }
        }
    }
}.distinctUntilChanged().conflate().flowOn(Dispatchers.Default)

/** Simulators, emulators and phones the machine can show, and which thread has which open. */
fun EnvironmentConnection.deviceState(): Flow<DeviceState> =
    follow("subscribeDeviceState").map { decodeDeviceState(it.obj() ?: JsonObject(emptyMap())) }
        .catch { if (it !is RpcException) throw it }.conflate().flowOn(Dispatchers.Default)

/**
 * The web servers that listen on the machine's own localhost. It also looks at the ports of [pages], which it might not
 * find by itself. The machine searches for as long as somebody listens, so only a page in front should. An older one that cannot tell says nothing.
 */
fun EnvironmentConnection.serversOnLocalhost(pages: List<String> = emptyList()): Flow<List<LocalServer>> =
    follow("subscribeDiscoveredLocalServers", buildJsonObject { if (pages.isNotEmpty()) putJsonArray("configuredUrls") { pages.forEach { add(JsonPrimitive(it)) } } })
        .map { localServers(it) }.catch { if (it !is RpcException) throw it }.distinctUntilChanged().conflate().flowOn(Dispatchers.Default)

fun EnvironmentConnection.runsBrowser(): Boolean = descriptor.value?.has("serverBrowser") == true

fun ServerConfig?.devicesEnabled(): Boolean = settings()["enableDeviceSupport"].bool() == true

fun EnvironmentConnection.sharesLocalhost(): Boolean = allowsPreviewTunnel(config.value)

/** Connections for video, streamed tabs and tunnels, which stay open and stay silent for long. */
class MediaHttp(http: OkHttpClient) {
    /** For sockets, which this app watches itself. */
    val sockets: OkHttpClient = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()

    /** For endless downloads. One that brings nothing for this long has stopped. */
    val streams: OkHttpClient = http.newBuilder().readTimeout(StallSeconds, TimeUnit.SECONDS).build()

    companion object {
        const val StallSeconds = 15L

        @Volatile private var shared: Pair<OkHttpClient, MediaHttp>? = null

        /** One pair of clients per base client, since each holds its own settings but shares its pool. */
        fun of(http: OkHttpClient): MediaHttp = shared?.takeIf { it.first === http }?.second
            ?: MediaHttp(http).also { shared = http to it }
    }
}

val Graph.media: MediaHttp get() = MediaHttp.of(environments.http)

/** Belongs to one pairing. A new pairing can have the very same computer, thread and terminal ids. */
class TerminalAccess internal constructor() {
    private data class Target(val threadId: String, val terminalId: String)
    private val waiting = LinkedHashMap<Target, TerminalLaunch>()

    /** A script requested on the thread page, handed to the terminal once. */
    @Synchronized
    fun put(threadId: String, terminalId: String, launch: TerminalLaunch) {
        waiting[Target(threadId, terminalId)] = launch
        // Navigation can be interrupted before the page opens.
        if (waiting.size > 8) waiting.remove(waiting.keys.first())
    }

    @Synchronized
    fun take(threadId: String, terminalId: String): TerminalLaunch? = waiting.remove(Target(threadId, terminalId))

    internal fun forget(threadId: String? = null) {
        synchronized(this) {
            if (threadId == null) waiting.clear() else waiting.keys.removeAll { it.threadId == threadId }
        }
        listeners.forEach { it(this, threadId) }
    }

    companion object {
        private val listeners = CopyOnWriteArrayList<(TerminalAccess, String?) -> Unit>()

        /** For process-wide caches. Can run on a connection worker. */
        fun onForget(discard: (TerminalAccess, String?) -> Unit) {
            listeners += discard
        }
    }
}
