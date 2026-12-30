package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private class HostField(val key: String, val label: Int, val hint: Int?, val secret: Boolean)

/** What this app can set up for a code host. All others only report how they are doing. */
private class HostSetup(val fields: List<HostField> = emptyList(), val host: String? = null, val variable: String = "", val newToken: ((String) -> String)? = null, val app: String? = null, val install: String? = null)

private val Setups = mapOf(
    "github" to HostSetup(
        host = "github.com", variable = "GH_TOKEN", newToken = { "https://$it/settings/personal-access-tokens/new" },
        app = "T3 Code for GitHub", install = "https://github.com/apps/t3-code-for-github/installations/new",
    ),
    "tanstack-source" to HostSetup(host = "source.tanstack.com", variable = "SRC_TOKEN", newToken = { "https://$it/settings/tokens" }),
    "bitbucket" to HostSetup(
        listOf(
            HostField("accessToken", R.string.settings_bitbucket_access, R.string.settings_bitbucket_access_hint, true),
            HostField("email", R.string.settings_bitbucket_email, R.string.settings_bitbucket_email_hint, false),
            HostField("apiToken", R.string.settings_bitbucket_api, R.string.settings_bitbucket_api_hint, true),
        ),
    ),
    "gitcafe" to HostSetup(listOf(HostField("token", R.string.settings_token, R.string.settings_gitcafe_hint, true))),
)

/** Reads an optional value, which the server wraps and other places leave plain. */
private fun JsonElement?.option(): String? = str() ?: obj()?.takeIf { it["_tag"].str() == "Some" }?.get("value").str()

private val JsonObject?.filled: Boolean get() = this != null

/** A secret is never sent back. A marker in its place says that one is saved. */
internal fun JsonElement?.isSaved(): Boolean = if (this is JsonPrimitive) !str().isNullOrEmpty() else obj().filled

/** Projects, where their code and issues live, and what happens to branches. */
@Composable
fun CodePage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val open = openSettings()
    ServerPage(stringResource(R.string.settings_page_code), onBack, scoped = true) { state, scope ->
        // Accounts of hosts and trackers belong to a computer, whatever the settings below apply to.
        val every = state.copy(projectKey = null, selectedIds = null)
        section("pages") {
            OpenRow(stringResource(R.string.settings_page_projects), every.offered.size.takeIf { it > 0 }?.let { number(it.toDouble()) }) { open(SettingsPages.Projects, null, it) }
            OpenRow(stringResource(R.string.settings_hosts), every.where(), note = stringResource(R.string.settings_about_hosts)) { open(SettingsPages.Hosts, null, it) }
            OpenRow(stringResource(R.string.settings_trackers), every.where(), note = stringResource(R.string.settings_about_trackers)) { open(SettingsPages.Trackers, null, it) }
        }
        onComputers(state, scope, setOf("defaultAutoPull", "removeAgentCreditsOnMerge", "branchNamingMode", "branchNamePrefix", "branchNameInstructions") + WritingKeys) {
            section("behaviour", resources.getString(R.string.settings_branches)) {
                Setting(Spot.AutoPull, state, scope)
                MergeMethodRow(state, scope)
                Setting(Spot.Credits, state, scope)
                BranchNames(state, scope)
            }
            writing(resources, state, scope)
            advanced { Section(state.where()) {
                BaseFolderSetting(state, scope)
                Setting(Spot.HostFolders, state, scope)
            } }
        }
        section("phone", resources.getString(R.string.audit_phone_group)) {
            OpenRow(stringResource(Spot.Grouping.title), Spot.Grouping.value(state), note = stringResource(R.string.audit_grouping_about)) { open(Spot.Grouping.link, null, it) }
        }
    }
}

@Composable
fun HostsPage(onBack: (() -> Unit)?) = EachComputerPage(stringResource(R.string.settings_hosts), onBack) { state ->
    state.available.forEach { machine -> item(key = "hosts:${machine.id}") { CodeHosts(machine, state.available.size > 1) } }
    away(state)
}

