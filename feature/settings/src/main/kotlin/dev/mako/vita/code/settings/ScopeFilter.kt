package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.CardRows
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.kit.BarRows
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Says where a change goes, before anything can be changed, and opens the choice of computers and project. Below
 * it stands whether a project has values of its own, and the way back to those of the computer.
 */
@Composable
internal fun AppliesTo(state: ScopeState, scope: SettingsScope, keys: Set<String>, onReset: () -> Unit = { scope.reset(keys) }) = Column(Modifier.padding(bottom = 12.dp)) {
    val title = stringResource(R.string.settings_scope_title)
    val choice = state.available.size > 1 || state.filtered || state.offered.isNotEmpty()
    BarRows(Modifier.padding(horizontal = 12.dp).fillMaxWidth().background(Vita.colors.lifted, Squircle(26.dp)).padding(vertical = 6.dp)) {
        if (choice) MenuRow(title, state.where(), Modifier.spot(Spot.Scope)) { Menu(MenuHead(title), content = { ScopeChoices(scope) }) } else ValueRow(title, state.where(), Modifier.spot(Spot.Scope))
    }
    if (!state.projectSelected || state.targets.isEmpty()) return@Column
    val own = state.targets.any { target -> keys.any { it in target.overrides } }
    Note(stringResource(if (own) R.string.settings_project_own else R.string.settings_project_inherits))
    Reveal(own) { Button(stringResource(R.string.settings_use_defaults), Modifier.padding(horizontal = 24.dp).padding(top = 4.dp), Tone.Quiet, enabled = state.mayWrite(), onClick = onReset) }
}

/** What the settings on a page apply to, in a few words that are never missing. */
@Composable
internal fun ScopeState.where(): String {
    val computers = when {
        available.isEmpty() -> stringResource(R.string.settings_usage_offline)
        selected.isEmpty() -> stringResource(R.string.settings_scope_no_machine_title)
        selected.size < 2 || selected.size < available.size -> listed(selected.map { it.label })
        selected.size == 2 -> stringResource(R.string.settings_scope_both)
        else -> pluralStringResource(R.plurals.settings_scope_every, selected.size, selected.size)
    }
    if (!projectSelected) return computers
    val name = project?.label ?: return stringResource(R.string.settings_project_unavailable)
    return if (targets.isEmpty()) name else stringResource(R.string.settings_scope_project_on, name, listed(targets.map { it.label }.distinct()))
}

@Composable
internal fun ScopeChoices(scope: SettingsScope, includeProjects: Boolean = true) {
    val all by scope.observe()
    val state = if (includeProjects) all else all.namedForSharing()
    Column(Modifier.padding(bottom = 8.dp)) {
        if (state.available.size > 1 || state.selectedIds != null) CardRows {
            ChoiceRow(stringResource(R.string.settings_scope_all_machines), state.selectedIds == null) { if (state.selectedIds != null) scope.selectAll() }
            state.available.forEach { machine -> ToggleRow(machine.label, machine in state.selected) { scope.toggle(machine.id) } }
        }
        if (includeProjects && (state.offered.isNotEmpty() || state.projectSelected)) {
            Text(stringResource(R.string.settings_scope_project), Vita.type.label, Modifier.padding(start = RowEdge, top = 14.dp, bottom = 6.dp), color = Vita.colors.muted)
            CardRows {
                ChoiceRow(stringResource(R.string.settings_scope_all_projects), !state.projectSelected) { scope.selectProject(null) }
                state.offered.forEach { group ->
                    ChoiceRow(group.label, group.key == state.projectKey, if (group.archived) stringResource(R.string.settings_scope_archived) else null) { scope.selectProject(group.key) }
                }
            }
        }
    }
}

/** Names every computer that refused a change, and why, in one place. */
@Composable
fun SaveFailures(scope: SettingsScope) {
    val navigator = LocalNavigator.current
    val view = LocalView.current
    LaunchedEffect(scope) {
        scope.failures.receiveAsFlow().collect { failures ->
            Haptics.reject(view)
            navigator.sheet { close ->
                SettingSheet(stringResource(R.string.settings_save_failed)) {
                    Rows(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        failures.forEach { failure ->
                            val message = failure.message
                            if (message.isEmpty() || isShort(message)) ValueRow(failure.label, message)
                            else ValueRow(failure.label, note = message)
                        }
                    }
                    Button(stringResource(R.string.settings_close), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), Tone.Quiet, onClick = close)
                }
            }
        }
    }
}

/** An address as people say it: without the scheme and the closing slash. */
fun String.bareAddress(): String = substringAfter("://").trimEnd('/')
