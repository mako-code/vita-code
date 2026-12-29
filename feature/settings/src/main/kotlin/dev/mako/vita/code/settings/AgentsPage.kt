package dev.mako.vita.code.settings

import dev.mako.vita.code.ui.wholeNumbers
import dev.mako.vita.code.ui.NumberDial
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.content.res.Resources
import dev.mako.vita.code.ui.kit.ValueRow
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val DefaultInactiveDays = 7
private val Days = 1..90

fun change(key: String, value: JsonElement) = JsonObject(mapOf(key to value))

private val AgentKeys = setOf("defaultThreadEnvMode", "defaultRuntimeMode", "responseStreamingMode", "enableAgentBrowserAccess", "newWorktreesStartFromOrigin", "worktreeSubmodules", ModelSetting.Default.key, ModelSetting.Text.key, TitleInstructionsKey)

/** Who works for the user, what they may do and where, and what happens when a limit is reached. */
@Composable
fun AgentsPage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val open = openSettings()
    ServerPage(stringResource(R.string.settings_group_agents), onBack, scoped = true) { state, scope ->
        section("pages") {
            val agents = state.available.flatMap(::signedIn).distinct()
            OpenRow(stringResource(R.string.settings_accounts), note = agents.takeIf { it.isNotEmpty() }?.let(::listed)) { open(SettingsPages.Providers, null, it) }
            val tasks = state.available.mapNotNull { machine -> key(machine.id) { rememberTasks(machine) }?.getOrNull()?.tasks?.size }
            OpenRow(stringResource(R.string.settings_page_tasks), tasks.sum().takeIf { it > 0 }?.let { number(it.toDouble()) }) { open(SettingsPages.Tasks, null, it) }
            val tools = state.available.sumOf { it.settings["mcpServers"].obj()?.size ?: 0 }
            OpenRow(stringResource(R.string.settings_page_tools), if (tools == 0) stringResource(R.string.settings_help_none) else number(tools.toDouble()), note = stringResource(R.string.settings_about_tools)) { open(SettingsPages.Tools, null, it) }
        }
        onComputers(state, scope, AgentKeys) {
            // What a wrong choice can cost stands apart from how somebody likes to work.
            val differs = Shared.of(state.targets, "defaultRuntimeMode").mixed
            section("may", resources.getString(R.string.setup_agents_permissions), resources.getString(if (differs) R.string.setup_agents_differ else R.string.setup_agents_new)) {
                Setting(Spot.Permissions, state, scope)
                Setting(Spot.BrowserAccess, state, scope)
                val approvals = toolApprovals(state)
                if (approvals.isNotEmpty()) ToolApprovals(approvals, state, scope)
            }
            if (state.know(ModelSetting.Default.key) || state.know(ModelSetting.Fallback.key)) section("models", resources.getString(R.string.settings_models)) {
                ModelSettingRow(ModelSetting.Default, state, scope)
                ModelSettingRow(ModelSetting.Fallback, state, scope)
            }
            section("more", resources.getString(R.string.setup_agents_runs)) {
                Setting(Spot.Workspace, state, scope)
                Setting(Spot.FromRemote, state, scope)
                OpenRow(stringResource(R.string.worktrees_page), note = stringResource(R.string.worktrees_about)) { open(SettingsPages.Worktrees, null, it) }
            }
            if (state.offersTitles()) section("titles", resources.getString(R.string.settings_default_titles_group)) { TitleSettings(state, scope) }
            if (!state.projectSelected) section("limits", resources.getString(R.string.settings_limit_reached)) {
                Setting(Spot.AutoResume, state, scope)
                Setting(Spot.SnoozeLimited, state, scope)
            }
            advanced {
                Section {
                    Setting(Spot.Streaming, state, scope)
                    if (!state.projectSelected) Setting(Spot.Suggest, state, scope)
                    Setting(Spot.Submodules, state, scope)
                }
            }
        }
    }
}

