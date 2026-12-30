package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProgramChange
import dev.mako.vita.protocol.ProgramChange.Kind
import dev.mako.vita.protocol.ProviderInstall
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.programChanges
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.updateStatus
import dev.mako.vita.protocol.updating
import dev.mako.vita.protocol.versionChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Re-read privileges and configuration when confirming an action from a sheet that may be minutes old. */
internal fun SettingsScope.live(opened: Machine): Machine? {
    val host = opened.connection
    val current = state.value.available.firstOrNull { it.connection === host } ?: return null
    if (opened.label != host.saved.label || opened.label != current.label) return null
    return current.copy(link = host.link.value, config = host.config.value, granted = host.scopes.value).takeIf { it.ready }
}

internal fun Machine.instance(id: String): JsonObject? = settings["providerInstances"].obj()?.get(id).obj()

internal fun Machine.agent(id: String): ServerProvider? {
    if (!ready || !may(Scope.ProvidersManage)) return null
    val provider = config?.providers?.singleOrNull { it.instanceId == id } ?: return null
    return provider.takeUnless { allowedDrivers()?.contains(it.driver) == false }
}

internal val ServerProvider.agentName: String get() = displayName ?: providerName(driver)

internal val ServerProvider.hasProgram: Boolean get() = enabled && (setup?.canInstall == true || newer != null || update != null || compatibility != null)

private val ServerProvider.manualUpdate: Boolean get() =
    installed && !updating && newer?.status == "behind_latest" && newer?.canUpdate != true &&
        compatibility?.recommended == null && compatibility?.latestStatus !in setOf("broken", "unsupported")

@Composable
private fun ServerProvider.programStatus(): String {
    val versionNow = installedVersion ?: version
    val status = when {
        update?.status == "queued" -> R.string.settings_provider_queued
        update?.status == "running" -> R.string.settings_provider_running
        update?.status == "failed" -> R.string.settings_provider_failed
        unchecked -> R.string.settings_checking
        !installed -> R.string.settings_not_installed
        !versionNow.isNullOrBlank() -> return versionNow
        else -> R.string.settings_version_unknown
    }
    return stringResource(status)
}

@Composable
internal fun ProgramRow(machine: Machine, provider: ServerProvider) {
    val navigator = LocalNavigator.current
    val status = provider.programStatus()
    val next = provider.versionChange()
    val hint = when {
        next?.kind == Kind.Recommended -> stringResource(R.string.program_recommended, next.version.orEmpty())
        next?.kind == Kind.Reinstall -> stringResource(R.string.program_reinstall)
        next != null -> stringResource(R.string.settings_latest, next.version.orEmpty())
        provider.compatibility?.message != null -> provider.compatibility?.message
        provider.manualUpdate -> stringResource(R.string.settings_provider_by_hand)
        else -> provider.unavailableReason ?: provider.message
    }
    val open = provider.hasProgram && machine.may(Scope.OrchestrationRead) && machine.agent(provider.instanceId) != null
    if (open) LinkRow(provider.agentName, status, hint) {
        navigator.sheet { ProgramSheet(machine, provider.instanceId) }
    } else Explained(hint) { ValueRow(provider.agentName, status) }
}

@Composable
internal fun ProgramSheet(opened: Machine, id: String) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val machine = state.available.firstOrNull { it.connection === opened.connection }
    val provider = machine?.agent(id)
    if (machine == null || !machine.may(Scope.OrchestrationRead) || provider == null || !provider.hasProgram) {
        Note(stringResource(R.string.settings_models_gone))
        return
    }
    val instance = machine.instance(id)
    key(id, machine.label, provider.driver, provider.displayName, provider.auth, provider.setup, instance) {
        ProgramControls(scope, machine, provider, instance)
    }
}

