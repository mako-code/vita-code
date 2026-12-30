package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What an agent needs before its first message, in the order in which one makes the next possible. */
internal enum class SetupStep(val title: Int, val next: Int) {
    Program(R.string.setup_step_program, R.string.setup_step_program_next),
    On(R.string.setup_step_on, R.string.setup_step_on_next),
    Account(R.string.setup_step_account, R.string.setup_step_account_next),
    Models(R.string.setup_step_models, R.string.setup_step_models_next),
}

/** The steps the computer can tell about, each with whether it is done. An agent that never says how its account stands has no such step. */
internal fun ServerProvider.setup(): List<Pair<SetupStep, Boolean>> = buildList {
    add(SetupStep.Program to installed)
    add(SetupStep.On to enabled)
    when (auth.status) {
        "authenticated" -> add(SetupStep.Account to true)
        "unauthenticated" -> add(SetupStep.Account to false)
    }
    add(SetupStep.Models to models.isNotEmpty())
}

internal fun ServerProvider.nextStep(): SetupStep? = if (unchecked) null else setup().firstOrNull { !it.second }?.first

/**
 * The steps until [agent] can work, with the first that is missing marked, and a new check of all of them by the
 * computer. Once nothing is missing one line says so. [turnOn] is null where this phone may not do that.
 */
@Composable
internal fun SetupChecklist(machine: Machine, agent: ServerProvider, enabled: Boolean, turnOn: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    val work = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    // Null until somebody asked. What the check found stands in the steps, which follow the computer.
    var answered by remember(agent.instanceId) { mutableStateOf<Boolean?>(null) }
    val next = agent.nextStep()
    val ready = next == null && !agent.unchecked
    Rows(Modifier.padding(top = 12.dp), stringResource(R.string.setup_title)) {
        if (ready) ValueRow(stringResource(R.string.setup_step_ready), note = pluralStringResource(R.plurals.setup_models_found, agent.models.size, agent.models.size), lead = { Mark(true) })
        else agent.setup().forEach { (step, done) ->
            val first = step == next
            val act = when {
                !first || !enabled -> null
                step == SetupStep.Program && agent.setup?.canInstall == true && machine.may(Scope.OrchestrationRead) -> ({ navigator.sheet { ProgramSheet(machine, agent.instanceId) } })
                step == SetupStep.On -> turnOn
                else -> null
            }
            ValueRow(
                stringResource(step.title), stringResource(if (done) R.string.setup_step_done else if (first) R.string.setup_step_now else R.string.setup_step_later),
                enabled = done || first, note = if (first) stringResource(step.next, machine.label) else null, lead = { Mark(done) }, onClick = act,
            )
        }
        if (machine.may(Scope.OrchestrationRead)) ValueRow(stringResource(R.string.setup_test), if (checking) stringResource(R.string.settings_checking) else null, enabled = enabled && !checking) {
            checking = true
            answered = null
            work.launch {
                val input = buildJsonObject { put("refreshModels", true); put("reloadSecrets", true) }
                answered = attempt { withTimeoutOrNull(60_000) { machine.connection.call("server.refreshProviders", input) } }.getOrNull() != null
                checking = false
            }
        }
    }
    when (answered) {
        null -> Unit
        false -> Problem(stringResource(R.string.setup_test_failed, machine.label))
        true -> Note(
            if (ready) stringResource(R.string.setup_test_ready, machine.label) else stringResource(R.string.setup_test_missing, stringResource((next ?: SetupStep.Program).title)),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun Mark(done: Boolean) = Icon(if (done) Icons.Check else SettingsIcons.Dash, size = 17.dp, color = if (done) Vita.colors.mint else Vita.colors.faint)