@Composable
fun TrackersPage(onBack: (() -> Unit)?) = EachComputerPage(stringResource(R.string.settings_trackers), onBack) { state ->
    val able = state.available.filter { it.config.can("issues") }
    able.forEach { machine -> item(key = "trackers:${machine.id}") { Trackers(machine, state.available.size > 1) } }
    if (able.isEmpty()) item(key = "old") { Note(stringResource(R.string.settings_trackers_old)) }
    away(state)
}

/** Computers that can't be asked now. Without them here a lost connection would look like nothing set up. */
private fun LazyListScope.away(state: ScopeState) {
    val away = state.machines - state.available.toSet()
    if (away.isNotEmpty()) section("away") {
        away.forEach { ValueRow(it.label, stringResource(if (it.pending) R.string.settings_checking else R.string.settings_tracker_off), note = if (it.pending) null else stringResource(R.string.audit_away)) }
    }
}

@Composable
private fun BranchNames(state: ScopeState, scope: SettingsScope) {
    Setting(Spot.BranchNames, state, scope)
    val mode = Shared.of(state.targets, "branchNamingMode").value.str()
    Reveal(mode == "static") {
        DraftField(state, scope, "branchNamePrefix", stringResource(R.string.settings_branch_prefix), stringResource(R.string.settings_branch_prefix_hint), singleLine = true)
    }
    Reveal(mode == "custom") {
        DraftField(state, scope, "branchNameInstructions", stringResource(R.string.settings_branch_instructions), stringResource(R.string.settings_branch_instructions_hint), singleLine = false)
    }
}

private fun Machine.offers(kind: String): Boolean = settings["offeredSourceControlProviders"].obj()?.get(kind).bool() ?: (kind == "github")

/** The hosts in use come first. All others wait behind one row, since most people never need them. */
/** The page and its open sheet share one discovery result. A late reply cannot undo a newer scan. */
private class HostDiscovery(private val machine: Machine) {
    var result by mutableStateOf<Result<List<JsonObject>>?>(null)
        private set
    private var sequence = 0

    fun current(host: JsonObject): JsonObject = result?.getOrNull()?.find { it.kind == host.kind } ?: host

    suspend fun refresh(accountsFor: String? = null): Boolean {
        val request = ++sequence
        val read = attempt {
            machine.connection.call("server.discoverSourceControl").obj()?.get("sourceControlProviders").arr().orEmpty().mapNotNull { it.obj() }
        }
        if (request != sequence) return true
        if (accountsFor != null && read.getOrNull()?.find { it.kind == accountsFor }?.get("auth").obj()?.get("accounts").arr() == null) return false
        if (read.isSuccess || result?.isSuccess != true) result = read
        return read.isSuccess
    }
}

@Composable
private fun CodeHosts(machine: Machine, several: Boolean) {
    var reads by remember { mutableIntStateOf(0) }
    val discovery = remember(machine.connection) { HostDiscovery(machine) }
    LaunchedEffect(discovery, machine.settings["sourceControlHosts"], reads) { discovery.refresh() }
    val result = discovery.result
    // Which ones are in use is settled when the page opens, so that a host does not jump away under the finger.
    val used = remember(machine.id, result?.isSuccess) { result?.getOrNull().orEmpty().filter { machine.offers(it.kind) || it["auth"].obj()?.get("status").str() == "authenticated" }.map { it.kind }.toSet() }
    val (first, others) = result?.getOrNull().orEmpty().partition { it.kind in used }
    Section(machine.label.takeIf { several }, stringResource(R.string.settings_hosts_note)) {
        if (result == null) LoadingRows(2)
        if (result?.isFailure == true) LinkRow(stringResource(R.string.settings_hosts_failed), detail = result.exceptionOrNull()?.message) { reads++ }
        first.forEach { HostRow(machine, it, discovery) { reads++ } }
        if (others.isNotEmpty()) Unfolding(stringResource(R.string.settings_hosts_other), number(others.size.toDouble()), listed(others.map { it.label })) { others.forEach { HostRow(machine, it, discovery) { reads++ } } }
    }
}

private val JsonObject.kind: String get() = this["kind"].str().orEmpty()
private val JsonObject.label: String get() = this["label"].str() ?: kind

