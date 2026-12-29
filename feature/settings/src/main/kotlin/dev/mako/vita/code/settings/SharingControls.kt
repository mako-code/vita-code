package dev.mako.vita.code.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.SharingSession
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.protocol.ConnectLink
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ShareBlock
import dev.mako.vita.protocol.ShareChoice
import dev.mako.vita.protocol.SharingOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Each read and confirmation belongs to the login and route that supplied it. */
internal class SharingTarget(
    val machine: Machine,
    val monitor: AccessMonitor,
    val session: SharingSession?,
    val check: PermissionCheck = PermissionCheck.Idle,
) {
    val originalLabel = machine.connection.saved.label
    var link by mutableStateOf<ConnectLink?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun retry() {
        link = null
        failed = false
        revision++
    }

    suspend fun readLink() {
        val active = session ?: return
        try {
            link = active.read()
            failed = false
        } catch (_: TimeoutCancellationException) {
            link = null
            failed = true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Older servers have no link endpoint.
            link = null
            failed = error !is HttpStatusException || error.status != 404
        }
    }

    fun control(option: SharingOption): ShareControl? {
        val devices = option == SharingOption.Approval && monitor.snapshot?.listsConnectDevices == true
        val before = link.takeUnless { option == SharingOption.Preview }
        val choice = session?.choice(option, before, devices) ?: return null
        return ShareControl(this, choice, before, devices)
    }
}

@Composable
internal fun rememberSharingTarget(host: Machine): SharingTarget {
    val graph = LocalGraph.current
    val owner = LocalLifecycleOwner.current
    val visible = LocalTabShown.current && LocalOnTop.current
    val connection = host.connection
    val check by connection.permissionCheck.collectAsStateWithLifecycle()
    val machine = if (check == PermissionCheck.Idle) host else host.copy(granted = null)
    val account by graph.connect.account.collectAsStateWithLifecycle()
    val computers by graph.connect.machines.collectAsStateWithLifecycle()
    val route by connection.route.collectAsStateWithLifecycle()
    val kind = computers.list.find { it.id == machine.id }?.record?.endpoint?.providerKind
    val monitor = remember(connection) { AccessMonitor(connection) }
    val session = remember(connection, account, kind, machine.ready, machine.granted, route) {
        if (machine.ready && machine.granted != null) connection.sharingSession() else null
    }
    val target = remember(session, machine.label, machine.link, machine.granted, machine.config?.capabilities, monitor, check) {
        SharingTarget(machine, monitor, session, check)
    }
    if (visible && machine.ready && machine.maySeeAccess()) LaunchedEffect(owner, monitor, monitor.generation) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { monitor.watch() }
    }
    if (visible && session != null && machine.may(Scope.RelayRead)) LaunchedEffect(owner, target, target.revision) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { target.readLink() }
    }
    return target
}

/** Freeze the exact membership, values and permissions before asking the user. */
internal data class ShareControl(
    val target: SharingTarget,
    val state: ShareChoice,
    val link: ConnectLink?,
    val devices: Boolean,
) {
    val machine get() = target.machine
}

internal class ShareRow(val option: SharingOption, val choices: List<ShareControl>) {
    val value = choices.map { it.state.enabled }.distinct().singleOrNull()
    fun changes(next: Boolean) = choices.filter { it.state.enabled != next && it.state.blocked(next) == null }
    @get:StringRes val name get() = when (option) {
        SharingOption.Approval -> R.string.share_approval
        SharingOption.Tunnel -> R.string.share_tunnel
        SharingOption.Preview -> R.string.share_preview
        SharingOption.Activity -> R.string.share_activity
        SharingOption.Webhooks -> R.string.share_webhooks
    }
    @get:StringRes val about get() = when (option) {
        SharingOption.Approval -> R.string.share_approval_note
        SharingOption.Tunnel -> R.string.share_tunnel_note
        SharingOption.Preview -> R.string.share_preview_note
        SharingOption.Activity -> R.string.share_activity_note
        SharingOption.Webhooks -> R.string.share_webhooks_note
    }
}

internal data class ShareFailure(val option: SharingOption, val next: Boolean, val failures: List<Machine>, val missing: List<Machine>)

internal class ShareWork {
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<ShareFailure?>(null)

