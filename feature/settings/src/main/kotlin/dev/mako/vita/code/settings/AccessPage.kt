package dev.mako.vita.code.settings

import androidx.compose.ui.res.pluralStringResource
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.ClientInfo
import dev.mako.vita.protocol.ClientSession
import dev.mako.vita.protocol.PairingInvite
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TrustedDevice
import dev.mako.vita.protocol.foldText
import kotlinx.coroutines.launch

/** Two computers may announce the same name. Distinguish them in every confirmation and in the picker. */
internal fun ScopeState.namedForSharing(): ScopeState {
    val groups = machines.groupBy { it.label }
    if (groups.size == machines.size) return this
    return copy(machines = machines.map { machine ->
        val same = groups.getValue(machine.label)
        if (same.size == 1) return@map machine
        val suffix = machine.id.takeLast(8)
        val unique = if (same.count { it.id.endsWith(suffix) } == 1) suffix else machine.id
        machine.copy(label = "${machine.label} · $unique")
    })
}

/** Each action belongs to one named computer. Never fall through to a different one when it disconnects. */
@Composable
internal fun AccessPage(environmentId: String?, onBack: (() -> Unit)?) {
    val scope = rememberSettingsScope()
    val observed by scope.observe()
    val state = remember(observed) { observed.namedForSharing() }
    val title = stringResource(R.string.settings_sharing_title)
    val machine = if (environmentId == null) state.machines.singleOrNull()?.takeIf {
        state.selectedIds == null || it.id in state.selectedIds.orEmpty()
    } else state.machines.find { it.id == environmentId }
    if (machine != null) key(machine.connection) { ComputerAccess(title, machine, onBack) }
    else if (environmentId == null) SharedAccess(title, scope, state, onBack)
    else SettingPage(title, onBack) { item { Note(stringResource(R.string.share_absent)) } }
}

@Composable
private fun ComputerAccess(title: String, host: Machine, onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val target = rememberSharingTarget(host)
    val machine = target.machine
    val sharing = rememberSharing(listOf(target))
    val shared = rememberShared(listOf(target))
    val monitor = target.monitor
    val work = rememberCoroutineScope()
    val ready = machine.ready && machine.maySeeAccess()
    val access = monitor.snapshot.takeIf { ready }
    val writable = machine.may(Scope.AccessWrite) && !monitor.busy
    var query by remember { mutableStateOf("") }
    val sessions = remember(access?.clientSessions) {
        access?.clientSessions.orEmpty().sortedWith(
            compareByDescending<ClientSession> { it.current }.thenByDescending { it.connected }.thenByDescending { it.lastConnectedAt ?: it.issuedAt },
        )
    }
    val visible = remember(sessions, query) {
        if (query.isBlank()) sessions else {
            val words = foldText(query.trim()).split(' ')
            sessions.filter { session ->
                val client = session.client
                val terms = foldText(listOfNotNull(client.label, client.software, client.ipAddress).joinToString(" "))
                words.all { it in terms }
            }
        }
    }
    val send: (AccessChange) -> Unit = { change ->
        work.launch {
            val result = if (monitor.send(change)) R.string.settings_sharing_saved else R.string.settings_sharing_changed
            navigator.toast(resources.getString(result))
        }
    }
    SettingPage(title, onBack) {
        section("access", machine.label) {
            ValueRow(stringResource(R.string.settings_your_permissions)) {
                navigator.sheet { PermissionSheet(machine.connection) }
            }
            if (machine.mayInvite() && access != null) ValueRow(stringResource(R.string.settings_sharing_new_link), enabled = !monitor.busy) {
                navigator.sheet { close -> NewPairingSheet(machine, monitor, close) }
            }
        }
        sharingControls(sharing)
        if (machine.ready && machine.config.can(ListsGuestLinks)) sharedConversations(shared, several = false)
        when {
            machine.pending -> item { LoadingRows() }
            !machine.ready -> item { Note(stringResource(R.string.settings_sharing_offline, machine.label)) }
            target.check == PermissionCheck.Failed -> Unit // The retry above names this computer.
            target.check == PermissionCheck.Checking -> item { LoadingRows() }
            !machine.maySeeAccess() -> item { Note(stringResource(R.string.settings_sharing_missing)) }
            monitor.failed -> section("retry") {
                Explain(stringResource(R.string.settings_sharing_error), near = false)
                ValueRow(stringResource(R.string.settings_pair_retry), onClick = monitor::retry)
            }
            access == null -> item { LoadingRows() }
            else -> {
                if (monitor.busy) item { Note(stringResource(R.string.settings_sharing_busy)) }
                val searching = query.isNotBlank()
                val (waiting, unused) = access.pairingLinks.sortedByDescending { it.createdAt }.partition { it.connectDeviceRequest != null }
                accessGroup("requests", R.string.settings_sharing_requests, waiting) { InviteRow(it, machine, writable, send) }
                accessGroup("links", R.string.settings_sharing_links, unused) { InviteRow(it, machine, writable, send) }
                if (sessions.size > 6 || query.isNotEmpty()) item(key = "search") {
                    SearchField(query, stringResource(R.string.settings_sharing_find), { query = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp))
                }
                if (searching && visible.isEmpty()) item { Note(stringResource(R.string.settings_no_results)) }
                accessList(access, visible, machine, writable, searching, send)
            }
        }
    }
}

