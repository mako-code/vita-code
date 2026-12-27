package dev.mako.vita.code.ui.thread

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.may
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.HoldSheet
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A link that lets one person watch this thread and propose messages. */
@Immutable
data class GuestShare(val id: String, val expiresAt: Long, val guest: String?, val pending: Int)

fun guestShareOf(thread: JsonObject): GuestShare? {
    val share = thread["guestShare"].obj() ?: return null
    return GuestShare(
        share["id"].str() ?: return null, share["expiresAt"].str()?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0, share["guestName"].str(),
        share["messages"].arr().orEmpty().count { it.obj()?.get("status").str() == "pending" },
    )
}

/** Why the machine would not make a link. It sends the reason, and the words are ours. */
fun guestProblem(error: RpcException, machine: String): String = when (error.error.obj()?.get("reason").str()) {
    "disabled" -> say(R.string.core_guest_off, machine)
    "connect_unavailable" -> say(R.string.core_guest_needs_connect, machine)
    "thread_unavailable" -> say(R.string.core_guest_cannot)
    "read_failed" -> say(R.string.core_guest_unread, machine)
    "changed" -> say(R.string.core_guest_changed)
    else -> error.message ?: say(R.string.core_guest_failed, machine)
}

/** Who can see this thread besides its owner, kept current. */
@Composable
fun rememberGuestShare(states: StateFlow<ThreadState>): GuestShare? {
    val share by remember(states) { states.map { it.thread }.distinctUntilChanged { a, b -> a === b }.map(::guestShareOf).distinctUntilChanged().flowOn(Dispatchers.Default) }
        .collectAsStateWithLifecycle(remember(states) { guestShareOf(states.value.thread) })
    return share
}

/** Turns true on its own at [at]. */
@Composable
fun rememberPassed(connection: EnvironmentConnection, at: Long?): Boolean {
    var passed by remember(at) { mutableStateOf(at != null && at <= connection.serverNow()) }
    WhileSeen(at) {
        if (at == null || passed) return@WhileSeen
        delay((at - connection.serverNow()).coerceAtLeast(0))
        passed = true
    }
    return passed
}

/** Whether this computer offers guest links to this phone. */
fun EnvironmentConnection.mayShareWithGuest(): Boolean {
    val config = config.value
    return may(Scope.AccessWrite) && config.settings()["guestSharingEnabled"].bool() == true && config?.policy?.limits?.get("connect").bool() != false
}

@Composable
private fun Note(text: String, color: Color = Vita.colors.muted) = Text(text, Vita.type.body, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = color)

/** A link on its way. It outlives its sheet, because the machine shows each link only once. */
@Stable
private class NewLink {
    var creating by mutableStateOf(false)
    var url by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
    var visible = false
}

/** Makes a one-time link for one person, after saying what that person sees. [session] is the thread's own where it is open. */
fun Navigator.shareWithGuest(graph: Graph, connection: EnvironmentConnection, threadId: String, session: ThreadSession? = null) =
    GuestLink(this, graph, connection, threadId, session).show()

private class GuestLink(private val navigator: Navigator, private val graph: Graph, private val connection: EnvironmentConnection, private val threadId: String, private val session: ThreadSession?) {
    private val link = NewLink()
    private val machine: String get() = connection.saved.label

    private fun create() {
        if (link.creating) return
        link.creating = true
        link.problem = null
        graph.scope.launch(Dispatchers.Main) {
            try {
                val answer = connection.call("guestShare.create", buildJsonObject { put("threadId", threadId) }).obj()
                link.url = answer?.get("url").str()
                if (link.url == null) link.problem = say(R.string.core_guest_none, machine)
            } catch (_: IOException) {
                link.problem = say(R.string.core_move_not_connected, machine)
            } catch (error: RpcException) {
                link.problem = guestProblem(error, machine)
            }
            link.creating = false
            // The sheet was put away while the link was made. The link shows only once, so it comes back with it.
            if (!link.visible) link.problem?.let(navigator::toast) ?: show()
        }
    }

    fun show() = navigator.sheet { close ->
        HoldSheet(busy = link.creating)
        // From a list the thread is read for as long as the sheet is up, for the guest it may have already.
        val read = session ?: remember { ThreadSession(connection, threadId, ThreadCache.of(graph.context)) }.also { LaunchedEffect(it) { it.run() } }
        val share = rememberGuestShare(read.state)
        val expired = rememberPassed(connection, share?.expiresAt)
        val state by read.state.collectAsStateWithLifecycle()
        val online = connection.link.collectAsStateWithLifecycle().value == Link.Online
        var copied by remember { mutableStateOf(false) }
        DisposableEffect(link) {
            link.visible = true
            onDispose { link.visible = false }
        }
        SheetBody(say(R.string.core_menu_guest), scrolls = true) {
            val url = link.url
            if (url != null) {
                SelectionContainer(Modifier.padding(horizontal = 4.dp)) { Text(url, Vita.type.code, Modifier.fillMaxWidth().background(Vita.colors.lifted, Shapes.tile).padding(12.dp), maxLines = 4) }
                Note(say(R.string.core_guest_send))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(if (copied) say(R.string.core_guest_copied) else say(R.string.core_guest_copy), Modifier.weight(1f), Tone.Quiet) {
                        graph.context.copySecret(url)
                        copied = true
                    }
                    Button(say(R.string.core_menu_share), Modifier.weight(1f)) {
                        close()
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                        graph.context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                return@SheetBody
            }
            val pending = share?.pending ?: 0
            val active = share.takeIf { !expired }
            Note(say(R.string.core_guest_about))
            Note(
                when {
                    pending > 0 -> say(R.string.core_guest_waiting)
                    active?.guest != null -> say(R.string.core_guest_replaces, active.guest)
                    active != null -> say(R.string.core_guest_active)
                    else -> say(R.string.core_guest_once)
                },
                color = Vita.colors.ink,
            )
            val problem = link.problem ?: if (!online) say(R.string.core_move_not_connected, machine) else null
            if (problem != null) Text(problem, Vita.type.small, Modifier.padding(horizontal = 4.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = if (link.problem != null) Vita.colors.rose else Vita.colors.muted)
            Button(
                if (link.creating) say(R.string.core_guest_creating) else if (link.problem != null) say(R.string.core_guest_again) else if (active != null) say(R.string.core_guest_create_new) else say(R.string.core_guest_create),
                Modifier.fillMaxWidth().padding(top = 12.dp), enabled = !link.creating && online && state.live && pending == 0 && connection.may(Scope.AccessWrite),
            ) { create() }
        }
    }
}
