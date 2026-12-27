package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** The first computer in [machines] with old permissions that the user has not been told about. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> nextNotice(machines: Flow<List<T>>, old: (T) -> Flow<Boolean>, id: (T) -> String, seen: Flow<Set<String>>): Flow<T?> = machines
    .flatMapLatest { all -> if (all.isEmpty()) flowOf(emptyList()) else combine(all.map(old)) { flags -> all.filterIndexed { index, _ -> flags[index] } } }
    .combine(seen) { all, told -> all.firstOrNull { id(it) !in told } }

/**
 * Says once per computer that this phone still has the permissions of an older pairing, one computer at a
 * time. Belongs where every screen can show a sheet.
 */
@Composable
fun PermissionNotices() {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    LaunchedEffect(graph, navigator) {
        val next = nextNotice(graph.environments.connections.filterNotNull(), EnvironmentConnection::hasLegacyPermissions, EnvironmentConnection::id, graph.prefs.flow(DevicePrefs.permissionNoticesSeen))
        while (true) {
            val machine = next.filterNotNull().first()
            val closed = CompletableDeferred<Unit>()
            navigator.sheet { close ->
                // However the sheet goes away, the user has seen it.
                DisposableEffect(Unit) { onDispose { closed.complete(Unit) } }
                PermissionNotice(machine.saved.label, close) { navigator.open(Route.Pair(addTo = machine.id)) }
            }
            closed.await()
            graph.prefs[DevicePrefs.permissionNoticesSeen] = graph.prefs[DevicePrefs.permissionNoticesSeen] + machine.id
        }
    }
}

@Composable
internal fun PermissionNotice(label: String, close: () -> Unit, onPair: () -> Unit) = SettingSheet(null) {
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.settings_permissions_old_title, label), Vita.type.title, Modifier.padding(bottom = 12.dp).semantics { heading() })
        Text(stringResource(R.string.settings_permissions_old), Vita.type.body, Modifier.padding(bottom = 20.dp), color = Vita.colors.muted)
    }
    Button(stringResource(R.string.settings_pair_again), Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        close()
        onPair()
    }
    Button(stringResource(R.string.settings_not_now), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp), Tone.Quiet, onClick = close)
}