/** Keep long lists lazy while giving short groups their usual single card. */
private fun <T> LazyListScope.accessGroup(name: String, title: Int, entries: List<T>, row: @Composable (T) -> Unit) {
    entries.chunked(6).forEachIndexed { index, group ->
        item(key = "$name:$index", contentType = name) {
            Section(if (index == 0) stringResource(title) else null, modifier = Modifier.animateItem()) { group.forEach { row(it) } }
        }
    }
}

private fun LazyListScope.accessList(
    access: AuthAccess,
    clients: List<ClientSession>,
    machine: Machine,
    writable: Boolean,
    searching: Boolean,
    send: (AccessChange) -> Unit,
) {
    accessGroup("clients", R.string.settings_sharing_clients, clients) { client ->
        ClientRow(client, machine, access, writable && access.canEnd(client), send)
    }
    accessGroup("trusted", R.string.settings_sharing_trusted, access.connectDevices) { device ->
        TrustedRow(device, machine, access, writable && access.canForget(device), send)
    }
    if (!searching && machine.may(Scope.AccessWrite)) {
        val others = AccessChange.Others(access)
        if (others.stillApplies(access)) section("sign-out") {
            val title = stringResource(R.string.settings_sharing_other)
            // Exactly those the confirmation is about. When the list changes meanwhile it does not go through.
            val names = access.clientSessions.filter { access.canEnd(it) }.map { it.client.name() } + access.connectDevices.filter { access.canForget(it) }.map { it.client.name() }
            val message = consequence(listed(names.distinct()), machine, stringResource(R.string.settings_sharing_other_ask, machine.label), 0)
            val action = stringResource(R.string.settings_sign_out)
            val navigator = LocalNavigator.current
            ValueRow(title, danger = true, enabled = writable) {
                navigator.confirm(title, message, action) { send(others) }
            }
        }
    }
}

/** How many devices besides this phone and the one that goes stay signed in. */
internal fun AuthAccess.staying(key: String?, session: String?): Int = clientSessions
    .filter { !it.current && it.sessionId != session && (it.proofKeyThumbprint == null || it.proofKeyThumbprint != key && it.proofKeyThumbprint != current?.proofKeyThumbprint) }
    .distinctBy { it.proofKeyThumbprint ?: it.sessionId }.size

/** Who loses what and where, then what that means, then what stays as it is. */
@Composable
private fun consequence(devices: String, machine: Machine, detail: String, staying: Int): String = listOf(
    stringResource(R.string.setup_access_target, devices, machine.label),
    detail,
    if (staying == 0) stringResource(R.string.setup_access_stays, machine.label) else pluralStringResource(R.plurals.setup_access_stay, staying, staying, machine.label),
).joinToString("\n\n")

@Composable
private fun ClientInfo?.name(): String = this?.label?.takeIf { it.isNotBlank() } ?: this?.software?.takeIf { it.isNotBlank() }
    ?: stringResource(R.string.settings_sharing_device)

@Composable
internal fun accessTime(ms: Long): String = DateUtils.formatDateTime(
    LocalContext.current, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
)

