package dev.mako.vita.code.settings

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.motion.uncovered
import dev.mako.vita.protocol.HostResources
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import java.io.IOException
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How often a computer is asked while its page is open. It measures no more often itself. */
internal const val PageEveryMs = 5_000L

/** The same for a list of computers. */
internal const val ListEveryMs = 15_000L

/** What a computer said last of how it is doing. */
internal data class HealthReading(val now: HostResources, /** When that came, by the clock of this phone. */ val at: Long, /** It was asked since then and gave no answer. */ val silent: Boolean = false)

/** Asks one computer how it is doing, for everybody who looks at it: one question at a time, and none twice. */
internal class HealthWatch private constructor() {
    private val turn = Mutex()

    /** Goes on while the phone sleeps, and nobody can set it. */
    private var answered = Long.MIN_VALUE / 2
    private val _last = MutableStateFlow<HealthReading?>(null)
    val last: StateFlow<HealthReading?> = _last.asStateFlow()

    /** Asks for as long as this runs. It ends by itself when [connection] leads to a computer that has never heard of the question. */
    suspend fun follow(connection: EnvironmentConnection, everyMs: Long) {
        while (true) {
            val due = answered + everyMs - SystemClock.elapsedRealtime()
            if (due > 0) {
                delay(due)
                continue
            }
            val said = turn.withLock { if (answered + everyMs > SystemClock.elapsedRealtime()) Said.Numbers else ask(connection) }
            if (said == Said.Never) return
            if (said == Said.Nothing) delay(everyMs)
        }
    }

    private enum class Said { Numbers, Nothing, Never }

    private suspend fun ask(connection: EnvironmentConnection): Said {
        val now = try {
            withTimeoutOrNull(PatienceMs) { withContext(Dispatchers.Default) { HostResources.of(connection.call("server.getHostResources")) ?: throw RpcException("server.getHostResources", null, "No numbers", null) } }
        } catch (_: RpcException) {
            if (_last.value == null) return Said.Never else null
        } catch (_: IOException) {
            null
        }
        if (now == null) {
            _last.update { it?.copy(silent = true) }
            return Said.Nothing
        }
        answered = SystemClock.elapsedRealtime()
        _last.value = HealthReading(now, System.currentTimeMillis())
        return Said.Numbers
    }

    companion object {
        private const val PatienceMs = 10_000L
        private val all = WeakHashMap<EnvironmentConnection, HealthWatch>()
        fun of(connection: EnvironmentConnection): HealthWatch = synchronized(all) { all.getOrPut(connection) { HealthWatch() } }
    }
}

/** Has [connection] asked for as long as somebody sees this. */
@Composable
internal fun WatchHealth(connection: EnvironmentConnection, everyMs: Long) {
    val watch = remember(connection) { HealthWatch.of(connection) }
    val link by connection.link.collectAsStateWithLifecycle()
    val granted by connection.scopes.collectAsStateWithLifecycle()
    val asks = link == Link.Online && granted?.contains(Scope.OrchestrationRead.wire) != false && LocalTabShown.current && uncovered()
    WhileSeen(watch, asks, everyMs) { if (asks) watch.follow(connection, everyMs) }
}
