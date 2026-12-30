package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.foldText
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.registryAgentId
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun AcpAccountRow(machine: Machine, agent: ServerProvider) {
    val navigator = LocalNavigator.current
    val status = when {
        !agent.enabled -> stringResource(R.string.settings_off)
        !agent.installed -> stringResource(R.string.settings_not_installed)
        agent.signedIn -> stringResource(R.string.settings_signed_in)
        else -> agent.version
    }
    val next = agent.nextStep()?.takeIf { agent.enabled }
    LinkRow(agent.agentName, status, agent.unavailableReason ?: next?.let { stringResource(it.next, machine.label) }) {
        navigator.sheet { close -> AcpAccountSheet(machine, agent.instanceId, close) }
    }
}

private fun Machine.acp(id: String) = config?.providers?.singleOrNull { it.instanceId == id && it.driver == AcpDriver }
    ?.takeIf { allowsAcp() && (may(Scope.ProvidersManage) || it.enabled && it.nativeSessions?.list == true) }

private fun Machine.mayEditAgent(id: String) = may(Scope.ProvidersManage) && may(Scope.SettingsWrite) &&
    policy?.locks("providerInstances.$id") != true && instance(id)?.get("driver").str() == AcpDriver

/** A change of agent or folder invalidates even a menu already on screen. */
internal fun SettingsScope.currentAcp(machine: Machine, agent: ServerProvider, project: ProjectShell? = null): Machine? {
    val current = live(machine) ?: return null
    val id = agent.instanceId
    val now = current.acp(id) ?: return null
    if (current.label != machine.label || current.instance(id) != machine.instance(id) ||
        now.displayName != agent.displayName || now.enabled != agent.enabled || now.auth != agent.auth ||
        now.installed != agent.installed || now.nativeSessions != agent.nativeSessions || now.configurableProviders != agent.configurableProviders
    ) return null
    if (project != null) {
        val folder = current.connection.shell.value.projects[project.id] ?: return null
        if (folder.isScratch || folder.archivedAt != null || folder.workspaceRoot != project.workspaceRoot) return null
    }
    return current
}

/** Older computers can also store a disabled flag inside the driver's own settings. */
internal fun JsonObject.withProviderEnabled(enabled: Boolean): JsonObject {
    val result = this + ("enabled" to JsonPrimitive(enabled))
    val config = this["config"].obj()
    return if (enabled && config != null && config["enabled"] == JsonPrimitive(false)) {
        JsonObject(result + ("config" to JsonObject(config + ("enabled" to JsonPrimitive(true)))))
    } else JsonObject(result)
}

