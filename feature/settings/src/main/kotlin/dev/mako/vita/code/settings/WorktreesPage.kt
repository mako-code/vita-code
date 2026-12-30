package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Stands for "Other…" among the days, none of which is below zero. */
private const val OtherDays = -1

/** Where new worktrees go, and when T3 Code deletes them by itself. */
@Composable
fun WorktreesPage(onBack: (() -> Unit)?) {
    val text = LocalResources.current
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    ServerPage(stringResource(R.string.worktrees_page), onBack, scoped = true) { state, scope ->
        /** Whatever could delete more than before is told in full and asked about first. */
        fun change(change: CleanupChange) {
            val shown = state.targets
            val apart = state.projectsApart()
            fun send() {
                val current = scope.state.value
                val now = current.stillAs(shown, apart, change)
                if (now == null || shown.any { current.knows(it, CleanupRule.Keep) != state.knows(it, CleanupRule.Keep) }) {
                    return navigator.toast(text.getString(R.string.settings_cleanup_changed))
                }
                graph.scope.launch { scope.send(planCleanup(now, change)) }
            }
            val after = rulesAfter(shown, change)
            if (shown.indices.none { after[it].deletesMoreThan(shown[it].cleanupRules) }) return send()
            navigator.confirm(text.getString(R.string.worktrees_confirm), consequences(text, state, after, apart), text.getString(R.string.worktrees_confirm_yes)) { send() }
        }
        onComputers(state, scope, setOf(WorktreeCleanup), onReset = { change(CleanupChange.Inherit) }) {
            if (!state.projectSelected) section("location", text.getString(R.string.worktrees_location)) { Location(state, scope) }
            val old = state.withoutCleanup()
            if (old.isNotEmpty()) section("cleanup", text.getString(R.string.worktrees_delete)) {
                Outdated(stringResource(R.string.worktrees_rules), old, Modifier.spot(Spot.WorktreeCleanup))
            } else {
                section("cleanup", text.getString(R.string.worktrees_delete)) {
                    ValueRow(stringResource(R.string.worktrees_now), null, Modifier.spot(Spot.WorktreeCleanup), note = summary(text, state, state.targets.map { it.cleanupRules }))
                    if (state.projectSelected) ProjectMode(state) { change(it) }
                }
                if (!state.projectSelected || state.targets.all { it.cleanupMode == CleanupMode.Custom }) {
                    section("rules", text.getString(R.string.worktrees_rules), text.getString(R.string.worktrees_kept)) { Rules(state, navigator) { change(it) } }
                }
            }
        }
    }
}

@Composable
private fun Outdated(name: String, old: List<SettingsTarget>, modifier: Modifier) = ValueRow(
    name, stringResource(R.string.worktrees_outdated), modifier, enabled = false,
    note = stringResource(R.string.worktrees_outdated_detail, listed(old.map { it.label }.distinct())),
)

@Composable
private fun Location(state: ScopeState, scope: SettingsScope) {
    val old = state.withoutLocation()
    if (old.isNotEmpty()) return Outdated(stringResource(R.string.worktrees_folder), old, Modifier.spot(Spot.WorktreeFolder))
    Column(Modifier.spot(Spot.WorktreeFolder)) {
        DraftField(state, scope, WorktreesDirectory, stringResource(R.string.worktrees_folder), stringResource(R.string.worktrees_folder_hint), singleLine = true)
    }
}

@Composable
private fun ProjectMode(state: ScopeState, onChange: (CleanupChange) -> Unit) {
    val modes = state.targets.map { it.cleanupMode }.distinct()
    val lock = state.targets.cleanupLock(null)
    PickRow(
        stringResource(R.string.worktrees_rules),
        listOf(
            Choice(CleanupMode.Inherit, stringResource(R.string.settings_inherit), stringResource(R.string.worktrees_inherit_detail)),
            Choice(CleanupMode.Off, stringResource(R.string.settings_off), stringResource(R.string.worktrees_off_detail)),
            Choice(CleanupMode.Custom, stringResource(R.string.worktrees_custom), stringResource(R.string.worktrees_custom_detail)),
        ),
        modes.singleOrNull(), modes.size > 1, lock?.let { stringResource(R.string.settings_managed_by, it) }, state.mayWrite() && lock == null,
    ) { mode ->
        onChange(when (mode) { CleanupMode.Inherit -> CleanupChange.Inherit; CleanupMode.Off -> CleanupChange.Off; CleanupMode.Custom -> CleanupChange.Custom })
    }
}

