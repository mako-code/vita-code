package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.AcpAgent
import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.registryAgentId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun Machine.allowsAcp() = ready && may(Scope.OrchestrationRead) && allowedDrivers()?.contains(AcpDriver) != false

internal fun Machine.canAddAcp() = allowsAcp() && may(Scope.SettingsWrite) && may(Scope.ProvidersManage) &&
    policy?.locked?.contains("providerInstances") != true

private fun Machine.addedAgents() =
    settings["providerInstances"].obj().orEmpty().values.mapNotNullTo(mutableSetOf()) { it.obj().registryAgentId() }

/** Create only. A concurrent desktop edit must never turn adding an agent into replacing one. */
private fun Machine.newInstance(agent: AcpAgent): String? {
    if (!canAddAcp() || agent.id in addedAgents()) return null
    val existing = settings["providerInstances"].obj().orEmpty().keys + config?.providers.orEmpty().map { it.instanceId }
    val base = "${AcpDriver}_" + agent.id.replace('.', '_').take(48)
    val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in existing }
    return id.takeIf { policy?.locks("providerInstances.$id") != true }
}

@Composable
internal fun AcpTitle(title: String) {
    Text(title, Vita.type.title, Modifier.padding(horizontal = 24.dp).semantics { heading() })
}

@Composable
internal fun AcpRegistrySheet(opened: Machine, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val machine = state.available.firstOrNull { it.connection === opened.connection && it.canAddAcp() }
    if (machine == null) {
        Note(stringResource(R.string.settings_models_changed))
        return
    }
    key(machine.connection, machine.label) {
        AcpSearch(machine, scope, close)
    }
}

@Composable
private fun AcpSearch(machine: Machine, scope: SettingsScope, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AcpAgent?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var found by remember(query.trim(), retry) { mutableStateOf<List<AcpAgent>?>(null) }
    var failed by remember(query.trim(), retry) { mutableStateOf(false) }
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    val added = remember(machine.settings) { machine.addedAgents() }
    LaunchedEffect(query.trim(), retry) {
        if (query.isNotBlank()) delay(300)
        val rows = attempt {
            withTimeoutOrNull(20_000) {
                val live = scope.live(machine)?.takeIf { it.canAddAcp() } ?: return@withTimeoutOrNull null
                AcpAgent.read(live.connection.call("server.searchAcpRegistry", AcpAgent.search(query)))
            }
        }.getOrNull()
        found = rows
        failed = rows == null
    }
    selected?.let { agent ->
        ReviewAcpAgent(scope, machine, agent, close) { selected = null }
        return
    }
    val rows = found
    LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), state = list) {
        item {
            AcpTitle(stringResource(R.string.acp_registry))
            Note(stringResource(R.string.acp_where, machine.label))
            TextBox(query, { query = it.take(120) }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp).padding(vertical = 8.dp), leading = Icons.Search)
        }
        when {
            failed -> item {
                Problem(stringResource(R.string.acp_fetch_failed))
                ValueRow(stringResource(R.string.settings_pair_retry)) { retry++ }
            }
            rows == null -> item { Note(stringResource(R.string.settings_checking)) }
            rows.isEmpty() -> item { Note(stringResource(R.string.settings_no_results)) }
            else -> items(rows, key = { it.id }) { agent ->
                val installed = agent.id in added
                val version = if (installed) stringResource(R.string.acp_added) else agent.version
                ValueRow(agent.name, version, note = agent.description.ifBlank { agent.id }, enabled = !installed) {
                    focus.clearFocus()
                    selected = agent
                }
            }
        }
    }
}

@Composable
private fun ReviewAcpAgent(scope: SettingsScope, machine: Machine, agent: AcpAgent, close: () -> Unit, back: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableIntStateOf(0) }
    val work = rememberCoroutineScope()
    val target = machine.newInstance(agent)
    fun eligible() = scope.live(machine)?.takeIf { it.label == machine.label && it.newInstance(agent) == target }
    BackHandler(!busy, onBack = back)
    ScrollableSettingSheet(agent.name) {
        Note(listOf(agent.id, agent.version, agent.distribution).joinToString(" · "))
        if (agent.authors.isNotEmpty() || agent.license != null) Note((agent.authors + listOfNotNull(agent.license)).joinToString(" · "))
        if (agent.description.isNotBlank()) Note(agent.description)
        Note(stringResource(R.string.acp_trust, machine.label))
        if (agent.integrity == "registry") Note(stringResource(R.string.acp_no_checksum))
        val error = if (target == null) R.string.settings_models_changed else problem
        Problem(if (error == 0) null else stringResource(error))
        Rows(Modifier.padding(top = 12.dp)) {
            ValueRow(stringResource(if (busy) R.string.program_downloading else R.string.acp_confirm, machine.label), enabled = !busy && target != null) {
                if (busy || target == null) return@ValueRow
                busy = true
                problem = 0
                work.launch {
                    problem = attempt {
                        val host = eligible() ?: return@attempt R.string.settings_models_changed
                        val prepared = withTimeoutOrNull(120_000) { host.connection.call("server.prepareAcpRegistryAgent", agent.prepare()) }
                            ?: return@attempt R.string.acp_add_failed
                        if (!agent.prepared(prepared)) return@attempt R.string.acp_changed
                        val current = eligible() ?: return@attempt R.string.settings_models_changed
                        current.mutateProvider("create", target, agent.instance())
                        0
                    }.getOrDefault(R.string.acp_add_failed)
                    busy = false
                    if (problem == 0) close()
                }
            }
            ValueRow(stringResource(R.string.settings_back), enabled = !busy, onClick = back)
        }
    }
}