    /** Machines that succeeded are never replayed, even if a sibling's connection failed. */
    suspend fun submit(
        option: SharingOption,
        next: Boolean,
        changes: List<ShareControl>,
        selected: (SharingTarget) -> Boolean,
        onSuccess: () -> Unit,
        refresh: suspend () -> Unit,
    ) {
        if (busy || changes.isEmpty()) return
        busy = true
        failure = null
        try {
            val results = coroutineScope {
                changes.map { original ->
                    async {
                        val target = original.target
                        val machine = target.machine
                        fun valid() = selected(target) && machine.connection.saved.label == target.originalLabel &&
                            (option != SharingOption.Approval || target.monitor.snapshot?.listsConnectDevices == true)
                        try {
                            check(valid() && original == target.control(option))
                            requireNotNull(target.session).save(option, next, original.link, original.devices) { valid() }
                            null
                        } catch (_: TimeoutCancellationException) {
                            machine to false
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            machine to (error is SharingSession.NeedsTunnelClient)
                        } finally {
                            if (option != SharingOption.Preview && selected(target)) target.retry()
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (results.isEmpty()) onSuccess()
            else {
                val (missing, failed) = results.partition { it.second }
                failure = ShareFailure(option, next, failed.map { it.first }, missing.map { it.first })
            }
            if (changes.any { it.target.session?.changesRegistration(option, next, it.link) == true }) refresh()
        } finally {
            busy = false
        }
    }
}

internal class Sharing(
    val hosts: List<SharingTarget>,
    val rows: List<ShareRow>,
    val work: ShareWork,
    val submit: (SharingOption, Boolean, List<ShareControl>) -> Unit,
)

@Composable
internal fun rememberSharing(targets: List<SharingTarget>): Sharing {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val resources = LocalResources.current
    val active by rememberUpdatedState(targets)
    val worker = rememberCoroutineScope()
    val work = remember { ShareWork() }
    val rows = SharingOption.entries.mapNotNull { option ->
        val controls = targets.mapNotNull { it.control(option) }
        if (controls.isEmpty()) null else ShareRow(option, controls)
    }
    return Sharing(targets, rows, work) { option, next, changes ->
        worker.launch {
            work.submit(option, next, changes,
                selected = { it in active && graph.environments.find(it.machine.id) === it.machine.connection },
                onSuccess = { nav.toast(resources.getString(R.string.settings_sharing_saved)) },
                refresh = { graph.connect.refresh() },
            )
        }
    }
}

@Composable
internal fun SharedAccess(title: String, scope: SettingsScope, state: ScopeState, onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val open = openSettings()
    val selected = state.machines.filter { state.selectedIds == null || it.id in state.selectedIds.orEmpty() }
    val targets = selected.map { machine -> key(machine.connection) { rememberSharingTarget(machine) } }
    val sharing = rememberSharing(targets)
    val shared = rememberShared(targets)
    SettingPage(title, onBack) {
        if (state.machines.isEmpty()) item { NoMachine(state) }
        if (state.available.size > 1 || state.selectedIds != null) section("scope") {
            val name = stringResource(R.string.settings_scope_title)
            MenuRow(name, state.copy(projectKey = null).where()) {
                Menu(MenuHead(name), content = { ScopeChoices(scope, includeProjects = false) })
            }
        }
        if (targets.isEmpty() && state.machines.isNotEmpty()) item { Note(stringResource(R.string.settings_scope_no_machine_title)) }
        sharingControls(sharing)
        sharedConversations(shared, several = state.machines.size > 1)
        if (targets.isNotEmpty()) section("computers", resources.getString(R.string.settings_group_machines)) {
            targets.forEach { target ->
                val machine = target.machine
                val access = target.monitor.snapshot
                val detail = when {
                    !machine.ready -> stringResource(R.string.settings_link_offline)
                    target.check == PermissionCheck.Checking -> stringResource(R.string.settings_permissions_checking)
                    target.check == PermissionCheck.Failed -> null
                    target.monitor.failed -> stringResource(R.string.settings_sharing_error)
                    access == null -> stringResource(R.string.settings_link_online)
                    else -> buildList {
                        val approvals = access.pairingLinks.count { it.connectDeviceRequest != null }
                        if (approvals > 0) add("${stringResource(R.string.settings_sharing_requests)} · $approvals")
                        add("${stringResource(R.string.settings_sharing_clients)} · ${access.clientSessions.size}")
                        val others = access.pairingLinks.size - approvals
                        if (others > 0) add("${stringResource(R.string.settings_sharing_links)} · $others")
                    }.joinToString("\n")
                }
                OpenRow(machine.label, note = detail) { open(SettingsPages.Access, machine.id, it) }
            }
        }
    }
}

internal fun LazyListScope.sharingControls(sharing: Sharing) {
    val work = sharing.work
    val error = work.failure
    val unchecked = sharing.hosts.filter { it.machine.ready && it.check == PermissionCheck.Failed }
    if (unchecked.isNotEmpty()) section("permissionRetry") {
        Explain(stringResource(R.string.share_check_permissions, unchecked.map { it.machine }.names()), near = false)
        ValueRow(stringResource(R.string.settings_pair_retry), enabled = !work.busy) {
            unchecked.forEach { it.machine.connection.retryPermissions() }
        }
    }
    val unread = sharing.hosts.filter { it.failed }
    if (unread.isNotEmpty()) section("connectRetry") {
        Explain(stringResource(R.string.share_read, unread.map { it.machine }.names()), near = false)
        ValueRow(stringResource(R.string.settings_pair_retry), enabled = !work.busy) { unread.forEach { it.retry() } }
    }
    if (error != null) section("connectChange") {
        if (error.missing.isNotEmpty()) Problem(stringResource(R.string.share_client, error.missing.names()))
        if (error.failures.isNotEmpty()) Problem(stringResource(R.string.share_failed, error.failures.names()))
        val row = sharing.rows.find { it.option == error.option }
        val retry = row?.changes(error.next).orEmpty().filter { target ->
            error.failures.any { it.connection === target.machine.connection && it.label == target.machine.label }
        }
        if (row != null && retry.isNotEmpty()) {
            val confirm = rememberConfirmation(sharing, row)
            ValueRow(stringResource(R.string.settings_pair_retry), enabled = !work.busy) { confirm(error.next, retry) }
        }
        ValueRow(stringResource(R.string.settings_done), enabled = !work.busy) { work.failure = null }
    }
    if (sharing.rows.isEmpty()) return
    section("connectionOptions") {
        val open = openSettings()
        val signedOut = sharing.rows.any { row -> row.choices.any { it.state.on == ShareBlock.SignIn } }
        if (signedOut) OpenRow(stringResource(R.string.settings_page_connect), stringResource(R.string.settings_sign_in)) {
            open(SettingsPages.Connect, null, it)
        }
        sharing.rows.forEach { row ->
            if (row.choices.all { it.state.on == ShareBlock.SignIn } && row.option != SharingOption.Tunnel) return@forEach
            key(row.option) { Control(sharing, row) }
        }
    }
    if (work.busy) item { Note(stringResource(R.string.settings_saving)) }
}

@StringRes
private fun ShareBlock.reason() = when (this) {
    ShareBlock.Permission -> R.string.share_denied
    ShareBlock.Policy -> R.string.share_policy
    ShareBlock.SignIn -> R.string.share_sign_in
    ShareBlock.OtherAccount -> R.string.share_other
    ShareBlock.ConfigureAtComputer -> R.string.share_host
    ShareBlock.ProtectedRoute -> R.string.share_protected
    ShareBlock.StopActivity -> R.string.share_stop
}

@Composable
private fun Control(sharing: Sharing, row: ShareRow) {
    val name = stringResource(row.name)
    val next = row.value != true
    val confirm = rememberConfirmation(sharing, row)
    val detail = buildList {
        add(stringResource(row.about))
        if (row.choices.size < sharing.hosts.size) {
            add(stringResource(R.string.share_applies, row.choices.map { it.machine }.names()))
        }
        val blocked = row.choices.groupBy { it.state.blocked(!it.state.enabled) }
        blocked.forEach { (reason, affected) ->
            if (reason != null) {
                val why = stringResource(reason.reason())
                add(if (sharing.hosts.size == 1) why else "${affected.map { it.machine }.names()} · $why")
            }
        }
    }.joinToString("\n")
    val value = row.value
    if (value != null) {
        val changes = row.changes(next)
        SwitchRow(name, value, detail, enabled = !sharing.work.busy && changes.isNotEmpty()) { confirm(next, changes) }
        return
    }
    val nav = LocalNavigator.current
    val enabled = !sharing.work.busy && row.choices.any { it.state.blocked(!it.state.enabled) == null }
    OpenRow(name, stringResource(R.string.settings_mixed), enabled = enabled, note = detail) {
        nav.sheet { close ->
            SettingSheet(name) {
                Rows {
                    for (desired in listOf(true, false)) {
                        val change = row.changes(desired)
                        val action = stringResource(if (desired) R.string.settings_turn_on else R.string.settings_tool_turn_off)
                        ValueRow(action, change.map { it.machine }.names(), enabled = change.isNotEmpty()) {
                            close()
                            confirm(desired, change)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberConfirmation(sharing: Sharing, row: ShareRow): (Boolean, List<ShareControl>) -> Unit {
    val nav = LocalNavigator.current
    val resources = LocalResources.current
    return { next, affected ->
        val action = resources.getString(if (next) R.string.settings_turn_on else R.string.settings_tool_turn_off)
        val warning = when {
            next -> null
            row.option == SharingOption.Tunnel -> R.string.share_disconnect
            row.option == SharingOption.Approval -> R.string.share_allow
            else -> null
        }
        val message = buildList {
            add(resources.getString(R.string.share_applies, affected.map { it.machine }.names()))
            add(resources.getString(warning ?: row.about))
        }.joinToString("\n\n")
        nav.confirm(resources.getString(row.name), message, action, danger = warning != null) {
            sharing.submit(row.option, next, affected)
        }
    }
}
