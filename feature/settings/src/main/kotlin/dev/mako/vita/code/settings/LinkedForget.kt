package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import android.content.res.Resources
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.may
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.notice
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A link of one computer to another, as it was when somebody looked at it. */
@Immutable
internal data class MachineLink(val id: String, val label: String, val access: String?, val urls: List<String>, val linkedAt: String?) {
    companion object {
        fun of(link: JsonObject): MachineLink? = link["environmentId"].str()?.let { id ->
            MachineLink(id, link["label"].str().orEmpty().ifBlank { id }, link["access"].str(), link["urls"].arr().orEmpty().mapNotNull { it.str() }, link["linkedAt"].str())
        }
    }
}

/** Takes links away from the computer that holds them, each after a question. */
@Stable
internal class LinkForgetter(private val graph: Graph, private val navigator: Navigator, private val resources: Resources) {
    var busy by mutableStateOf(emptySet<String>())
        private set

    /** What went wrong last, for below the list. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** [listed] is what the page knows once the question is answered. [onDone] hears whether the link is gone. */
    fun ask(machine: Machine, link: MachineLink, listed: () -> List<MachineLink>, onDone: (gone: Boolean) -> Unit) = navigator.confirm(
        resources.getString(R.string.linked_forget_ask, link.label),
        resources.getString(R.string.linked_forget_detail, machine.label, link.label),
        resources.getString(R.string.linked_forget),
    ) { forget(machine, link, listed, onDone) }

    private fun EnvironmentConnection.mayForget(): Boolean = graph.environments.find(id) === this && link.value == Link.Online &&
        permissionCheck.value == PermissionCheck.Idle && config.value.can("peerLinks") && may(Scope.AccessWrite)

    private fun forget(machine: Machine, link: MachineLink, listed: () -> List<MachineLink>, onDone: (gone: Boolean) -> Unit) {
        if (link.id in busy) return
        val connection = machine.connection
        // The computer knows a link only by where it leads. One that was made anew meanwhile is not what the question was about.
        if (!connection.mayForget() || listed().none { it.id == link.id && it.linkedAt == link.linkedAt }) {
            navigator.toast(resources.getString(R.string.linked_forget_changed))
            return onDone(false)
        }
        busy += link.id
        problem = null
        graph.scope.launch(Dispatchers.Main) {
            // The sheet can stay open while a different client replaces this link.
            val fresh = readLinks(connection).getOrNull()?.mapNotNull(MachineLink::of)?.singleOrNull { it.id == link.id }
            if (fresh == null || fresh.linkedAt != link.linkedAt || !connection.mayForget()) {
                busy -= link.id
                navigator.toast(resources.getString(R.string.linked_forget_changed))
                onDone(false)
                return@launch
            }
            val answer = attempt { connection.call("peerLinks.unlink", buildJsonObject { put("environmentId", link.id) }).obj() }
            busy -= link.id
            val removed = answer.getOrNull()?.get("removed").bool()
            when {
                removed == null -> {
                    // It may have gone through. Only the computer's own reason is fit to be read.
                    val reason = (answer.exceptionOrNull() as? RpcException)?.takeIf { it.errorTag == "PeerLinkError" }?.message
                    val words = listOfNotNull(resources.getString(R.string.linked_forget_unconfirmed, link.label), reason).joinToString("\n")
                    problem = words
                    navigator.toast(words)
                }
                !removed -> navigator.toast(resources.getString(R.string.linked_forget_gone))
                answer.getOrNull()?.get("endedThere").bool() == true -> navigator.toast(resources.getString(R.string.linked_forgotten, link.label))
                // The other computer did not answer, or this one is too old to have asked it.
                else -> navigator.notice(resources.getString(R.string.linked_forgotten, link.label), resources.getString(R.string.linked_forgotten_here, link.label))
            }
            onDone(removed != null)
        }
    }
}

@Composable
internal fun rememberLinkForgetter(): LinkForgetter {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    return remember(graph, navigator, resources) { LinkForgetter(graph, navigator, resources) }
}

/** What is known about [link], and the way to end it. [onForget] is null for a phone that may not. */
internal fun Navigator.linkDetails(link: MachineLink, status: String, onForget: (() -> Unit)?) = sheet { close ->
    SheetBody(link.label, scrolls = true) {
        Text(status, Vita.type.body, Modifier.padding(horizontal = 4.dp))
        if (link.urls.isNotEmpty()) Text(link.urls.joinToString("\n"), Vita.type.small, Modifier.padding(horizontal = 4.dp).padding(top = 8.dp, bottom = 8.dp), color = Vita.colors.muted)
        val access = accessName(link.access)
        if (access != null) Rows { ValueRow(stringResource(R.string.settings_link_access), access) }
        if (onForget != null) Button(stringResource(R.string.linked_forget), Modifier.fillMaxWidth().padding(top = 16.dp), Tone.Danger) {
            close()
            onForget()
        }
    }
}

@Composable
private fun accessName(access: String?): String? =
    if (access == "read-only") stringResource(R.string.settings_access_read)
    else runtimeChoices(emptyList(), LocalResources.current).find { it.value != null && it.value == access }?.title
