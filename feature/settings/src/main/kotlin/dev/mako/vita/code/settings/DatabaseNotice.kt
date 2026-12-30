package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DatabaseOffer
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private class Notice(val machine: Machine, val offer: DatabaseOffer) {
    val restart = machine.may(Scope.EnvironmentMaintain) && offer.space.canRestart
}

/** Each visible, eligible computer supplies its own report. Stale rows leave with their connection. */
@Composable
internal fun DatabaseNotice(machines: List<Machine>, dismissible: Boolean = true) {
    val prefs = LocalGraph.current.prefs
    val dismissed by prefs.state(DevicePrefs.dismissedDatabaseNotices)
    val shown = mutableListOf<Notice>()
    for (machine in machines) {
        if (dismissible && machine.id in dismissed) continue
        if (!machine.may(Scope.OrchestrationRead)) continue
        key(machine.connection) {
            val offer by remember { machine.connection.databaseSpace() }.collectAsStateWithLifecycle(null)
            offer?.let {
                val notice = Notice(machine, it)
                if (notice.restart || it.space.command != null) shown.add(notice)
            }
        }
    }
    if (shown.isEmpty()) return
    shown.sortByDescending { it.offer.space.bytes }
    Column {
        Rows(title = stringResource(R.string.settings_database)) {
            for (notice in shown) {
                key(notice.offer, notice.machine.label, notice.restart) { DatabaseRow(notice) }
            }
            if (dismissible) ValueRow(stringResource(R.string.settings_dismiss)) {
                prefs[DevicePrefs.dismissedDatabaseNotices] = dismissed + shown.map { it.machine.id }
            }
        }
        if (shown.any { !it.restart }) Note(stringResource(R.string.settings_database_note))
    }
}

@Composable
private fun DatabaseRow(notice: Notice) {
    val name = notice.machine.label
    val space = notice.offer.space
    val amount = stringResource(R.string.settings_gigabytes, space.bytes / (1L shl 30).toDouble())
    if (!notice.restart) {
        val copy = rememberCopy()
        val command = requireNotNull(space.command)
        ValueRow(stringResource(R.string.settings_database_copy, name), amount) { copy(command) }
        Text(command, Vita.type.code, Modifier.padding(horizontal = RowEdge).padding(bottom = 12.dp), color = Vita.colors.muted)
        return
    }
    val work = rememberCoroutineScope()
    var restarting by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AskRow(
        stringResource(R.string.settings_database_reclaim, name),
        stringResource(R.string.settings_database_confirm, amount, name),
        stringResource(R.string.settings_database_restart),
        value = if (restarting) stringResource(R.string.settings_update_restarting) else amount,
        detail = stringResource(R.string.settings_database_time, space.minutes),
        enabled = !restarting,
        danger = false,
    ) {
        if (!restarting) {
            restarting = true
            failed = false
            work.launch {
                val sent = withTimeoutOrNull(20_000) { attempt { notice.offer.reclaim() }.isSuccess }
                failed = sent != true
                // An accepted request is followed by a disconnect or a new status from the computer.
                if (failed) restarting = false
            }
        }
    }
    if (space.shrinksAutomatically && !restarting) {
        Text(
            stringResource(R.string.settings_database_automatic), Vita.type.small,
            Modifier.padding(horizontal = RowEdge).padding(bottom = 12.dp), color = Vita.colors.muted,
        )
    }
    val error = when {
        restarting -> null
        failed -> stringResource(R.string.settings_database_failed, name)
        space.failure != null -> stringResource(R.string.settings_database_previous, space.failure.orEmpty())
        else -> null
    }
    Problem(error)
}