@Composable
private fun ProgramControls(scope: SettingsScope, machine: Machine, provider: ServerProvider, instance: JsonObject?) {
    val host = machine.connection
    val id = provider.instanceId
    val config = instance?.get("config").obj()
    val target = change("instanceId", JsonPrimitive(id))
    val installer = provider.setup?.canInstall == true
    val authentication = provider.setup?.canAuthenticate == true
    var install by remember { mutableStateOf<ProviderInstall?>(null) }
    var auth by remember { mutableStateOf<String?>(null) }
    var offline by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableIntStateOf(0) }
    val work = rememberCoroutineScope()
    val scroll = rememberScrollState()

    // Keep streams only while the sheet needs them. Never repeat an install on reconnect.
    LaunchedEffect(retry) {
        if (installer) launch {
            host.follow("provider.install.subscribe", target).catch { offline = true }.collect {
                install = ProviderInstall.read(provider.driver, it)
                if (install == null) offline = true
            }
        }
        if (authentication) launch {
            host.follow("provider.auth.subscribe", target).catch { offline = true }.collect {
                val row = it.obj()
                val phase = row?.get("phase").str()
                if (row?.get("instanceId").str()?.let { owner -> owner != id } == true ||
                    phase !in setOf("idle", "starting", "waiting", "verifying", "succeeded", "failed", "cancelled")
                ) offline = true
                auth = phase
            }
        }
        if (installer || authentication) delay(12_000)
        if ((authentication && auth == null) || (installer && install == null)) offline = true
    }

    fun canAct() = !busy && !offline && (!authentication || auth in setOf("idle", "succeeded", "failed", "cancelled"))
    fun apply(action: ProgramChange) {
        if (!canAct()) return
        val live = scope.live(machine)
        val now = live?.agent(id)
        if (live == null || !live.may(Scope.OrchestrationRead) || live.label != machine.label || now == null || now.driver != provider.driver || now.displayName != provider.displayName ||
            now.auth != provider.auth || now.setup != provider.setup || live.instance(id) != instance ||
            action !in now.programChanges(install, config)
        ) {
            failure = R.string.settings_models_changed
            work.launch { scroll.animateScrollTo(0) }
            return
        }
        busy = true
        failure = 0
        work.launch {
            val result = attempt { withTimeoutOrNull(60_000) { host.call(action.method, action.input(now)) } }
            busy = false
            val reply = result.getOrNull()
            if (reply == null || action.updateStatus(reply, now) == "failed") {
                failure = R.string.program_failed
                work.launch { scroll.animateScrollTo(0) }
            }
        }
    }

    val state = install
    val checking = (installer && state == null) || (authentication && auth == null)
    val signing = !checking && !offline && !busy && !canAct()
    val product = providerName(provider.driver)
    val title = if (product == provider.agentName) product else "$product (${provider.agentName})"
    val copy = rememberCopy()
    val changes = provider.programChanges(state, config)
    Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = 8.dp, bottom = 16.dp)) {
        Text(title, Vita.type.title, Modifier.padding(horizontal = 24.dp).semantics { heading() })
        Note(machine.label)
        if (failure != 0) Problem(stringResource(failure))
        if (offline) {
            Problem(stringResource(R.string.program_unavailable))
            ValueRow(stringResource(R.string.settings_pair_retry)) {
                auth = null
                install = null
                offline = false
                failure = 0
                retry++
            }
        }
        Rows {
            val version = state?.installed?.takeUnless { state.local } ?: provider.installedVersion ?: provider.version
            val status = when {
                signing -> stringResource(R.string.settings_signing_in)
                checking && !offline -> stringResource(R.string.settings_checking)
                state?.running == true -> state.progress()
                provider.updating -> provider.programStatus()
                version != null -> version
                else -> provider.programStatus()
            }
            ValueRow(stringResource(R.string.program_version), status)
            state?.executable?.let { path -> ValueRow(path, stringResource(R.string.settings_copy)) { copy(path) } }
            val message = provider.compatibility?.message ?: provider.unavailableReason
            if (!message.isNullOrBlank()) Explain(message)
            val command = provider.newer?.command?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
            if (provider.manualUpdate && command != null) {
                Explain(command)
                ValueRow(stringResource(R.string.settings_copy), stringResource(R.string.settings_tool_command)) { copy(command) }
            }
            if (failure == 0 && (state?.phase == ProviderInstall.Phase.Failed || provider.update?.status == "failed")) {
                Problem(stringResource(R.string.program_failed))
            }
            if (provider.installedVersion != null && provider.version != null && provider.installedVersion != provider.version) {
                Explain(stringResource(R.string.program_restart, provider.version.orEmpty()))
            }
            if (!offline && !checking && !signing) for (action in changes) key(action, provider.installed, provider.version, state?.installed, state?.local, state?.executable) {
                val label = action.label(state)
                if (action.kind == Kind.Cancel) {
                    ValueRow(label, enabled = !busy) { apply(action) }
                } else {
                    val remove = action.kind == Kind.Remove
                    val notice = when {
                        remove -> stringResource(R.string.program_kept)
                        !provider.installed && !provider.hasRuntimePaths && state?.removable != true && provider.driver in setOf("codex", "claudeAgent", "antigravity") ->
                            stringResource(R.string.program_installer)
                        else -> null
                    }
                    val question = when {
                        remove -> R.string.program_remove_ask
                        action.kind == Kind.Update || action.kind == Kind.Recommended -> R.string.program_update_ask
                        else -> R.string.program_install_ask
                    }
                    AskRow(
                        label, stringResource(question, title, machine.label), label,
                        detail = notice, danger = remove, enabled = !busy,
                    ) { apply(action) }
                }
            }
        }
    }
}

@Composable
private fun ProviderInstall.progress() = when (phase) {
    ProviderInstall.Phase.Extracting -> stringResource(R.string.program_unpack)
    ProviderInstall.Phase.Verifying -> stringResource(R.string.settings_verifying)
    else -> percent?.let { stringResource(R.string.program_progress, it) } ?: stringResource(R.string.program_downloading)
}

@Composable
private fun ProgramChange.label(state: ProviderInstall?): String = when (kind) {
    Kind.Cancel -> stringResource(R.string.program_stop)
    Kind.Remove -> stringResource(R.string.program_remove)
    Kind.Install -> stringResource(R.string.vita_install)
    Kind.InstallManaged -> stringResource(R.string.program_managed)
    Kind.Reinstall -> stringResource(R.string.program_reinstall)
    Kind.Retry -> stringResource(R.string.settings_pair_retry)
    Kind.Recommended -> stringResource(R.string.program_recommended, version.orEmpty())
    Kind.Replace, Kind.Update -> if (version == null || state?.installed == version) stringResource(R.string.program_reinstall)
        else stringResource(R.string.settings_update_to, version.orEmpty())
}
