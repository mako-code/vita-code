package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.foldText
import dev.mako.vita.protocol.providerName
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private val ServerProvider.label: String get() = displayName ?: providerName(driver)

@Composable
internal fun ProviderModelsRow(machine: Machine, provider: ServerProvider) {
    val navigator = LocalNavigator.current
    val models = remember(machine, provider.instanceId) { machine.modelsFor(provider.instanceId) } ?: return
    val total = models.rows.count { !it.missing }
    val shown = models.rows.count { !it.missing && !it.hidden }
    LinkRow(provider.label, if (total == 0) stringResource(R.string.settings_models_none) else stringResource(R.string.settings_models_count, shown, total)) {
        navigator.sheet { _ -> ProviderModelsSheet(machine, provider.instanceId) }
    }
}

/** The one way to add a model. Where several agents take one, it asks which. */
@Composable
internal fun AddModelRow(machine: Machine, providers: List<ServerProvider>) {
    val navigator = LocalNavigator.current
    val open = remember(machine, providers) { providers.filter { machine.modelsFor(it.instanceId)?.access?.custom == true } }
    val title = stringResource(R.string.settings_models_add)
    fun add(provider: ServerProvider) = navigator.sheet { _ -> ProviderModelsSheet(machine, provider.instanceId, adding = true) }
    when (open.size) {
        0 -> Unit
        1 -> ValueRow(title) { add(open.single()) }
        else -> MenuRow(title) { Menu(MenuHead(title, machine.label), groups = listOf(open.map { provider -> Act(provider.label) { add(provider) } })) }
    }
}

private data class EditModel(val before: ProviderModels, val row: ModelRow?)

/** The provider can be removed, disabled or signed out on the computer while a menu is open. */
@Composable
private fun ProviderModelsSheet(opened: Machine, id: String, adding: Boolean = false) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val machine = state.available.find { it.connection === opened.connection }
    val models = remember(machine, id) { machine?.modelsFor(id) }
    if (machine == null || models == null) {
        Note(stringResource(R.string.settings_models_gone))
        return
    }
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var edit by remember { mutableStateOf(if (adding) EditModel(models, null) else null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()

    fun problem(message: Int) {
        error = resources.getString(message)
        if (edit == null) work.launch { list.animateScrollToItem(0) }
    }

    fun save(before: ProviderModels, input: JsonObject) {
        if (busy) return
        val live = scope.state.value.available.find { it.connection === opened.connection }
        val connection = opened.connection
        val current = live?.copy(link = connection.link.value, config = connection.config.value, granted = connection.scopes.value)?.modelsFor(id)
        if (current == null || !before.stillMatches(current)) {
            problem(R.string.settings_models_changed)
            return
        }
        busy = true
        error = null
        work.launch {
            attempt { connection.call("server.updateSettings", input) }
                .onSuccess { edit = null }
                .onFailure { problem(R.string.settings_models_failed) }
            busy = false
        }
    }

    val form = edit
    fun leave() {
        edit = null
        error = null
    }
    if (form != null) {
        BackHandler { if (!busy) leave() }
        CustomModelForm(form, opened.label, busy, error, { leave() }) { save(form.before, it) }
        return
    }

    val shown = remember(models, query) {
        val wanted = foldText(query.trim())
        if (wanted.isEmpty()) models.rows else models.rows.filter { wanted in foldText(it.model.name + " " + it.model.slug) }
    }
    val reset = remember(models) { models.resetOrder() }
    // With large text and a keyboard even the title may use all of the space. Let it scroll away.
    LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), state = list) {
        item {
            Text(models.provider.label, Vita.type.title, Modifier.padding(horizontal = 24.dp).semantics { heading() })
            Problem(error)
            Note(stringResource(R.string.settings_models_where, machine.label))
            if (!machine.may(Scope.SettingsWrite)) Note(stringResource(R.string.settings_read_only))
            else machine.policy?.let { policy ->
                if (listOf("providerInstances.$id", "providerModelPreferences.$id", "favorites").any(policy::locks)) {
                    Note(stringResource(R.string.settings_managed_by, policy.organization))
                }
            }
        }
        if (models.rows.size > 8 || query.isNotEmpty()) item {
            TextBox(query, { query = it }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp).padding(vertical = 8.dp), leading = Icons.Search)
        }
        if (models.access.custom) item {
            ValueRow(stringResource(R.string.settings_models_add), enabled = !busy) {
                error = null
                edit = EditModel(models, null)
            }
        }
        if (shown.isEmpty()) item { Note(stringResource(if (models.rows.isEmpty()) R.string.settings_models_none else R.string.settings_no_results)) }
        items(shown, key = { it.model.slug }) { row ->
            ModelActions(models, row, enabled = !busy, allowMove = query.isBlank(), onEdit = {
                error = null
                edit = EditModel(models, row)
            }) { save(models, it) }
        }
        if (reset != null && query.isBlank()) item {
            val label = stringResource(R.string.settings_models_reset)
            AskRow(label, label, label, enabled = !busy, danger = false) { save(models, reset) }
        }
    }
}

