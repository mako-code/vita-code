package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import android.content.res.Resources
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.connectLinked
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LinkedPairing
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A computer that one of this phone's computers is linked with, and this phone is not. A link serves the agents and shows no threads here. */
@Immutable
internal data class LinkedElsewhere(val via: EnvironmentConnection, val environmentId: String, val label: String)

/** What [machines] are linked with and this phone does not know yet, each once. */
@Composable
internal fun rememberLinkedElsewhere(machines: List<Machine>): List<LinkedElsewhere> {
    var found by remember { mutableStateOf(emptyList<LinkedElsewhere>()) }
    var reads by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reads++ }
    val asked = machines.filter { it.ready && it.offersLinks }
    LaunchedEffect(reads, asked.map { it.id }) {
        found = asked.flatMap { machine ->
            readLinks(machine.connection).getOrNull().orEmpty().filter { it["status"].str() != "expired" }
                .mapNotNull { link -> link["environmentId"].str()?.let { LinkedElsewhere(machine.connection, it, link["label"].str().orEmpty()) } }
        }.distinctBy { it.environmentId }
    }
    val known = machines.map { it.id }
    return found.filter { it.environmentId !in known }
}

/** Connects this phone with linked computers, one touch each. The linking computer vouches for it, so nobody types a code. */
@Stable
internal class LinkedConnector(private val environments: Environments, private val navigator: Navigator, private val resources: Resources, private val scope: CoroutineScope, private val lasting: CoroutineScope) {
    var busy by mutableStateOf(emptySet<String>())
        private set

    fun connect(computer: LinkedElsewhere) {
        if (computer.environmentId in busy) return
        busy += computer.environmentId
        scope.launch {
            // A code made for this phone works once, so leaving the page does not stop what it began.
            val outcome = lasting.async { connectLinked(environments, computer.via, computer.environmentId, computer.label) }.await()
            busy -= computer.environmentId
            when (outcome) {
                LinkedPairing.Connected -> Unit
                is LinkedPairing.Unreachable -> navigator.toast(resources.getString(R.string.settings_linked_out_of_reach, outcome.label))
                is LinkedPairing.Manual -> navigator.open(Route.Pair(address = outcome.host))
            }
        }
    }
}

@Composable
internal fun rememberLinkedConnector(): LinkedConnector {
    val graph = LocalGraph.current
    val environments = graph.environments
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return remember(environments, navigator, resources) { LinkedConnector(environments, navigator, resources, scope, graph.scope) }
}

/** A touch connects this phone. With [onMore] there are three dots for the link itself. */
@Composable
internal fun LinkedRow(computer: LinkedElsewhere, connector: LinkedConnector, onMore: (() -> Unit)? = null) {
    val busy = computer.environmentId in connector.busy
    val state = stringResource(if (busy) R.string.settings_linked_connecting else R.string.settings_linked_connect)
    if (onMore == null) return ValueRow(computer.label, state, enabled = !busy) { connector.connect(computer) }
    ValueRow(
        computer.label, null, Modifier.semantics { stateDescription = state }, enabled = !busy,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state, Vita.type.value, Modifier.clearAndSetSemantics { }, color = if (busy) Vita.colors.faint else Vita.colors.muted)
                IconButton(Icons.More, stringResource(R.string.linked_details, computer.label), Modifier.padding(start = 4.dp).slim(), tint = Vita.colors.muted, onClick = onMore)
            }
        },
    ) { connector.connect(computer) }
}

internal val Machine.offersLinks: Boolean get() = config.can("peerLinks") && policy?.limits?.get("linkedEnvironments").bool() != false && may(Scope.AccessRead)

