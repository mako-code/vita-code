package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun ServiceRows(machine: Machine, group: ServiceGroup) {
    val navigator = LocalNavigator.current
    val entries = remember(machine.settings[group.field]) { machine.settings.services(group) }
    for (service in entries) key(service.id) {
        val detail = when {
            !service.enabled -> stringResource(R.string.settings_turned_off)
            group == ServiceGroup.Limits && machine.config?.hubs?.find { it.id == service.id }?.error != null ->
                stringResource(R.string.service_quota_failed)
            else -> null
        }
        val host = service.host?.takeUnless { it == service.name }
        val note = listOfNotNull(host, detail).joinToString(" · ").ifBlank { null }
        if (machine.canEdit(group, service.id)) LinkRow(service.name, detail = note) {
            navigator.sheet { close -> ServiceSheet(machine, group, service, close) }
        } else ValueRow(service.name, note = note)
    }
    if (machine.canEdit(group)) {
        val spot = if (group == ServiceGroup.Limits) Spot.QuotaSource else Spot.TextGenerator
        LinkRow(stringResource(group.add), modifier = Modifier.spot(spot)) {
            navigator.sheet { close -> ServiceSheet(machine, group, null, close) }
        }
    }
}

@Composable
private fun ServiceSheet(opened: Machine, group: ServiceGroup, service: RemoteService?, close: () -> Unit) {
    var editing by remember { mutableStateOf<ServiceDraft?>(null) }
    var selecting by remember { mutableStateOf(false) }
    val start = editing
    when {
        start != null -> ServiceEditor(opened, start, back = { editing = null }, close)
        service == null -> ScrollableSettingSheet(stringResource(group.add)) {
            Note(stringResource(R.string.settings_for_everyone, opened.label))
            Rows(Modifier.padding(top = 12.dp)) {
                if (group == ServiceGroup.Limits) {
                    for (kind in listOf(ServiceKind.Quota, ServiceKind.Hub)) LinkRow(stringResource(kind.title)) {
                        editing = ServiceDraft(kind)
                    }
                } else {
                    LinkRow("OpenAI") { editing = ServiceDraft(ServiceKind.OpenAi, "OpenAI", "https://api.openai.com/v1") }
                    LinkRow("OpenRouter") { editing = ServiceDraft(ServiceKind.OpenAi, "OpenRouter", "https://openrouter.ai/api/v1") }
                    LinkRow("Anthropic") { editing = ServiceDraft(ServiceKind.Anthropic, "Anthropic", "https://api.anthropic.com/v1") }
                    LinkRow(stringResource(R.string.service_custom), detail = stringResource(R.string.service_compatible)) {
                        editing = ServiceDraft(ServiceKind.OpenAi)
                    }
                }
            }
        }
        selecting -> ServiceModels(opened, service, back = { selecting = false }, close)
        else -> ServiceActions(opened, service, close, choose = { selecting = true }) {
            editing = ServiceDraft(service.kind, service.label, service.address, service)
        }
    }
}

@Composable
private fun ServiceActions(opened: Machine, service: RemoteService, close: () -> Unit, choose: () -> Unit, edit: () -> Unit) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val current = opened.settings[Cleanup].obj()?.get("instanceId").str() == service.id && service.group == ServiceGroup.Writing

    fun save(enabled: Boolean?) {
        if (busy) return
        busy = true
        failed = false
        work.launch {
            val result = attempt {
                withTimeoutOrNull(30_000) {
                    val live = requireNotNull(scope.forService(opened, service.group, service.id, null, service))
                    if (enabled != true && service.group == ServiceGroup.Writing) {
                        check(live.settings[Cleanup].obj()?.get("instanceId").str() != service.id)
                    }
                    val entry = enabled?.let {
                        check(service.savedKey == service.usableKey)
                        JsonObject(service.stored + ("enabled" to JsonPrimitive(it)))
                    }
                    live.saveService(service.group, service.id, service, entry)
                    true
                }
            }
            busy = false
            failed = result.getOrNull() != true
            if (!failed) close()
        }
    }

    ScrollableSettingSheet(service.name) {
        Note(listOfNotNull(opened.label, stringResource(service.kind.title), service.host).joinToString(" · "))
        if (failed) Problem(stringResource(R.string.settings_tools_failed))
        if (current) Note(stringResource(R.string.service_review))
        Rows(Modifier.padding(top = 12.dp)) {
            SwitchRow(stringResource(R.string.settings_task_enabled), service.enabled, enabled = !busy && (!service.enabled || !current)) { save(it) }
            LinkRow(stringResource(R.string.settings_edit), enabled = !busy, onOpen = edit)
            if (service.group == ServiceGroup.Writing && service.enabled && opened.mayChangeCleanup()) {
                LinkRow(stringResource(R.string.service_pick), enabled = !busy, onOpen = choose)
            }
        }
        val remove = stringResource(R.string.settings_route_remove)
        Rows(Modifier.padding(top = 12.dp)) {
            AskRow(remove, stringResource(R.string.settings_machine_remove_title, service.name), remove,
                detail = stringResource(R.string.settings_for_everyone, opened.label), enabled = !busy && !current) { save(null) }
        }
    }
}

@Composable
internal fun ServiceModels(opened: Machine, service: RemoteService, back: () -> Unit, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    var round by remember { mutableIntStateOf(0) }
    var models by remember { mutableStateOf<List<Choice<String>>?>(null) }
    val title = stringResource(R.string.service_pick)
    val existing = opened.settings[Cleanup].obj()
    val chosen = existing?.get("model").str()?.takeIf { existing?.get("instanceId").str() == service.id }
    fun current(): Machine? = scope.forService(opened, service.group, service.id, null, service)?.takeIf {
        it.mayChangeCleanup() && service.enabled && it.settings[Cleanup] == opened.settings[Cleanup]
    }
    BackHandler(onBack = back)
    LaunchedEffect(round) {
        models = null
        models = attempt { withTimeoutOrNull(30_000) { current()?.writingModels(service.id) } }.getOrNull().orEmpty()
    }
    val choices = models
    val fallback = resources.getString(R.string.settings_cleanup_default)
    val canReset = chosen != null && opened.settings["textGenerationModelSelection"].obj()?.get("instanceId").str() != service.id
    fun select(model: String?, name: String) {
        close()
        if (chosen == model) return
        val label = if (model == null) fallback else "$name · ${service.name}"
        navigator.confirmCleanup(resources, scope, opened, label, model?.let { service.id }, model) { live ->
            current() != null && (model != null || live.settings["textGenerationModelSelection"] == opened.settings["textGenerationModelSelection"])
        }
    }
    if (choices.isNullOrEmpty()) {
        ScrollableSettingSheet(title) {
            if (choices == null) Note(stringResource(R.string.settings_permissions_checking))
            else {
                Problem(stringResource(R.string.service_failed))
                Rows {
                    ValueRow(stringResource(R.string.settings_pair_retry)) { round++ }
                    if (canReset) ValueRow(fallback) { select(null, fallback) }
                }
            }
            Rows { ValueRow(stringResource(R.string.settings_back), onClick = back) }
        }
    } else {
        val rows = if (canReset) listOf(Choice("", fallback)) + choices else choices
        SearchPicker(title, rows, chosen, service.name) { model ->
            select(model.ifEmpty { null }, rows.first { it.value == model }.title)
        }
    }
}