@Composable
private fun HostRow(machine: Machine, host: JsonObject, discovery: HostDiscovery, onChanged: () -> Unit) {
    val navigator = LocalNavigator.current
    ValueRow(host.label, onOff(machine.offers(host.kind)), note = "${host.standing()} · ${machine.label}") { navigator.sheet { HostSheet(machine, discovery.current(host), Setups[host.kind], discovery, onChanged) } }
}

/** How a host stands, in a few words. What has to be done about it is said on its own page. */
@Composable
private fun JsonObject.standing(): String = when {
    this["status"].str() != "available" -> stringResource(R.string.settings_not_installed)
    this["auth"].obj()?.get("status").str() == "authenticated" -> this["auth"].obj()?.get("account").option()?.let { stringResource(R.string.settings_host_as, it) } ?: stringResource(R.string.settings_signed_in)
    this["auth"].obj()?.get("status").str() == "unauthenticated" -> stringResource(R.string.settings_not_signed_in)
    else -> stringResource(R.string.settings_host_unknown)
}

@Composable
private fun JsonObject.summary(): String {
    val auth = this["auth"].obj()
    val hint = this["installHint"].str().orEmpty()
    val detail = auth?.get("detail").option()
    val account = auth?.get("account").option()
    return when {
        this["status"].str() != "available" -> stringResource(R.string.settings_host_missing, hint)
        auth?.get("status").str() == "authenticated" -> account?.let { stringResource(R.string.settings_host_as, it) } ?: detail ?: stringResource(R.string.settings_signed_in)
        auth?.get("status").str() == "unauthenticated" -> when {
            this["executable"].str() == null -> hint
            auth?.get("accounts").arr().orEmpty().any { it.obj()?.get("authenticated").bool() == true } -> detail ?: stringResource(R.string.settings_host_all_off)
            else -> stringResource(R.string.settings_not_signed_in)
        }
        else -> detail ?: stringResource(R.string.settings_host_unknown)
    }
}

/** A server marks a command for its computer like code in a text. */
private val Command = Regex("`([^`\\n]+)`")