/** Computers whose threads the agents on [machine] can work on. */
@Composable
fun LinkedMachines(machine: Machine) {
    if (!machine.ready || !machine.offersLinks) return
    val connector = rememberLinkedConnector()
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val all by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val forgetter = rememberLinkForgetter()
    var links by remember { mutableStateOf<List<JsonObject>?>(null) }
    var unread by remember { mutableStateOf(false) }
    var reads by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reads++ }
    LaunchedEffect(reads, machine.link) {
        val read = readLinks(machine.connection)
        read.onSuccess { links = it }
        unread = read.isFailure
    }
    val canLink = machine.may(Scope.AccessWrite) && all.orEmpty().size > 2
    if (links.isNullOrEmpty() && !canLink && !unread && forgetter.problem == null) return
    Rows(Modifier.padding(top = 12.dp).spot(Spot.MachineLinked), stringResource(R.string.settings_linked)) {
        links.orEmpty().forEach { link ->
            val days = link["expiresAt"].str()?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { ceil((it.toEpochMilli() - System.currentTimeMillis()) / 86_400_000.0).toInt() }
            val error = link["lastError"].str()
            val expired = link["status"].str() == "expired" || (days != null && days <= 0)
            val status = when {
                expired -> resources.getString(R.string.settings_linked_expired)
                link["status"].str() == "unreachable" -> error ?: resources.getString(R.string.settings_linked_silent)
                error != null -> error
                days != null && days <= 5 -> resources.getQuantityString(R.plurals.settings_linked_expires, days, days)
                else -> resources.getString(R.string.settings_linked_reachable)
            }
            val id = link["environmentId"].str()
            val details: (() -> Unit)? = MachineLink.of(link)?.let { seen ->
                {
                    val forget = {
                        forgetter.ask(machine, seen, listed = { links.orEmpty().mapNotNull { MachineLink.of(it) } }) { gone ->
                            if (gone) links = links?.filterNot { one -> one["environmentId"].str() == seen.id }
                            reads++
                        }
                    }
                    navigator.linkDetails(seen, status, forget.takeIf { machine.may(Scope.AccessWrite) })
                }
            }
            if (id in forgetter.busy) ValueRow(link["label"].str().orEmpty(), stringResource(R.string.linked_forgetting), enabled = false)
            // One that this phone does not know yet can be connected right here.
            else if (id != null && !expired && all.orEmpty().none { it.id == id }) LinkedRow(LinkedElsewhere(machine.connection, id, link["label"].str().orEmpty()), connector, details)
            else ValueRow(link["label"].str().orEmpty(), status, onClick = details)
        }
        if (unread) ValueRow(stringResource(R.string.linked_unread), stringResource(R.string.settings_pair_retry)) { reads++ }
        Problem(forgetter.problem)
        if (canLink) ValueRow(stringResource(R.string.settings_link_several)) { navigator.sheet { close -> LinkSheet(machine, close) { reads++ } } }
    }
}

internal suspend fun readLinks(connection: EnvironmentConnection): Result<List<JsonObject>> =
    attempt { connection.call("peerLinks.list").obj()?.get("links").arr().orEmpty().mapNotNull { it.obj() } }

private sealed interface Outcome {
    data object Linking : Outcome
    data object Linked : Outcome
    data class Failed(val message: String) : Outcome
}

/**
 * Links several computers at once. Each one's code is made there, handed straight to the linking
 * computer and never kept, shown or logged.
 */
