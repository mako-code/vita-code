package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.kit.Rows
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal fun List<Machine>.names() = joinToString { it.label }

/** Only a creation can be sent to additional computers. Freeze the choices and labels the user saw. */
@Composable
internal fun rememberTargets(opened: Machine, adding: Boolean, eligible: (Machine) -> Boolean): ComputerTargets {
    val scope = rememberSettingsScope()
    return remember {
        val others = if (adding) scope.state.value.available.filter { it.connection !== opened.connection && eligible(it) } else emptyList()
        ComputerTargets(listOf(opened) + others)
    }
}

@Stable
internal class ComputerTargets(private val choices: List<Machine>) {
    var selected by mutableStateOf(setOf(choices.first().id))
        private set
    var saved by mutableStateOf(emptyList<Machine>())
        private set
    var failed by mutableStateOf(emptyList<Machine>())
        private set
    var busy by mutableStateOf(false)
        private set

    val hosts: List<Machine> get() = choices.filter { it.id in selected }
    val frozen: Boolean get() = busy || saved.isNotEmpty()

    /** Failure on one machine should never repeat a completed operation on another. */
    suspend fun submit(send: suspend (Machine) -> Boolean): Boolean {
        if (busy || selected.isEmpty()) return false
        busy = true
        failed = emptyList()
        val todo = hosts - saved.toSet()
        try {
            val results = coroutineScope {
                todo.map { computer ->
                    async { attempt { withTimeoutOrNull(30_000) { send(computer) } }.getOrNull() == true }
                }.awaitAll()
            }
            saved = saved + todo.filterIndexed { i, _ -> results[i] }
            failed = todo.filterIndexed { i, _ -> !results[i] }
            return failed.isEmpty()
        } finally {
            busy = false
        }
    }

    @Composable
    fun Picker() {
        if (choices.size == 1) Note(stringResource(R.string.settings_for_everyone, choices.single().label))
        else Rows(title = stringResource(R.string.agent_computer)) {
            for (host in choices) key(host.id) {
                val duplicate = choices.count { it.label == host.label } > 1
                SwitchRow(host.label, host.id in selected, detail = host.id.takeIf { duplicate }, enabled = !frozen) { on ->
                    selected = if (on) selected + host.id else selected - host.id
                    failed = emptyList()
                }
            }
        }
    }

    @Composable
    fun Status() {
        if (saved.isNotEmpty()) Note(stringResource(R.string.agent_saved, saved.names()))
        if (failed.isNotEmpty()) Problem(stringResource(R.string.agent_failed, failed.names()))
        if (busy) Note(stringResource(R.string.acp_working))
    }
}
