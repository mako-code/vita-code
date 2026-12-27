package dev.mako.vita.code.connect

import dev.mako.vita.code.ui.ButtonPair
import android.content.res.Resources
import androidx.compose.ui.platform.LocalResources
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.key
import dev.mako.vita.code.ui.cardRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.AccountState
import dev.mako.vita.code.data.Connect
import dev.mako.vita.code.data.ConnectMachine
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.LinkException
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.actions
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ConnectAccount
import dev.mako.vita.protocol.HostRequest
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.RelayException
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The T3 Connect account: signing in, the computers on it, and those that ask to join. */
@Composable
fun ConnectSettings(onBack: (() -> Unit)? = LocalNavigator.current::back) {
    val connect = LocalGraph.current.connect
    val account by connect.account.collectAsStateWithLifecycle()
    Crossfade(account.let { (it as? AccountState.SignedIn)?.account?.id ?: it.javaClass.name }, label = "account") {
        when (val state = account) {
            AccountState.Loading -> Page("T3 Connect", onBack) { }
            AccountState.SignedOut -> SignIn(connect, onBack)
            is AccountState.SignedIn -> AccountPage(connect, state.account, onBack)
        }
    }
}

@Composable
private fun AccountPage(connect: Connect, account: ConnectAccount, onBack: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val graph = LocalGraph.current
    val environments = graph.environments
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = LocalResources.current
    val machines by connect.machines.collectAsStateWithLifecycle()
    val connections by environments.connections.collectAsStateWithLifecycle()
    val requests = rememberHostRequests(connect)
    var leaving by remember { mutableStateOf(false) }
    // Machines reached only through the account stay in reach here while the account can't be asked.
    val unlisted = connections.orEmpty().filter { known -> known.saved.routes.any { it.isRelay } && machines.list.none { it.id == known.id } }

    fun attempt(failure: Int, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: IOException) {
                Haptics.reject(view)
                val trace = (error as? RelayException)?.traceId ?: (error as? LinkException)?.problem?.traceId
                val said = text.getString(failure, error.message.orEmpty()).trim()
                if (trace == null) navigator.toast(said) else navigator.toast(said, text.getString(R.string.connect_copy_trace)) { context.copy(text.getString(R.string.connect_trace), trace) }
            }
        }
    }

    val rows = machines.list.map { machine -> machineState(machine, connections?.find { it.id == machine.id }) } + unlisted.map { machineState(null, it) }
    val state = AccountView(account, rows, machines.listed, machines.refreshing, machines.problem, requests.list, requests.busy, requests.problem, leaving)
    AccountScreen(
        state, onBack,
        onRefresh = { scope.launch { connect.refresh() } },
        onAskAgain = { scope.launch { requests.reload() } },
        onAnswer = { request, approve ->
            requests.busy = request.requestId
            attempt(if (approve) R.string.connect_not_added else R.string.connect_not_declined) {
                try {
                    if (approve) connect.approve(request) else connect.reject(request)
                    Haptics.commit(view)
                    requests.reload()
                    if (approve) navigator.toast(text.getString(R.string.connect_can_join, request.reported.hostName))
                } finally {
                    requests.busy = null
                }
            }
        },
        onOpen = { id, origin ->
            val machine = machines.list.find { it.id == id }
            if (machine == null) navigator.open(Route.Environment(id))
            else {
                val used = rows.first { it.id == id }
                val use = { on: Boolean ->
                    Haptics.tick(view)
                    graph.scope.launch {
                        if (on) environments.addFromConnect(id)
                        environments.setEnabled(id, on)
                    }
                    Unit
                }
                menus.open(
                    machineMenu(context, text, navigator, machine, environments.find(id), used, use) {
                        attempt(R.string.connect_not_taken_off) {
                            connect.deregister(id)
                            navigator.toast(text.getString(R.string.connect_taken_off, machine.label))
                        }
                    },
                    origin,
                )
            }
        },
        onLeave = {
            val identity = listOfNotNull(
                account.email ?: account.name,
                text.getString(dev.mako.vita.code.core.R.string.connect_route_this_device),
            ).joinToString(" · ")
            val scope = text.getString(R.string.connect_sign_out_about)
            navigator.confirm(text.getString(R.string.connect_sign_out_title), "$identity\n\n$scope", text.getString(R.string.connect_sign_out)) {
                leaving = true
                // It can take this very page away, with the last computer, and still has to end the session.
                graph.scope.launch { connect.signOut() }
            }
        },
    )
}

/** One computer as the list shows it. */
internal data class MachineState(val id: String, val name: String, val line: MachineLine, val used: Boolean, val usable: Boolean)