@Composable
private fun LinkSheet(machine: Machine, close: () -> Unit, onLinked: () -> Unit) {
    val graph = LocalGraph.current
    val resources = LocalResources.current
    val all by graph.environments.connections.collectAsStateWithLifecycle()
    val others = all.orEmpty().filter { it.id != machine.id }
    var linked by remember { mutableStateOf<Result<Set<String>>?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var access by remember { mutableStateOf("approval-required") }
    val outcomes = remember { mutableStateMapOf<String, Outcome>() }
    val busy = outcomes.values.any { it == Outcome.Linking }
    LaunchedEffect(tries) {
        linked = null
        linked = readLinks(machine.connection).map { links -> links.filter { it["status"].str() != "expired" }.mapNotNull { it["environmentId"].str() }.toSet() }
    }

    fun blocked(connection: EnvironmentConnection): Int? {
        val known = linked?.getOrNull() ?: return R.string.settings_link_unknown
        return when {
            connection.id in known -> R.string.settings_link_already
            connection.link.value != Link.Online -> R.string.settings_link_offline
            connection.scopes.value?.contains(Scope.AccessWrite.wire) != true -> R.string.settings_link_no_access
            addresses(connection).isEmpty() -> R.string.settings_link_no_address
            else -> null
        }
    }
    val open = others.filter { blocked(it) == null && outcomes[it.id] != Outcome.Linked }

    fun link() {
        if (busy) return
        val picked = open.filter { it.id in chosen }
        picked.forEach { outcomes[it.id] = Outcome.Linking }
        graph.scope.launch {
            val gate = Semaphore(4)
            picked.map { target ->
                launch {
                    gate.withPermit {
                        val outcome = linkOne(machine.connection, target, access, resources)
                        outcomes[target.id] = outcome
                        if (outcome == Outcome.Linked) chosen = chosen - target.id
                    }
                }
            }.forEach { it.join() }
            onLinked()
        }
    }

    SettingSheet(stringResource(R.string.settings_link_title)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_link_detail, machine.label), Vita.type.small, Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp), color = Vita.colors.muted)
            Rows {
                if (linked?.isFailure == true) ValueRow(stringResource(R.string.settings_link_check_failed)) { tries++ }
                others.forEach { other ->
                    val reason = blocked(other)
                    val outcome = outcomes[other.id]
                    ToggleRow(
                        other.saved.label, other.id in chosen || outcome == Outcome.Linked, enabled = !busy && reason == null && outcome != Outcome.Linked,
                        note = when (outcome) {
                            Outcome.Linking -> stringResource(R.string.settings_linking)
                            Outcome.Linked -> stringResource(R.string.settings_link_done)
                            is Outcome.Failed -> outcome.message
                            null -> reason?.let { stringResource(it) }
                        },
                    ) { chosen = if (it) chosen + other.id else chosen - other.id }
                }
                if (open.size > 1) {
                    val every = open.all { it.id in chosen }
                    ValueRow(stringResource(if (every) R.string.settings_select_none else R.string.settings_select_all), enabled = !busy) { chosen = if (every) emptySet() else open.map { it.id }.toSet() }
                }
            }
            PickAccess(access, !busy) { access = it }
        }
        Button(
            if (busy) stringResource(R.string.settings_linking) else pluralStringResource(R.plurals.settings_link_action, chosen.size.coerceAtLeast(1), chosen.size.coerceAtLeast(1)),
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), enabled = !busy && open.any { it.id in chosen },
        ) { link() }
        Button(stringResource(if (outcomes.isEmpty()) R.string.settings_cancel else R.string.settings_done), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp), Tone.Quiet, enabled = !busy, onClick = close)
    }
}

@Composable
private fun PickAccess(access: String, enabled: Boolean, onPick: (String) -> Unit) {
    val modes = runtimeChoices(emptyList(), LocalResources.current).mapNotNull { choice -> choice.value?.let { Choice(it, choice.title, choice.detail) } }
    val choices = listOf(Choice("read-only", stringResource(R.string.settings_access_read), stringResource(R.string.settings_access_read_detail))) + modes
    Rows(title = stringResource(R.string.settings_link_access)) { choices.forEach { choice -> ChoiceRow(choice.title, choice.value == access, choice.detail, enabled) { onPick(choice.value) } } }
}

/** Where another computer can reach this one. A loopback address would lead back to whoever asks. */
private fun addresses(connection: EnvironmentConnection): List<String> {
    val reported = connection.config.value?.endpoints.orEmpty().map { it.address }
    val routes = connection.saved.routes.filter { !it.isRelay && it.kind != RouteKind.Loopback }.mapNotNull { it.address }
    return (reported + routes).mapNotNull { it.toHttpUrlOrNull() }.filter { it.host != "localhost" && !it.host.startsWith("127.") && it.host != "::1" }.map { it.toString() }.distinct()
}

private suspend fun linkOne(source: EnvironmentConnection, target: EnvironmentConnection, access: String, resources: android.content.res.Resources): Outcome {
    val code = attempt {
        check(target.config.value.can("peerLinkPairingCodes"))
        val minted = target.post("/api/auth/pairing-token", buildJsonObject { put("label", "T3 Code link"); put("access", access); put("purpose", "peer-link") }).obj()
        minted?.takeIf { it["purpose"].str() == "peer-link" && it["access"].str() == access }?.get("credential").str()
    }.getOrNull() ?: return Outcome.Failed(resources.getString(R.string.settings_link_no_code))
    val urls = addresses(target)
    return attempt {
        source.call("peerLinks.link", buildJsonObject {
            put("url", urls.first())
            if (urls.size > 1) put("alternateUrls", JsonArray(urls.drop(1).map(::JsonPrimitive)))
            put("expectedEnvironmentId", target.id)
            put("expectedLabel", target.saved.label)
            put("pairingCode", code)
            put("access", access)
        })
    }.fold({ Outcome.Linked }) { error ->
        // Any other error may repeat the request, and with it the code.
        val own = (error as? RpcException)?.takeIf { it.errorTag == "PeerLinkError" }?.message
        Outcome.Failed(own ?: resources.getString(R.string.settings_link_failed))
    }
}
