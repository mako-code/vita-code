package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.AcpSession
import dev.mako.vita.protocol.AcpSessions
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

@Composable
internal fun AcpSessionList(machine: Machine, agent: ServerProvider, project: ProjectShell, close: () -> Unit, back: () -> Unit) {
    val scope = rememberSettingsScope()
    val work = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    val list = rememberLazyListState()
    var page by remember { mutableStateOf<AcpSessions?>(null) }
    var selected by remember { mutableStateOf<AcpSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableIntStateOf(0) }
    var retryPage by remember { mutableStateOf<AcpSessions?>(null) }

    fun current() = scope.currentAcp(machine, agent, project)
    fun load(previous: AcpSessions?) {
        if (busy) return
        busy = true
        failure = 0
        work.launch {
            val next = attempt {
                val host = current() ?: return@attempt null
                val from = previous ?: AcpSessions()
                withTimeoutOrNull(30_000) {
                    from.append(host.connection.call("server.listAcpRegistrySessions", from.listInput(agent.instanceId, project.id)))
                }
            }.getOrNull()
            if (next != null && current() != null) {
                page = next
                retryPage = null
            } else {
                retryPage = previous
                failure = R.string.acp_session_failed
            }
            busy = false
        }
    }

    // Only one list or mutation may be in flight. A late page must never resurrect a deleted session.
    LaunchedEffect(Unit) { load(null) }

    fun open(thread: String, item: AcpSession) {
        close()
        navigator.open(Route.Thread(machine.id, thread, item.title.orEmpty()))
    }
    fun act(item: AcpSession, delete: Boolean) {
        if (busy) return
        val live = current()
        if (live != null && !delete && !item.needsImport) return open(checkNotNull(item.threadId), item)
        val input = page?.actionInput(agent, project.id, item, delete)
        if (live == null || !live.may(Scope.OrchestrationOperate) || input == null) {
            failure = R.string.settings_models_changed
            return
        }
        busy = true
        failure = 0
        work.launch {
            val method = if (delete) "server.deleteAcpRegistrySession" else "server.importAcpRegistrySession"
            val result = attempt { withTimeoutOrNull(60_000) { live.connection.call(method, input).obj() } }.getOrNull()
            busy = false
            val thread = result?.get("threadId").str()
            when {
                current() == null -> failure = R.string.settings_models_changed
                delete && result?.get("deleted") == JsonPrimitive(true) -> {
                    page = page?.let { it.copy(sessions = it.sessions - item) }
                    selected = null
                }
                !delete && !thread.isNullOrBlank() -> open(thread, item)
                else -> failure = R.string.acp_action_failed
            }
        }
    }

    val rows = page
    val item = selected
    val operate = machine.may(Scope.OrchestrationOperate)
    val context = "${agent.agentName} · ${machine.label} · ${project.title}"
    if (item != null && rows != null) {
        fun leave() { selected = null; failure = 0 }
        BackHandler(!busy) { leave() }
        val name = item.title ?: item.id
        val canOpen = !item.needsImport || operate && rows.actionInput(agent, project.id, item, false) != null
        val canDelete = operate && rows.actionInput(agent, project.id, item, true) != null
        ScrollableSettingSheet(name) {
            Note(context)
            Note(item.folder)
            if (item.title != null) Note(item.id)
            if (busy) Note(stringResource(R.string.acp_working))
            if (failure != 0) Problem(stringResource(failure))
            Rows(Modifier.padding(top = 12.dp)) {
                if (canOpen) {
                    val action = when {
                        item.historyPending -> R.string.acp_finish
                        item.needsImport -> R.string.acp_import
                        else -> R.string.acp_open
                    }
                    ValueRow(stringResource(action), enabled = !busy) { act(item, false) }
                }
                if (canDelete) key(item, project.id) {
                    val delete = stringResource(R.string.settings_task_delete)
                    AskRow(delete, stringResource(R.string.acp_delete_ask, name, machine.label), delete, enabled = !busy) { act(item, true) }
                }
                ValueRow(stringResource(R.string.settings_back), enabled = !busy) { leave() }
            }
        }
        return
    }
    BackHandler(onBack = back)
    LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), state = list) {
        item {
            AcpTitle(stringResource(R.string.acp_sessions))
            Note(context)
            ValueRow(stringResource(R.string.settings_back), onClick = back)
            if (rows != null) ValueRow(stringResource(R.string.settings_refresh), enabled = !busy) { load(null) }
        }
        if (rows != null) {
            if (rows.sessions.isEmpty() && rows.next == null) item { Note(stringResource(R.string.acp_no_sessions)) }
            items(rows.sessions, key = { it.id }) { row ->
                val date = remember(row.updated) { row.updated?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } }
                val detail = date?.let { moment(it) } ?: row.id.takeIf { row.title != null } ?: row.folder
                val canUse = !row.needsImport || operate && (rows.mayImport(agent) || rows.mayDelete(agent, row))
                if (canUse) LinkRow(row.title ?: row.id, detail = detail, enabled = !busy) { selected = row; failure = 0 }
                else ValueRow(row.title ?: row.id, note = detail)
            }
        }
        item {
            if (failure != 0) Problem(stringResource(failure))
            when {
                busy -> Note(stringResource(R.string.settings_checking))
                failure != 0 -> ValueRow(stringResource(R.string.settings_pair_retry)) { load(retryPage) }
                rows?.next != null -> ValueRow(stringResource(R.string.acp_more)) { load(rows) }
            }
        }
    }
}