@Composable
private fun machineState(machine: ConnectMachine?, known: EnvironmentConnection?): MachineState {
    val link = known?.link?.collectAsStateWithLifecycle()?.value
    val saved = known?.record?.collectAsStateWithLifecycle()?.value
    val version = machine?.status?.descriptor?.orchestrationProtocolVersion
    return MachineState(
        id = known?.id ?: machine?.id.orEmpty(), name = saved?.label ?: machine?.label.orEmpty(), line = machineLine(machine, link, LocalResources.current), used = saved?.enabled == true,
        usable = known != null || (machine?.record?.publishesOnly == false && (version == null || version == OrchestrationProtocolVersion)),
    )
}

internal data class AccountView(
    val account: ConnectAccount,
    val machines: List<MachineState> = emptyList(),
    val listed: Boolean = true,
    val refreshing: Boolean = false,
    val problem: LinkProblem? = null,
    val requests: List<HostRequest> = emptyList(),
    val answering: String? = null,
    val requestProblem: LinkProblem? = null,
    val leaving: Boolean = false,
)

@Composable
internal fun AccountScreen(
    state: AccountView, onBack: (() -> Unit)?, onRefresh: () -> Unit = {}, onAskAgain: () -> Unit = {}, onAnswer: (HostRequest, Boolean) -> Unit = { _, _ -> },
    onOpen: (String, Origin) -> Unit = { _, _ -> }, onLeave: () -> Unit = {},
) {
    val text = LocalResources.current
    Page("T3 Connect", onBack, actions = {
    IconButton(Icons.Refresh, text.getString(R.string.connect_check_again), tint = if (state.refreshing) Vita.colors.faint else Vita.colors.ink, busy = state.refreshing, onClick = onRefresh)
}) {
    val account = state.account
    item(key = "who", contentType = "who") {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(account.name ?: account.email ?: text.getString(R.string.connect_signed_in), Vita.type.row)
            if (account.name != null && account.email != null) Text(account.email!!, Vita.type.small, color = Vita.colors.muted)
        }
    }
    if (state.requests.isNotEmpty()) {
        item(key = "asking", contentType = "label") { Label(text.getString(R.string.connect_asking_to_join), Modifier.animateItem()) }
        items(state.requests, key = { it.requestId }, contentType = { "request" }) { request -> RequestCard(request, state.answering, Modifier.animateItem()) { onAnswer(request, it) } }
    }
    state.requestProblem?.let { problem -> item(key = "asking-problem") { Failure(problem, onAskAgain) } }
    val waiting = state.machines.isEmpty() && state.problem == null && !state.listed
    if (state.machines.isEmpty() && !waiting) item(key = "computers", contentType = "label") { Label(text.getString(R.string.connect_your_computers)) }
    if (state.machines.isEmpty() && state.problem == null && state.listed) item(key = "none") { Empty(text.getString(R.string.connect_none), text.getString(R.string.connect_none_about)) }
    if (state.machines.isNotEmpty() || waiting) item(key = "machines", contentType = "machines") {
        Rows(title = text.getString(R.string.connect_your_computers)) {
            if (waiting) repeat(3) { Waiting() }
            state.machines.forEach { machine -> key(machine.id) { MachineRow(machine) { onOpen(machine.id, it) } } }
        }
    }
    state.problem?.let { problem -> item(key = "problem") { Failure(problem, onRefresh) } }
    item(key = "leave", contentType = "leave") {
        Button(if (state.leaving) text.getString(R.string.connect_signing_out) else text.getString(R.string.connect_sign_out), Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 32.dp), tone = Tone.Quiet, enabled = !state.leaving, onClick = onLeave)
    }
    }
}

private fun machineMenu(
    context: Context, text: Resources, navigator: Navigator, machine: ConnectMachine, known: EnvironmentConnection?, state: MachineState, onUse: (Boolean) -> Unit, onDeregister: () -> Unit,
): Menu {
    val trace = machineLine(machine, known?.link?.value, text).traceId
    val linked = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(machine.record.linkedAt))
    return Menu(
        MenuHead(machine.label, text.getString(if (machine.record.publishesOnly) R.string.connect_linked_activity else R.string.connect_linked_tunnel, linked)),
        groups = listOf(
            listOfNotNull(
                Act(text.getString(R.string.connect_use_here), text.getString(if (state.used) dev.mako.vita.code.core.R.string.core_on else dev.mako.vita.code.core.R.string.core_off), enabled = state.usable) { onUse(!state.used) },
                if (known != null) Act(text.getString(R.string.connect_computer_settings)) { navigator.open(Route.Environment(machine.id)) } else null,
                if (trace != null) Act(text.getString(R.string.connect_copy_trace), trace.take(8), done = text.getString(R.string.connect_copied)) { context.copy(text.getString(R.string.connect_trace), trace) } else null,
            ),
            listOf(Ask(text.getString(R.string.connect_take_off), text.getString(R.string.connect_take_off_title, machine.label) + " " + text.getString(R.string.connect_take_off_about), text.getString(R.string.connect_take_off_short), run = onDeregister)),
        ),
    )
}

internal fun Context.copy(label: String, text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, Vita.type.label, modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp), color = Vita.colors.muted)

