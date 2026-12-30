package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.Scope

/** One computer alone has all of this on its own page. */
private fun offersServerUpdates(machines: List<Machine>) =
    machines.size > 1 && machines.any { it.ready && it.config?.serverVersion != null && it.may(Scope.EnvironmentMaintain) }

/** The way to update T3 Code on every computer, and how far that is. */
internal fun LazyListScope.serverUpdates(machines: List<Machine>, state: BulkUpdate) {
    if (state !is BulkUpdate.Run && !offersServerUpdates(machines)) return
    section("serverUpdates") {
        val navigator = LocalNavigator.current
        val value = when {
            state !is BulkUpdate.Run -> null
            !state.over -> stringResource(R.string.bulk_progress, state.ends.size, state.plan.size)
            state.failed > 0 -> pluralStringResource(R.plurals.bulk_failed, state.failed, state.failed)
            else -> null
        }
        LinkRow(stringResource(R.string.bulk_title), detail = value) { navigator.sheet { close -> ServerUpdatesSheet(close) } }
    }
}

@Composable
private fun UpdateSkip.words(): String = if (why == UpdateSkip.Why.Refused && detail != null) detail else stringResource(why.text, detail.orEmpty())

@Composable
internal fun ServerUpdatesSheet(close: () -> Unit) {
    val graph = LocalGraph.current
    val bulk = remember(graph) { ServerUpdates.of(graph) }
    val state by bulk.state.collectAsStateWithLifecycle()
    // What runs, or ended while nobody looked, is shown first.
    LaunchedEffect(bulk) { if (bulk.state.value !is BulkUpdate.Run) bulk.look() }
    ScrollableSettingSheet(stringResource(R.string.bulk_title)) {
        when (val now = state) {
            is BulkUpdate.Offer -> Offered(now, bulk, close)
            is BulkUpdate.Run -> Running(now, bulk, close)
            BulkUpdate.Idle, is BulkUpdate.Looking -> Rows { ValueRow(stringResource(R.string.settings_checking)) }
        }
    }
}

@Composable
private fun Offered(offer: BulkUpdate.Offer, bulk: ServerUpdates, close: () -> Unit) {
    val count = offer.plan.size
    if (count == 0) Note(stringResource(R.string.bulk_none), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    else Rows { for (one in offer.plan) key(one.id) { ValueRow(one.label, stringResource(R.string.setup_update_versions, one.version, one.target)) } }
    Issues(offer.issues)
    Rows(Modifier.padding(top = 12.dp)) {
        // Another offer needs another answer.
        if (count > 0) key(offer) {
            val desktops = offer.plan.filter { it.desktop }.map { it.label }
            val warning = stringResource(R.string.bulk_ask_detail, listed(offer.plan.map { it.label }))
            AskRow(
                pluralStringResource(R.plurals.bulk_start, count, count), pluralStringResource(R.plurals.bulk_ask, count, count), stringResource(R.string.settings_update),
                detail = if (desktops.isEmpty()) warning else warning + "\n\n" + stringResource(R.string.bulk_desktop_restart, listed(desktops)),
                danger = false,
            ) { bulk.start(offer) }
        }
        ValueRow(stringResource(R.string.settings_check_again)) { bulk.look() }
        ValueRow(stringResource(R.string.settings_cancel), onClick = close)
    }
}

@Composable
private fun Running(run: BulkUpdate.Run, bulk: ServerUpdates, close: () -> Unit) {
    val graph = LocalGraph.current
    val states by remember(graph) { MachineUpdates.of(graph) }.states.collectAsStateWithLifecycle()
    var done by remember { mutableStateOf(false) }
    // The result stays in sight until the sheet has left.
    DisposableEffect(bulk) { onDispose { if (done) bulk.read() } }
    val polite = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (!run.over) Note(stringResource(R.string.bulk_goes_on))
    if (run.updated > 0 && run.over) Note(pluralStringResource(R.plurals.bulk_updated, run.updated, run.updated), polite)
    if (run.failed > 0 && run.over) Note(pluralStringResource(R.plurals.bulk_failed, run.failed, run.failed), polite)
    Rows {
        for (one in run.plan) key(one.id) {
            val end = run.ends[one.id]
            val status = when (end) {
                is UpdateEnd.Updated -> end.version
                UpdateEnd.Already -> stringResource(R.string.settings_update_none)
                is UpdateEnd.Failed -> stringResource(R.string.settings_provider_failed)
                is UpdateEnd.Skipped -> stringResource(R.string.bulk_skipped)
                null -> stringResource(
                    when (states[one.id]) {
                        UpdateState.Installing -> R.string.settings_update_installing
                        UpdateState.Restarting -> R.string.settings_update_restarting
                        else -> R.string.settings_update_downloading
                    },
                )
            }
            val why = when (end) {
                is UpdateEnd.Failed -> end.message?.ifBlank { null } ?: stringResource(R.string.settings_update_lost, one.label)
                is UpdateEnd.Skipped -> end.skip.words()
                else -> null
            }
            ValueRow(one.label, status, note = why)
        }
    }
    Issues(run.issues)
    Rows(Modifier.padding(top = 12.dp)) {
        // Whatever failed is offered again after a new look, and asked about again.
        if (run.over) ValueRow(stringResource(R.string.settings_check_again)) { bulk.look() }
        ValueRow(stringResource(if (run.over) R.string.settings_done else R.string.settings_close)) {
            done = run.over
            close()
        }
    }
}

/** Computers that are not updated with the others, each with the reason. */
@Composable
private fun Issues(issues: List<UpdateIssue>) {
    if (issues.isEmpty()) return
    Rows(Modifier.padding(top = 8.dp), stringResource(R.string.bulk_left_out)) {
        for (one in issues) key(one.id) { ValueRow(one.label, note = one.skip.words()) }
    }
}
