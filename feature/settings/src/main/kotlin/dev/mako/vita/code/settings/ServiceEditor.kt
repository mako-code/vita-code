package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.secretStores
import kotlinx.coroutines.launch

/** What [computer] got from the service: so many models, or why none. */
private class ServiceTest(val computer: String, val models: Int?, val problem: ConnectionProblem?)

@Composable
internal fun ServiceEditor(opened: Machine, initial: ServiceDraft, back: () -> Unit, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    val previous = initial.previous
    val adding = previous == null
    val group = initial.group
    val targets = rememberTargets(opened, adding) { it.canEdit(group) }
    val hosts = targets.hosts
    var draft by remember { mutableStateOf(initial) }
    var attempted by remember { mutableStateOf(false) }
    var modelsFailed by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    // By computer, what a test found. It belongs to what was typed then.
    var tested by remember(draft, targets.selected) { mutableStateOf<List<ServiceTest>>(emptyList()) }
    val ways = rememberWays(draft != initial && targets.saved.isEmpty(), targets.busy || testing, back)
    val validation = draft.problem()
    val duplicates = hosts.filter { draft.duplicate(it.settings) }
    val valid = validation == null && duplicates.isEmpty()
    val writing = group == ServiceGroup.Writing

    fun submit() {
        attempted = true
        if (!valid || targets.busy || hosts.isEmpty()) return
        val selected = draft
        val settings = selected.settings()
        val id = previous?.id ?: draft.kind.newId(draft.url, hosts.flatMap { it.reserved(group) }.toSet())
        modelsFailed = false
        work.launch {
            val finished = targets.submit { host ->
                fun current() = scope.forService(host, group, id, selected, previous)
                val target = current() ?: return@submit false
                if (writing && (adding || selected.moved || selected.key.isNotBlank() || selected.forget)) {
                    // Check connectivity by listing models. Never send a billable test prompt when saving.
                    if (attempt { target.writingModels(id, settings) }.getOrNull().isNullOrEmpty()) {
                        modelsFailed = true
                        return@submit false
                    }
                }
                val live = current() ?: return@submit false
                live.saveService(group, id, previous, settings)
                true
            }
            if (finished) close()
        }
    }

    /** Asks each computer for the models behind this address, without saving anything. */
    fun test() {
        if (!valid || targets.busy || testing || hosts.isEmpty()) return
        val selected = draft
        val id = previous?.id ?: draft.kind.newId(draft.url, hosts.flatMap { it.reserved(group) }.toSet())
        val asked = hosts
        testing = true
        modelsFailed = false
        tested = emptyList()
        work.launch {
            val found = coroutineScope {
                asked.map { host ->
                    async {
                        val target = scope.forService(host, group, id, selected, previous) ?: return@async ServiceTest(host.label, null, null)
                        attempt { withTimeoutOrNull(30_000) { target.writingModels(id, selected.settings()).size } }.fold(
                            { count -> ServiceTest(host.label, count, if (count == null) ConnectionProblem.Slow else if (count == 0) ConnectionProblem.Unknown else null) },
                            { ServiceTest(host.label, null, ConnectionProblem.of(it.message)) },
                        )
                    }
                }.awaitAll()
            }
            testing = false
            if (selected == draft && asked == hosts) tested = found
        }
    }

    val enabled = !targets.frozen && !testing
    ScrollableSettingSheet(stringResource(initial.kind.title)) {
        targets.Picker()
        Rows(Modifier.padding(top = 12.dp)) {
            ToolInput(draft.name, stringResource(R.string.settings_models_name), enabled) { draft = draft.copy(name = it) }
            ToolInput(draft.address, stringResource(R.string.settings_tool_address), enabled, style = Vita.type.code,
                keyboard = Exact.copy(keyboardType = KeyboardType.Uri)) {
                draft = draft.copy(address = it, forget = false)
            }
        }
        val single = hosts.singleOrNull()
        val stores = single?.let { it.config.secretStores(it.id) }.orEmpty()
        val chosen = draft.store
        val missing = chosen != null && chosen !in stores
        Rows(Modifier.padding(top = 12.dp)) {
            KeySource(stores, chosen, enabled) {
                draft = draft.copy(store = it, key = "", forget = false)
            }
            val keyLabel = when {
                chosen != null -> stringResource(R.string.settings_key_reference, chosen.label)
                draft.hasKey && !draft.moved && !draft.forget -> stringResource(R.string.service_saved)
                draft.requiresKey -> stringResource(R.string.service_management)
                else -> stringResource(R.string.service_key)
            }
            if (!draft.forget) ToolInput(draft.key, keyLabel, enabled, secret = draft.store == null) {
                draft = draft.copy(key = it)
            }
            if (single != null && chosen != null && !missing) CheckReference(single, chosen, draft.key, enabled)
            if (draft.hasKey && !draft.requiresKey && draft.store == null) {
                SwitchRow(stringResource(R.string.service_forget), draft.forget, enabled = enabled) {
                    draft = draft.copy(forget = it, key = "")
                }
            }
        }
        if (draft.cleartext) Note(stringResource(R.string.service_unsafe))
        if (validation != null && (attempted || draft.moved)) Problem(stringResource(validation))
        if (duplicates.isNotEmpty()) Problem(stringResource(R.string.service_taken, duplicates.names()))
        if (modelsFailed) Problem(stringResource(R.string.service_failed))
        tested.forEach { one ->
            if (one.problem == null && one.models != null) Note("${one.computer} · ${pluralStringResource(R.plurals.setup_models_found, one.models, one.models)}", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            else Problem("${one.computer} · ${stringResource(one.problem?.text ?: R.string.settings_models_changed)}")
        }
        targets.Status()
        Rows(Modifier.padding(top = 12.dp)) {
            val label = stringResource(when {
                targets.failed.isNotEmpty() -> R.string.settings_pair_retry
                adding -> R.string.settings_add
                else -> R.string.settings_save
            })
            val canSave = !targets.busy && !testing && !missing && hosts.isNotEmpty() && (adding || initial != draft)
            // A key goes to the service only after a yes, for a test as for saving. A quota source answers no test before it is saved.
            if (writing && valid) key(draft, targets.selected, "test") {
                val name = stringResource(R.string.setup_test)
                AskRow(name, stringResource(R.string.service_trust, draft.host), name, value = if (testing) stringResource(R.string.settings_checking) else null,
                    detail = stringResource(R.string.setup_test_service, hosts.names()), enabled = !targets.busy && !testing && !missing && hosts.isNotEmpty(), danger = false) { test() }
            }
            if (valid) key(draft, targets.selected) {
                val detail = stringResource(if (writing) R.string.service_write_detail else R.string.service_quota_detail, hosts.names())
                AskRow(label, stringResource(R.string.service_trust, draft.host), label,
                    detail = detail, enabled = canSave, danger = false) { submit() }
            } else ValueRow(label, enabled = canSave) { submit() }
            if (targets.saved.isNotEmpty()) ValueRow(stringResource(R.string.settings_done), enabled = !targets.busy, onClick = close)
            else ValueRow(stringResource(R.string.settings_back), enabled = !targets.busy && !testing, onClick = ways.back)
        }
    }
}
