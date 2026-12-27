package dev.mako.vita.code.connect

import dev.mako.vita.code.ui.ButtonPair
import android.icu.text.ListFormatter
import androidx.compose.ui.platform.LocalResources
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val DevicesSeen = pref("connectDevicesSeenThrough", emptyMap<String, Long>())

private class Watched(val id: String, val label: String, val asks: Boolean, val access: Access)

/** Access lists of the machines this phone may manage. Machines it may not manage are left alone. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Environments.managedAccess(): Flow<List<Watched>> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) return@flatMapLatest flowOf(emptyList())
    combine(all.map { it.managedAccess() }) { hosts -> hosts.filterNotNull() }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun EnvironmentConnection.managedAccess(): Flow<Watched?> =
    scopes.map { it != null && Scope.AccessWrite.wire in it }.distinctUntilChanged().flatMapLatest { manages ->
        if (!manages) return@flatMapLatest flowOf(null)
        val asks = config.map { it.settings()["requireConnectDeviceApproval"].bool() == true }.distinctUntilChanged()
        val access = follow("subscribeAuthAccess").scan(Access()) { state, event -> state.apply(event) }.catch { emit(Access()) }
        // Nobody can answer for a device while the machine it waits at is away. It asks again when that is back.
        val there = link.map { it == Link.Online }.distinctUntilChanged()
        combine(asks, access, there) { needed, current, online -> Watched(id, saved.label, needed, if (online) current else current.copy(links = emptyList())) }
    }

/** Asks about devices that want in, one at a time and oldest first, over whatever is on screen. */
@Composable
fun ConnectPrompts() {
    val graph = LocalGraph.current
    val environments = graph.environments
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val hosts by remember(environments) { environments.managedAccess() }.collectAsStateWithLifecycle(emptyList())
    var answered by remember { mutableStateOf(emptySet<String>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val text = LocalResources.current

    val asking = askingOf(hosts.filter { it.asks }.associate { it.id to (it.label to it.access) }).firstOrNull { it.link.id !in answered }
    LaunchedEffect(asking?.link?.id) { problem = null }

    fun answer(request: Asking, approve: Boolean) {
        busy = true
        problem = null
        scope.launch {
            try {
                val path = if (approve) "/api/auth/connect-devices/approve" else "/api/auth/pairing-links/revoke"
                val result = environments.find(request.environmentId)?.post(path, buildJsonObject { put(if (approve) "pairingLinkId" else "id", request.link.id) }).obj()
                answered = answered + request.link.id
                Haptics.commit(view)
                if (result?.get(if (approve) "approved" else "revoked").bool() != true) navigator.toast(text.getString(R.string.connect_answer_gone))
            } catch (_: IOException) {
                Haptics.reject(view)
                problem = text.getString(R.string.connect_answer_failed, request.machine)
            } catch (error: RpcException) {
                problem = error.message
            } finally {
                busy = false
            }
        }
    }

    if (asking != null) {
        Prompt(text.getString(R.string.connect_let_in)) {
            Text(text.getString(R.string.connect_let_in), Vita.type.title)
            Text(text.getString(R.string.connect_let_in_about, asking.device(text), asking.machine), Vita.type.body, Modifier.padding(top = 8.dp), color = Vita.colors.muted)
            Text(asking.code, Vita.type.headline.copy(fontFamily = Vita.type.code.fontFamily), Modifier.padding(top = 24.dp), maxLines = 2)
            Text(text.getString(R.string.connect_let_in_code), Vita.type.small, Modifier.padding(top = 4.dp), color = Vita.colors.muted)
            problem?.let { Text(it, Vita.type.small, Modifier.padding(top = 12.dp), color = Vita.colors.rose) }
            ButtonPair(
                Modifier.padding(top = 24.dp),
                back = { Button(text.getString(R.string.connect_deny), it, tone = Tone.Quiet, enabled = !busy) { answer(asking, false) } },
            ) { Button(text.getString(R.string.connect_approve), it, enabled = !busy) { answer(asking, true) } }
        }
        return
    }

    val seen by graph.prefs.state(DevicesSeen)
    val arrivals = remember(hosts, seen) { arrivalsOf(hosts.associate { it.id to (it.label to it.access) }, seen) }
    // Devices let in by hand are already known. Only machines that ask nobody announce them.
    val open = remember(hosts, seen) { arrivalsOf(hosts.filter { !it.asks }.associate { it.id to (it.label to it.access) }, seen) }
    val markSeen = { graph.prefs[DevicesSeen] = graph.prefs[DevicesSeen] + arrivals.seen }
    if (open.devices.isEmpty()) {
        LaunchedEffect(arrivals.seen) { if (arrivals.seen.isNotEmpty()) markSeen() }
        return
    }
    val count = open.devices.size
    val lists = ListFormatter.getInstance()
    Prompt(text.getString(R.string.connect_arrived)) {
        Text(text.getQuantityString(R.plurals.connect_arrived_title, count, count), Vita.type.title)
        Text(
            text.getQuantityString(R.plurals.connect_arrived_about, count, count, lists.format(open.devices.map { it.name(text) }), lists.format(open.machines)),
            Vita.type.body, Modifier.padding(top = 8.dp), color = Vita.colors.muted,
        )
        Button(text.getString(R.string.connect_that_was_me), Modifier.fillMaxWidth().padding(top = 24.dp)) { markSeen() }
    }
}

/** A question that needs an answer: touching beside it does nothing. */
@Composable
internal fun Prompt(name: String, content: @Composable ColumnScope.() -> Unit) {
    Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val rise = remember { Animatable(0f) }
        LaunchedEffect(Unit) { rise.animateTo(1f, Springs.spatial()) }
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().semantics { paneTitle = name }
                    .graphicsLayer { translationY = (1f - rise.value) * size.height; alpha = rise.value.coerceIn(0f, 1f) }
                    .background(Vita.colors.raised, Shapes.card).padding(24.dp).verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}
