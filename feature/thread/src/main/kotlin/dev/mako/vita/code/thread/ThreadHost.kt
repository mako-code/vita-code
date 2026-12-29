package dev.mako.vita.code.thread

import android.view.View
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.NowLine
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

/** New words fade in for longer than this, so nobody sees them come together. */
private const val PaceMs = 70L

/** The open conversation, for everything that is drawn inside it or raised over it. */
@Stable
class ThreadHost(
    val session: ThreadSession,
    val graph: Graph,
    val navigator: Navigator,
    val scope: CoroutineScope,
    private val view: View,
) {
    val connection: EnvironmentConnection get() = session.connection
    val environmentId: String get() = connection.id
    val threadId: String get() = session.threadId
    val states: StateFlow<ThreadState> get() = session.state

    // Short gaps between rows should neither refetch the full list nor keep it after leaving.
    internal val serverIcons by lazy {
        conversationIcons(connection).stateIn(scope, SharingStarted.WhileSubscribed(5_000, 0), emptyMap())
    }

    /** Never make the first page wait behind the empty state. Once it arrives, batch streaming updates. */
    internal val paced: Flow<ThreadState> = session.state.transform { page ->
        emit(page)
        if (page.sequence >= 0) delay(PaceMs)
    }

    /** The menus of the screen this conversation is on. */
    internal lateinit var menus: Menus
    internal var requestMap: RequestMap? = null

    /** What happens in the thread now, the most important thing first. */
    internal var doing by mutableStateOf<NowLine?>(null)

    /** Whether the card about now has something that [doing] does not say: a device, a browser, queued messages. */
    internal var holds by mutableStateOf(false)

    /** Something is on its way to be tried again, so that a second tap does nothing. */
    internal var triesAgain = false

    /** The last line of the conversation while something goes on, whichever step has that place. The window about now grows out of it. */
    internal val nowOrigin = Origin(16.dp, 12.dp)
    internal val nowCard = OverCard()
    internal val stepsCard = OverCard()
    internal var stepsRun by mutableStateOf<String?>(null)
    internal val agentsCard = OverCard()
    internal var agentsFrom: Origin? = null
    internal var agentsStart: AgentFilter? = null

    /** Shows everything that goes on in the thread at this moment, over the message box. It grows out of [from]. */
    /** What opens it closes it again. */
    internal fun openNow(from: Origin? = nowOrigin) = if (nowCard.shown) nowCard.close() else nowCard.open(from)

    /** The same out of a menu, which is gone before the card comes, so that their words never lie on each other. */
    internal fun openNowAfterMenu(from: Origin) = scope.launch {
        snapshotFlow { menus.isOpen }.first { !it }
        openNow(from)
    }

    val machine: String get() = connection.saved.label

    /** The thread as the thread list knows it. An archived one is in no list, and is known from the conversation. */
    val shell: ThreadShell? get() = connection.shell.value.threads[threadId] ?: unlisted(states.value.thread)

    @Volatile private var read: Pair<JsonObject, ThreadShell?>? = null
    internal fun unlisted(thread: JsonObject): ThreadShell? {
        read?.let { (before, shell) -> if (thread === before) return shell }
        return thread.takeIf { it.isNotEmpty() }?.let { runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }.getOrNull() }.also { read = thread to it }
    }

    /** Where the agent works: its worktree, or the project's folder. */
    val cwd: String? get() = shell?.let { it.worktreePath ?: connection.shell.value.projects[it.projectId]?.workspaceRoot }

    /** What the session may do. While offline the last answer still decides, and the server has the final word. */
    fun may(scope: Scope): Boolean = connection.link.value != Link.Online || connection.scopes.value.allow(scope)

    /** Does something on the machine, and says in words when it could not. */
    fun act(onFailure: (String) -> Unit = {}, /** The scope of the app goes on when the chat is left. */ on: CoroutineScope = scope, block: suspend () -> Unit): Job = on.launch(if (on === scope) EmptyCoroutineContext else Dispatchers.Main.immediate) {
        val problem = try {
            block()
            return@launch
        } catch (error: RpcException) {
            error.message ?: say(R.string.thread_refused_this, machine)
        } catch (_: IOException) {
            say(R.string.thread_isnt_connected, machine)
        }
        Haptics.reject(view)
        navigator.toast(problem)
        onFailure(problem)
    }

    /** An orchestration command about this thread. */
    suspend fun command(type: String, build: JsonObjectBuilder.() -> Unit = {}): JsonElement = connection.dispatch(type) {
        put("threadId", threadId)
        build()
    }
}

val LocalThread = staticCompositionLocalOf<ThreadHost> { error("No open thread") }
