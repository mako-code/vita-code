package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.mcpServerIcons
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

private data class Sources(val session: ChatAccess, val servers: JsonObject)

/** Collected only for MCP activity without its own icon. There is one request per feed, never
 * a network lookup per row. An older host can keep using the built-in command symbol. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun conversationIcons(connection: EnvironmentConnection): Flow<Map<String, String>> =
    combine(connection.config, connection.link, connection.scopes, connection.chatAccess) { config, link, scopes, access ->
        val servers = config?.settings?.get("mcpServers").obj()
        if (link != Link.Online || access == null || Scope.OrchestrationRead.wire !in scopes.orEmpty() ||
            servers.isNullOrEmpty()
        ) null else Sources(access, servers)
    }.distinctUntilChanged().transformLatest { source ->
        emit(emptyMap())
        if (source == null) return@transformLatest
        val names = source.servers.filterValues { value ->
            val config = value.obj()
            config?.get("enabled").bool() != false && config?.get("transport").obj()?.get("type").str() == "http"
        }.keys
        if (names.isEmpty()) return@transformLatest
        val result = try {
            withTimeoutOrNull(12_000) { connection.call("mcpGateway.serverIcons").obj() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (result != null && connection.chatAccess.value === source.session) emit(mcpServerIcons(result, names))
    }.flowOn(Dispatchers.Default)
