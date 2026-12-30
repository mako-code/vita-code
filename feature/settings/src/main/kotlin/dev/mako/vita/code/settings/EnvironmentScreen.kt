package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import android.content.res.Resources
import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.connect.LocalNetworkNotice
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.PullRequestRouting
import dev.mako.vita.code.data.pullRequestRouting
import dev.mako.vita.code.data.setPullRequestRouting
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.strand.ComputerShape
import dev.mako.vita.code.ui.strand.LinkScene
import dev.mako.vita.code.ui.strand.LinkState
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.canRemove
import dev.mako.vita.protocol.connectedWords
import dev.mako.vita.protocol.displayName
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.pairingTarget
import dev.mako.vita.protocol.str
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@Composable
fun EnvironmentScreen(route: Route.Environment, onBack: (() -> Unit)? = LocalNavigator.current::back) {
    val open = openSettings()
    // Beside the list there is no page before this one. Its way back is the page of all computers.
    val leave = onBack ?: { open(SettingsPages.Computers, null, null) }
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val connection = connections?.find { it.id == route.environmentId }
    if (connection == null) {
        Page(stringResource(R.string.settings_machine), leave) {
            if (connections != null) item { Empty(stringResource(R.string.settings_machine_gone_title), stringResource(R.string.settings_machine_gone)) }
        }
        return
    }
    EnvironmentPage(connection, leave)
}

@Composable
private fun EnvironmentPage(connection: EnvironmentConnection, onBack: () -> Unit) {
    val open = openSettings()
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val saved by connection.record.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val config by connection.config.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val check by connection.permissionCheck.collectAsStateWithLifecycle()
    val granted = scopes.takeUnless { link == Link.Online && check != PermissionCheck.Idle }
    val routing by graph.prefs.state(DevicePrefs.pullRequestRouting)
    val machine = Machine(connection, link, config, granted, emptyMap())
    val outdated = (link as? Link.Blocked)?.problem?.trouble == LinkTrouble.MachineOutdated
    val route by connection.route.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val delays = if (saved.enabled) rememberDelays(connection, saved.routes, route?.id) else emptyMap()
    val health = rememberHealth(connection)
    var removing by remember { mutableStateOf(false) }
    // The page leaves with what it showed. With the last computer the whole window changes, so that waits until it has left.
    DisposableEffect(connection) {
        onDispose {
            if (!removing) return@onDispose
            val overConnect = connection.saved.routes.any { it.isRelay }
            graph.scope.launch {
                graph.environments.remove(connection.id)
                graph.outbox.forget(connection.id)
                graph.drafts.forget(connection.id)
                if (overConnect) navigator.toast(resources.getString(R.string.settings_machine_removed, connection.saved.label), resources.getString(R.string.settings_page_connect)) { navigator.open(Route.Settings(SettingsPages.Connect)) }
            }
        }
    }
    ComputerPage(
        saved.label, link, route, route?.let { delays[it.id] }, ComputerShape.of(machine.settings["environmentIcon"].str() ?: descriptor?.platform?.machine), onBack,
        onAdd = { navigator.open(Route.Pair(addTo = connection.id)) },
    ) {
        item(key = "state", contentType = "state") {
            Column {
                ConnectionState(connection, machine)
                LocalNetworkNotice(connection)
            }
        }
        item(key = "identity", contentType = "rows") { ComputerIdentity(machine, saved.routes, route?.id) }
        item(key = "health", contentType = "health") { HealthPart(connection, health) }
        item(key = "routes", contentType = "routes") { Routes(connection, delays) }
        item(key = "use", contentType = "rows") {
            Rows(Modifier.padding(top = 12.dp)) {
                ToggleRow(stringResource(R.string.settings_machine_on), saved.enabled, Modifier.spot(Spot.MachineOn), note = stringResource(R.string.settings_machine_on_detail)) { on ->
                    graph.scope.launch { graph.environments.setEnabled(connection.id, on) }
                }
                ToggleRow(stringResource(R.string.settings_machine_pin), saved.pinned, Modifier.spot(Spot.MachinePin), note = stringResource(R.string.settings_machine_pin_detail)) { on ->
                    graph.scope.launch { graph.environments.setPinned(connection.id, on) }
                }
            }
        }
        if (outdated) {
            section("version", "T3 Code") { VersionRows(machine, outdated = true) }
        } else if (machine.ready) {
            section("version", "T3 Code") { VersionRows(machine, outdated = false) }
            if (config.can("databaseStorage")) {
                item(key = "database") { DatabaseNotice(listOf(machine), dismissible = false) }
            }
            providerVersions(machine, resources)
        }
        item(key = "access", contentType = "rows") {
            Rows(Modifier.padding(top = 12.dp), stringResource(R.string.settings_access)) {
                ValueRow(
                    stringResource(R.string.settings_your_permissions), granted?.let { all -> stringResource(R.string.settings_permissions_count, AllPermissions.count { it.first in all }, AllPermissions.size) }, Modifier.spot(Spot.MachineRights),
                    onClick = { navigator.sheet { PermissionSheet(connection) } },
                )
                if (machine.maySeeAccess()) OpenRow(stringResource(R.string.settings_sharing_title)) { open(SettingsPages.Access, connection.id, it) }
                val old by connection.hasLegacyPermissions.collectAsStateWithLifecycle()
                if (old) {
                    ValueRow(stringResource(R.string.settings_pair_again), onClick = { navigator.open(Route.Pair(addTo = connection.id)) })
                    Note(stringResource(R.string.settings_permissions_old_row), Modifier.padding(bottom = 6.dp))
                }
                val chosen = remember(routing, saved) { graph.prefs.pullRequestRouting(saved) }
                val name = stringResource(R.string.settings_routing)
                val choices = listOf(
                    Choice(PullRequestRouting.Off, stringResource(R.string.settings_off), stringResource(R.string.settings_routing_off)),
                    Choice(PullRequestRouting.Read, stringResource(R.string.settings_routing_read), stringResource(R.string.settings_routing_read_detail)),
                    Choice(PullRequestRouting.ReadAndAct, stringResource(R.string.settings_routing_act), stringResource(R.string.settings_routing_act_detail)),
                )
                PickRow(name, choices, chosen, modifier = Modifier.spot(Spot.MachineRouting), unfolded = Spot.MachineRouting.isAim()) { graph.prefs.setPullRequestRouting(saved, it) }
                if (machine.settings["workflowsEnabled"].bool() == true) ValueRow(stringResource(R.string.settings_workflows), onClick = { navigator.open(Route.Workflows(connection.id)) })
            }
        }
        item(key = "linked") { LinkedMachines(machine) }
        item(key = "remove", contentType = "rows") {
            val overConnect = saved.routes.any { it.isRelay }
            Rows(Modifier.padding(top = 12.dp)) { ValueRow(stringResource(R.string.settings_machine_remove), modifier = Modifier.spot(Spot.MachineRemove), danger = true, onClick = {
                navigator.confirm(
                    resources.getString(R.string.settings_machine_remove_title, saved.label),
                    resources.getString(if (overConnect) R.string.settings_machine_remove_connect else R.string.settings_machine_remove_detail),
                    resources.getString(R.string.settings_machine_remove_action),
                ) {
                    removing = true
                    onBack()
                }
            }) }
        }
    }
}