@Composable
private fun ModelActions(
    models: ProviderModels, row: ModelRow, enabled: Boolean, allowMove: Boolean,
    onEdit: () -> Unit, save: (JsonObject) -> Unit,
) {
    val resources = LocalResources.current
    val title = row.model.name
    val slug = row.model.slug
    val note = listOfNotNull(
        stringResource(R.string.settings_models_favorite).takeIf { row.favorite },
        stringResource(R.string.settings_line_hidden).takeIf { row.hidden },
        stringResource(R.string.settings_models_custom).takeIf { row.model.isCustom },
        stringResource(R.string.settings_models_missing).takeIf { row.missing },
        slug.takeIf { it != title },
    ).joinToString("  ·  ").ifBlank { null }
    if (!models.hasActions(row, allowMove)) {
        ValueRow(title, note = note, noteBelow = true)
        return
    }
    MenuRow(title, note = note, enabled = enabled) {
        val flags = listOfNotNull(
            models.visibility(row)?.let { Act(resources.getString(if (row.hidden) R.string.settings_show else R.string.settings_hide_item)) { save(it) } },
            models.favorite(row)?.let { Act(resources.getString(if (row.favorite) R.string.settings_models_unstar else R.string.settings_models_star)) { save(it) } },
        )
        val moves = if (!allowMove) emptyList() else buildList {
            val first = models.rows.indexOfFirst { it.group == row.group } - models.rows.indexOf(row)
            fun move(distance: Int, label: Int) {
                models.move(row, distance)?.let { request -> add(Act(resources.getString(label)) { save(request) }) }
            }
            if (first < -1) move(first, R.string.settings_models_top)
            move(-1, R.string.settings_move_up)
            move(1, R.string.settings_move_down)
        }
        val custom = models.remove(row)?.let { request ->
            val remove = resources.getString(R.string.settings_remove_item)
            listOf(
                Act(resources.getString(R.string.settings_edit)) { onEdit() },
                Ask(remove, resources.getString(R.string.settings_models_removed, title, models.provider.label), remove) { save(request) },
            )
        }.orEmpty()
        Menu(MenuHead(title, note), groups = listOf(flags, moves, custom).filter { it.isNotEmpty() })
    }
}

@Composable
private fun CustomModelForm(
    edit: EditModel, computer: String, busy: Boolean, error: String?, cancel: () -> Unit, save: (JsonObject) -> Unit,
) {
    val model = edit.row?.model
    var slug by remember { mutableStateOf(model?.slug.orEmpty()) }
    var name by remember { mutableStateOf(model?.name?.takeIf { it != slug }.orEmpty()) }
    val id = slug.trim()
    val valid = model != null || edit.before.canAdd(id)
    val padding = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp)
    ScrollableSettingSheet(stringResource(if (model == null) R.string.settings_models_add else R.string.settings_models_edit)) {
        Note(stringResource(R.string.settings_models_where, computer))
        if (model == null) TextBox(slug, { slug = it }, stringResource(R.string.settings_models_id), padding)
        else ValueRow(stringResource(R.string.settings_models_id), slug)
        TextBox(name, { name = it }, stringResource(R.string.settings_models_name), padding)
        val issue = when {
            model != null || id.isEmpty() || valid -> error
            id.length > 256 || id.any(Char::isISOControl) -> stringResource(R.string.settings_models_invalid)
            else -> stringResource(R.string.settings_models_duplicate)
        }
        Problem(issue)
        Button(stringResource(if (model == null) R.string.settings_add else R.string.settings_save), padding.fillMaxWidth(), enabled = valid && !busy) {
            edit.before.save(id, name.trim(), edit.row)?.let(save)
        }
        ValueRow(stringResource(R.string.settings_cancel), enabled = !busy, onClick = cancel)
    }
}
