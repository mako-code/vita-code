package dev.mako.vita.code.thread

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.VisitTracker
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.unreadTurn
import dev.mako.vita.protocol.visited
import dev.mako.vita.protocol.wireTime
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put

/** Feeds the visit rules with one open thread. Everything here runs on the main thread. */
internal class ThreadVisits(private val host: ThreadHost) {
    private val connection = host.connection
    private var seen: ThreadShell? = null
    private var session = 0
    private var online = false
    private var shown = false

    /** The turn that nobody had looked at when it was first seen here. Looking at it takes that sign away from the thread. */
    var fresh by mutableStateOf<String?>(null)
        private set

    private val tracker = VisitTracker(
        now = SystemClock::elapsedRealtime,
        schedule = { wait, run ->
            val timer = host.scope.launch {
                delay(wait)
                run()
            }
            ({ timer.cancel() })
        },
        thread = { seen?.visited(connection.serverNow()) },
        session = { session },
        viewing = { shown && online && host.may(Scope.OrchestrationOperate) },
        send = ::send,
    )

    /** It was read to its end. */
    fun read(turn: String) {
        host.graph.growth.did(Deed.Read, turn)
        if (fresh == turn) fresh = null
    }

    fun show(value: Boolean) {
        shown = value
        tracker.update()
    }

    fun stop() = tracker.stop()

    suspend fun follow() = coroutineScope {
        launch {
            combine(connection.link, connection.route) { link, route -> route?.id.takeIf { link == Link.Online } }.distinctUntilChanged().collect { route ->
                online = route != null
                if (online) session++
                tracker.update()
            }
        }
        launch { connection.scopes.collect { tracker.update() } }
        // A saved row may be older than what is on screen, so only what the machine confirmed counts.
        connection.shell.map { shell -> shell.threads[host.threadId].takeIf { shell.live } }.distinctUntilChanged().withWakes { connection.serverNow() }.collect { (thread, _) ->
            seen = thread
            if (host.graph.prefs[PlayPrefs.pet] != null) thread?.unreadTurn()?.let { fresh = it }
            tracker.update()
        }
    }

    /** A visit that was sent stays sent when the user leaves the thread. */
    private fun send(visitedAt: Long, opened: Boolean, done: (Boolean) -> Unit) {
        host.graph.scope.launch {
            val accepted = try {
                host.command("thread.visit") {
                    put("visitedAt", wireTime(visitedAt))
                    if (opened) put("opened", true)
                }
                true
            } catch (_: RpcException) {
                false
            } catch (_: IOException) {
                false
            }
            withContext(Dispatchers.Main) { done(accepted) }
        }
    }
}

/** Pairs the thread with the machine's time, and says so again when a snooze runs out. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<ThreadShell?>.withWakes(serverNow: () -> Long): Flow<Pair<ThreadShell?, Long>> = transformLatest { thread ->
    emit(thread to serverNow())
    val wait = (thread?.snoozedUntil ?: return@transformLatest) - serverNow()
    if (wait <= 0) return@transformLatest
    delay(wait + 50)
    emit(thread to serverNow())
}
