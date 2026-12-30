package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.kit.ValueRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The version of T3 Code there, whether a newer one exists, and the update. */
@Composable
fun VersionRows(machine: Machine, outdated: Boolean) {
    val graph = LocalGraph.current
    val resources = LocalResources.current
    val openPage = rememberOpenPage()
    val work = rememberCoroutineScope()
    val updates = remember(graph) { MachineUpdates.of(graph) }
    val states by updates.states.collectAsStateWithLifecycle()
    val state = states[machine.id]
    val descriptor by machine.connection.descriptor.collectAsStateWithLifecycle()
    val version = (if (outdated) null else machine.config?.serverVersion) ?: descriptor?.serverVersion.orEmpty()
    val capabilities = if (outdated) descriptor?.capabilities ?: JsonObject(emptyMap()) else machine.config.capabilities()
    val policy = machine.policy
    val denied = policy?.limits?.get("updates").obj()?.get("mode").str() == "off"
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // Null until asked. An empty string means there is nothing newer.
    var found by remember(version) { mutableStateOf<String?>(null) }
    val running = state?.running == true
    val failed = (state as? UpdateState.Failed)?.takeUnless { it.isOver(version) }
    val allowed = outdated || machine.may(Scope.EnvironmentMaintain)

    fun check() {
        checking = true
        problem = null
        work.launch {
            try {
                found = withTimeout(20_000) { findUpdate(graph.environments.http, version).orEmpty() }
            } catch (_: TimeoutCancellationException) {
                problem = resources.getString(R.string.settings_check_timeout)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                problem = resources.getString(R.string.settings_check_failed)
            }
            checking = false
        }
    }

    val detail = when {
        denied -> stringResource(R.string.settings_updates_denied, policy?.organization.orEmpty())
        state == UpdateState.Downloading -> stringResource(R.string.settings_update_downloading)
        state == UpdateState.Installing -> stringResource(R.string.settings_update_installing)
        state == UpdateState.Restarting -> stringResource(R.string.settings_update_restarting)
        state is UpdateState.Done && state.version == version -> stringResource(R.string.settings_update_done)
        found == "" -> stringResource(if (outdated) R.string.settings_update_none_yet else R.string.settings_update_none)
        found != null -> stringResource(R.string.settings_update_available, found.orEmpty())
        outdated -> stringResource(R.string.settings_update_required)
        policy != null -> stringResource(R.string.settings_managed_by, policy.organization)
        !allowed -> stringResource(R.string.settings_no_maintain)
        else -> null
    }
    ValueRow(stringResource(R.string.settings_app_version), version, Modifier.spot(Spot.MachineVersion))
    if (detail != null) Explain(detail)
    if (!denied && allowed && found.isNullOrEmpty() && !running) {
        ValueRow(stringResource(R.string.settings_check_version), if (checking) stringResource(R.string.settings_checking) else null, enabled = !checking) { check() }
    }
    val target = found?.takeIf { it.isNotEmpty() }
    if (target != null && !denied && allowed && !running) {
        val desktop = capabilities["serverSelfUpdate"].str() == "desktop-managed"
        // One that is too old only takes the update at an address it was paired at, never over T3 Connect.
        if (capabilities.updatesItself() && (!outdated || machine.connection.saved.routes.any { it.credential != null })) AskRow(
            stringResource(if (failed != null) R.string.settings_update_retry else R.string.settings_update_to, target), stringResource(R.string.settings_update_title, machine.label), stringResource(R.string.settings_update),
            detail = stringResource(if (desktop) R.string.settings_update_desktop else R.string.settings_update_server, target), danger = false,
        ) { updates.start(machine.connection, target, outdated) }
        else Explain(stringResource(if (desktop) R.string.settings_update_by_desktop else R.string.settings_update_by_hand))
    }
    Problem(problem ?: failed?.let { it.message ?: stringResource(R.string.settings_update_lost, machine.label) })
    policy?.supportUrl?.let { url -> ValueRow(stringResource(R.string.settings_support, policy.organization)) { openPage(url) } }
}

@Composable
fun ProviderVersions(machine: Machine) {
    val work = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val allowed = machine.allowedDrivers()
    machine.config?.providers.orEmpty().filter { it.enabled && (allowed == null || it.driver in allowed) }.forEach { provider ->
        ProgramRow(machine, provider)
    }
    Problem(problem)
    ValueRow(
        stringResource(R.string.settings_providers_refresh), if (refreshing) stringResource(R.string.settings_checking) else null,
        enabled = !refreshing && machine.may(Scope.OrchestrationRead),
    ) {
        refreshing = true
        problem = null
        work.launch {
            attempt { machine.connection.call("server.refreshProviders", buildJsonObject { put("refreshModels", true); put("reloadSecrets", true) }) }.onFailure { problem = it.message }
            refreshing = false
        }
    }
}