@Composable
private fun HostSheet(machine: Machine, host: JsonObject, setup: HostSetup?, discovery: HostDiscovery, onSaved: () -> Unit) {
    val kind = host["kind"].str().orEmpty()
    // The page behind may be older than what was saved here a moment ago, so this follows the computer itself.
    val scope = rememberScopeOf()
    val state by scope.observe()
    val live = state.machines.find { it.id == machine.id } ?: machine
    val saved = live.settings["sourceControlHosts"].obj()?.get(kind).obj()
    val writes = live.ready && live.may(Scope.SettingsWrite)
    val work = rememberCoroutineScope()
    val openPage = rememberOpenPage()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun save(patch: JsonObject, then: () -> Unit) {
        busy = true
        problem = null
        work.launch {
            attempt { live.connection.call("server.updateSettings", change("patch", change("sourceControlHosts", change(kind, patch)))) }.onSuccess { then(); onSaved() }.onFailure { problem = it.message }
            busy = false
        }
    }
    SettingSheet(host["label"].str() ?: kind) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val says = listOfNotNull(live.label, host.summary(), host["version"].option()).joinToString("  ·  ")
            Text(says.replace("`", ""), Vita.type.body, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
            CardRows {
                val copy = rememberCopy()
                Command.findAll(says).map { it.groupValues[1] }.distinct().forEach { command -> ValueRow(command, stringResource(R.string.settings_copy)) { copy(command) } }
                ToggleRow(stringResource(R.string.settings_host_offer), live.offers(kind), enabled = writes, note = stringResource(R.string.settings_host_offer_detail)) { on ->
                    problem = null
                    work.launch { attempt { live.connection.call("server.updateSettings", change("patch", change("offeredSourceControlProviders", change(kind, JsonPrimitive(on))))) }.onFailure { problem = it.message } }
                }
            }
            if (host["status"].str() == "available") RepositoryCheck(live, kind)
            if (!writes) Text(stringResource(R.string.settings_read_only), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
            if (host["status"].str() == "available") LoginTools[kind]?.let { tool ->
                HostAccounts(live, kind, tool, host, writes && !busy) { discovery.refresh(kind) }
            }
            if (setup != null) {
                if (host["appSignIn"].bool() == true && setup.app != null && setup.host != null) AppSignIn(live, kind, setup, saved, writes && !busy, { patch, then -> save(patch, then) }) { onSaved() }
                if (setup.newToken != null && setup.host != null) {
                    val tokens = saved?.get("tokens").obj() ?: JsonObject(emptyMap())
                    var address by remember { mutableStateOf(setup.host) }
                    var token by remember { mutableStateOf("") }
                    val target = address.trim().lowercase()
                    val names = tokens.filterValues { it.isSaved() }.keys
                    Text(stringResource(R.string.settings_token), Vita.type.label, Modifier.padding(start = 12.dp, top = 8.dp), color = Vita.colors.muted)
                    Text(
                        if (names.isEmpty()) stringResource(R.string.settings_token_none, setup.variable) else stringResource(R.string.settings_token_saved, listed(names)),
                        Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted,
                    )
                    TextBox(address, { address = it }, stringResource(R.string.settings_host))
                    SecretBox(token, stringResource(if (target in names) R.string.settings_token_replace else R.string.settings_token), true) { token = it }
                    // The whole map goes back. The markers in it keep the other tokens as they are.
                    fun store(value: String) = save(change("tokens", JsonObject(tokens + (target to JsonPrimitive(value))))) { token = "" }
                    Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth(), enabled = writes && !busy && target.isNotEmpty() && token.isNotBlank()) { store(token.trim()) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(stringResource(R.string.settings_token_create), tone = Tone.Quiet) { openPage(setup.newToken.invoke(target.ifEmpty { setup.host })) }
                        if (target in names) Button(stringResource(R.string.settings_machine_remove_action), tone = Tone.Quiet, enabled = writes && !busy) { store("") }
                    }
                }
                if (setup.fields.isNotEmpty()) {
                    var typed by remember { mutableStateOf(emptyMap<String, String>()) }
                    setup.fields.forEach { field ->
                        val label = stringResource(field.label)
                        val old = saved?.get(field.key)
                        val name = if (field.secret && old.isSaved()) stringResource(R.string.settings_saved_replace, label) else if (!field.secret && !old.str().isNullOrEmpty()) old.str().orEmpty() else label
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (field.secret) SecretBox(typed[field.key].orEmpty(), name, true) { typed = typed + (field.key to it) }
                            else TextBox(typed[field.key].orEmpty(), { typed = typed + (field.key to it) }, name)
                            field.hint?.let { Text(stringResource(it), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted) }
                        }
                    }
                    val changed = typed.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
                    Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth(), enabled = writes && !busy && changed.isNotEmpty()) { save(JsonObject(changed.mapValues { JsonPrimitive(it.value) })) { typed = emptyMap() } }
                    if (setup.fields.any { saved?.get(it.key).isSaved() }) {
                        Button(stringResource(R.string.settings_machine_remove_action), Modifier.fillMaxWidth(), Tone.Quiet, writes && !busy) { save(JsonObject(setup.fields.associate { it.key to JsonPrimitive("") })) { typed = emptyMap() } }
                    }
                }
            }
            Problem(problem)
        }
    }
}

@Composable
internal fun rememberScopeOf(): SettingsScope {
    val graph = dev.mako.vita.code.ui.LocalGraph.current
    return remember(graph) { SettingsScope.of(graph) }
}

