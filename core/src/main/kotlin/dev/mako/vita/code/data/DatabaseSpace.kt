package dev.mako.vita.code.data

import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement

private const val Gib = 1L shl 30

/** The estimate is based on the live data to rewrite, at 30 seconds per GiB. */
data class DatabaseSpace(
    val bytes: Long,
    val minutes: Long,
    val shrinksAutomatically: Boolean,
    val canRestart: Boolean,
    val command: String?,
    val failure: String?,
) {
    companion object {
        internal fun read(frame: JsonElement): DatabaseSpace? {
            val status = frame.obj() ?: return null
            val bytes = status["reclaimableBytes"].long()?.takeIf { it >= Gib } ?: return null
            val total = status["databaseBytes"].long()?.takeIf { it >= bytes }
            val incremental = status["incrementalVacuumEnabled"].bool()
            // Older hosts can rebuild a legacy database but refuse an incremental one.
            val supported = if (incremental == true) "canReclaimIncremental" else "canReclaim"
            val restart = total != null && incremental != null && status[supported].bool() == true
            val live = (total ?: bytes) - bytes
            return DatabaseSpace(
                bytes, 1 + (live - 1).coerceAtLeast(0) / (2 * Gib), incremental == true, restart,
                status["compactCommand"].str()?.takeIf { it.isNotBlank() },
                status["reclaimFailure"].str()?.trim()?.takeIf { it.isNotEmpty() }?.take(320),
            )
        }
    }
}

/** A confirmation is good only for this report, on the connection that supplied it. */
class DatabaseOffer internal constructor(val space: DatabaseSpace, private val submit: suspend () -> Unit) {
    suspend fun reclaim() = submit()
}

internal fun EnvironmentConnection.databaseOffers(sockets: StateFlow<RpcSocket?>): Flow<DatabaseOffer?> = channelFlow {
    sockets.collectLatest { socket ->
        send(null)
        if (socket == null) return@collectLatest
        val latest = AtomicReference<DatabaseSpace?>()
        try {
            socket.stream("server.getDatabaseStorage").map(DatabaseSpace::read).distinctUntilChanged().collect { report ->
                latest.set(report)
                send(report?.let {
                    DatabaseOffer(it) {
                        val allowed = scopes.value.orEmpty()
                        check(it.canRestart && latest.get() === it && !forgotten && sockets.value === socket && link.value == Link.Online)
                        check(Scope.EnvironmentMaintain.wire in allowed && Scope.OrchestrationRead.wire in allowed)
                        socket.call("server.reclaimDatabaseSpace")
                    }
                })
            }
        } catch (_: RpcException) {
            // Unsupported or refused reports must leave the rest of the settings available.
        } catch (_: IOException) {
            // A new connection supplies its own report.
        } finally {
            latest.set(null)
        }
        send(null)
    }
}