@Composable
private fun Rules(state: ScopeState, navigator: Navigator, onChange: (CleanupChange) -> Unit) {
    val rules = state.targets.map { it.cleanupRules }
    SwitchRule(CleanupRule.OnDelete, state, rules.map { it.onDelete }, onChange)
    SwitchRule(CleanupRule.OnMerge, state, rules.map { it.onMerge }, onChange)
    SwitchRule(CleanupRule.Unchanged, state, rules.map { it.unchanged }, onChange)
    DaysRule(CleanupRule.Inactive, state, rules.map { it.inactiveDays }, navigator, onChange)
    if (state.offers(CleanupRule.Settled)) DaysRule(CleanupRule.Settled, state, rules.map { it.settledDays }, navigator, onChange)
    if (state.offers(CleanupRule.Keep)) {
        val kept = rules.map { it.keep }.distinct()
        val lock = state.targets.cleanupLock(CleanupRule.Keep)
        PickRow(
            stringResource(CleanupRule.Keep.title), KeepWhen.entries.map { Choice(it.wire, stringResource(it.title), stringResource(it.detail)) },
            kept.singleOrNull(), kept.size > 1, lock?.let { stringResource(R.string.settings_managed_by, it) }, state.mayWrite() && lock == null,
        ) { onChange(CleanupChange.Rule(CleanupRule.Keep, JsonPrimitive(it))) }
    }
}

@Composable
private fun SwitchRule(rule: CleanupRule, state: ScopeState, values: List<Boolean>, onChange: (CleanupChange) -> Unit) {
    val lock = state.targets.cleanupLock(rule)
    SwitchRow(stringResource(rule.title), values.distinct().singleOrNull(), lock?.let { stringResource(R.string.settings_managed_by, it) }, state.mayWrite() && lock == null) {
        onChange(CleanupChange.Rule(rule, JsonPrimitive(it)))
    }
}

@Composable
private fun DaysRule(rule: CleanupRule, state: ScopeState, values: List<Int?>, navigator: Navigator, onChange: (CleanupChange) -> Unit) {
    val text = LocalResources.current
    val mixed = values.distinct().size > 1
    val saved = if (mixed) null else values.firstOrNull()
    val lock = state.targets.cleanupLock(rule)
    val choices = listOf<Int?>(null).plus(rule.usualDays(saved)).map { Choice(it, daysText(text, it)) } + Choice<Int?>(OtherDays, stringResource(R.string.worktrees_other))
    fun save(days: Int?) = onChange(CleanupChange.Rule(rule, days?.let { JsonPrimitive(it) } ?: JsonNull))
    PickRow(stringResource(rule.title), choices, saved, mixed, lock?.let { stringResource(R.string.settings_managed_by, it) }, state.mayWrite() && lock == null) { days ->
        if (days != OtherDays) save(days)
        else navigator.sheet { close ->
            DaysSheet(rule, saved) {
                close()
                if (it != saved) save(it)
            }
        }
    }
}

@Composable
private fun DaysSheet(rule: CleanupRule, saved: Int?, onSave: (Int) -> Unit) = SettingSheet(stringResource(rule.title)) {
    var typed by rememberSaveable { mutableStateOf(saved?.toString().orEmpty()) }
    val range = rule.days()
    val days = typed.trim().toIntOrNull()?.takeIf { it in range }
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextBox(typed, { typed = it }, stringResource(R.string.worktrees_days), keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        Text(stringResource(R.string.worktrees_days_range, number(range.first.toDouble()), number(range.last.toDouble())), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
        Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth(), enabled = days != null) { days?.let(onSave) }
    }
}

