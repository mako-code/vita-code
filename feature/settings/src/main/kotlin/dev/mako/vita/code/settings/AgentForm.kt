package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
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
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.providerName
import kotlinx.coroutines.launch

/** A write is valid only for the computer and account the user originally chose. */
internal fun SettingsScope.forAgent(opened: Machine, driver: String, id: String, editing: ServerProvider?): Machine? {
    val now = live(opened) ?: return null
    if (!now.canConfigure(driver, id)) return null
    if (editing == null) return now.takeUnless { id in it.takenIds() }
    val provider = now.agent(id) ?: return null
    if (provider.driver != driver || provider.displayName != editing.displayName || provider.enabled != editing.enabled ||
        provider.auth != editing.auth || now.instance(id) != opened.instance(id)
    ) return null
    return now
}

@Composable
internal fun AgentForm(
    opened: Machine,
    initial: AgentDraft,
    editing: ServerProvider? = null,
    back: () -> Unit,
    close: () -> Unit,
) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    val adding = editing == null
    val targets = rememberTargets(opened, adding) { it.canConfigure(initial.driver) }
    val hosts = targets.hosts
    var draft by remember { mutableStateOf(initial) }
    var attempted by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var pendingId by remember { mutableStateOf<String?>(null) }
    val ways = rememberWays(draft != initial && targets.saved.isEmpty(), targets.busy, back)
    val validation = if (draft.sourcesAvailable(hosts)) draft.problem() else AgentProblem.Store
    val frozen = targets.frozen
    val title = when {
        initial.managed -> "ChatGPT"
        initial.local -> stringResource(R.string.agent_local)
        else -> providerName(initial.driver)
    }
    fun save() {
        if (targets.busy || hosts.isEmpty()) return
        attempted = true
        if (validation != null) return
        val id = editing?.instanceId ?: pendingId ?: draft.newId(hosts.flatMap { it.takenIds() }.toSet())
        pendingId = id
        val selected = draft
        val instance = selected.instance()
        work.launch {
            val finished = targets.submit { computer ->
                val target = scope.forAgent(computer, selected.driver, id, editing) ?: return@submit false
                if (!selected.sourcesAvailable(listOf(target))) return@submit false
                target.mutateProvider(if (adding) "create" else "upsert", id, instance)
                true
            }
            if (finished) close()
        }
    }

    ScrollableSettingSheet(stringResource(R.string.agent_configure, title)) {
        targets.Picker()
        Rows(Modifier.padding(top = 12.dp)) {
            ToolInput(draft.name, stringResource(R.string.agent_identity), !frozen) { draft = draft.copy(name = it) }
            if (draft.local) {
                ToolInput(draft.command, stringResource(R.string.settings_tool_command), !frozen, style = Vita.type.code) { draft = draft.copy(command = it) }
            }
            if (draft.managed) Note(stringResource(R.string.agent_chatgpt))
        }
        if (draft.local) Rows(Modifier.padding(top = 8.dp), stringResource(R.string.agent_args)) {
            ArgumentFields(draft.arguments, !frozen) { draft = draft.copy(arguments = it) }
        }
        if (!draft.managed && !draft.local) {
            Rows(Modifier.padding(top = 12.dp)) {
                ValueRow(stringResource(R.string.agent_advanced), stringResource(if (advanced) R.string.settings_unfolded else R.string.settings_folded)) { advanced = !advanced }
            }
        }
        if (advanced || draft.local) {
            Rows(Modifier.padding(top = 8.dp)) {
                if (draft.hasCommand && !draft.local) {
                    ToolInput(draft.command, stringResource(R.string.settings_tool_command), !frozen, style = Vita.type.code) { draft = draft.copy(command = it) }
                }
                if (draft.hasFolder) ToolInput(draft.folder, stringResource(R.string.agent_config), !frozen, style = Vita.type.code) { draft = draft.copy(folder = it) }
                if (draft.driver == "codex") ToolInput(draft.nested, stringResource(R.string.agent_second), !frozen, style = Vita.type.code) { draft = draft.copy(nested = it) }
                if (draft.hasLaunch) ToolInput(draft.launch, stringResource(R.string.agent_launch), !frozen, style = Vita.type.code) { draft = draft.copy(launch = it) }
                if (draft.endpointKey != null) ToolInput(draft.endpoint, stringResource(R.string.settings_address), !frozen, style = Vita.type.code) { draft = draft.copy(endpoint = it) }
                ToolInput(draft.accent, stringResource(R.string.agent_color), !frozen, style = Vita.type.code) { draft = draft.copy(accent = it) }
            }
            if (draft.supportsVariables) AgentVariables(draft, hosts, !frozen, attempted) { draft = it }
        }
        if (validation != null && attempted) Problem(stringResource(validation.message))
        targets.Status()
        Rows(Modifier.padding(top = 12.dp)) {
            val submit = stringResource(when {
                targets.failed.isNotEmpty() -> R.string.settings_pair_retry
                adding -> R.string.settings_add
                else -> R.string.settings_save
            })
            val canSave = !targets.busy && hosts.isNotEmpty() && (adding || draft != initial)
            if (validation == null && (draft.local || draft.command.isNotBlank() || draft.variables.isNotEmpty() || draft.launch.isNotBlank())) {
                key(draft, targets.selected) {
                    AskRow(submit, stringResource(R.string.agent_configure, draft.name.trim()), submit, enabled = canSave, danger = false,
                        detail = stringResource(R.string.agent_trusted, hosts.names())) { save() }
                }
            } else ValueRow(submit, enabled = canSave) { save() }
            if (targets.saved.isNotEmpty()) ValueRow(stringResource(R.string.settings_done), enabled = !targets.busy, onClick = close)
            else ValueRow(stringResource(R.string.settings_back), enabled = !targets.busy, onClick = ways.back)
        }
    }
}