/** A computer and how it is. What it waits for stands below it, since it has to be read and compared. */
@Composable
private fun MachineRow(machine: MachineState, onOpen: (Origin) -> Unit) {
    val line = machine.line
    val origin = rememberOrigin()
    if (line.text.length <= 24 && line.code == null) {
        ValueRow(machine.name, line.text, Modifier.menuOrigin(origin), onClick = { onOpen(origin) })
        return
    }
    Column(
        Modifier.cardRow(20.dp).fillMaxWidth().menuOrigin(origin).press { onOpen(origin) }.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(machine.name, Vita.type.row.hyphenated(), Modifier.padding(bottom = 10.dp))
        Text(line.text, Vita.type.small, maxLines = 3, color = when (line.mood) { Mood.Waiting -> Vita.colors.teal; Mood.Bad -> Vita.colors.rose; else -> Vita.colors.muted })
        if (line.code != null) Text(line.code, Vita.type.code)
    }
}

@Composable
private fun Waiting() {
    val shown by produceState(false) { delay(150); value = true }
    Column(Modifier.cardRow(20.dp).fillMaxWidth().height(64.dp).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        if (shown) {
            Skeleton(Modifier.width(150.dp).height(16.dp))
            Skeleton(Modifier.width(96.dp).height(12.dp))
        }
    }
}

@Composable
private fun Failure(problem: LinkProblem, onRetry: () -> Unit) {
    val text = LocalResources.current
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(problem.message, Vita.type.body, color = Vita.colors.muted)
        val retry = @Composable { at: Modifier -> Button(text.getString(R.string.connect_try_again), at, tone = Tone.Quiet, onClick = onRetry) }
        val trace = problem.traceId
        if (trace == null) retry(Modifier)
        else ButtonPair(back = { at ->
            Button(text.getString(R.string.connect_copy_trace), at, tone = Tone.Quiet) {
                context.copy(text.getString(R.string.connect_trace), trace)
                navigator.toast(text.getString(R.string.connect_copied))
            }
        }, ahead = retry)
    }
}

private class HostRequests(private val connect: Connect) {
    var list by mutableStateOf(emptyList<HostRequest>())
    var problem by mutableStateOf<LinkProblem?>(null)
    var busy by mutableStateOf<String?>(null)

    suspend fun reload() {
        try {
            val now = System.currentTimeMillis()
            list = connect.hostRequests().filter { it.expiresAt > now && (it.status == "pending" || it.status == "approved") }
            problem = null
        } catch (error: IOException) {
            // The list of computers below already says when the account can't be reached at all.
            problem = (error as? LinkException)?.problem?.takeIf { list.isNotEmpty() }
        }
    }
}

/** Asked again every few seconds, only while the screen is in front. */
@Composable
private fun rememberHostRequests(connect: Connect): HostRequests {
    val requests = remember(connect) { HostRequests(connect) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(requests) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                requests.reload()
                delay(5_000)
            }
        }
    }
    return requests
}

@Composable
private fun RequestCard(request: HostRequest, busy: String?, modifier: Modifier, onAnswer: (approve: Boolean) -> Unit) {
    val code = request.code
    val pending = request.status == "pending"
    val text = LocalResources.current
    val system = "${request.reported.platform} ${request.reported.arch}"
    val about = request.seenFrom?.let { text.getString(R.string.connect_request_seen, system, it, ago(request.createdAt)) } ?: text.getString(R.string.connect_request_unseen, system, ago(request.createdAt))
    Box(modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().background(Vita.colors.raised, Shapes.card).padding(12.dp)) {
            Text(request.reported.hostName, Vita.type.row, maxLines = 2)
            Text(about + "\n" + text.getString(R.string.connect_request_version, request.reported.version), Vita.type.small, Modifier.padding(top = 2.dp), color = Vita.colors.muted)
            if (code != null) {
                Text(code, Vita.type.headline.copy(fontFamily = Vita.type.code.fontFamily), Modifier.padding(top = 16.dp), maxLines = 2)
                Text(
                    if (pending) text.getString(R.string.connect_request_compare) else text.getString(R.string.connect_request_added),
                    Vita.type.small, Modifier.padding(top = 4.dp), color = Vita.colors.muted,
                )
            } else {
                Text(text.getString(R.string.connect_request_bad_key), Vita.type.small, Modifier.padding(top = 16.dp), color = Vita.colors.rose)
            }
            val decline = @Composable { at: Modifier -> Button(text.getString(R.string.connect_decline), at, tone = Tone.Quiet, enabled = busy == null) { onAnswer(false) } }
            if (pending && code != null) {
                ButtonPair(Modifier.padding(top = 16.dp), decline) { at ->
                    Button(if (busy == request.requestId) text.getString(R.string.connect_adding) else text.getString(R.string.connect_add), at, enabled = busy == null) { onAnswer(true) }
                }
            } else {
                decline(Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        }
    }
}
