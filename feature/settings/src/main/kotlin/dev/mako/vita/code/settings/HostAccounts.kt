package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Which account each address of a code host uses on [machine], and who gets another one. [found] is what the computer said of its sign-ins. */
@Composable
internal fun HostAccounts(machine: Machine, kind: String, tool: LoginTool, provider: JsonObject, enabled: Boolean, scan: suspend () -> Boolean) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val auth = provider["auth"].obj()
    val settings = machine.settings["sourceControlHosts"].obj()?.get(kind).obj()
    var busy by remember(machine.id, kind) { mutableStateOf(false) }
    // Where it went wrong, and how. No address stands for looking again.
    var problem by remember(machine.id, kind) { mutableStateOf<Pair<String?, String>?>(null) }
    val stored = savedHosts(machine.settings, kind)
    // What was saved shows at once, until the computer tells its settings anew.
    var sent by remember(machine.id, kind, stored) { mutableStateOf<JsonObject?>(null) }
    val manager = machine.policy?.takeIf { it.locks("sourceControlHosts") }?.organization
    val open = enabled && !busy && manager == null

    /** Goes on when the page is closed, like every other change of a setting. */
    fun run(host: String?, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        graph.scope.launch {
            attempt(work).onFailure { problem = host to (it.message ?: resources.getString(R.string.settings_tools_failed)) }
            busy = false
        }
    }

    fun save(host: String, change: (JsonObject) -> JsonObject) = run(host) {
        val connection = machine.connection
        val live = connection.config.value
        if (graph.environments.find(machine.id) !== connection || connection.link.value != Link.Online ||
            connection.permissionCheck.value != PermissionCheck.Idle || Scope.SettingsWrite.wire !in connection.scopes.value.orEmpty() ||
            live == null || ManagedPolicy.of(live)?.locks("sourceControlHosts") == true
        ) {
            navigator.toast(resources.getString(R.string.settings_cleanup_changed))
        } else {
            sent = changeHost(connection::call, kind, host, change)
        }
    }

    val projects = machine.projects.values.map { it.repositoryIdentity }
    val choices = remember(auth, stored, sent, projects) { hostChoices(kind, tool.overrides, sent ?: stored, auth, projects) }
    // An older server says nothing about accounts, and a page about them would only promise something.
    if (choices.isEmpty() && auth?.get("accounts").arr() == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (auth?.get("accounts").arr() != null) {
            Title(stringResource(R.string.settings_accounts))
            CardRows {
                ValueRow(
                    stringResource(R.string.accounts_scan), enabled = machine.ready && !busy,
                    note = if (choices.isEmpty()) stringResource(R.string.accounts_scan_detail, tool.login, machine.label) else null,
                ) {
                    run(null) {
                        if (!scan()) problem = null to resources.getString(R.string.settings_hosts_failed)
                    }
                }
            }
            Problem(problem?.takeIf { it.first == null }?.second)
        }
        choices.forEach { choice ->
            val host = choice.login.host
            key(host) {
                val priority = when {
                    settings?.get("tokens").obj()?.get(host).isSaved() -> stringResource(R.string.accounts_token_priority)
                    provider["appSignIn"].bool() == true && settings?.get("signIns").obj()?.get(host).isSaved() -> stringResource(R.string.accounts_app_priority)
                    choice.login.variable != null -> stringResource(R.string.accounts_variable, choice.login.variable)
                    else -> null
                }
                Address(choice, tool, open, manager, priority) { change -> save(host, change) }
                if (choice.showsRules) Overrides(choice, if (choices.size > 1) host else null, open && choice.enabled) { rule, name, account -> save(host) { it.withRule(rule, name, account) } }
                Problem(problem?.takeIf { it.first == host }?.second)
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, Vita.type.label, Modifier.padding(start = 12.dp, top = 8.dp).semantics { heading() }, color = Vita.colors.muted)

@Composable
private fun Address(choice: HostChoice, tool: LoginTool, enabled: Boolean, manager: String?, priority: String?, onChange: ((JsonObject) -> JsonObject) -> Unit) {
    val login = choice.login
    val byItself = login.active?.let { stringResource(R.string.accounts_active_as, tool.command, it) } ?: stringResource(R.string.accounts_active, tool.command)
    Title(login.host)
    CardRows {
        ToggleRow(stringResource(R.string.accounts_use), choice.enabled, enabled = enabled) { on -> onChange { it.withEnabled(on) } }
        if (login.usable.size == 1) ValueRow(stringResource(R.string.settings_account), login.usable.single())
        if (login.usable.size > 1) PickRow(
            stringResource(if (tool.overrides) R.string.accounts_default else R.string.settings_account),
            listOf(Choice<String?>(null, byItself)) + login.usable.map { Choice<String?>(it, it) }, choice.pinned, enabled = enabled && choice.enabled, open = false,
        ) { account -> onChange { it.withAccount(account) } }
        if (choice.stale) ValueRow(stringResource(R.string.accounts_use_active), enabled = enabled) { onChange { it.withAccount(null) } }
        login.broken.forEach { ValueRow(it.account, stringResource(R.string.accounts_broken), note = it.error ?: stringResource(R.string.accounts_broken_detail, tool.command)) }
    }
    val why = listOfNotNull(
        priority ?: if (choice.stale) stringResource(R.string.accounts_stale, tool.command) else null,
        manager?.let { stringResource(R.string.settings_managed_by, it) },
    )
    why.forEach { Text(it, Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted) }
}

/** Choosing a project never changes its account. The user picks the account in the second step. */
@Composable
private fun Overrides(choice: HostChoice, host: String?, enabled: Boolean, onChange: (RuleKind, String, String?) -> Unit) {
    val navigator = LocalNavigator.current
    val usable = choice.login.usable
    val remove = stringResource(R.string.accounts_override_remove)
    val signedOut = stringResource(R.string.accounts_override_stale)
    val add = stringResource(R.string.accounts_override_add)
    val kinds = mapOf(RuleKind.Owner to stringResource(R.string.accounts_owner), RuleKind.Repository to stringResource(R.string.accounts_repository))
    Title(host?.let { stringResource(R.string.accounts_overrides_on, it) } ?: stringResource(R.string.accounts_overrides))
    Text(stringResource(R.string.accounts_overrides_detail), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
    CardRows {
        choice.rules.forEach { rule ->
            key(rule.kind, rule.name.lowercase()) {
                val about = kinds.getValue(rule.kind)
                MenuRow(rule.name, rule.account, enabled = enabled, note = if (rule.account in usable) about else signedOut) {
                    val accounts = usable.map { account -> Act(account, chosen = account == rule.account) { if (account != rule.account) onChange(rule.kind, rule.name, account) } }
                    Menu(MenuHead(rule.name, about), groups = listOf(accounts, listOf(Act(remove, danger = true) { onChange(rule.kind, rule.name, null) })).filter { it.isNotEmpty() })
                }
            }
        }
        // Without a second account, or a project from there, there is nothing to add.
        ValueRow(
            add, enabled = enabled && usable.size > 1 && choice.candidates.isNotEmpty(),
            note = if (choice.candidates.isEmpty() && choice.rules.isEmpty()) stringResource(R.string.accounts_override_none) else null,
        ) {
            val projects = choice.candidates.map { Choice(it, it.second, kinds.getValue(it.first)) }
            navigator.sheet { close ->
                var target by remember { mutableStateOf<Pair<RuleKind, String>?>(null) }
                val selected = target
                BackHandler(selected != null) { target = null }
                if (selected == null) {
                    SheetChoices(add, projects, null) { target = it.value }
                } else {
                    val (kind, name) = selected
                    val current = choice.accountFor(kind, name)
                    val accounts = usable.map { Choice(it, it) }
                    SheetChoices(name, accounts, accounts.find { it.value == current }) {
                        onChange(kind, name, it.value)
                        close()
                    }
                }
            }
        }
    }
}