/** The permission modes, with those above any computer's ceiling explained instead of offered. */
fun runtimeChoices(policies: List<ManagedPolicy>, text: Resources): List<Choice<String?>> = RuntimeModeChoice.all.mapIndexed { at, one ->
    val limit = policies.firstNotNullOfOrNull { policy ->
        val ceiling = RuntimeModeChoice.all.indexOfFirst { it.mode == policy.limits["maxRuntimeMode"].str() }
        if (ceiling in 0..<at) text.getString(R.string.settings_mode_limited, policy.organization, RuntimeModeChoice.all[ceiling].label) else null
    }
    Choice(one.mode, one.label, one.detail, limit)
}

internal val SettleKeys = setOf("sidebarAutoSettleOnMerge", "sidebarAutoSettleAfterDays", KeepPullsKey)

/** When threads are put aside by themselves. Where computers differ it says how, before one of them can be made the rule. */
@Composable
internal fun AutoSettle(state: ScopeState, scope: SettingsScope) {
    val merged = Shared.of(state.targets, "sidebarAutoSettleOnMerge")
    val after = Shared.of(state.targets, "sidebarAutoSettleAfterDays")
    val days = after.value.long()?.toInt()
    val dayLock = state.targets.lockedBy("sidebarAutoSettleAfterDays")
    val mergeLock = state.targets.lockedBy("sidebarAutoSettleOnMerge")
    val places = state.targets.map { it.environmentId to it.projectId }
    var dragged by remember(days, places) { mutableIntStateOf(days ?: DefaultInactiveDays) }
    val may = state.mayWrite()
    SwitchRow(
        stringResource(R.string.settings_settle_merged), if (merged.mixed) null else merged.value.bool() ?: true,
        mergeLock?.let { stringResource(R.string.settings_managed_by, it) }, may && mergeLock == null, Modifier.spot(Spot.SettleMerged),
    ) { scope.write(change("sidebarAutoSettleOnMerge", JsonPrimitive(it))) }
    SwitchRow(
        stringResource(R.string.settings_settle_idle), if (after.mixed) null else days != null,
        dayLock?.let { stringResource(R.string.settings_managed_by, it) }, may && dayLock == null, Modifier.spot(Spot.SettleInactive),
    ) { scope.write(change("sidebarAutoSettleAfterDays", if (it) JsonPrimitive(DefaultInactiveDays) else JsonNull)) }
    // The ruler passes many days on its way. Only the one it rests on is sent.
    fun save() { if (days != null && dragged != days) scope.writeTyped("sidebarAutoSettleAfterDays", JsonPrimitive(dragged), state.targets) }
    LaunchedEffect(dragged, places) {
        delay(400)
        save()
    }
    SaveOnLeaving(places) { save() }
    LaunchedEffect(places, may) { scope.sendTyped("sidebarAutoSettleAfterDays", state.targets) }
    Reveal(days != null) {
        val resources = LocalResources.current
        fun say(count: Int) = resources.getQuantityString(R.plurals.settings_after_days, count, count)
        val scale = remember { wholeNumbers(Days, 5) }
        NumberDial(
            stringResource(R.string.settings_settle_days), scale, dragged - Days.first, number(dragged.toDouble()), about = say(dragged), enabled = may && dayLock == null,
            describe = { say(it) }, onType = { dragged = it.roundToInt().coerceIn(Days) },
        ) { dragged = Days.first + it }
    }
    KeepPullsRow(state, scope)
    val (different, patch) = remember(state) { autoSettleDifferences(state.targets) }
    Reveal(different.isNotEmpty()) {
        val first = state.targets.firstOrNull() ?: return@Reveal
        Column(Modifier.padding(horizontal = RowEdge, vertical = 12.dp)) {
            val lines = state.targets.map { it.label to it.settles() }.distinct().map { (label, settles) -> stringResource(R.string.settings_help_on_computer, label, settles) }
            Text(lines.joinToString("\n"), Vita.type.small, color = Vita.colors.muted)
            Button(stringResource(R.string.settings_settle_like, first.label), Modifier.padding(top = 10.dp), Tone.Quiet, may && dayLock == null && mergeLock == null) { scope.write(patch) }
        }
    }
}

