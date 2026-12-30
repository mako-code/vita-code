package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

internal fun Machine.editableAgents() = config?.providers.orEmpty().filter {
    it.driver != AcpDriver && canConfigure(it.driver, it.instanceId) &&
        (instance(it.instanceId)?.get("driver").str() == it.driver || it.instanceId == it.driver)
}

/** Whether the one row for new agents has anything behind it. */
internal fun Machine.addsAgents() = canAddAcp() || instanceDrivers.any { canConfigure(it) }

@Composable
internal fun AgentActions(machine: Machine) {
    val navigator = LocalNavigator.current
    if (machine.addsAgents()) {
        LinkRow(stringResource(R.string.agent_add), modifier = Modifier.spot(Spot.AgentAdd).spot(Spot.AcpAdd)) {
            navigator.sheet { close -> AddAgent(machine, close) }
        }
    }
    if (machine.editableAgents().isNotEmpty()) {
        LinkRow(stringResource(R.string.agent_edit), modifier = Modifier.spot(Spot.AgentEdit)) {
            navigator.sheet { close -> AgentList(machine, close) }
        }
    }
}

@Composable
private fun AddAgent(opened: Machine, close: () -> Unit) {
    val state by rememberSettingsScope().observe()
    val machine = state.available.firstOrNull { it.connection === opened.connection }
    val choices = instanceDrivers.filter { machine?.canConfigure(it) == true }
    var selected by remember { mutableStateOf<AgentDraft?>(null) }
    var registry by remember { mutableStateOf(false) }
    if (registry) return AcpRegistrySheet(opened, close)
    val draft = selected
    if (draft != null) {
        AgentForm(opened, draft, back = { selected = null }, close = close)
        return
    }
    if (machine == null || choices.isEmpty() && !machine.canAddAcp()) {
        Note(stringResource(R.string.settings_models_changed))
        return
    }
    ScrollableSettingSheet(stringResource(R.string.agent_add)) {
        Note(stringResource(R.string.settings_for_everyone, machine.label))
        Rows(Modifier.padding(top = 12.dp)) {
            if ("codex" in choices) LinkRow("ChatGPT", detail = stringResource(R.string.agent_chatgpt)) {
                selected = AgentDraft("codex", "", managed = true)
            }
            for (driver in choices) {
                val local = driver == AcpDriver
                val name = if (local) stringResource(R.string.agent_local) else providerName(driver)
                val note = when {
                    local -> stringResource(R.string.agent_local_note)
                    driver == "codex" -> stringResource(R.string.agent_existing)
                    else -> null
                }
                LinkRow(name, detail = note) {
                    selected = AgentDraft(driver, if (local) "" else name)
                }
            }
            if (machine.canAddAcp()) LinkRow(stringResource(R.string.acp_add), detail = stringResource(R.string.setup_registry)) { registry = true }
        }
    }
}

@Composable
private fun AgentList(opened: Machine, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val machine = state.available.firstOrNull { it.connection === opened.connection }
    var selected by remember { mutableStateOf<String?>(null) }
    val agents = machine?.editableAgents().orEmpty()
    // Stays open when the computer changes the agent below it.
    var details by remember { mutableStateOf(false) }
    val choice = selected
    if (machine == null || agents.isEmpty()) {
        Note(stringResource(R.string.settings_models_gone))
        return
    }
    if (choice != null) {
        val agent = agents.singleOrNull { it.instanceId == choice }
        if (agent == null) {
            ScrollableSettingSheet(null) {
                Note(stringResource(R.string.settings_models_gone))
                ValueRow(stringResource(R.string.settings_back)) { selected = null }
            }
        } else {
            key(choice, machine.label, machine.instance(choice), agent.displayName, agent.enabled, agent.auth) {
                EditAgent(machine, agent, details, { details = it }, close) { selected = null }
            }
        }
        return
    }

    ScrollableSettingSheet(stringResource(R.string.agent_edit)) {
        Note(machine.label)
        Rows(Modifier.padding(top = 12.dp)) {
            for (agent in agents) key(agent.instanceId) {
                val name = agent.agentName
                val driver = providerName(agent.driver)
                val details = if (name == driver) agent.instanceId.takeIf { it != agent.driver } else driver
                LinkRow(name, stringResource(if (agent.enabled) R.string.settings_on else R.string.settings_off), details) {
                    selected = agent.instanceId
                }
            }
        }
    }
}