@Composable
private fun ClientRow(client: ClientSession, machine: Machine, access: AuthAccess, canEnd: Boolean, send: (AccessChange) -> Unit) {
    val navigator = LocalNavigator.current
    val name = client.client.name()
    val status = stringResource(when {
        client.current -> R.string.settings_sharing_this_device
        client.connected -> R.string.settings_link_online
        else -> R.string.settings_link_offline
    })
    val detail = listOfNotNull(client.client.software.takeIf { it.isNotEmpty() && it != name }, client.client.ipAddress).joinToString(" · ")
    val lastSeen = if (client.connected) null else client.lastConnectedAt?.let { stringResource(R.string.settings_sharing_last, accessTime(it)) }
    OpenRow(name, status, note = lastSeen ?: detail.ifBlank { null }) {
        navigator.sheet { close ->
            SheetBody(name, scrolls = true) {
                Text(listOf(status, machine.label, detail).filter(String::isNotBlank).joinToString(" · "), Vita.type.body)
                AccessDetail(stringResource(R.string.settings_sharing_since, accessTime(client.issuedAt)))
                if (lastSeen != null) AccessDetail(lastSeen)
                AccessDetail(stringResource(R.string.settings_sharing_expires, accessTime(client.expiresAt)))
                if (canEnd) {
                    val title = stringResource(R.string.settings_sharing_end_ask, name)
                    // One key can have several sessions, and all of them end together.
                    val stay = access.staying(client.proofKeyThumbprint, client.sessionId)
                    val message = consequence(name, machine, stringResource(R.string.settings_sharing_end_detail, machine.label), stay)
                    val action = stringResource(R.string.settings_sign_out)
                    Button(action, Modifier.fillMaxWidth().padding(top = 12.dp), tone = Tone.Danger) {
                        close()
                        navigator.confirm(title, message, action) { send(AccessChange.End(client)) }
                    }
                }
                GivenPermissions(client.granted)
            }
        }
    }
}

@Composable
private fun InviteRow(invite: PairingInvite, machine: Machine, writable: Boolean, send: (AccessChange) -> Unit) {
    val navigator = LocalNavigator.current
    val request = invite.connectDeviceRequest
    val name = invite.label ?: if (request == null) stringResource(R.string.settings_sharing_link) else request.client.name()
    val expiry = stringResource(R.string.settings_sharing_expires, accessTime(invite.expiresAt))
    OpenRow(name, request?.verificationCode, note = expiry) {
        navigator.sheet { close ->
            SheetBody(name, scrolls = true) {
                AccessDetail("${machine.label} · $expiry")
                if (request != null) {
                    val title = stringResource(R.string.settings_sharing_approve_ask, machine.label)
                    val verify = stringResource(R.string.settings_sharing_verify, request.verificationCode)
                    val match = stringResource(R.string.settings_sharing_matches)
                    Text(request.verificationCode, Vita.type.title, Modifier.padding(top = 12.dp))
                    AccessDetail(verify)
                    if (writable && machine.mayInvite()) Button(stringResource(R.string.settings_sharing_approve), Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        close()
                        navigator.confirm(title, verify, match, danger = false) { send(AccessChange.Approve(invite)) }
                    }
                }
                if (writable) {
                    val action = stringResource(if (request == null) R.string.settings_sharing_cancel_link else R.string.settings_sharing_decline)
                    val message = stringResource(if (request == null) R.string.settings_sharing_cancel_ask else R.string.settings_sharing_decline_ask, machine.label)
                    Button(action, Modifier.fillMaxWidth().padding(top = 12.dp), tone = Tone.Danger) {
                        close()
                        navigator.confirm(action, message, action) { send(AccessChange.Cancel(invite)) }
                    }
                }
                GivenPermissions(invite.granted)
            }
        }
    }
}

@Composable
private fun TrustedRow(device: TrustedDevice, machine: Machine, access: AuthAccess, canForget: Boolean, send: (AccessChange) -> Unit) {
    val navigator = LocalNavigator.current
    val name = device.client.name()
    val title = stringResource(R.string.settings_sharing_forget)
    val message = consequence(name, machine, stringResource(R.string.settings_sharing_forget_ask, machine.label), access.staying(device.proofKeyThumbprint, null))
    val note = accessTime(device.approvedAt)
    if (!canForget) ValueRow(name, device.verificationCode, note = note)
    else OpenRow(name, device.verificationCode, note = note) {
        navigator.confirm("$name · ${device.verificationCode}", message, title) { send(AccessChange.Forget(device)) }
    }
}

@Composable
private fun GivenPermissions(granted: Set<String>) {
    val resources = LocalResources.current
    val lines = granted.map { permission -> AllPermissions.firstOrNull { it.first == permission }?.let { resources.getString(it.second) } ?: permission }.sorted()
    Rows(Modifier.padding(top = 16.dp), stringResource(R.string.settings_sharing_permissions)) {
        if (lines.isEmpty()) ValueRow(stringResource(R.string.settings_sharing_none))
        lines.forEach { ValueRow(it) }
    }
}

@Composable
internal fun AccessDetail(text: String) = Text(text, Vita.type.small, Modifier.padding(top = 8.dp), color = Vita.colors.muted)