@Composable
internal fun ArgumentFields(arguments: List<String>, enabled: Boolean, change: (List<String>) -> Unit) {
    for ((index, arg) in arguments.withIndex()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                ToolInput(arg, stringResource(R.string.agent_argument, index + 1), enabled, lines = true, style = Vita.type.code) { text ->
                    change(arguments.toMutableList().apply { set(index, text) })
                }
            }
            if (enabled) IconButton(Icons.Close, stringResource(R.string.agent_arg_remove, index + 1), tint = Vita.colors.muted) {
                change(arguments.toMutableList().apply { removeAt(index) })
            }
        }
    }
    ValueRow(stringResource(R.string.agent_arg_add), enabled = enabled) { change(arguments + "") }
}

@Composable
private fun AgentVariables(draft: AgentDraft, hosts: List<Machine>, enabled: Boolean, validate: Boolean, update: (AgentDraft) -> Unit) {
    var unfolded by remember { mutableStateOf<Int?>(null) }
    val savedCount = draft.before?.get("environment").arr().orEmpty().size
    Rows(Modifier.padding(top = 8.dp), stringResource(R.string.settings_tool_variables)) {
        for (one in draft.variables) key(one.id) {
            val error = draft.variableProblem(one)?.takeIf { validate }?.let { stringResource(it.message) }
            val change: (ToolVariable) -> Unit = { variable ->
                update(draft.copy(variables = draft.variables.map { if (it.id == one.id) variable else it }))
            }
            Variable(one, false, hosts.names(), unfolded == one.id, enabled, error, null,
                { unfolded = if (unfolded == one.id) null else one.id }, change,
                editor = { AgentVariableValue(draft, one, hosts, enabled, change) },
            ) { update(draft.copy(variables = draft.variables - one)) }
        }
        ValueRow(stringResource(R.string.settings_tool_variable_add), enabled = enabled) {
            val row = ToolVariable(maxOf(savedCount, (draft.variables.maxOfOrNull { it.id } ?: -1) + 1))
            update(draft.copy(variables = draft.variables.filterNot { it.blank } + row))
            unfolded = row.id
        }
    }
}
