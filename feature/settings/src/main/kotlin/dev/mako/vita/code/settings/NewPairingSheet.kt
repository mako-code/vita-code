package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.IssuedPairing
import dev.mako.vita.protocol.NewPairing
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.pairingAddress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun NewPairingSheet(machine: Machine, monitor: AccessMonitor, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val granted = machine.granted.orEmpty()
    val held = if (Scope.TerminalRead.wire in granted) granted else granted - Scope.TerminalOperate.wire
    val read = NewPairing.readOnly.intersect(held)
    val standard = NewPairing.standard.intersect(held)
    var selected by remember { mutableStateOf(read) }
    var label by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    // Never use saved instance state, navigation arguments, or the shared settings store for a credential.
    var result by remember { mutableStateOf<Pair<IssuedPairing, Set<String>>?>(null) }
    var visit by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            visit++
            result = null
        }
    }

    result?.let { (issued, requested) ->
        val stillOpen = monitor.snapshot?.pairingLinks?.any {
            it.id == issued.id && it.granted == requested && it.expiresAt > System.currentTimeMillis()
        } == true
        LaunchedEffect(issued, stillOpen) {
            if (stillOpen) delay((issued.expiresAt - System.currentTimeMillis()).coerceAtLeast(0))
            result = null
            close()
        }
        if (stillOpen) PairingResult(machine, issued, close)
        return
    }

    SheetBody(stringResource(R.string.settings_sharing_new_link), scrolls = true) {
        TextBox(label, { if (!sending) label = it.take(80) }, stringResource(R.string.settings_sharing_label))
        AccessDetail(stringResource(R.string.settings_sharing_one_time, machine.label))
        if (standard != read && read.isNotEmpty()) Rows(Modifier.padding(top = 12.dp)) {
            PickRow(
                stringResource(R.string.settings_sharing_permissions),
                listOf(Choice(read, stringResource(R.string.settings_access_read)), Choice(standard, stringResource(R.string.settings_sharing_standard))),
                selected, enabled = !sending,
            ) { selected = it }
        }
        Rows(Modifier.padding(top = 12.dp)) {
            AllPermissions.filter { it.first in held && it.first in NewPairing.grantable }.forEach { (wire, name) ->
                val hint = when (wire) {
                    Scope.TerminalOperate.wire -> R.string.settings_sharing_terminal
                    Scope.AccessWrite.wire -> R.string.settings_sharing_manage
                    "relay:configure" -> R.string.settings_sharing_relay
                    else -> null
                }
                SwitchRow(stringResource(name), wire in selected, hint?.let { stringResource(it) }, enabled = !sending) { on ->
                    selected = NewPairing.toggle(selected, wire, on)
                }
            }
        }
        if (selected.isEmpty()) AccessDetail(stringResource(R.string.settings_sharing_select))
        if (failed) Problem(stringResource(R.string.settings_sharing_create_failed))
        Button(
            stringResource(if (sending) R.string.settings_sharing_busy else R.string.settings_sharing_create),
            Modifier.fillMaxWidth().padding(top = 16.dp),
            enabled = selected.isNotEmpty() && held.containsAll(selected) && !sending && monitor.snapshot != null,
        ) {
            val started = visit
            val requested = selected
            val name = label
            sending = true
            failed = false
            scope.launch {
                val created = monitor.create(name, requested)
                // Never offer a code with a different grant, including when a host ignores the chosen scopes.
                val recorded = created?.let { code ->
                    withTimeoutOrNull(5_000) {
                        snapshotFlow { monitor.snapshot?.pairingLinks?.find { it.id == code.id } }.first { it != null }
                    }
                }
                if (created != null && recorded != null && recorded.granted == requested && started == visit &&
                    minOf(recorded.expiresAt, created.expiresAt) > System.currentTimeMillis()) {
                    result = created to requested
                } else {
                    if (recorded != null) monitor.send(AccessChange.Cancel(recorded))
                    failed = true
                }
                sending = false
            }
        }
    }
}

@Composable
private fun PairingResult(machine: Machine, issued: IssuedPairing, close: () -> Unit) {
    val copy = rememberCopy(sensitive = true)
    val routes = machine.connection.saved.routes
    val addresses = remember(routes) { routes.mapNotNull { it.pairingAddress() }.distinct() }
    var selected by remember(addresses) { mutableStateOf(addresses.firstOrNull()) }
    val link = selected?.let { address -> remember(issued, address) { issued.link(address) } }
    SheetBody(stringResource(R.string.settings_sharing_created), scrolls = true) {
        if (link != null) QrCode(
            link, stringResource(R.string.settings_sharing_qr),
            Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp),
        )
        Text(issued.code, Vita.type.title)
        AccessDetail(stringResource(R.string.settings_sharing_expires, accessTime(issued.expiresAt)))
        AccessDetail(stringResource(R.string.settings_sharing_created_note))
        Rows(Modifier.padding(top = 12.dp)) {
            ValueRow(stringResource(CoreR.string.core_text_copy_code)) { copy(issued.code) }
            if (addresses.size > 1) PickRow(
                stringResource(R.string.settings_address),
                addresses.map { Choice(it, it.toString().removeSuffix("/")) },
                selected, open = false,
            ) { selected = it }
            if (link != null) ValueRow(stringResource(CoreR.string.core_menu_copy_link), note = selected.toString().removeSuffix("/")) { copy(link) }
        }
        Button(stringResource(R.string.settings_done), Modifier.fillMaxWidth().padding(top = 16.dp)) { close() }
    }
}
