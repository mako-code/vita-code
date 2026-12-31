package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.serversOnLocalhost
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LocalServer
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.nearest
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.typedLocalPage
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Leads to the pages that run on the computer, or nowhere when that computer does not share them. */
internal fun ThreadHost.localPagesAct(): Act? =
    if (connection.sharesLocalhost() && may(Scope.OrchestrationRead)) Act(say(R.string.thread_local_pages), icon = Icons.Globe) {
        navigator.sheet { close ->
            LocalPages(connection, threadId) {
                close()
                navigator.open(Route.LocalPreview(environmentId, it, threadId))
            }
        }
    } else null

/** What listens on the computer's own localhost, with what this chat has started first, and a place to type any other address of it. */
@Composable
internal fun LocalPages(connection: EnvironmentConnection, threadId: String, onOpen: (String) -> Unit) {
    val session by connection.mediaSession.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val servers = key(connection, session) {
        if (link == Link.Online && scopes.allow(Scope.OrchestrationRead)) {
            remember { connection.serversOnLocalhost() }.collectAsStateWithLifecycle(null).value
        } else null
    }
    val stoppable = descriptor?.has("localServerStop") == true && scopes.allow(Scope.TerminalOperate)
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var stopping by remember(connection) { mutableStateOf<LocalServer?>(null) }
    val latest by rememberUpdatedState(servers)
    fun stop(server: LocalServer) {
        val pid = server.stopPid ?: return
        val owner = session
        val access = connection.terminalAccess.value
        val address = "localhost:${server.port}"
        val label = listOfNotNull(server.process, address).joinToString(" · ")
        navigator.confirm(say(R.string.thread_local_stop, address), say(R.string.thread_local_stop_about, label, connection.saved.label), say(R.string.thread_stop)) {
            if (stopping != null) return@confirm
            // Ports can change hands while the question is open. Never retarget a confirmation or queue a stop offline.
            if (connection.mediaSession.value !== owner || connection.terminalAccess.value !== access ||
                connection.link.value != Link.Online || latest?.contains(server) != true ||
                connection.descriptor.value?.has("localServerStop") != true || !connection.may(Scope.TerminalOperate) || !connection.may(Scope.OrchestrationRead)) {
                navigator.toast(say(R.string.thread_local_changed))
                return@confirm
            }
            stopping = server
            scope.launch {
                try {
                    connection.call("preview.stopLocalServer", buildJsonObject { put("pid", pid); put("port", server.port) })
                    navigator.toast(say(R.string.thread_local_stopped, address))
                } catch (error: RpcException) {
                    navigator.toast(say(when (error.error.obj()?.get("reason").str()) {
                        "not-found" -> R.string.thread_local_changed
                        "shared-group" -> R.string.thread_local_shared
                        else -> R.string.thread_local_stop_failed
                    }))
                } catch (_: IOException) {
                    navigator.toast(say(R.string.thread_local_stop_failed))
                } finally {
                    stopping = null
                }
            }
        }
    }
    var typed by rememberSaveable { mutableStateOf("") }
    var wrong by rememberSaveable { mutableStateOf(false) }
    fun go() {
        val page = typedLocalPage(typed)
        if (page == null) wrong = true else onOpen(page)
    }
    SheetBody(say(R.string.thread_local_pages), scrolls = true) {
        val found = servers?.nearest(threadId)
        if (!found.isNullOrEmpty()) Rows(Modifier.padding(bottom = 16.dp)) {
            found.forEach { server ->
                key(server.port) {
                    ThingRow(
                        "localhost:${server.port}", listOfNotNull(say(R.string.thread_local_this_chat).takeIf { server.threadId == threadId }, server.process).joinToString(" · ").ifEmpty { null },
                        lead = { Icon(Icons.Globe, size = 20.dp, color = Vita.colors.muted) },
                        trailing = if (!stoppable || server.stopPid == null) null else ({
                            IconButton(Icons.Stop, say(R.string.thread_stop_2, "localhost:${server.port}"), tint = Vita.colors.rose, enabled = stopping == null, busy = stopping == server) { stop(server) }
                        }),
                    ) { onOpen(server.url) }
                }
            }
        } else if (found != null) Text(say(R.string.thread_local_none), Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp), color = Vita.colors.muted)
        Column(Modifier.fillMaxWidth()) {
            TextBox(
                typed, { typed = it; wrong = false }, say(R.string.thread_local_address), Modifier.fillMaxWidth(),
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), onDone = { go() },
            )
            if (wrong) Text(say(R.string.thread_local_wrong), Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
            Button(say(R.string.thread_local_open), Modifier.padding(top = 12.dp).fillMaxWidth(), enabled = typed.isNotBlank()) { go() }
        }
    }
}