@Composable
internal fun AcpAccountSheet(opened: Machine, id: String, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val machine = state.available.firstOrNull { it.connection === opened.connection }
    val agent = machine?.acp(id)
    var busy by remember { mutableStateOf(false) }
    var filesRemain by remember { mutableStateOf(false) }
    // Stays open when the computer changes the account below it.
    var details by remember { mutableStateOf(false) }
    val work = rememberCoroutineScope()
    if (filesRemain) {
        ScrollableSettingSheet(null) {
            Note(stringResource(R.string.acp_leftover))
            ValueRow(stringResource(R.string.settings_done), onClick = close)
        }
        return
    }
    if (agent == null || machine == null) {
        Note(stringResource(if (busy) R.string.acp_working else R.string.settings_models_gone))
        return
    }
    val stored = machine.instance(id)
    key(machine.label, agent.displayName, agent.enabled, agent.auth, stored) {
        var problem by remember { mutableStateOf(false) }
        var browsing by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf(false) }
        var projects by remember { mutableStateOf(false) }
        val draft = remember(agent.driver, stored) { AgentDraft.edit(agent, stored) }
        val manage = machine.may(Scope.ProvidersManage)
        val edit = machine.mayEditAgent(id)
        fun save(enabled: Boolean?) {
            if (busy || stored == null) return
            val current = scope.currentAcp(machine, agent)
            if (current == null || !current.mayEditAgent(id)) {
                problem = true
                return
            }
            busy = true
            problem = false
            work.launch {
                val result = attempt {
                    if (enabled == null) {
                        current.mutateProvider("remove", id, null)
                        // A shared binary or a local command must survive removal of this one account.
                        val registry = stored.registryAgentId()
                        if (registry != null && !scope.cleanUpAcp(current, id, registry)) filesRemain = true
                    } else {
                        current.mutateProvider("upsert", id, stored.withProviderEnabled(enabled))
                    }
                }
                busy = false
                problem = result.isFailure
                if (result.isSuccess && !filesRemain) close()
            }
        }
        if (browsing && agent.enabled && agent.nativeSessions?.list == true) {
            AgentProjects(machine, { browsing = false }) { project, leave -> AcpSessionList(machine, agent, project, close, leave) }
        } else if (editing && draft != null && edit) {
            AgentForm(machine, draft, agent, { editing = false }, close)
        } else if (projects && edit) {
            AgentProjects(machine, { projects = false }) { project, leave -> AgentProject(machine, agent, project, leave) }
        } else ScrollableSettingSheet(agent.agentName) {
            Note(listOfNotNull(machine.label, stored.registryAgentId(), agent.installedVersion ?: agent.version).joinToString(" · "))
            if (busy) Note(stringResource(R.string.acp_working))
            if (problem) Problem(stringResource(R.string.acp_action_failed))
            if (manage) SetupChecklist(machine, agent, !busy, if (edit) ({ save(true) }) else null)
            if (manage && agent.enabled && !busy && (agent.installed || agent.setup?.canAuthenticate == true)) {
                Rows(Modifier.padding(top = 12.dp)) { ProviderAccount(machine, agent) }
            }
            Rows(Modifier.padding(top = 12.dp)) {
                if (agent.enabled && agent.nativeSessions?.list == true) {
                    LinkRow(stringResource(R.string.acp_sessions), enabled = !busy) { browsing = true }
                }
                if (edit) {
                    SwitchRow(stringResource(R.string.settings_task_enabled), agent.enabled, enabled = !busy) { save(it) }
                    DetailsRow(details) { details = it }
                }
            }
            if (edit && details) Rows(Modifier.padding(top = 12.dp)) {
                if (draft != null) LinkRow(stringResource(R.string.settings_edit), enabled = !busy) { editing = true }
                if (machine.config.can("projectProviderInstanceOverrides")) {
                    LinkRow(stringResource(R.string.settings_page_projects), enabled = !busy) { projects = true }
                }
                val name = stringResource(R.string.acp_remove)
                AskRow(name, stringResource(R.string.settings_machine_remove_title, agent.agentName), name, enabled = !busy,
                    detail = stringResource(R.string.acp_remove_detail, machine.label)) { save(null) }
            }
            if (manage && !edit) {
                val policy = machine.policy?.takeIf { it.locks("providerInstances.$id") }
                Note(if (policy == null) stringResource(R.string.settings_cleanup_read_only) else stringResource(R.string.settings_managed_by, policy.organization))
            }
        }
    }
}

private suspend fun SettingsScope.cleanUpAcp(opened: Machine, id: String, registry: String): Boolean {
    val host = live(opened)?.takeIf { it.may(Scope.ProvidersManage) && it.allowsAcp() } ?: return false
    val instances = host.settings["providerInstances"].obj().orEmpty()
    if (instances.any { (key, stored) -> key != id && stored.obj().registryAgentId() == registry }) return true
    if (host.instance(id) != null && host.instance(id) != opened.instance(id)) return false
    return attempt {
        val result = host.connection.call("server.uninstallAcpRegistryManagedBinary", change("agentId", JsonPrimitive(registry))).obj()
        result?.get("agentId").str() == registry && result?.get("removed").bool() != null
    }.getOrDefault(false)
}

/** The project is chosen explicitly even when only one folder is available. */
@Composable
internal fun AgentProjects(machine: Machine, back: () -> Unit, content: @Composable (ProjectShell, () -> Unit) -> Unit) {
    var selected by remember { mutableStateOf<ProjectShell?>(null) }
    var query by remember { mutableStateOf("") }
    val projects = remember(machine.projects) {
        machine.projects.values.filter { !it.isScratch && it.archivedAt == null }.sortedBy { it.title.lowercase() }
    }
    val project = selected
    if (project != null) {
        val current = projects.find { it.id == project.id && it.workspaceRoot == project.workspaceRoot }
        if (current == null) {
            BackHandler { selected = null }
            ScrollableSettingSheet(null) {
                Note(stringResource(R.string.settings_models_changed))
                ValueRow(stringResource(R.string.settings_back)) { selected = null }
            }
        } else key(current.id) { content(current) { selected = null } }
        return
    }
    BackHandler(onBack = back)
    val choices = remember(projects, query) {
        val term = foldText(query.trim())
        if (term.isEmpty()) projects else projects.filter { term in foldText(it.title + " " + it.workspaceRoot) }
    }
    LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp)) {
        item {
            AcpTitle(stringResource(R.string.acp_choose_project, machine.label))
            ValueRow(stringResource(R.string.settings_back), onClick = back)
        }
        if (projects.size > 8 || query.isNotEmpty()) item {
            TextBox(query, { query = it }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp), leading = Icons.Search)
        }
        if (choices.isEmpty()) item { Note(stringResource(if (projects.isEmpty()) R.string.acp_need_project else R.string.settings_no_results)) }
        items(choices, key = { it.id }) { row -> ValueRow(row.title, note = row.workspaceRoot) { selected = row } }
    }
}
