package dev.mako.vita.code.data

import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A thread the user wants to go on with on another machine. */
@Serializable
data class ThreadMove(
    val environmentId: String,
    val threadId: String,
    val title: String = "",
    /** The agent's request this answers, when it was the agent who asked. */
    val turnItemId: String? = null,
)

/** A move that waits for its project to be there. */
@Serializable
data class PendingMove(
    val thread: ThreadMove,
    val targetId: String,
    val projectId: String,
    val projectTitle: String,
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
)

/** The move can't start. Nothing has moved, and the message is for the user. */
class MoveBlockedException(message: String) : Exception(message)

/**
 * Moves that wait for a clone, kept across restarts. Each can be started once: it leaves the disk
 * before the machine hears of it, so neither a crash nor a lost answer can start it a second time.
 */
class PendingMoves internal constructor(
    private val scope: CoroutineScope,
    private val read: () -> List<PendingMove>?,
    private val write: (List<PendingMove>) -> Unit,
    /** Why it can't start now, or null. */
    private val obstacle: (PendingMove) -> String?,
    private val send: suspend (PendingMove) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(vault: Vault, environments: Environments, outbox: Outbox, scope: CoroutineScope) : this(
        scope,
        read = { vault.read(FileName, serializer) },
        write = { vault.write(FileName, serializer, it) },
        obstacle = { obstacle(it, environments, outbox) },
        send = { start(it, environments) },
    )

    private val _all = MutableStateFlow<List<PendingMove>>(emptyList())
    val all: StateFlow<List<PendingMove>> = _all.asStateFlow()
    private val lock = Mutex()
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch(Dispatchers.IO) {
            _all.value = read().orEmpty().filter { now() - it.createdAt < Lifetime }
            loaded.complete(Unit)
        }
    }

    /** Remembers a move before its clone begins. A thread has one at a time, so an older one goes. */
    suspend fun expect(move: PendingMove): PendingMove = change { all -> all.filter { it.thread.threadId != move.thread.threadId || it.thread.environmentId != move.thread.environmentId } + move }.let { move }

    suspend fun drop(id: String) {
        change { all -> all.filter { it.id != id } }
    }

    /**
     * Starts a move. False when it was already started or dropped. It goes on when the caller is gone.
     * Throws [MoveBlockedException] or [RpcException] when nothing moved, after which it can be tried
     * again, and [IOException] when the answer was lost, after which only the thread itself can tell.
     */
    suspend fun start(id: String): Boolean = scope.async {
        loaded.await()
        val move = _all.value.find { it.id == id } ?: return@async false
        obstacle(move)?.let { throw MoveBlockedException(it) }
        if (!take(id)) return@async false
        try {
            send(move)
        } catch (error: RpcException) {
            change { it + move }
            throw error
        }
        true
    }.await()

    /** Of two callers at once, only one gets it. */
    private suspend fun take(id: String): Boolean {
        var mine = false
        change { all -> all.filter { it.id != id }.also { mine = it.size < all.size } }
        return mine
    }

    private suspend fun change(edit: (List<PendingMove>) -> List<PendingMove>) {
        loaded.await()
        lock.withLock {
            val before = _all.value
            val after = edit(before)
            if (after == before) return
            withContext(Dispatchers.IO) {
                try {
                    write(after)
                } catch (error: Exception) {
                    throw MoveBlockedException(ComposerWords.current.moveNotSaved())
                }
            }
            _all.value = after
        }
    }

    companion object {
        private const val FileName = "pending-moves"
        private const val Lifetime = 24 * 60 * 60 * 1000L
        private val serializer = ListSerializer(PendingMove.serializer())
        private val underWay = setOf("pending", "departing", "departed")

        private fun obstacle(move: PendingMove, environments: Environments, outbox: Outbox): String? {
            val source = environments.find(move.thread.environmentId) ?: return ComposerWords.current.moveMachineGone()
            val thread = source.shell.value.threads[move.thread.threadId]
            return when {
                source.link.value != Link.Online -> ComposerWords.current.notConnected(source.saved.label)
                thread == null -> ComposerWords.current.moveThreadGone()
                thread.handoff?.state in underWay -> ComposerWords.current.moveUnderWay()
                outbox.entries.value.any { it.environmentId == move.thread.environmentId && it.threadId == move.thread.threadId && it.message != null } ->
                    ComposerWords.current.moveMessageWaiting()
                else -> null
            }
        }

        private suspend fun start(move: PendingMove, environments: Environments) {
            val source = environments.find(move.thread.environmentId) ?: throw IOException(ComposerWords.current.moveMachineGone())
            val moved: JsonObject? = source.call("threadHandoff.start", buildJsonObject {
                put("threadId", move.thread.threadId)
                put("environmentId", move.targetId)
                put("projectId", move.projectId)
                move.thread.turnItemId?.let { put("turnItemId", it) }
            }).obj()
            val arrived = moved?.get("threadId").str()?.takeIf { moved?.get("state").str() == "departed" } ?: return
            // The user moved it, so it is theirs there at once. The thread offers this again if it fails.
            try {
                environments.find(move.targetId)?.call("threadHandoff.adopt", buildJsonObject { put("threadId", arrived) })
            } catch (_: IOException) {
            } catch (_: RpcException) {
            }
        }
    }
}