internal val CleanupRule.title: Int
    get() = when (this) {
        CleanupRule.OnDelete -> R.string.worktrees_on_delete
        CleanupRule.OnMerge -> R.string.worktrees_on_merge
        CleanupRule.Unchanged -> R.string.worktrees_unchanged
        CleanupRule.Inactive -> R.string.worktrees_inactive
        CleanupRule.Settled -> R.string.worktrees_settled
        CleanupRule.Keep -> R.string.worktrees_keep
    }

private val KeepWhen.title: Int
    get() = when (this) {
        KeepWhen.AnyFiles -> R.string.worktrees_keep_any
        KeepWhen.Uncommitted -> R.string.worktrees_keep_uncommitted
        KeepWhen.Tracked -> R.string.worktrees_keep_tracked
    }

private val KeepWhen.detail: Int
    get() = when (this) {
        KeepWhen.AnyFiles -> R.string.worktrees_keep_any_detail
        KeepWhen.Uncommitted -> R.string.worktrees_keep_uncommitted_detail
        KeepWhen.Tracked -> R.string.worktrees_keep_tracked_detail
    }

private fun daysText(text: Resources, days: Int?): String = when (days) {
    null -> text.getString(R.string.settings_off)
    0 -> text.getString(R.string.worktrees_right_away)
    else -> text.getQuantityString(R.plurals.settings_after_days, days, days)
}

/** Show each computer’s protection even when the selection has no common editor for it. */
private fun CleanupRules.lines(text: Resources, supportsKeep: Boolean): String {
    if (!deletes) return text.getString(R.string.worktrees_never)
    fun days(rule: CleanupRule, days: Int?) = days?.let { text.getString(R.string.worktrees_line, text.getString(rule.title), daysText(text, it)) }
    val protection = if (!supportsKeep) null else {
        val way = KeepWhen.entries.find { it.wire == keep }
        if (way == null) text.getString(R.string.worktrees_unknown_keep)
        else text.getString(R.string.worktrees_line, text.getString(CleanupRule.Keep.title), text.getString(way.title)) + "\n" + text.getString(way.detail)
    }
    return listOfNotNull(
        text.getString(CleanupRule.OnDelete.title).takeIf { onDelete }, text.getString(CleanupRule.OnMerge.title).takeIf { onMerge },
        text.getString(CleanupRule.Unchanged.title).takeIf { unchanged }, days(CleanupRule.Inactive, inactiveDays), days(CleanupRule.Settled, settledDays),
        protection,
    ).joinToString("\n")
}

/** The place a rule is for, such as "Shop on Tower Mac". */
private fun ScopeState.name(text: Resources, target: SettingsTarget): String {
    if (target.projectId == null) return target.label
    val checkout = project?.members?.find { it.environmentId == target.environmentId && it.project.id == target.projectId }?.project
    // Two checkouts of one project can be on the same computer.
    val several = targets.count { it.environmentId == target.environmentId } > 1
    return text.getString(R.string.settings_scope_project_on, (if (several) checkout?.workspaceRoot else null) ?: project?.label ?: target.projectId, target.label)
}

/** [rules] of all places in the scope. Places with the same ones are named together. */
private fun summary(text: Resources, state: ScopeState, rules: List<CleanupRules>): String =
    state.targets.zip(rules).groupBy(
        { (target, rule) -> rule.lines(text, state.knows(target, CleanupRule.Keep)) },
        { (target, _) -> state.name(text, target) },
    ).entries.joinToString("\n\n") { (lines, places) -> "${listed(places)}\n$lines" }

/** What somebody agrees to: where it applies, the rules as they will be, what stays out of it and what can't be taken back. */
internal fun consequences(text: Resources, state: ScopeState, after: List<CleanupRules>, apart: Int): String = listOfNotNull(
    summary(text, state, after),
    if (state.projectSelected) null else text.getString(R.string.worktrees_all_projects),
    if (apart == 0) null else text.getQuantityString(R.plurals.worktrees_apart, apart, apart),
    text.getString(R.string.worktrees_warning),
).joinToString("\n\n")