private val Link.state: LinkState
    get() = when (this) {
        Link.Online -> LinkState.Live
        Link.Connecting -> LinkState.OnItsWay
        Link.Off -> LinkState.Off
        is Link.Retrying, is Link.Blocked -> LinkState.Broken
    }

/** The line to one computer in a picture, and how it is in one sentence. */
@Composable
internal fun ComputerPage(name: String, link: Link, route: SavedRoute?, delay: Int?, shape: ComputerShape, onBack: () -> Unit, onAdd: () -> Unit, content: LazyListScope.() -> Unit) {
    val headline = when (link) {
        Link.Online -> if (route?.kind == RouteKind.Lan || route?.kind == RouteKind.Loopback) R.string.settings_here else R.string.settings_reached
        Link.Connecting -> R.string.settings_on_way
        Link.Off -> R.string.settings_switched_off
        is Link.Retrying, is Link.Blocked -> R.string.settings_lost
    }
    val list = rememberLazyListState()
    Page(
        name, onBack, state = list, headline = stringResource(headline, name), picture = { LinkScene(link.state, delay = delay, shape = shape) },
        actions = { IconButton(Icons.Plus, stringResource(R.string.settings_route_add), onClick = onAdd) }, content = aimed(list, above = 1, content),
    )
}

/** What the connection is doing, in one sentence, and when it fails, why and the way out. */
@Composable
private fun ConnectionState(connection: EnvironmentConnection, machine: Machine) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val copy = rememberCopy()
    val online by graph.environments.online.collectAsStateWithLifecycle()
    val route by connection.route.collectAsStateWithLifecycle()
    val version = connection.descriptor.collectAsStateWithLifecycle().value?.serverVersion
    val lastWay = remember(connection) { arrayOfNulls<String>(1) }
    val diagnosis = remember(machine.link, online, version, resources) { diagnose(machine.link, machine.label, online, graph.environments.client.appVersion, version, resources) }
    val trace = when (val link = machine.link) {
        is Link.Blocked -> link.problem?.traceId
        is Link.Retrying -> link.problem?.traceId
        else -> null
    }
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().then(if (trace == null) Modifier else Modifier.touchRow(inset = 0.dp, onLongPress = { copy(trace); navigator.toast(resources.getString(R.string.settings_trace_copied)) }) { }),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val way = route?.takeIf { machine.link == Link.Online }?.connectedWords
            if (way != null) lastWay[0] = way
            // On the way back the line keeps its room, or all of the page would go up and down with every short gap.
            if (machine.link == Link.Connecting) lastWay[0]?.let { Text(it, Vita.type.body, Modifier.alpha(0f).clearAndSetSemantics { }) }
            else if (machine.link != Link.Off) Text(
                diagnosis?.headline ?: way ?: machine.statusText(resources),
                Vita.type.body, color = if (machine.link is Link.Blocked) Vita.colors.rose else Vita.colors.muted,
            )
        }
        // One that comes while somebody reads waits for the next visit.
        val stall = remember(connection, machine.config != null) { machine.config?.stall }
        if (stall != null && machine.link == Link.Online) {
            val load = stall.load
            val cores = stall.cores
            Text(stringResource(R.string.settings_froze, machine.label, measured(MeasureFormat.FormatWidth.WIDE, listOf(MeasureUnit.SECOND to (stall.durationMs + 500) / 1000))), Vita.type.row, color = Vita.colors.amber)
            Text(
                if (load != null && load > cores) resources.getQuantityString(R.plurals.settings_froze_load, cores.toInt(), Math.round(load), cores) else stringResource(R.string.settings_froze_busy),
                Vita.type.small, color = Vita.colors.muted,
            )
        }
        if (diagnosis != null) {
            Text(diagnosis.steps.first(), Vita.type.body)
            diagnosis.attempt?.let { Text(stringResource(R.string.settings_attempt, it), Vita.type.small, color = Vita.colors.faint) }
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val problem = (machine.link as? Link.Blocked)?.problem?.trouble
                if ((problem == LinkTrouble.Refused || problem == LinkTrouble.SignIn) && connection.saved.routes.none { it.isRelay }) {
                    Button(stringResource(R.string.settings_pair_again)) { navigator.open(Route.Pair(address = connection.saved.baseUrl, addTo = connection.id)) }
                } else {
                    Button(stringResource(R.string.settings_try_now)) {
                        connection.wake()
                    }
                }
                Button(stringResource(R.string.settings_details), tone = Tone.Quiet) { navigator.sheet { DiagnosisSheet(machine.label, diagnosis) } }
            }
        }
    }
}

