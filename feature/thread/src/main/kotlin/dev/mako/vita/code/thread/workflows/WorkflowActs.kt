package dev.mako.vita.code.thread

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.LinkedOpen
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WorkflowPlace
import dev.mako.vita.protocol.linkedThreadOpen
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Does one thing at a time on a machine, and says in words when it could not. */
@Stable
internal class WorkflowActs(private val connection: EnvironmentConnection, private val scope: CoroutineScope, private val navigator: Navigator, private val view: View) {
    private val access = connection.chatAccess.value
    private var going by mutableIntStateOf(0)
    val busy: Boolean get() = going > 0

    /** The choice that is on its way for each question. Its card may be drawn anew meanwhile, as when the steps arrive. */
    val answers = mutableStateMapOf<String, String>()

    /** With [beside] it does not wait for what is on its way already, as each question is answered by itself. */
    fun run(onEnd: () -> Unit = {}, beside: Boolean = false, block: suspend () -> Unit) {
        if (busy && !beside) return
        going++
        scope.launch {
            val problem = try {
                // A confirmation can still be open when the computer changes permissions.
                val scopes = connection.scopes.value
                val name = connection.saved.label
                when {
                    access == null || connection.chatAccess.value !== access -> say(R.string.thread_workflow_read_access, name)
                    scopes != null && !scopes.allow(Scope.OrchestrationOperate) -> say(R.string.thread_this_phone_may_read_runs_on, name)
                    connection.link.value != Link.Online -> say(R.string.thread_not_sent_isnt_connected, name)
                    else -> { block(); null }
                }
            } catch (error: RpcException) {
                error.message ?: say(R.string.thread_refused_this, connection.saved.label)
            } catch (_: IOException) {
                say(R.string.thread_not_sent_isnt_connected, connection.saved.label)
            } finally {
                going--
                onEnd()
            }
            if (problem == null) Haptics.commit(view) else {
                Haptics.reject(view)
                navigator.toast(problem)
            }
        }
    }
}

@Composable
internal fun rememberWorkflowActs(connection: EnvironmentConnection): WorkflowActs {
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    val view = LocalView.current
    return remember(connection) { WorkflowActs(connection, scope, navigator, view) }
}

/**
 * How this phone opens a thread that a run on [connection] points at: its own screen where the phone is paired with
 * the machine, else read-only through the run's machine. Null where it can do neither.
 */
@Composable
internal fun rememberPlaceOpener(connection: EnvironmentConnection, abroad: Boolean): (WorkflowPlace) -> (() -> Unit)? {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val links by produceState(emptyMap<String, String>(), connection, abroad) { if (abroad) value = connection.linkedMachines() }
    return remember(connection, links) {
        { place ->
            val machine = place.environmentId ?: connection.id
            val own = graph.environments.find(machine)
            when (linkedThreadOpen(machine, connection.id, own?.let { it.link.value == Link.Online }, machine in links)) {
                LinkedOpen.Direct -> ({ navigator.open(Route.Thread(machine, place.threadId)) })
                LinkedOpen.Linked -> ({ openLinkedThread(graph, navigator, LinkedTarget(connection.id, machine, place.threadId, links[machine].orEmpty(), "")) })
                LinkedOpen.Unavailable -> null
            }
        }
    }
}
