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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.isChatGptMethod
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

private fun Machine.canHelpSignIn() = ready && may(Scope.ProvidersManage) &&
    allowedDrivers()?.contains("codex") != false && connection.providerSession() != null

private fun SettingsScope.sameAccount(opened: Machine, account: ServerProvider): Boolean {
    val now = live(opened) ?: return false
    val current = now.agent(account.instanceId) ?: return false
    return current.driver == "codex" && current.enabled && current.installed && current.setup?.canAuthenticate == true &&
        current.displayName == account.displayName && current.auth == account.auth &&
        now.instance(account.instanceId) == opened.instance(account.instanceId)
}

/** A sign-in in a browser on a different linked computer, for a remote ChatGPT account. */
@Composable
internal fun TransferRow(opened: Machine, account: ServerProvider, methods: List<JsonObject>) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    if (!opened.canHelpSignIn() || state.available.none { it.id != opened.id && it.canHelpSignIn() }) return
    val choices = methods.mapNotNull {
        val id = it["id"].str()?.takeIf(String::isChatGptMethod) ?: return@mapNotNull null
        id to (it["name"].str()?.takeIf(String::isNotBlank) ?: "ChatGPT")
    }.distinctBy { it.first }
    if (choices.isEmpty()) return
    val navigator = LocalNavigator.current
    LinkRow(stringResource(R.string.transfer_another), detail = account.agentName) {
        navigator.sheet { close -> Transfer(opened, account, choices, close) }
    }
}

@Composable
private fun Transfer(opened: Machine, account: ServerProvider, choices: List<Pair<String, String>>, close: () -> Unit) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    var method by remember { mutableStateOf(choices.singleOrNull()?.first) }
    var helper by remember { mutableStateOf<Machine?>(null) }
    val selected = method
    val source = helper
    val helpers = state.available.filter { it.id != opened.id && it.canHelpSignIn() }
    ScrollableSettingSheet(stringResource(R.string.transfer_target, account.agentName, opened.label)) {
        when {
            source != null && selected != null -> TransferAttempt(scope, opened, account, selected, source, close)
            !scope.sameAccount(opened, account) || !opened.canHelpSignIn() || helpers.isEmpty() -> {
                Problem(stringResource(R.string.settings_models_changed))
                Rows { ValueRow(stringResource(R.string.settings_back), onClick = close) }
            }
            selected == null -> {
                Rows { for ((id, name) in choices) LinkRow(name) { method = id } }
            }
            else -> {
                val back = { if (choices.size > 1) method = null else close() }
                BackHandler(onBack = back)
                Note(stringResource(R.string.transfer_trust))
                Rows(Modifier.padding(top = 12.dp)) {
                    for (machine in helpers) key(machine.id) {
                        val sameName = helpers.count { it.label == machine.label } > 1 || opened.label == machine.label
                        LinkRow(machine.label, detail = machine.id.takeIf { sameName }) { helper = machine }
                    }
                }
                Rows(Modifier.padding(top = 12.dp)) { ValueRow(stringResource(R.string.settings_back), onClick = back) }
            }
        }
    }
}

private sealed interface TransferStep {
    object Waiting : TransferStep
    class Browser(val link: String) : TransferStep
    class Confirm(val email: String?, val accepted: CompletableDeferred<Unit>) : TransferStep
    object Importing : TransferStep
    object Failed : TransferStep
    object Done : TransferStep
}

@Composable
private fun TransferAttempt(
    scope: SettingsScope,
    destination: Machine,
    account: ServerProvider,
    method: String,
    helper: Machine,
    close: () -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    var step by remember { mutableStateOf<TransferStep>(TransferStep.Waiting) }
    val id = account.instanceId
    LaunchedEffect(retry) {
        step = TransferStep.Waiting
        val outcome = attempt {
            withTimeoutOrNull(5 * 60_000L) {
                val target = requireNotNull(destination.connection.providerSession())
                val source = requireNotNull(helper.connection.providerSession())
                fun checkBoth() {
                    check(target.current && source.current && scope.sameAccount(destination, account) &&
                        helper.id != destination.id && scope.live(helper)?.canHelpSignIn() == true)
                }
                checkBoth()
                val expected = target.reconnect(id, method)
                checkBoth()
                // No credentials are placed into composition state, an Intent, a log, or the clipboard.
                val profile = source.signInFor(destination.id, id, expected) { page ->
                    checkBoth()
                    step = if (page == null) TransferStep.Waiting else TransferStep.Browser(page.forOtherBrowser())
                }
                checkBoth()
                val agreed = CompletableDeferred<Unit>()
                step = TransferStep.Confirm(profile.email, agreed)
                agreed.await()
                checkBoth()
                step = TransferStep.Importing
                target.importAccount(id, profile)
                true
            }
        }
        step = if (outcome.getOrNull() == true) TransferStep.Done else TransferStep.Failed
    }
    when (val current = step) {
        TransferStep.Waiting, TransferStep.Importing -> Note(stringResource(R.string.settings_signing_in))
        is TransferStep.Browser -> {
            Note(stringResource(R.string.transfer_paste, helper.label))
            val copy = rememberCopy(sensitive = true)
            Rows(Modifier.padding(top = 12.dp)) {
                ValueRow(stringResource(R.string.transfer_copy)) { copy(current.link) }
            }
        }
        is TransferStep.Confirm -> {
            var revealed by remember(current) { mutableStateOf(false) }
            Note(stringResource(R.string.transfer_replace, destination.label))
            Rows(Modifier.padding(top = 12.dp)) {
                current.email?.let { email ->
                    ValueRow(stringResource(R.string.settings_account), if (revealed) email else masked(email)) { revealed = !revealed }
                }
                ValueRow(stringResource(R.string.transfer_confirm, destination.label)) { current.accepted.complete(Unit) }
            }
        }
        TransferStep.Failed -> {
            Problem(stringResource(R.string.transfer_incomplete))
            Rows(Modifier.padding(top = 12.dp)) { ValueRow(stringResource(R.string.settings_pair_retry)) { retry++ } }
        }
        TransferStep.Done -> Note(stringResource(R.string.settings_signed_in))
    }
    if (step != TransferStep.Importing) Rows(Modifier.padding(top = 12.dp)) {
        ValueRow(stringResource(if (step == TransferStep.Done) R.string.settings_done else R.string.settings_cancel), onClick = close)
    }
}