@Composable
internal fun DiagnosisSheet(label: String, diagnosis: Diagnosis) {
    val copy = rememberCopy()
    val openPage = rememberOpenPage()
    val resources = LocalResources.current
    val title = stringResource(R.string.settings_diagnosis_title, label)
    SheetBody(diagnosis.headline) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            diagnosis.hops.forEach { hop ->
                val color = when (hop.result) {
                    HopResult.Fine -> Vita.colors.mint
                    HopResult.Failed -> Vita.colors.rose
                    HopResult.Unknown -> Vita.colors.faint
                }
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (hop.result == HopResult.Fine) Icons.Check else if (hop.result == HopResult.Failed) Icons.Close else SettingsIcons.Dash, size = 17.dp, color = color)
                    Text(hop.name, Vita.type.row, Modifier.weight(1f), color = if (hop.result == HopResult.Unknown) Vita.colors.muted else Vita.colors.ink)
                    Text(stringResource(hop.result.label), Vita.type.small, color = Vita.colors.muted)
                }
            }
            Text(stringResource(R.string.settings_what_to_try), Vita.type.label, Modifier.padding(top = 20.dp, bottom = 6.dp), color = Vita.colors.muted)
            diagnosis.steps.forEachIndexed { index, step ->
                Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${index + 1}", Vita.type.body, color = Vita.colors.faint)
                    Text(step, Vita.type.body)
                }
            }
            Text(stringResource(R.string.settings_facts), Vita.type.label, Modifier.padding(top = 20.dp, bottom = 6.dp), color = Vita.colors.muted)
            diagnosis.facts.forEach { (name, value) ->
                NameAndValue(
                    name = { Text(name, Vita.type.small, color = Vita.colors.muted) },
                    value = { Text(value, Vita.type.small) },
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            FlowRow(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(stringResource(R.string.settings_copy_diagnostics), tone = Tone.Quiet) { copy(diagnosis.text(title, resources)) }
                if (diagnosis.help != null) Button(stringResource(R.string.settings_more_info), tone = Tone.Quiet) { openPage(diagnosis.help) }
            }
        }
    }
}

