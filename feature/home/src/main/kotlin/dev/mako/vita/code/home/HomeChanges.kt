package dev.mako.vita.code.home

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadChange
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reached
import dev.mako.vita.protocol.seenState
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val Dispatch = "orchestration.dispatchCommand"

/** Settling and snoozing can wait on this phone. Everything else needs its machine. */
private val ThreadChange.canWait: Boolean
    get() = this is ThreadChange.Settle || this is ThreadChange.Unsettle || this is ThreadChange.Snooze || this is ThreadChange.Unsnooze

internal sealed interface Outcome {
    data object Done : Outcome

    /** Saved here. It goes out when the machine is back. */
    data class Waiting(val machine: String) : Outcome

    /** The change it undoes had not left this phone, so the server never knew. */
    data object NeverSent : Outcome
    data class Refused(val reason: String) : Outcome

    val ok: Boolean get() = this !is Refused
}

/** Sends changes to threads: shown at once, one after another for each thread, and taken back when refused. */
internal class HomeChanges(private val store: HomeStore) {
    private val lanes = lately<String, Mutex>(200)
    private val outbox get() = store.graph.outbox

    suspend fun send(thread: HomeThread, change: ThreadChange): Outcome = synchronized(lanes) { lanes.getOrPut(thread.key) { Mutex() } }.withLock { deliver(thread, change) }

    private suspend fun deliver(thread: HomeThread, change: ThreadChange): Outcome {
        val connection = store.graph.environments.find(thread.environmentId) ?: return Outcome.Refused(say(R.string.home_refused_gone))
        store.showLatest()
        val online = connection.link.value == Link.Online
        val waiting = outbox.entries.value.filter {
            it.environmentId == thread.environmentId && it.threadId == thread.id && it.refusal == null && ThreadChange.queued(it.payload) != null
        }
        if (change.canWait) {
            val undone = waiting.filter {
                val queued = ThreadChange.queued(it.payload)
                (change is ThreadChange.Unsettle && queued is ThreadChange.Settle) || (change is ThreadChange.Unsnooze && queued is ThreadChange.Snooze)
            }
            if (undone.isNotEmpty()) {
                undone.forEach { outbox.remove(it.id) }
                if (!online && undone.none { it.attempted }) return Outcome.NeverSent
                // It may have arrived, so taking it back must arrive too, whatever the thread looks like by then.
                if (!online) return queue(thread, change, UUID.randomUUID().toString(), seen = null, connection.saved.label)
            }
        }
        val id = UUID.randomUUID().toString()
        if (!online) {
            if (!change.canWait) return Outcome.Refused(say(R.string.home_refused_not_connected, connection.saved.label))
            if (change is ThreadChange.Snooze && waiting.any { ThreadChange.queued(it.payload) is ThreadChange.Settle }) {
                return Outcome.Refused(say(R.string.home_refused_settling, connection.saved.label))
            }
            val row = store.snapshot.confirmed(thread) ?: thread.shell
            if (change.apply(row, System.currentTimeMillis()) == row) return Outcome.Refused(say(R.string.home_refused_working, connection.saved.label))
            waiting.filter { !it.attempted }.forEach { outbox.remove(it.id) }
            return queue(thread, change, id, row.seenState(), connection.saved.label)
        }
        // The server is about to get a newer decision than the one that waited here.
        waiting.forEach { outbox.remove(it.id) }
        store.optimistic.update { it + Optimistic(id, thread.environmentId, thread.id, change, System.currentTimeMillis()) }
        return try {
            val sequence = connection.call(Dispatch, payload(thread.id, change, id)).obj()?.get("sequence").long()
            if (change is ThreadChange.Archive || change is ThreadChange.Delete) store.drop(thread)
            store.optimistic.update { all ->
                // Confirmed ones go once the list has caught up with them. This keeps the rest from piling up.
                val cutoff = System.currentTimeMillis() - 60_000
                all.filter { it.at > cutoff || !it.accepted }.map {
                    if (it.id == id) Optimistic(id, it.environmentId, it.threadId, change, it.at, accepted = true, sequence, connection.shell.value.eventLogId) else it
                }
            }
            Outcome.Done
        } catch (error: RpcException) {
            store.optimistic.update { all -> all.filter { it.id != id } }
            Outcome.Refused(error.message ?: say(R.string.home_refused_by, connection.saved.label))
        } catch (_: IOException) {
            store.optimistic.update { all -> all.filter { it.id != id } }
            if (!change.canWait) return Outcome.Refused(say(R.string.home_refused_dropped, connection.saved.label))
            // The same id again, so a server that already took it does nothing twice.
            queue(thread, change, id, (store.snapshot.confirmed(thread) ?: thread.shell).seenState(), connection.saved.label, attempted = true)
        }
    }

    private suspend fun queue(thread: HomeThread, change: ThreadChange, id: String, seen: String?, machine: String, attempted: Boolean = false): Outcome = try {
        outbox.add(Outgoing(id, thread.environmentId, thread.id, Dispatch, payload(thread.id, change, id), seen = seen, attempted = attempted))
        Outcome.Waiting(machine)
    } catch (_: IOException) {
        Outcome.Refused(say(R.string.home_refused_not_saved))
    }

    private fun payload(threadId: String, change: ThreadChange, id: String) =
        JsonObject(mapOf("type" to JsonPrimitive(change.type), "commandId" to JsonPrimitive(id), "threadId" to JsonPrimitive(threadId)) + change.fields)

    /** Asks for a new title and waits until the server has written it, since only then a failure is known. */
    suspend fun retitle(thread: HomeThread): Outcome {
        val connection = store.graph.environments.find(thread.environmentId) ?: return Outcome.Refused(say(R.string.home_refused_gone))
        val id = UUID.randomUUID().toString()
        val sequence = try {
            connection.call(Dispatch, payload(thread.id, ThreadChange.RegenerateTitle, id)).obj()?.get("sequence").long() ?: 0
        } catch (error: RpcException) {
            return Outcome.Refused(error.message ?: say(R.string.home_refused_by, connection.saved.label))
        } catch (_: IOException) {
            return Outcome.Refused(say(R.string.home_refused_not_connected, connection.saved.label))
        }
        val log = connection.shell.value.eventLogId
        val shell = withTimeoutOrNull(120_000) {
            connection.shell.first { shell ->
                val row = shell.threads[thread.id]
                shell.reached(sequence, log) && (row == null || row.lastTitleRegeneration?.requestId == id || row.titleRegeneration?.requestId != id)
            }
        }
        val last = shell?.threads?.get(thread.id)?.lastTitleRegeneration?.takeIf { it.requestId == id }
        return if (last?.status == "failed") Outcome.Refused(last.message ?: say(R.string.home_refused_title)) else Outcome.Done
    }

    /** Any other request about a thread. */
    suspend fun ask(environmentId: String, method: String, payload: JsonObject = JsonObject(emptyMap())): Result<JsonElement> {
        val connection = store.graph.environments.find(environmentId) ?: return Result.failure(IOException(say(R.string.home_refused_gone)))
        if (connection.link.value != Link.Online) return Result.failure(IOException(say(R.string.home_refused_not_connected, connection.saved.label)))
        return try {
            Result.success(connection.call(method, payload))
        } catch (error: RpcException) {
            Result.failure(error)
        } catch (_: IOException) {
            Result.failure(IOException(say(R.string.home_refused_dropped, connection.saved.label)))
        }
    }
}
