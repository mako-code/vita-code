package dev.mako.vita.code.connect

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.kind
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

private val Asked = pref("localNetworkAsked", false)
private val Told = pref("localNetworkTold", false)

enum class LocalAccessState {
    Allowed, Ask,

    /** Android won't show its question again. Only its settings can change that. */
    Refused,
}

/** Android's permission for the local network, which it has from version 17 on. */
@Stable
class LocalAccess internal constructor(private val graph: Graph, private val activity: Activity?) {
    var state by mutableStateOf(read())
        private set
    internal var launch: () -> Unit = {}
    private var then: () -> Unit = {}

    private fun read(): LocalAccessState = when {
        graph.environments.localNetwork.allowed -> LocalAccessState.Allowed
        graph.prefs[Asked] && activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK) != true -> LocalAccessState.Refused
        else -> LocalAccessState.Ask
    }

    internal fun refresh() {
        val before = state
        state = read()
        // Computers at a local address were out of reach until now.
        if (before != LocalAccessState.Allowed && state == LocalAccessState.Allowed) graph.environments.wakeAll()
    }

    /** Shows Android's question, and goes on with [next] whatever the answer is. */
    fun ask(next: () -> Unit = {}) {
        if (state != LocalAccessState.Ask) return next()
        then = next
        launch()
    }

    internal fun answered() {
        graph.prefs[Asked] = true
        refresh()
        then.also { then = {} }()
    }
}

@Composable
fun rememberLocalAccess(): LocalAccess {
    val graph = LocalGraph.current
    val activity = LocalActivity.current
    val access = remember(graph, activity) { LocalAccess(graph, activity) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access.answered() }
    access.launch = { ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access.refresh() }
    return access
}

fun Context.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}

/**
 * Asks once when a saved computer stays out of reach because Android guards the local network. After a no,
 * the computer itself says what is wrong.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
fun LocalNetworkPrompt() {
    val graph = LocalGraph.current
    val told by graph.prefs.state(Told)
    if (told || graph.environments.localNetwork.allowed) return
    val access = rememberLocalAccess()
    val cut by remember(graph) {
        graph.environments.connections.flatMapLatest { all ->
            if (all.isNullOrEmpty()) flowOf(null) else combine(all.map { it.link }) { links ->
                all.zip(links.toList()).firstOrNull { (_, link) -> (link as? Link.Retrying)?.problem?.trouble == LinkTrouble.LocalNetwork }?.first?.saved?.label
            }
        }
    }.collectAsStateWithLifecycle(null)
    val name = cut ?: return
    if (access.state != LocalAccessState.Ask) return
    val title = stringResource(R.string.connect_near_home_title)
    Prompt(title) {
        Text(title, Vita.type.title)
        Text(stringResource(R.string.connect_near_home_about, name), Vita.type.body, Modifier.padding(top = 8.dp), color = Vita.colors.muted)
        ButtonPair(
            Modifier.padding(top = 24.dp),
            back = { Button(stringResource(R.string.connect_near_later), it, tone = Tone.Quiet) { graph.prefs[Told] = true } },
        ) { at -> Button(stringResource(R.string.connect_near_allow), at) { access.ask { graph.prefs[Told] = true } } }
    }
}

/** On a computer's own page: that Android cuts off its local address, and the way to allow it. Shows nothing otherwise. */
@Composable
fun LocalNetworkNotice(connection: EnvironmentConnection, modifier: Modifier = Modifier) {
    val saved by connection.record.collectAsStateWithLifecycle()
    if (saved.routes.none { it.kind == RouteKind.Lan }) return
    val access = rememberLocalAccess()
    if (access.state == LocalAccessState.Allowed) return
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // While another way works this is an offer and no trouble.
        val link by connection.link.collectAsStateWithLifecycle()
        val online = link == Link.Online
        Text(stringResource(if (online) R.string.connect_near_direct_offer else R.string.connect_near_refused), Vita.type.small, color = if (online) Vita.colors.muted else Vita.colors.amber)
        if (access.state == LocalAccessState.Ask) Button(stringResource(R.string.connect_near_allow), tone = Tone.Quiet) { access.ask() }
        else Button(stringResource(R.string.connect_open_android), tone = Tone.Quiet) { context.openAppSettings() }
    }
}