@Composable
private fun EditAgent(machine: Machine, agent: ServerProvider, details: Boolean, onDetails: (Boolean) -> Unit, close: () -> Unit, back: () -> Unit) {
    val id = agent.instanceId
    val stored = machine.instance(id)
    val draft = remember(agent.driver, agent.displayName, stored) { AgentDraft.edit(agent, stored) }
    val work = rememberCoroutineScope()
    val scope = rememberSettingsScope()
    var editing by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    if (editing && draft != null) {
        AgentForm(machine, draft, agent, { editing = false }, close)
        return
    }
    if (projects) {
        AgentProjects(machine, { projects = false }) { project, leave -> AgentProject(machine, agent, project, leave) }
        return
    }
    BackHandler(!busy, onBack = back)
    val resets = id == agent.driver
    fun update(enabled: Boolean?) {
        if (busy) return
        val current = scope.forAgent(machine, agent.driver, id, agent)
        if (current == null || (enabled == null && stored == null)) {
            failure = true
            return
        }
        busy = true
        failure = false
        work.launch {
            val result = attempt {
                if (enabled == null) current.mutateProvider("remove", id, null)
                else {
                    val before = stored ?: change("driver", JsonPrimitive(agent.driver))
                    current.mutateProvider("upsert", id, before.withProviderEnabled(enabled))
                }
            }
            busy = false
            failure = result.isFailure
            if (result.isSuccess) close()
        }
    }
    ScrollableSettingSheet(agent.agentName) {
        Note(listOf(machine.label, providerName(agent.driver), id).distinct().joinToString(" · "))
        if (busy) Note(stringResource(R.string.acp_working))
        if (failure) Problem(stringResource(R.string.acp_action_failed))
        SetupChecklist(machine, agent, !busy) { update(true) }
        Rows(Modifier.padding(top = 12.dp)) {
            SwitchRow(stringResource(R.string.settings_task_enabled), agent.enabled, enabled = !busy) { update(it) }
            DetailsRow(details, onDetails)
        }
        if (details) Rows(Modifier.padding(top = 12.dp)) {
            if (draft != null) LinkRow(stringResource(R.string.settings_edit), enabled = !busy) { editing = true }
            if (machine.config.can("projectProviderInstanceOverrides")) {
                LinkRow(stringResource(R.string.settings_page_projects), enabled = !busy) { projects = true }
            }
        }
        if (details && stored != null) Rows(Modifier.padding(top = 12.dp)) {
            val label = stringResource(if (resets) R.string.agent_reset else R.string.acp_remove)
            val question = if (resets) label else stringResource(R.string.settings_machine_remove_title, agent.agentName)
            AskRow(label, question, label, enabled = !busy, detail = stringResource(R.string.agent_remove_detail, machine.label)) { update(null) }
        }
        Rows(Modifier.padding(top = 12.dp)) {
            ValueRow(stringResource(R.string.settings_back), enabled = !busy, onClick = back)
        }
    }
}

/** What only few need is one touch away. */
@Composable
internal fun DetailsRow(open: Boolean, onOpen: (Boolean) -> Unit) =
    ValueRow(stringResource(R.string.settings_details), stringResource(if (open) R.string.settings_unfolded else R.string.settings_folded)) { onOpen(!open) }

/** An override can be cleared so the project follows the computer again. */
@Composable
internal fun AgentProject(machine: Machine, agent: ServerProvider, project: ProjectShell, back: () -> Unit) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    val id = agent.instanceId
    val entry = machine.settings["projectSettingsOverrides"].obj()?.get(project.id)
    val own = entry.obj()?.get("providerInstances").obj()?.get(id).obj()?.get("enabled").bool()
    val policy = machine.policy?.takeIf { it.locks("projectSettingsOverrides.${project.id}.providerInstances.$id") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    BackHandler(!busy, onBack = back)
    fun change(enabled: Boolean?) {
        if (busy || enabled == own) return
        val live = scope.forAgent(machine, agent.driver, id, agent)
        val current = live?.connection?.shell?.value?.projects?.get(project.id)
        if (live == null || current == null || current.workspaceRoot != project.workspaceRoot || current.archivedAt != null || current.isScratch ||
            !live.config.can("projectProviderInstanceOverrides") || live.policy?.locks("projectSettingsOverrides.${project.id}.providerInstances.$id") == true ||
            live.settings["projectSettingsOverrides"].obj()?.get(project.id) != entry
        ) {
            error = true
            return
        }
        busy = true
        error = false
        val patch = live.settings.agentProjectPatch(project.id, id, enabled)
        work.launch {
            val saved = attempt { live.connection.call("server.updateSettings", change("patch", patch)) }
            busy = false
            if (saved.isFailure) error = true else back()
        }
    }
    ScrollableSettingSheet(project.title) {
        Note("${machine.label} · ${agent.agentName}")
        Note(project.workspaceRoot)
        if (error) Problem(stringResource(R.string.acp_action_failed))
        if (policy != null) Note(stringResource(R.string.settings_managed_by, policy.organization))
        Rows(Modifier.padding(top = 12.dp)) {
            val device = stringResource(if (agent.enabled) R.string.settings_on else R.string.settings_off)
            ChoiceRow(stringResource(R.string.settings_help_automatic), own == null, "${machine.label} · $device", !busy && policy == null) { change(null) }
            ChoiceRow(stringResource(R.string.settings_on), own == true, enabled = !busy && policy == null) { change(true) }
            ChoiceRow(stringResource(R.string.settings_off), own == false, enabled = !busy && policy == null) { change(false) }
            ValueRow(stringResource(R.string.settings_back), enabled = !busy, onClick = back)
        }
    }
}
