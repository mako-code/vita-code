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
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.serversOnLocalhost
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.nearest
import dev.mako.vita.protocol.typedLocalPage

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
    val servers by remember(connection) { connection.serversOnLocalhost() }.collectAsStateWithLifecycle(null)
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
