package dev.mako.vita.code.settings

import androidx.compose.ui.platform.LocalDensity
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import android.content.ClipData
import dev.mako.vita.code.ui.thread.secretClip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.AccountState
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Text that is saved when editing ends or the page closes. If the value changes elsewhere while someone
 * types, their draft was written over something that is gone, so it is dropped.
 *
 * For a text that is only a part of the setting [key], [saved] is that part, null where places differ, and
 * [wrap] makes the change to the setting out of what was typed.
 */
@Composable
fun DraftField(
    state: ScopeState, scope: SettingsScope, key: String, label: String, hint: String, singleLine: Boolean,
    saved: String? = Shared.of(state.targets, key).let { if (it.mixed) null else it.value.str().orEmpty() }, wrap: (String) -> JsonElement = { JsonPrimitive(it) },
) {
    val places = state.targets.map { it.environmentId to it.projectId }
    var draft by remember(saved, places) { mutableStateOf<String?>(null) }
    val organization = state.targets.lockedBy(key)
    fun save() {
        val text = draft?.trim() ?: return
        draft = null
        if (text != saved) scope.writeTyped(key, wrap(text), state.targets)
    }
    SaveOnLeaving(places) { save() }
    LaunchedEffect(places, state.mayWrite()) { scope.sendTyped(key, state.targets) }
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
        Text(organization?.let { stringResource(R.string.settings_managed_by, it) } ?: hint, Vita.type.small, Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp), color = Vita.colors.muted)
        if (organization == null && state.mayWrite()) {
            TextBox(
                draft ?: saved.orEmpty(), { draft = it }, if (saved == null) stringResource(R.string.settings_mixed_field, label) else label,
                Modifier.onFocusChanged { if (!it.isFocused) save() }, singleLine = singleLine,
            )
        } else {
            Text(saved ?: stringResource(R.string.settings_mixed), Vita.type.body, Modifier.padding(horizontal = 8.dp))
        }
    }
}

/** Every computer and how it is, the account that finds them, and what they do by themselves. */
@Composable
fun ComputersPage(onBack: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val open = openSettings()
    val graph = LocalGraph.current
    val corner = with(LocalDensity.current) { 16.dp.toPx() }
    val account by graph.connect.account.collectAsStateWithLifecycle()
    val connector = rememberLinkedConnector()
    val updates by remember(graph) { ServerUpdates.of(graph) }.state.collectAsStateWithLifecycle()
    ServerPage(stringResource(R.string.settings_group_machines), onBack) { state, scope ->
        item(key = "database") { DatabaseNotice(state.available.filter { it.config.can("databaseStorage") }) }
        section("computers") {
            state.machines.forEach { machine -> key(machine.id) { ComputerRow(machine) { open(SettingsPages.Computer + machine.id, null, it) } } }
            rememberLinkedElsewhere(state.machines).forEach { LinkedRow(it, connector) }
            OpenRow(stringResource(R.string.settings_add_machine)) { navigator.open(Route.Pair(), it, corner) }
        }
        serverUpdates(state.machines, updates)
        section("connect") {
            val now = account
            val signIn = when (now) {
                AccountState.Loading -> stringResource(R.string.settings_checking)
                AccountState.SignedOut -> stringResource(R.string.settings_sign_in)
                is AccountState.SignedIn -> now.account.email?.let(::masked) ?: now.account.name.orEmpty()
            }
            OpenRow(stringResource(R.string.settings_page_connect), signIn, enabled = now != AccountState.Loading, note = stringResource(R.string.settings_about_connect)) { open(SettingsPages.Connect, null, it) }
            if (state.machines.isNotEmpty()) OpenRow(stringResource(R.string.settings_sharing_title), note = stringResource(R.string.settings_sharing_about)) {
                open(SettingsPages.Access, null, it)
            }
        }
        if (state.machines.isNotEmpty()) onComputers(state, scope, setOf("continueThreadsAfterServerUpdate")) {
            section("behaviour") {
                Setting(Spot.Awake, state, scope)
                Setting(Spot.ContinueThreads, state, scope)
            }
            advanced {
                Section { Setting(Spot.AgentChecks, state, scope) }
                if (!state.projectSelected) Reports(state, scope)
            }
        }
    }
}