/** Every saved way to reach the computer with its delay, tried from top to bottom. The one in use is marked. */
@Composable
private fun Routes(connection: EnvironmentConnection, delays: Map<String, Int?>) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val saved by connection.record.collectAsStateWithLifecycle()
    val current by connection.route.collectAsStateWithLifecycle()
    val used = current.takeIf { saved.enabled }
    val refused by connection.refusedRoutes.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf<String?>(null) }

    fun move(route: SavedRoute, by: Int) {
        val order = saved.routes.map { it.id }.toMutableList()
        val at = order.indexOf(route.id)
        if (at < 0 || at + by !in order.indices) return
        order.add(at + by, order.removeAt(at))
        graph.scope.launch { graph.environments.orderRoutes(connection.id, order) }
    }

    fun menu(route: SavedRoute, name: String): Menu {
        val at = saved.routes.indexOf(route)
        val first = saved.routes.firstOrNull { it.credential != null }?.id == route.id
        val order = listOfNotNull(
            Act(resources.getString(R.string.settings_move_up)) { move(route, -1) }.takeIf { at > 0 },
            Act(resources.getString(R.string.settings_move_down)) { move(route, 1) }.takeIf { at < saved.routes.lastIndex },
        )
        val change = listOfNotNull(
            Act(resources.getString(R.string.settings_route_pair_direct)) {
                pairing = route.id
                problem = null
                work.launch {
                    attempt { graph.scope.async { graph.environments.pairDirectly(connection.id, route.id) }.await() }.onFailure { problem = it.message }
                    pairing = null
                }
            }.takeIf { route.isConnectLearned && used?.signsInThroughConnect == true },
            Act(resources.getString(R.string.settings_pair_again)) { navigator.open(Route.Pair(address = route.address, addTo = connection.id)) }
                .takeIf { route.address != null && !route.isConnectLearned && (route.id in refused || route.credential != null) },
            Act(resources.getString(R.string.settings_route_change)) { navigator.sheet { close -> AddressSheet(connection, close) } }.takeIf { first },
        )
        val remove = listOfNotNull(
            Ask(resources.getString(R.string.settings_route_remove), resources.getString(R.string.settings_route_remove_title), resources.getString(R.string.settings_route_remove)) {
                graph.scope.launch { graph.environments.removeRoute(connection.id, route.id) }
            }.takeIf { saved.routes.canRemove(route) },
        )
        val about = if (route.isRelay) resources.getString(R.string.settings_route_relay) else route.address?.bareAddress()
        return Menu(MenuHead(name, listOfNotNull(about, resources.getString(R.string.settings_route_found).takeIf { route.learned }).joinToString("  ·  ")), groups = listOf(change, order, remove).filter { it.isNotEmpty() })
    }

    Rows(Modifier.padding(top = 8.dp).spot(Spot.MachineWays), stringResource(R.string.settings_ways)) {
        // Several addresses in one network are one way for whoever reads this. Its menu tells them apart.
        saved.routes.groupBy { it.wayName(resources) }.forEach { (name, routes) ->
            val here = routes.find { it.id == used?.id }
            val route = here ?: routes.minBy { delays[it.id] ?: Int.MAX_VALUE }
            val origin = rememberOrigin()
            fun value(route: SavedRoute): String? {
                if (!saved.enabled) return null
                if (pairing == route.id) return resources.getString(R.string.settings_route_pairing)
                delays[route.id]?.let { return milliseconds(it) }
                return when {
                    used?.id == route.id -> resources.getString(R.string.settings_route_in_use)
                    route.id in refused -> resources.getString(R.string.settings_route_refused)
                    route.isOverConnect -> resources.getString(R.string.settings_route_relay)
                    route.id in delays -> resources.getString(R.string.settings_route_silent)
                    else -> null
                }
            }
            key(name) {
                ValueRow(name, value(route), Modifier.menuOrigin(origin), chosen = here != null) {
                    menus.open(
                        if (routes.size == 1) menu(route, name)
                        else Menu(MenuHead(name), groups = listOf(routes.map { one -> Page(one.url?.host?.takeIf { !one.isOverConnect } ?: one.displayName, if (one.id == used?.id) resources.getString(R.string.settings_route_in_use) else value(one), note = one.address?.bareAddress()?.takeIf { one.isOverConnect }) { menu(one, name).groups } })),
                        origin,
                    )
                }
            }
        }
        Problem(problem)
    }
}

