package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.MoveBlockedException
import dev.mako.vita.code.data.PendingMove
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** Whether a project can take a thread yet. */
internal sealed interface Readiness {
    data object Ready : Readiness
    data class Cloning(val words: String) : Readiness

    /** With [again] the machine still knows the clone and can repeat it. */
    data class Failed(val reason: String, val again: Boolean) : Readiness
}

/** What a machine's list of clones says about one project. A finished clone leaves the list at some point. */
internal fun readinessOf(clones: JsonElement?, projectId: String, listed: Boolean): Readiness {
    val clone = clones.arr().orEmpty().mapNotNull { it.obj() }.find { it["projectId"].str() == projectId }
    return when (clone?.get("phase").str()) {
        "running" -> Readiness.Cloning(clone?.get("percent").long()?.let { Language.resources.getString(R.string.composer_cloning, percent(it / 100f)) } ?: Language.resources.getString(R.string.composer_cloning_2))
        "done" -> if (listed) Readiness.Ready else Readiness.Cloning(Language.resources.getString(R.string.composer_almost_there))
        "failed" -> Readiness.Failed(Language.resources.getString(R.string.composer_cloning_failed, clone?.get("error").str().orEmpty()), again = true)
        "cancelled" -> Readiness.Failed(Language.resources.getString(R.string.composer_cloning_was_cancelled), again = true)
        else -> if (listed) Readiness.Ready else Readiness.Failed(Language.resources.getString(R.string.composer_the_project_is_not_there), again = false)
    }
}

@Composable
internal fun rememberReadiness(connection: EnvironmentConnection, projectId: String): Readiness? {
    val state by produceState<Readiness?>(null, connection, projectId) {
        val listed = connection.shell.map { shell -> if (shell.live) shell.projects[projectId]?.let { it.archivedAt == null } == true else null }.distinctUntilChanged()
        val clones = if (connection.descriptor.value?.has("projectCloneTracking") == true) connection.follow("subscribeProjectClones") else flowOf(null)
        try {
            // Until the machine's list has arrived, a missing project says nothing.
            combine(clones, listed) { all, here -> here?.let { readinessOf(all, projectId, it) } }.collect { value = it }
        } catch (error: RpcException) {
            value = Readiness.Failed(error.message ?: Language.resources.getString(R.string.composer_did_not_say_how_far_it_is, connection.saved.label), again = false)
        }
    }
    return state
}

/** Offers a move whose project was still being cloned when the user left. Nothing moves before they tap. */
@Composable
internal fun MoveOffer(move: PendingMove, alreadyMoving: Boolean, may: Boolean) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val target = connections?.find { it.id == move.targetId }
    var busy by remember { mutableStateOf(false) }
    val drop: () -> Unit = { scope.launch { runCatching { graph.moves.drop(move.id) } } }
    LaunchedEffect(alreadyMoving) { if (alreadyMoving) drop() }
    if (target == null || alreadyMoving || !may) return
    val machine = target.saved.label
    when (val now = rememberReadiness(target, move.projectId)) {
        null -> Unit
        is Readiness.Cloning -> StatusLine(stringResource(R.string.composer_is_being_cloned_on_this_thread_can, move.projectTitle, machine), onDismiss = drop)
        is Readiness.Failed -> StatusLine(stringResource(R.string.composer_this_thread_cant_move_to_yet, machine, now.reason), onDismiss = drop)
        Readiness.Ready -> StatusLine(if (busy) stringResource(R.string.composer_moving_to, machine) else stringResource(R.string.composer_is_ready_for_this_thread, machine), if (busy) null else stringResource(R.string.composer_move_2), Vita.colors.ink, onDismiss = if (busy) null else drop) {
            busy = true
            scope.launch {
                try {
                    graph.moves.start(move.id)
                } catch (error: MoveBlockedException) {
                    navigator.toast(error.message.orEmpty())
                } catch (error: RpcException) {
                    navigator.toast(error.message ?: Language.resources.getString(R.string.composer_the_thread_could_not_move))
                } catch (_: IOException) {
                    navigator.toast(Language.resources.getString(R.string.composer_the_connection_was_lost_the_thread_shows))
                } finally {
                    busy = false
                }
            }
        }
    }
}
