package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface UpdateState {
    data object Downloading : UpdateState
    data object Installing : UpdateState
    data object Restarting : UpdateState
    data class Done(val version: String) : UpdateState

    /** [message] is the computer's own words, or null when it did not come back. [target] is the version it was to get. */
    data class Failed(val message: String?, val target: String) : UpdateState {
        /** Whether a computer that now runs [version] got there after all, late or by hand. */
        fun isOver(version: String): Boolean = version.isNotEmpty() && compareVersions(version, target) >= 0
    }

    val running: Boolean get() = this !is Done && this !is Failed
}

/** Whether T3 Code there can replace itself, going by what it says about itself. */
fun JsonObject.updatesItself(): Boolean = when (this["serverSelfUpdate"].str()) {
    null -> false
    "desktop-managed" -> this["desktopAppUpdate"].bool() == true
    else -> true
}

/** Updates of T3 Code on other computers. They go on after their screen is closed. */
class MachineUpdates private constructor(private val graph: Graph) {
    private val _states = MutableStateFlow<Map<String, UpdateState>>(emptyMap())
    val states: StateFlow<Map<String, UpdateState>> = _states.asStateFlow()

    /** How long the line for an update may take to open. */
    internal var openMs = 15_000L

    private class Accepted(val version: String, val updateId: String?)

    /** False when an update already runs there. Then nothing new begins. */
    fun start(connection: EnvironmentConnection, version: String, outdated: Boolean): Boolean {
        // In one step, since one computer and all of them can be updated from different places at once.
        val before = _states.getAndUpdate { if (it[connection.id]?.running == true) it else it + (connection.id to UpdateState.Downloading) }
        if (before[connection.id]?.running == true) return false
        fun show(state: UpdateState) = _states.update { it + (connection.id to state) }
        graph.scope.launch {
            try {
                show(UpdateState.Done(if (outdated) updateOutdated(connection, version, ::show) else update(connection, version, ::show)))
            } catch (_: TimeoutCancellationException) {
                show(UpdateState.Failed(null, version))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                show(UpdateState.Failed(error.message, version))
            }
        }
        return true
    }

    private suspend fun update(connection: EnvironmentConnection, version: String, show: (UpdateState) -> Unit): String {
        val capabilities = connection.config.value.capabilities()
        val accepted = request(capabilities, version, connection::call, connection::stream, show)
        show(UpdateState.Restarting)
        return coroutineScope {
            // The restart can outlive a sheet. Stop waiting if this particular connection cannot return.
            val watch = launch {
                combine(graph.environments.connections, connection.link) { connections, link ->
                    if (connections.orEmpty().none { it === connection } || link == Link.Off) throw UpdateFailed(null)
                    if (link is Link.Blocked && link.problem.trouble == LinkTrouble.AppOutdated) {
                        throw UpdateFailed(graph.context.getString(R.string.settings_try_update_app))
                    }
                }.collect {}
            }
            val nudge = launch {
                while (true) {
                    delay(2_000)
                    if (connection.link.value != Link.Online) connection.wake()
                }
            }
            val back = withTimeoutOrNull(ReturnLimitMs) {
                connection.follow("subscribeServerLifecycle").mapNotNull { event ->
                    val ready = event.obj()?.takeIf { it["type"].str() == "ready" }?.get("payload").obj() ?: return@mapNotNull null
                    val outcome = ready["updateOutcome"].obj()
                    val ours = accepted.updateId != null && outcome?.get("id").str() == accepted.updateId
                    if (ours && outcome?.get("status").str() != "committed") throw UpdateFailed(outcome?.get("reason").str())
                    ready["environment"].obj()?.get("serverVersion").str()?.takeIf { it == accepted.version }
                }.first()
            }
            watch.cancel()
            nudge.cancel()
            back ?: throw UpdateFailed(null)
        }
    }

