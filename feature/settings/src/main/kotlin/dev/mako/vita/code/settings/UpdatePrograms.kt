package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.theme.Vita
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.ProgramChange
import dev.mako.vita.protocol.ProviderInstall
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.programChanges
import dev.mako.vita.protocol.programUpdates
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.updateStatus
import dev.mako.vita.protocol.versionChange
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive

internal fun Machine.updatesHere(): List<ServerProvider> {
    if (!ready || !may(Scope.ProvidersManage) || !may(Scope.OrchestrationRead)) return emptyList()
    val allowed = allowedDrivers()
    return config?.providers.orEmpty().filter { allowed == null || it.driver in allowed }.programUpdates()
}

private class Target(val machine: Machine, val provider: ServerProvider, val update: ProgramChange) {
    fun current(scope: SettingsScope): Machine? {
        val live = scope.live(machine)?.takeIf { it.label == machine.label } ?: return null
        val id = provider.instanceId
        val now = live.updatesHere().singleOrNull { it.instanceId == id } ?: return null
        if (now.driver != provider.driver || now.displayName != provider.displayName || now.setup != provider.setup ||
            now.version != provider.version || now.auth != provider.auth || now.newer != provider.newer ||
            live.instance(id) != machine.instance(id) || now.versionChange() != update
        ) return null
        return live
    }
}

/** Check the host again just before dispatch. One account may have started signing in while another updated. */
private suspend fun Target.run(scope: SettingsScope): Int {
    val live = current(scope) ?: return R.string.settings_models_changed
    val host = live.connection
    val id = provider.instanceId
    val target = change("instanceId", JsonPrimitive(id))
    val ready = withTimeoutOrNull(12_000) {
        if (provider.setup?.canAuthenticate == true) {
            val state = host.stream("provider.auth.subscribe", target).firstOrNull().obj()
            if (state?.get("instanceId").str()?.let { it != id } == true ||
                state?.get("phase").str() !in setOf("idle", "succeeded", "failed", "cancelled")
            ) return@withTimeoutOrNull false
        }
        val installation = if (provider.setup?.canInstall == true) {
            ProviderInstall.read(provider.driver, host.stream("provider.install.subscribe", target).firstOrNull())
        } else null
        update in provider.programChanges(installation, machine.instance(id)?.get("config").obj())
    }
    if (ready != true || current(scope) == null) return R.string.settings_provider_unchanged
    val result = withTimeoutOrNull(120_000) { host.call(update.method, update.input(provider)) }
    return when (update.updateStatus(result, provider)) {
        "succeeded" -> R.string.settings_provider_succeeded
        "queued" -> R.string.settings_provider_queued
        "running" -> R.string.settings_provider_running
        else -> R.string.settings_provider_failed
    }
}

/** Answers after which the program is still as it was. */
private val Unfinished = setOf(R.string.settings_provider_failed, R.string.settings_provider_unchanged, R.string.settings_models_changed)

private fun Target.failure(text: Int) = ProgramFailure(machine.id, provider.instanceId, machine.label, provider.agentName, update.version, text)

/** The version there is and the one to come, side by side. */
@Composable
private fun versionStep(from: String?, to: String?): String =
    if (from.isNullOrBlank() || to.isNullOrBlank()) stringResource(R.string.settings_latest, to.orEmpty()) else stringResource(R.string.setup_update_versions, from, to)

/** Updates that did not work, by computer, until they do or somebody has read them. */
@Composable
internal fun ProgramFailures(failures: List<ProgramFailure>) {
    val graph = LocalGraph.current
    val runs = remember(graph) { ProgramRuns.of(graph) }
    val hide = stringResource(R.string.setup_update_dismiss)
    for (one in failures.sortedBy { it.computer }) androidx.compose.runtime.key(one.environmentId, one.instanceId) {
        ValueRow(
            stringResource(R.string.setup_update_failed, one.agent, one.computer), note = stringResource(one.text),
            trailing = { IconButton(Icons.Close, "$hide: ${one.agent}, ${one.computer}", Modifier.slim(), tint = Vita.colors.muted) { runs.clear(one.environmentId, one.instanceId) } },
        )
    }
}

@Composable
internal fun UpdateProgramsRow(machines: List<Machine>) {
    val navigator = LocalNavigator.current
    val items = machines.flatMap { machine ->
        machine.updatesHere().mapNotNull { provider -> provider.versionChange()?.let { Target(machine, provider, it) } }
    }
    if (items.isEmpty()) return
    LinkRow(stringResource(R.string.program_all), items.size.toString()) {
        navigator.sheet { close -> UpdateProgramsSheet(items, close) }
    }
}

@Composable
private fun UpdateProgramsSheet(items: List<Target>, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    val progress = remember { mutableStateMapOf<Target, Int>() }
    var running by remember { mutableStateOf(false) }
    val groups = remember(items) { items.groupBy { it.machine.id }.values }
    val graph = LocalGraph.current
    val runs = remember(graph) { ProgramRuns.of(graph) }
    val label = stringResource(R.string.program_all)
    fun start(chosen: List<Target>) {
        if (running) return
        running = true
        work.launch {
            // Computers are independent. Avoid two installers racing for one package manager.
            coroutineScope {
                for (targets in chosen.groupBy { it.machine.id }.values) launch {
                    for (target in targets) {
                        progress[target] = R.string.settings_provider_running
                        val result = attempt { target.run(scope) }.getOrDefault(R.string.settings_provider_failed)
                        progress[target] = result
                        // Whatever did not work is still told once this sheet is gone.
                        if (result in Unfinished) runs.failed(target.failure(result)) else runs.clear(target.machine.id, target.provider.instanceId)
                    }
                }
            }
            running = false
        }
    }
    ScrollableSettingSheet(label) {
        Note(stringResource(R.string.program_all_note))
        for (targets in groups) {
            Rows(Modifier.padding(top = 8.dp), targets.first().machine.label) {
                for (target in targets) {
                    val status = progress[target]
                    val provider = target.provider
                    val version = versionStep(provider.installedVersion ?: provider.version, target.update.version)
                    Explained(status?.let { stringResource(it) }) { ValueRow(provider.agentName, version) }
                }
            }
        }
        Rows(Modifier.padding(top = 12.dp)) {
            if (!running && progress.isEmpty()) {
                ValueRow(stringResource(R.string.program_all_start)) { start(items) }
            }
            // An account that changed meanwhile needs a new look first, so only the others are tried again.
            val again = items.filter { progress[it] == R.string.settings_provider_failed || progress[it] == R.string.settings_provider_unchanged }
            if (!running && again.isNotEmpty()) ValueRow(stringResource(R.string.setup_update_again), number(again.size.toDouble())) { start(again) }
            if (!running) ValueRow(stringResource(if (progress.isEmpty()) R.string.settings_cancel else R.string.settings_done), onClick = close)
        }
    }
}
