package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.secretStores
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A typed replacement, an unchanged saved value, or a reference on this computer. */
@Composable
internal fun AgentVariableValue(
    draft: AgentDraft, one: ToolVariable, hosts: List<Machine>, enabled: Boolean, change: (ToolVariable) -> Unit,
) {
    val machine = hosts.singleOrNull()
    val stores = machine?.let { it.config.secretStores(it.id) }.orEmpty()
    val selected = one.store
    val saved = if (one.keeps) draft.before?.get("environment").arr()?.getOrNull(one.id).obj()?.get("value").obj() else null
    val existing = stores.firstOrNull { it.id == saved?.get("provider").str() }
    if (existing != null) Note(stringResource(R.string.settings_key_stored_reference, existing.label))
    val title = if (one.savedAs != null) R.string.settings_key_replace_source else R.string.settings_key_source
    KeySource(stores, selected, enabled, stringResource(title)) {
        change(one.copy(store = it, value = "", secret = true))
    }
    if (selected == null) {
        VariableValue(one, hosts.names(), enabled, null, change)
        val path = saved?.get("reference").str()
        if (existing != null && machine != null && path != null) CheckReference(machine, existing, path, enabled)
    } else {
        ToolInput(one.value, stringResource(R.string.settings_key_reference, selected.label), enabled, style = Vita.type.code) {
            change(one.copy(value = it))
        }
        if (machine != null && selected in stores) CheckReference(machine, selected, one.value, enabled)
    }
}

/** Never let a change of destination silently turn a reference into a typed value. */
@Composable
internal fun KeySource(
    stores: List<SecretStore>, selected: SecretStore?, enabled: Boolean,
    title: String = stringResource(R.string.settings_key_source), select: (SecretStore?) -> Unit,
) {
    if (selected != null && selected !in stores) {
        Problem(stringResource(R.string.settings_key_computer))
        ValueRow(stringResource(R.string.settings_key_typed), enabled = enabled) { select(null) }
    } else if (stores.isNotEmpty()) {
        val choices = listOf(Choice<SecretStore?>(null, stringResource(R.string.settings_key_typed))) +
            stores.map { Choice<SecretStore?>(it, it.label) }
        PickRow(title, choices, selected, enabled = enabled) { next -> if (next != selected) select(next) }
    }
}

/** Checking may prompt on the computer. Do it only on a tap, and forget the result on any input change. */
@Composable
internal fun CheckReference(machine: Machine, store: SecretStore, path: String, enabled: Boolean) {
    if (!machine.may(Scope.SettingsWrite) || !machine.may(Scope.ProvidersManage) || !store.accepts(path)) return
    key(machine.connection, store, path) {
        val work = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }
        var found by remember { mutableStateOf<Boolean?>(null) }
        ValueRow(stringResource(R.string.settings_key_check), enabled = enabled && !checking) {
            if (!checking) {
                checking = true
                found = null
                work.launch {
                    found = withTimeoutOrNull(20_000) {
                        attempt { machine.connection.checkSecretSource(store, path) }.getOrNull()
                    } == true
                    checking = false
                }
            }
        }
        if (checking) Note(stringResource(R.string.settings_checking))
        if (found == true) Note(stringResource(R.string.settings_key_found))
        Problem(if (found == false) stringResource(R.string.settings_key_lookup_failed) else null)
    }
}