    /** Asks the computer to install [version] and returns once it has agreed and is about to restart. */
    private suspend fun request(
        capabilities: JsonObject,
        version: String,
        call: suspend (String, JsonElement) -> JsonElement,
        stream: (String, JsonElement) -> Flow<JsonElement>,
        show: (UpdateState) -> Unit,
    ): Accepted {
        val input = buildJsonObject { put("targetVersion", version) }
        // These two restart the process that answers, so losing it after it began means it agreed.
        val restarts = capabilities["serverSelfUpdate"].str().let { it == "boot-service" || it == "respawn" }
        var result: JsonObject? = null
        if (capabilities["serverSelfUpdateProgress"].bool() == true) {
            var began = false
            try {
                stream("server.updateServerWithProgress", input).collect { item ->
                    val event = item.obj() ?: return@collect
                    if (event["type"].str() == "complete") {
                        result = event["result"].obj()
                    } else {
                        began = true
                        show(if (event["stage"].str() == "installing") UpdateState.Installing else UpdateState.Downloading)
                    }
                }
            } catch (error: SocketClosedException) {
                if (result == null && !(began && restarts)) throw error
            }
            if (result == null && !(began && restarts)) throw UpdateFailed(null)
        } else {
            try {
                result = call("server.updateServer", input).obj()
            } catch (error: SocketClosedException) {
                if (!restarts) throw error
            }
        }
        result?.get("desktopUpdateToken").str()?.let { token ->
            try {
                call("server.commitDesktopUpdate", buildJsonObject { put("requestId", token) })
            } catch (_: SocketClosedException) {
                // The desktop app closes to install, and takes the connection with it.
            }
        }
        return Accepted(result?.get("targetVersion").str() ?: version, result?.get("updateId").str())
    }

    /**
     * Updates a computer that is too old for a normal connection. It gets a bare socket that carries
     * nothing but the update request, whose form has stayed the same since the first version.
     */
    private suspend fun updateOutdated(connection: EnvironmentConnection, version: String, show: (UpdateState) -> Unit): String {
        val environments = graph.environments
        val (api, descriptor) = reach(connection)
        if (descriptor.orchestrationProtocolVersion == OrchestrationProtocolVersion) {
            connection.wake()
            return descriptor.serverVersion
        }
        if (!descriptor.capabilities.updatesItself()) throw UpdateFailed(null)
        val credential = connection.saved.routes.firstNotNullOfOrNull { it.credential } ?: throw UpdateFailed(null)
        val http = environments.http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
        val socket: RpcSocket = withTimeout(openMs) {
            api.openSocket(http, credential, graph.scope, 1).also { opened -> try { opened.awaitOpen() } catch (error: Throwable) { opened.close(); throw error } }
        }
        try {
            request(descriptor.capabilities, version, { method, payload -> socket.call(method, payload) }, { method, payload -> socket.stream(method, payload) }, show)
        } finally {
            socket.close()
        }
        show(UpdateState.Restarting)
        return withTimeoutOrNull(4 * 60_000L) {
            while (true) {
                val now = attempt { reach(connection).second }.getOrNull()
                if (now?.orchestrationProtocolVersion == OrchestrationProtocolVersion) {
                    connection.wake()
                    return@withTimeoutOrNull now.serverVersion
                }
                delay(1_000)
            }
            @Suppress("UNREACHABLE_CODE") null
        } ?: throw UpdateFailed(null)
    }

    /** Finds an address where this computer answers, whatever version it runs. */
    private suspend fun reach(connection: EnvironmentConnection): Pair<EnvironmentApi, EnvironmentDescriptor> {
        var problem: Exception? = null
        for (route in connection.saved.routes) {
            val api = EnvironmentApi(graph.environments.http, route.url ?: continue, graph.environments.key)
            try {
                val descriptor = api.descriptor()
                if (descriptor.environmentId == connection.id) return api to descriptor
            } catch (error: java.io.IOException) {
                problem = error
            } catch (_: SerializationException) {
                // Something else answers at this address now, such as a router.
            }
        }
        throw problem ?: UpdateFailed(null)
    }

    private class UpdateFailed(message: String?) : Exception(message)

    companion object {
        private const val ReturnLimitMs = 32 * 60_000L
        fun of(graph: Graph): MachineUpdates = graph.kept(MachineUpdates::class.java) { MachineUpdates(graph) }
    }
}