/** What one computer does by itself, such as "After merging · After 7 days". */
@Composable
private fun SettingsTarget.settles(): String {
    val merged = stringResource(R.string.settings_settle_merged).takeIf { effective["sidebarAutoSettleOnMerge"].bool() ?: true }
    val after = effective["sidebarAutoSettleAfterDays"].long()?.toInt()?.let { pluralStringResource(R.plurals.settings_after_days, it, it) }
    return listOfNotNull(merged, after).ifEmpty { listOf(stringResource(R.string.settings_off)) }.joinToString("  ·  ")
}

/** Web hosts whose pictures load in threads without a tap, kept on this phone, so each can be taken back. */
@Composable
internal fun AllowedPictureHosts() {
    val kept = PictureHosts.of(LocalContext.current)
    val shown by kept.shown.collectAsStateWithLifecycle()
    val hosts = shown.sorted()
    var open by rememberSaveable { mutableStateOf(false) }
    ValueRow(
        stringResource(R.string.settings_picture_hosts), if (hosts.isEmpty()) stringResource(R.string.settings_help_none) else number(hosts.size.toDouble()), Modifier.spot(Spot.PictureHosts),
        enabled = hosts.isNotEmpty(), note = stringResource(R.string.settings_picture_hosts_detail),
    ) { open = !open }
    Reveal(open) {
        CardRows {
            hosts.forEach { host -> AskRow(host, stringResource(R.string.settings_picture_host_ask, host), stringResource(R.string.settings_picture_host_yes), danger = false) { kept.askAgain(host) } }
        }
    }
}

internal class ToolApproval(val environmentId: String, val approval: JsonObject, val detail: String)

/** Tools the user once allowed for good, so they can be taken back. */
internal fun toolApprovals(state: ScopeState): List<ToolApproval> = state.targets.flatMap { target ->
    target.stored["codexMcpToolApprovals"].arr().orEmpty().mapNotNull { it.obj() }
        .filter { target.projectId == null || it["projectId"].str() == target.projectId }
        .map { approval ->
            val project = approval["projectId"].str()
            val group = state.groups.find { group -> group.members.any { it.environmentId == target.environmentId && it.project.id == project } }
            val local = group?.members.orEmpty().filter { it.environmentId == target.environmentId }
            val checkout = if (local.size > 1) local.find { it.project.id == project }?.project?.workspaceRoot else group?.label
            val instance = approval["instanceId"].str().orEmpty()
            val provider = target.stored["providerInstances"].obj()?.get(instance).obj()?.get("displayName").str() ?: if (instance == "codex") "Codex" else instance
            ToolApproval(target.environmentId, approval, listOfNotNull(checkout ?: project, provider, target.label).joinToString(" · "))
        }
}

@Composable
private fun ToolApprovals(approvals: List<ToolApproval>, state: ScopeState, scope: SettingsScope) {
    var open by rememberSaveable { mutableStateOf(false) }
    val work = androidx.compose.runtime.rememberCoroutineScope()
    fun revoke(entries: List<ToolApproval>) = work.launch {
        scope.send(entries.groupBy { it.environmentId }.map { (id, some) -> SettingsWrite(id, change("revokeCodexMcpToolApprovals", JsonArray(some.map { it.approval }))) })
    }
    fun may(entry: ToolApproval) = state.selected.find { it.id == entry.environmentId }?.may(Scope.SettingsWrite) == true
    val yes = stringResource(R.string.settings_revoke)
    ValueRow(stringResource(R.string.settings_always_allowed), pluralStringResource(R.plurals.settings_approvals_count, approvals.size, approvals.size), Modifier.spot(Spot.Approvals), note = stringResource(R.string.settings_always_allowed_detail)) { open = !open }
    Reveal(open) {
        CardRows {
            approvals.forEach { entry ->
                val tool = entry.approval["tool"].str().orEmpty()
                AskRow(tool, stringResource(R.string.settings_revoke_one, tool), yes, value = entry.detail, enabled = may(entry), danger = false) { revoke(listOf(entry)) }
            }
            if (approvals.size > 1) AskRow(stringResource(R.string.settings_revoke_all), stringResource(R.string.settings_revoke_all_title), stringResource(R.string.settings_revoke_all), enabled = approvals.all(::may)) { revoke(approvals) }
        }
    }
}
