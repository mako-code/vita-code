package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val NameKey = "environmentName"
private const val IconKey = "environmentIcon"
private const val MaxName = 64

internal fun Machine.hasNameSetting() = config.can(NameKey) || connection.descriptor.value?.capability(NameKey).bool() == true
internal fun Machine.hasIconSetting() = config.can(IconKey) || IconKey in settings

/** A stable origin for another client. Never copy pairing information or the route’s credentials. */
internal fun mcpAddress(routes: List<SavedRoute>, active: String?, relay: String?): String? {
    val base = relay?.takeIf { routes.any(SavedRoute::isRelay) }?.toHttpUrlOrNull()
        ?: routes.firstOrNull { it.id == active }?.url
        ?: routes.firstNotNullOfOrNull { it.url }
        ?: return null
    return base.newBuilder().username("").password("").encodedPath("/mcp").query(null).fragment(null).build().toString()
}

internal fun computerName(input: String): String = input.trim().take(MaxName).trimEnd()
    .dropLastWhile { it.isHighSurrogate() }

@Composable
internal fun ComputerIdentity(machine: Machine, routes: List<SavedRoute>, active: String?) {
    val graph = LocalGraph.current
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val connection = machine.connection
    val relayed = if (routes.any { it.isRelay }) {
        val computers by graph.connect.machines.collectAsStateWithLifecycle()
        computers.list.firstOrNull { it.id == machine.id && !it.record.publishesOnly }?.record?.endpoint?.httpBaseUrl
    } else null
    val address = remember(routes, active, relayed) { mcpAddress(routes, active, relayed) }
    val name = machine.ready && machine.hasNameSetting()
    val icon = machine.ready && machine.hasIconSetting()
    if (!name && !icon && address == null) return

    var editing by rememberSaveable(machine.id) { mutableStateOf(false) }
    var busy by remember(connection) { mutableStateOf(false) }
    val current = machine.settings[NameKey].str().orEmpty()
    var draft by rememberSaveable(machine.id) { mutableStateOf("") }
    var original by rememberSaveable(machine.id) { mutableStateOf("") }

    fun locked(key: String): String? {
        val policy = machine.policy
        return when {
            policy?.locks(key) == true -> resources.getString(R.string.settings_managed_by, policy.organization)
            !machine.may(Scope.SettingsWrite) -> resources.getString(R.string.computer_read_only)
            else -> null
        }
    }

    fun save(key: String, value: JsonElement) {
        if (busy) return
        val live = connection.config.value
        if (graph.environments.find(machine.id) !== connection || connection.link.value != Link.Online ||
            connection.permissionCheck.value != PermissionCheck.Idle || Scope.SettingsWrite.wire !in connection.scopes.value.orEmpty() ||
            live == null || ManagedPolicy.of(live)?.locks(key) == true || live.settings[key] != machine.settings[key] ||
            (key == NameKey && (original != current || !(live.can(NameKey) || connection.descriptor.value?.capability(NameKey).bool() == true))) ||
            (key == IconKey && !(live.can(IconKey) || IconKey in live.settings))
        ) {
            navigator.toast(resources.getString(R.string.settings_cleanup_changed))
            return
        }
        busy = true
        graph.scope.launch(Dispatchers.Main) {
            try {
                attempt { connection.call("server.updateSettings", change("patch", change(key, value))) }
                    .onSuccess { if (key == NameKey) editing = false }
                    .onFailure { navigator.toast(resources.getString(R.string.computer_save_failed, machine.label)) }
            } finally {
                busy = false
            }
        }
    }

    Rows(Modifier.padding(top = 12.dp)) {
        if (name) {
            val label = stringResource(R.string.computer_name)
            val why = locked(NameKey)
            if (!editing || why != null) {
                ValueRow(label, machine.label, Modifier.spot(Spot.MachineName), enabled = !busy && why == null, note = why) {
                    original = current
                    draft = current.ifBlank { machine.label }
                    editing = true
                }
            } else {
                FormField(draft, { if (it.length <= MaxName) draft = it }, label, Modifier.spot(Spot.MachineName), enabled = !busy)
                Explain(stringResource(R.string.computer_name_hint))
                if (original != current) Problem(stringResource(R.string.settings_cleanup_changed))
                val clean = computerName(draft)
                val changed = clean != current && (clean != machine.label || current.isNotEmpty())
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(stringResource(R.string.settings_cancel), Modifier.weight(1f), Tone.Quiet, enabled = !busy) { editing = false }
                    Button(stringResource(R.string.settings_save), Modifier.weight(1f), enabled = !busy && changed && original == current) {
                        save(NameKey, JsonPrimitive(clean))
                    }
                }
            }
        }
        if (icon) {
            val why = locked(IconKey)
            val choices = listOf(
                Choice("", stringResource(R.string.settings_help_automatic)),
                Choice("server", stringResource(R.string.computer_server)),
                Choice("cloud", stringResource(R.string.computer_cloud)),
                Choice("linux", "Linux / WSL"),
                Choice("desktop", stringResource(R.string.computer_desktop)),
                Choice("laptop", stringResource(R.string.computer_laptop)),
                Choice("mac-mini", stringResource(R.string.computer_mini)),
                Choice("mac-studio", stringResource(R.string.computer_workstation)),
            )
            PickRow(
                stringResource(R.string.computer_icon), choices, machine.settings[IconKey].str().orEmpty(),
                note = why, enabled = !busy && why == null, modifier = Modifier.spot(Spot.MachineIcon),
            ) { choice -> save(IconKey, if (choice.isEmpty()) JsonNull else JsonPrimitive(choice)) }
        }
        if (address != null) {
            val copy = rememberCopy()
            ValueRow(stringResource(R.string.computer_mcp), stringResource(R.string.settings_copy), Modifier.spot(Spot.MachineAddress)) {
                copy(address)
            }
        }
    }
}