/** What agents tell the makers of T3 Code, which each computer decides for itself. */
@Composable
private fun Reports(state: ScopeState, scope: SettingsScope) {
    val offering = state.selected.filter { it.config.can("agentFeedback") }
    if (offering.isEmpty()) return
    Section(stringResource(R.string.settings_reports), stringResource(R.string.settings_feedback_note)) {
        offering.forEach { machine ->
            val organization = machine.policy?.takeIf { it.locks("agentFeedback") }?.organization
            val first = machine == offering.first()
            PickRow(
                machine.label,
                listOf(
                    Choice("off", stringResource(R.string.settings_off), stringResource(R.string.settings_feedback_off)),
                    Choice("on-request", stringResource(R.string.settings_feedback_ask), stringResource(R.string.settings_feedback_ask_detail)),
                    Choice("auto", stringResource(R.string.settings_feedback_auto), stringResource(R.string.settings_feedback_auto_detail)),
                ),
                machine.settings["agentFeedback"].obj()?.get("mode").str() ?: "on-request",
                note = organization?.let { stringResource(R.string.settings_managed_by, it) },
                enabled = organization == null && machine.may(Scope.SettingsWrite), modifier = if (first) Modifier.spot(Spot.Reports) else Modifier, unfolded = first && Spot.Reports.isAim(),
            ) { scope.writeTo(machine.id, change("agentFeedback", change("mode", JsonPrimitive(it)))) }
        }
    }
}

/** Android shows the clipboard contents unless the clip is marked sensitive. */
@Composable
fun rememberCopy(sensitive: Boolean = false): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, sensitive) {
        { text ->
            val clip = if (sensitive) secretClip(text) else ClipData.newPlainText(null, text)
            scope.launch { clipboard.setClipEntry(ClipEntry(clip)) }
        }
    }
}

/** [runCatching] that lets cancellation through. */
suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (error: kotlinx.coroutines.CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

/** Whether the note about experiments was put away. */
internal val LabsNoteRead = pref("labsNoteRead", false)

@Composable
fun LabsPage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    EachComputerPage(stringResource(R.string.settings_page_experiments), onBack) { state ->
        item(key = "warning") {
            val prefs = LocalGraph.current.prefs
            val read by prefs.state(LabsNoteRead)
            Reveal(!read) { Section { Text(stringResource(R.string.settings_labs_warning), Vita.type.small, Modifier.padding(horizontal = RowEdge, vertical = 13.dp), color = Vita.colors.muted); ValueRow(stringResource(R.string.settings_dismiss)) { prefs[LabsNoteRead] = true } } }
        }
        beta(state, Spot.ThreadGroups, "threadGroups", R.string.settings_labs_groups_detail, R.string.audit_labs_everywhere, R.string.audit_labs_groups_effect, resources)
        beta(state, Spot.FastCheckout, "fastWorktreeCheckout", R.string.settings_labs_fast_detail, R.string.audit_labs_new, R.string.audit_labs_fast_effect, resources)
        beta(state, Spot.Compaction, null, R.string.settings_labs_compaction_detail, R.string.audit_labs_everywhere, R.string.audit_labs_compaction_effect, resources)
        beta(state, Spot.OldSteps, "deleteOldToolCalls", R.string.settings_old_steps_detail, R.string.audit_labs_everywhere, R.string.audit_labs_steps_effect, resources)
    }
}

/** One switch per connected computer that has the feature, since each decides for itself. */
private fun LazyListScope.beta(state: ScopeState, spot: Spot, capability: String?, about: Int, reach: Int, effect: Int, resources: android.content.res.Resources) {
    val offering = state.available.filter { capability == null || it.config.can(capability) }
    if (offering.isNotEmpty()) section(spot.section, resources.getString(spot.title), listOf(about, reach, effect).joinToString("\n\n", transform = resources::getString)) {
        BetaRows(offering, spot, spot.section)
        BetaReset(offering, spot.section)
    }
}

/** Back to how T3 Code comes, which is off for every experiment. Only there while some computer that may be changed has it on. */
@Composable
private fun BetaReset(offering: List<Machine>, key: String) {
    val scope = rememberScopeOf()
    val on = offering.filter { it.settings[key].bool() == true && it.may(Scope.SettingsWrite) && it.policy?.locks(key) != true }
    Reveal(on.isNotEmpty()) {
        ValueRow(stringResource(R.string.audit_labs_reset), note = stringResource(R.string.audit_labs_reset_about, listed(on.map { it.label }))) {
            on.forEach { scope.writeTo(it.id, change(key, JsonPrimitive(false))) }
        }
    }
}

@Composable
internal fun BetaRows(offering: List<Machine>, spot: Spot, key: String) {
    val scope = rememberScopeOf()
    offering.forEach { machine ->
        val organization = machine.policy?.takeIf { it.locks(key) }?.organization
        SwitchRow(
            machine.label, machine.settings[key].bool() == true, organization?.let { stringResource(R.string.settings_managed_by, it) },
            enabled = organization == null && machine.may(Scope.SettingsWrite), modifier = if (machine == offering.first()) Modifier.spot(spot) else Modifier,
        ) { scope.writeTo(machine.id, change(key, JsonPrimitive(it))) }
    }
}