/** A way as a person would call it. */
private fun SavedRoute.wayName(resources: Resources): String = if (kind == RouteKind.Lan) resources.getString(R.string.settings_local_network) else displayName

@Composable
internal fun AddressSheet(connection: EnvironmentConnection, close: () -> Unit) {
    val graph = LocalGraph.current
    val work = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf(connection.saved.routes.firstOrNull { it.credential != null }?.address.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val unreadable = stringResource(R.string.settings_address_unreadable)
    SheetBody(stringResource(R.string.settings_route_change)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_route_change_detail), Vita.type.small, Modifier.padding(start = 4.dp, bottom = 12.dp), color = Vita.colors.muted)
            TextBox(address, { address = it; problem = null }, stringResource(R.string.settings_address))
            Problem(problem)
        }
        Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = address.isNotBlank()) {
            val target = runCatching { pairingTarget(address, "x").httpBaseUrl }.getOrNull()
            if (target == null) {
                problem = unreadable
                return@Button
            }
            work.launch { attempt { graph.environments.changeAddress(connection.id, target) }.onSuccess { close() }.onFailure { problem = it.message } }
        }
    }
}

internal val AllPermissions = listOf(
    Scope.OrchestrationRead.wire to R.string.settings_scope_view, Scope.OrchestrationOperate.wire to R.string.settings_scope_operate,
    Scope.SettingsWrite.wire to R.string.settings_scope_settings, Scope.ProvidersManage.wire to R.string.settings_scope_providers,
    Scope.EnvironmentMaintain.wire to R.string.settings_scope_maintain, Scope.PreviewOperate.wire to R.string.settings_scope_previews,
    Scope.DiagnosticsRead.wire to R.string.settings_scope_usage, Scope.TerminalRead.wire to R.string.settings_scope_terminal_read,
    Scope.TerminalOperate.wire to R.string.settings_scope_terminal, Scope.SourceControlWrite.wire to R.string.settings_scope_source_control,
    Scope.FilesystemRead.wire to R.string.settings_scope_files_read, Scope.FilesystemWrite.wire to R.string.settings_scope_files_write,
    Scope.AccessRead.wire to R.string.settings_scope_access_read, Scope.AccessWrite.wire to R.string.settings_scope_access_write,
    Scope.RelayRead.wire to R.string.settings_scope_relay_read, Scope.RelayWrite.wire to R.string.settings_scope_relay_write,
    "relay:configure" to R.string.settings_scope_relay_configure,
)

/** The session can finish loading (or need another try) with this sheet still open. */
@Composable
internal fun PermissionSheet(connection: EnvironmentConnection) {
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val check by connection.permissionCheck.collectAsStateWithLifecycle()
    val online = link == Link.Online
    if (online && check == PermissionCheck.Failed) {
        SheetBody(stringResource(R.string.settings_your_permissions)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.share_check_permissions, connection.saved.label), Vita.type.body, Modifier.padding(4.dp), color = Vita.colors.muted)
                ValueRow(stringResource(R.string.settings_pair_retry), onClick = connection::retryPermissions)
            }
        }
    } else {
        PermissionSheet(scopes.takeUnless { online && check == PermissionCheck.Checking }, online)
    }
}

@Composable
internal fun PermissionSheet(granted: Set<String>?, online: Boolean) = SheetBody(stringResource(R.string.settings_your_permissions)) {
    if (granted == null) {
        Text(stringResource(if (online) R.string.settings_permissions_checking else R.string.settings_permissions_offline), Vita.type.body, Modifier.padding(horizontal = 4.dp), color = Vita.colors.muted)
        return@SheetBody
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.settings_permissions_detail), Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), color = Vita.colors.muted)
        AllPermissions.sortedByDescending { it.first in granted }.forEach { (wire, name) ->
            val allowed = wire in granted
            ValueRow(stringResource(name), stringResource(if (allowed) R.string.settings_allowed else R.string.settings_not_granted), Modifier.layoutWider(16.dp), enabled = allowed)
        }
    }
}

/** Agents there, their versions, and updates for those that can be updated from here. */
private fun LazyListScope.providerVersions(machine: Machine, resources: Resources) =
    section("providers", resources.getString(R.string.settings_group_agents)) { Column(Modifier.spot(Spot.MachineAgents)) { ProviderVersions(machine) } }