/** Signs in through the host's own app with a short code. The computer finishes it even if the phone is put away. */
@Composable
private fun AppSignIn(machine: Machine, kind: String, setup: HostSetup, saved: JsonObject?, enabled: Boolean, onSave: (JsonObject, () -> Unit) -> Unit, onSignedIn: () -> Unit) {
    val host = setup.host.orEmpty()
    val signIns = saved?.get("signIns").obj() ?: JsonObject(emptyMap())
    val signedIn = signIns[host].isSaved()
    val copy = rememberCopy(sensitive = true)
    val openPage = rememberOpenPage()
    val work = rememberCoroutineScope()
    val input = buildJsonObject { put("provider", kind); put("host", host) }
    var prompt by remember { mutableStateOf<JsonObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    if (signedIn) {
        Text(stringResource(R.string.settings_app_signed_in, setup.app.orEmpty()), Vita.type.row, Modifier.padding(horizontal = 12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(stringResource(R.string.settings_app_install), tone = Tone.Quiet) { openPage(setup.install.orEmpty()) }
            Button(stringResource(R.string.settings_sign_out), tone = Tone.Quiet, enabled = enabled) { onSave(change("signIns", JsonObject(signIns + (host to JsonPrimitive("")))), {}) }
        }
        return
    }
    val code = prompt
    if (code == null) {
        Button(stringResource(R.string.settings_app_sign_in, setup.app.orEmpty()), Modifier.fillMaxWidth(), enabled = enabled && !busy) {
            busy = true
            problem = null
            work.launch {
                attempt { machine.connection.call("sourceControl.signInStart", input).obj() }.onSuccess { started ->
                    prompt = started
                    copy(started?.get("userCode").str().orEmpty())
                    val ended = attempt { machine.connection.call("sourceControl.signInWait", input) }
                    // A cancelled or newer attempt has nothing more to say.
                    if (prompt === started) {
                        prompt = null
                        ended.onSuccess { onSignedIn() }.onFailure { problem = it.message }
                    }
                }.onFailure { problem = it.message }
                busy = false
            }
        }
        Text(stringResource(R.string.settings_app_why), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
    } else {
        Text(stringResource(R.string.settings_app_code, setup.app.orEmpty()), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
        SelectionContainer { Text(code["userCode"].str().orEmpty(), Vita.type.headline.copy(fontFamily = Vita.type.code.fontFamily), Modifier.padding(horizontal = 12.dp)) }
        Button(stringResource(R.string.settings_app_open), Modifier.fillMaxWidth()) { openPage(code["verificationUri"].str()?.takeIf { it.startsWith("https://") }.orEmpty()) }
        Button(stringResource(R.string.settings_cancel), Modifier.fillMaxWidth(), Tone.Quiet) {
            prompt = null
            work.launch { attempt { machine.connection.call("sourceControl.signInCancel", input) } }
        }
    }
    Problem(problem)
}

/** One account of an issue tracker such as Linear or Jira. */
internal class Tracker(val json: JsonObject) {
    val kind = json["tracker"].str().orEmpty()
    val account = json["accountId"].str()
    val name = json["displayName"].str() ?: kind
    val noun = json["scopeNoun"].str().orEmpty()
    val connected = json["connected"].bool() == true
    val user = json["account"].str()
    val credential = json["credential"].obj()
    val scopes = json["scopes"].arr().orEmpty().mapNotNull { it.obj() }.map { it["key"].str().orEmpty() to it["name"].str().orEmpty() }

    fun owns(binding: JsonObject?): Boolean = binding != null && binding["tracker"].str() == kind && binding["accountId"].str() == account
}

private class TrackerList(val trackers: List<Tracker>, val bindings: Map<String, JsonObject>)

private suspend fun readTrackers(machine: Machine): TrackerList {
    val all = machine.connection.call("issueTrackers.list").obj()
    val more = all?.get("accounts").arr().orEmpty().mapNotNull { it.obj()?.let(::Tracker) }
    val bindings = all?.get("bindings").obj().orEmpty() + all?.get("accountBindings").obj().orEmpty()
    return TrackerList(
        all?.get("trackers").arr().orEmpty().mapNotNull { it.obj()?.let(::Tracker) }.flatMap { first -> listOf(first) + more.filter { it.kind == first.kind } },
        bindings.mapNotNull { (project, binding) -> binding.obj()?.let { project to it } }.toMap(),
    )
}

/** The first scope keeps its place, because agents file new issues in it. */
internal fun trackerBinding(kind: String, account: String?, now: List<String>, wanted: List<String>): JsonElement {
    val order = now.filter { it in wanted } + wanted.filter { it !in now }
    if (order.isEmpty()) return JsonNull
    return buildJsonObject {
        put("tracker", kind)
        account?.let { put("accountId", it) }
        put("scope", order.first())
        if (order.size > 1) put("additionalScopes", JsonArray(order.drop(1).map(::JsonPrimitive)))
    }
}

private fun JsonObject.boundScopes(): List<String> = listOfNotNull(this["scope"].str()) + this["additionalScopes"].arr().orEmpty().mapNotNull { it.str() }

@Composable
private fun Trackers(machine: Machine, several: Boolean) {
    val navigator = LocalNavigator.current
    var reads by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<TrackerList>?>(null) }
    LaunchedEffect(machine.id, reads) { attempt { readTrackers(machine) }.let { if (it.isSuccess || answer == null) answer = it } }
    val result = answer
    if (result?.getOrNull()?.trackers?.isEmpty() == true) return
    Rows(title = machine.label.takeIf { several }) {
        if (result == null) LoadingRows(2)
        if (result?.isFailure == true) LinkRow(stringResource(R.string.settings_trackers_failed), detail = result.exceptionOrNull()?.message) { answer = null; reads++ }
        val list = result?.getOrNull() ?: return@Rows
        list.trackers.forEach { tracker ->
            val linked = list.bindings.values.count { tracker.owns(it) }
            val status = when {
                !tracker.connected -> stringResource(R.string.settings_tracker_off)
                tracker.user == null -> tracker.json["detail"].str() ?: stringResource(R.string.settings_tracker_rejected)
                linked == 0 -> stringResource(R.string.settings_tracker_unlinked, tracker.user)
                else -> pluralStringResource(R.plurals.settings_tracker_linked, linked, tracker.user, linked)
            }
            ValueRow(listOfNotNull(tracker.name, tracker.json["workspace"].str()).joinToString("  ·  "), status) {
                navigator.sheet { TrackerSheet(machine, tracker.kind, tracker.account, list) { reads++ } }
            }
        }
    }
}

@Composable
private fun TrackerSheet(machine: Machine, kind: String, account: String?, first: TrackerList, onChanged: () -> Unit) {
    val navigator = LocalNavigator.current
    val work = rememberCoroutineScope()
    var list by remember { mutableStateOf(first) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val writes = machine.may(Scope.SettingsWrite)
    val tracker = list.trackers.find { it.kind == kind && it.account == account }
    fun run(method: String, input: JsonObject, then: () -> Unit = {}) {
        if (busy) return
        busy = true
        problem = null
        work.launch {
            attempt { machine.connection.call(method, input) }.onSuccess { then() }.onFailure { problem = it.message }
            attempt { readTrackers(machine) }.onSuccess { list = it }
            onChanged()
            busy = false
        }
    }
    SettingSheet(tracker?.name ?: kind) {
        if (tracker == null) {
            Note(stringResource(R.string.settings_tracker_off))
            return@SettingSheet
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Rows(Modifier.padding(bottom = 12.dp)) {
                ValueRow(stringResource(R.string.audit_computer), machine.label)
                tracker.json["workspace"].str()?.let { ValueRow(stringResource(R.string.audit_workspace), it) }
            }
            TrackerForm(tracker, tracker.connected, !busy && writes) { token, fields, then ->
                run("issueTrackers.connect", buildJsonObject {
                    put("tracker", kind)
                    put("token", token?.let(::JsonPrimitive) ?: JsonNull)
                    account?.let { put("accountId", it) }
                    if (token != null && fields.isNotEmpty()) put("fields", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
                }, then)
            }
            if (tracker.user != null && (tracker.scopes.isNotEmpty() || list.bindings.values.any(tracker::owns))) {
                Rows(Modifier.padding(top = 8.dp), stringResource(R.string.settings_tracker_projects)) { machine.projects.values.sortedBy { it.title.lowercase() }.forEach { project ->
                    val now = list.bindings[project.id]?.takeIf(tracker::owns)?.boundScopes().orEmpty()
                    val names = now.joinToString { key -> tracker.scopes.find { it.first == key }?.second ?: key }
                    ValueRow(project.title, names.ifEmpty { stringResource(R.string.settings_tracker_none) }, enabled = writes && !busy) {
                        navigator.sheet { close ->
                            ScopePicker(tracker, project.title, now) { wanted ->
                                close()
                                val binding = trackerBinding(kind, account, now, wanted)
                                if (wanted.toSet() != now.toSet()) run("issueTrackers.bindProject", buildJsonObject {
                                    put("projectId", project.id)
                                    put("binding", binding)
                                    if (binding is JsonNull && account != null) put("accountId", account)
                                })
                            }
                        }
                    }
                } }
                Note(stringResource(R.string.settings_tracker_projects_note))
            }
            val linked = machine.projects.values.filter { tracker.owns(list.bindings[it.id]) }.sortedBy { it.title.lowercase() }
            if (linked.isNotEmpty()) TrackerCheck(machine, tracker.kind, tracker.account, linked)
            val canAdd = account == null && (tracker.connected || list.trackers.any { it.kind == kind && it.account != null }) && machine.config.can("issueTrackerAccounts")
            if (canAdd) {
                Text(stringResource(R.string.settings_tracker_another), Vita.type.label, Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp), color = Vita.colors.muted)
                TrackerForm(tracker, false, !busy && writes) { token, fields, then ->
                    run("issueTrackers.connect", buildJsonObject {
                        put("tracker", kind)
                        put("token", token?.let(::JsonPrimitive) ?: JsonNull)
                        put("addAccount", true)
                        if (fields.isNotEmpty()) put("fields", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
                    }, then)
                }
            }
            Problem(problem)
        }
    }
}

@Composable
internal fun TrackerForm(tracker: Tracker, replacing: Boolean, enabled: Boolean, onSubmit: (String?, Map<String, String>, () -> Unit) -> Unit) {
    val openPage = rememberOpenPage()
    val fields = tracker.credential?.get("fields").arr().orEmpty().mapNotNull { it.obj() }
    val label = tracker.credential?.get("label").str().orEmpty()
    var token by remember { mutableStateOf("") }
    var typed by remember(replacing) { mutableStateOf(if (replacing) tracker.json["fields"].obj().orEmpty().mapValues { it.value.str().orEmpty() } else emptyMap()) }
    val complete = fields.all { !typed[it["key"].str()].isNullOrBlank() }
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.forEach { field ->
            val key = field["key"].str().orEmpty()
            TextBox(typed[key].orEmpty(), { typed = typed + (key to it) }, field["label"].str().orEmpty())
        }
        SecretBox(token, if (replacing) stringResource(R.string.settings_saved_replace, label) else label, true) { token = it }
        Button(stringResource(if (replacing) R.string.settings_replace else R.string.settings_pair_connect), Modifier.fillMaxWidth(), enabled = enabled && token.isNotBlank() && complete) {
            onSubmit(token.trim(), fields.associate { it["key"].str().orEmpty() to typed[it["key"].str()].orEmpty().trim() }) { token = "" }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tracker.credential?.get("helpUrl").str()?.takeIf { it.startsWith("https://") }?.let { url -> Button(stringResource(R.string.settings_token_create), tone = Tone.Quiet) { openPage(url) } }
            if (replacing) Button(stringResource(R.string.settings_disconnect), tone = Tone.Quiet, enabled = enabled) { onSubmit(null, emptyMap()) {} }
        }
    }
}

private const val MostScopes = 251

@Composable
internal fun ScopePicker(tracker: Tracker, project: String, now: List<String>, onDone: (List<String>) -> Unit) {
    var wanted by remember { mutableStateOf(now) }
    SettingSheet(null) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(project, Vita.type.title, Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp).semantics { heading() })
            Rows {
                (tracker.scopes + now.filter { key -> tracker.scopes.none { it.first == key } }.map { it to it }).forEach { (key, name) ->
                    ToggleRow(name, key in wanted, enabled = key in wanted || wanted.size < MostScopes, note = key.takeIf { it != name }) { wanted = if (it) wanted + key else wanted - key }
                }
            }
        }
        Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp)) { onDone(wanted) }
    }
}
