package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.PageDock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import coil3.compose.AsyncImage
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What this phone may do with the servers of a computer. An older T3 Code keeps none of its own. */
private val Machine.keepsTools: Boolean get() = may(Scope.ProvidersManage) && may(Scope.SettingsWrite) && settings["mcpServers"].obj() != null

/** The organization that lets nobody add a server. One that only decides about single servers does not. */
private val Machine.toolsLockedBy: String? get() = policy?.takeIf { "mcpServers" in it.locked }?.organization

/** The MCP servers agents get, from T3 Code and from their own configurations. */
@Composable
fun ToolsPage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    EachComputerPage(stringResource(R.string.settings_page_tools), onBack) { state ->
        section("gateway", resources.getString(R.string.settings_labs_gateway), "${resources.getString(R.string.settings_experiment)}. ${resources.getString(R.string.settings_labs_gateway_detail)}") { BetaRows(state.available, Spot.Gateway, "mcpGatewayEnabled") }
        state.available.forEach { machine ->
            item(key = "tools:${machine.id}") {
                Column {
                    OwnTools(machine)
                    if (machine.may(Scope.ProvidersManage)) AgentTools(machine)
                }
            }
        }
    }
}

@Composable
private fun OwnTools(machine: Machine) {
    val navigator = LocalNavigator.current
    val open = openSettings()
    val scope = rememberScopeOf()
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var reads by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<Result<JsonObject>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val configs = machine.settings["mcpServers"].obj() ?: JsonObject(emptyMap())
    LaunchedEffect(machine.id, configs, machine.settings["mcpGatewayEnabled"], reads) {
        checking = true
        answer = attempt { machine.connection.call("mcpGateway.servers").obj() ?: JsonObject(emptyMap()) }
        checking = false
    }
    val manages = machine.may(Scope.ProvidersManage)
    val writes = machine.may(Scope.SettingsWrite)
    val title = "${stringResource(R.string.settings_tools_own)} · ${machine.label}"

    fun run(action: suspend () -> Unit) = work.launch {
        problem = null
        attempt(action).onFailure { problem = it.message ?: resources.getString(R.string.settings_tools_failed) }
        reads++
    }
    suspend fun save(patch: JsonObject) = machine.connection.call("server.updateSettings", change("patch", patch))
    /** Null when there is nothing to do with it. */
    fun options(server: ToolServer, config: JsonObject?, about: String?): Menu? {
        val canEdit = manages && writes && machine.policy?.locks("mcpServers.${server.name}") != true
        val http = config?.get("transport").obj()?.get("type").str() == "http"
        fun switch(on: Boolean) = run { save(change("mcpServers", change(server.name, JsonObject(config.orEmpty() + ("enabled" to JsonPrimitive(on)))))) }
        val acts = listOfNotNull(
            Act(resources.getString(R.string.settings_sign_in)) { navigator.sheet { close -> ToolSignIn(machine, server.name, { reads++ }, close) } }
                .takeIf { server.group == ToolGroup.NeedsSignIn && server.unavailable == null },
            Act(resources.getString(R.string.settings_sign_out)) { run { machine.connection.call("mcpGateway.signOut", change("server", JsonPrimitive(server.name))) } }.takeIf { server.signIn == "signed-in" },
            Act(resources.getString(R.string.settings_check_again)) { reads++ }.takeIf { server.signIn == "unreachable" },
            Act(resources.getString(R.string.settings_edit), enabled = canEdit) { open("${SettingsPages.Tools}/edit/${server.name}", machine.id, null) }.takeIf { config != null },
            if (config == null) null else if (config["enabled"].bool() == false) Act(resources.getString(R.string.settings_turn_on), enabled = canEdit) { switch(true) }
            else Act(resources.getString(R.string.settings_tool_turn_off), enabled = canEdit) { switch(false) },
        )
        val remove = if (config == null) null else Ask(
            resources.getString(R.string.settings_machine_remove_action), resources.getString(R.string.settings_machine_remove_title, server.name), resources.getString(R.string.settings_machine_remove_action), enabled = canEdit,
        ) {
            run { removeTool(machine.connection, server.name, http) }
        }
        if (!manages || acts.isEmpty() && remove == null) return null
        val lost = if (remove == null) null else resources.getString(if (http) R.string.settings_tool_remove_http else R.string.settings_tool_remove)
        return Menu(MenuHead(server.name, listOfNotNull(about, lost).joinToString("\n")), groups = listOf(acts, listOfNotNull(remove)).filter { it.isNotEmpty() })
    }

    val result = answer
    val servers = result?.getOrNull()?.get("servers").arr().orEmpty().mapNotNull { it.obj()?.let(ToolServer::of) }.sortedWith(ToolServer.order)
    // What was just added is of no use before somebody has signed in to it.
    val added = scope.addedTool?.takeIf { it.first == machine.id }?.let { (_, name) -> servers.find { it.name == name } }
    LaunchedEffect(added) {
        if (added == null) return@LaunchedEffect
        scope.addedTool = null
        if (added.group == ToolGroup.NeedsSignIn && added.unavailable == null) navigator.sheet { close -> ToolSignIn(machine, added.name, { reads++ }, close) }
    }
    val marks = servers.any { it.icon != null }
    @Composable fun Server(server: ToolServer) {
        val config = configs[server.name].obj()
        val note = server.note(config)?.let { stringResource(it.text) }
        val organization = machine.policy?.takeIf { it.locks("mcpServers.${server.name}") }?.organization?.let { stringResource(R.string.settings_managed_by, it) }
        val menu = options(server, config, listOfNotNull(server.summary, note, organization).joinToString("\n"))
        val mark: (@Composable () -> Unit)? = if (marks) ({ ServerIcon(server.icon) }) else null
        val value: String?
        val below: String
        if (server.blocked) {
            // Says where it is and what is wrong. At its end stands what helps.
            value = server.recovery(manages)?.let { stringResource(it) }
            below = listOfNotNull(machine.label, note ?: stringResource(R.string.settings_needs_sign_in), organization).joinToString(" · ")
        } else {
            value = if (server.signIn == "signed-in") stringResource(R.string.settings_signed_in) else note ?: organization
            below = server.summary
        }
        if (menu != null) MenuRow(server.name, value, note = below, lead = mark) { menu }
        else ValueRow(server.name, value, note = below, enabled = server.unavailable != "turned-off", lead = mark)
        Startup(machine, server.name, config?.get("transport").obj(), agent = false, enabled = manages && writes && organization == null) { run { save(it) } }
    }
    val (blocked, installed) = servers.partition { it.blocked }
    val failures = if (manages) toolFailures(machine) else emptyList()
    if (blocked.isNotEmpty() || failures.isNotEmpty()) Rows(title = "${stringResource(R.string.settings_tools_attention)} · ${machine.label}") {
        failures.forEach { (agent, failure) -> FailedTool(machine, agent, failure) { run(it) } }
        blocked.forEach { Server(it) }
    }
    when {
        result == null -> Rows(title = title) { LoadingRows(2) }
        result.isFailure -> Rows(title = title) { LinkRow(stringResource(R.string.settings_tools_unread), value = stringResource(R.string.settings_pair_retry)) { answer = null; reads++ } }
        servers.isEmpty() -> Rows(title = title) { Explained(stringResource(if (machine.keepsTools) R.string.settings_tools_none_yet else R.string.settings_tools_none_detail)) { ValueRow(stringResource(R.string.settings_tools_none)) } }
        installed.isNotEmpty() -> Rows(title = "${stringResource(R.string.setup_tools_installed)} · ${machine.label}") { installed.forEach { Server(it) } }
    }
    Problem(problem, Modifier.padding(horizontal = 4.dp))
    if (machine.keepsTools) Rows(Modifier.padding(top = 12.dp)) {
        val organization = machine.toolsLockedBy
        OpenRow(stringResource(R.string.settings_tool_add), enabled = organization == null, note = organization?.let { stringResource(R.string.settings_managed_by, it) }) { open("${SettingsPages.Tools}/new", machine.id, it) }
    }
    val stops = result?.getOrNull()?.let { gatewayOffStops(it["enabled"].bool() == true, servers) }
    listOfNotNull(
        stops?.let { (signIn, use) -> stringResource(if (signIn && use) R.string.settings_gateway_turn_on else if (signIn) R.string.settings_gateway_off_sign_in else R.string.settings_gateway_off_use) },
        if (!manages) null else if (!writes) stringResource(R.string.settings_read_only) else null,
    ).forEach { Note(it) }
}

/** These icons travel inside the existing server list. Missing ones keep the names aligned. */
@Composable
private fun ServerIcon(icon: String?) {
    var failed by remember(icon) { mutableStateOf(false) }
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        if (icon == null || failed) Icon(Icons.Server, size = 20.dp, color = Vita.colors.muted)
        else AsyncImage(icon, null, Modifier.size(22.dp).clip(Shapes.icon), onError = { failed = true })
    }
}

private val ToolNote.text: Int
    get() = when (this) {
        ToolNote.TurnedOff -> R.string.settings_tool_off
        ToolNote.Local -> R.string.settings_tool_local
        ToolNote.PlainHttp -> R.string.settings_tool_http
        ToolNote.Unreachable -> R.string.settings_tool_unreachable
        ToolNote.BadCertificate -> R.string.settings_tool_certificate
        ToolNote.Headers -> R.string.settings_tool_headers
        ToolNote.NoSignIn -> R.string.settings_tool_open
    }

/** Command servers normally start on first use. This starts one with every Claude session. */
@Composable
private fun Startup(machine: Machine, name: String, transport: JsonObject?, agent: Boolean, enabled: Boolean, onSave: (JsonObject) -> Unit) {
    val settings = machine.settings
    if (settings["mcpGatewayEnabled"].bool() != true || transport?.get("type").str() != "stdio") return
    val on = settings["eagerMcpServers"].arr().orEmpty().any { it.str() == name }
    val free = machine.policy?.locks("eagerMcpServers") != true && !(agent && name in settings.agentToolsOff())
    ToggleRow(stringResource(R.string.settings_tool_eager), on, enabled = enabled && free, note = name) { onSave(change("setMcpServerEager", buildJsonObject { put("name", name); put("eager", it) })) }
}

@Composable
private fun AgentTools(machine: Machine) {
    val open = openSettings()
    val work = rememberCoroutineScope()
    var reads by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<List<AgentTool>>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(machine.id, reads) { answer = attempt { machine.connection.call("tools.agentMcpServers").obj()?.get("servers").arr().orEmpty().mapNotNull { it.obj()?.let(::AgentTool) } } }
    val settings = machine.settings
    val configs = settings["mcpServers"].obj() ?: JsonObject(emptyMap())
    val off = settings.agentToolsOff()
    val organization = machine.policy?.takeIf { it.locks("disabledAgentMcpServers") }?.organization
    val writes = machine.may(Scope.SettingsWrite)
    val canSwitch = writes && organization == null
    fun save(patch: JsonObject) = work.launch {
        problem = null
        attempt { machine.connection.call("server.updateSettings", change("patch", patch)) }.onFailure { problem = it.message }
    }
    fun turnOn(name: String) = save(
        // Older servers take only the whole list.
        if (machine.config.can("agentMcpServerUpdates")) change("setAgentMcpServerOff", buildJsonObject { put("name", name); put("off", false) })
        else change("disabledAgentMcpServers", JsonArray(settings["disabledAgentMcpServers"].arr().orEmpty().filter { it.str() != name })),
    )
    val title = "${stringResource(R.string.setup_tools_available)} · ${machine.label}"
    val adds = machine.keepsTools && machine.toolsLockedBy == null
    Rows(title = title) {
        val result = answer
        val all = result?.getOrNull().orEmpty()
        // What T3 Code has already stands among the installed ones, unless it is off here and has to be turned on.
        val found = all.filter { it.name in off || !it.isAdded(configs) }.sortedWith(compareBy({ it.transport == null }, { it.name }))
        // Turning one back on needs no configuration to be read, so these show in every state.
        val unlisted = off.filter { name -> all.none { it.name == name } }
        when {
            result == null -> LoadingRows(2)
            result.isFailure -> LinkRow(stringResource(R.string.settings_agent_tools_unread), value = stringResource(R.string.settings_pair_retry)) { answer = null; reads++ }
            found.isEmpty() && unlisted.isEmpty() -> Explained(stringResource(if (all.isEmpty()) R.string.settings_agent_tools_none else R.string.setup_tools_all_added)) { ValueRow(stringResource(R.string.settings_tools_none)) }
        }
        found.forEach { tool ->
            val added = tool.isAdded(configs)
            val isOff = tool.name in off
            val state = if (isOff) onOff(false) else if (tool.transport == null) stringResource(R.string.settings_tool_unsupported) else tool.from
            if (isOff && canSwitch) ToggleRow(tool.name, false, note = tool.summary) { turnOn(tool.name) }
            else if (adds && !isOff && tool.transport != null) OpenRow(tool.name, state, note = tool.summary) { open("${SettingsPages.Tools}/found/${tool.key}", machine.id, it) }
            else {
                ValueRow(tool.name, state, enabled = !isOff && tool.transport != null)
                tool.summary?.let { Explain(it) }
            }
            if (!added && tool.everywhereInClaude) Startup(machine, tool.name, tool.transport, agent = true, enabled = writes) { save(it) }
        }
        unlisted.forEach { name -> ToggleRow(name, false, enabled = canSwitch) { turnOn(name) } }
    }
    Problem(problem, Modifier.padding(horizontal = 4.dp))
    Note(listOfNotNull(stringResource(if (adds) R.string.settings_agent_tools_choose else R.string.settings_agent_tools_note), organization?.let { stringResource(R.string.settings_managed_by, it) }).joinToString(" "))
}

/** Servers that agents could not start. One that was turned off is no longer missed. */
private fun toolFailures(machine: Machine): List<Pair<ServerProvider, ServerProvider.ToolFailure>> {
    val off = machine.settings.agentToolsOff()
    return machine.config?.providers.orEmpty().filter { it.enabled }.flatMap { agent -> agent.toolFailures.filter { it.name !in off }.map { agent to it } }
}

/** One of them, with what helps. */
@Composable
private fun FailedTool(machine: Machine, agent: ServerProvider, failure: ServerProvider.ToolFailure, run: (suspend () -> Unit) -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val writes = machine.may(Scope.SettingsWrite)
    val by = agent.displayName ?: providerName(agent.driver)
    val says = stringResource(if (failure.threadId != null) R.string.settings_tool_asks else R.string.settings_tool_not_started, by)
    val project = failure.projectId?.let { machine.projects[it]?.title }
    val config = machine.settings["mcpServers"].obj()?.get(failure.name).obj()
    val question = resources.getString(R.string.settings_machine_remove_title, failure.name)
    val yes = resources.getString(R.string.settings_machine_remove_action)
    fun free(path: String) = writes && machine.policy?.locks(path) != true
    val out = when (failure.definedBy) {
        "settings" -> if (config == null) null else Ask(yes, question, yes, enabled = free("mcpServers.${failure.name}")) { run { removeTool(machine.connection, failure.name, config["transport"].obj()?.get("type").str() == "http") } }
        // Its file belongs to the agent, so it stays there and is only left out.
        "agent" -> if (!failure.canDisable) null else Act(resources.getString(R.string.settings_tool_turn_off), resources.getString(R.string.settings_tool_off_note), enabled = free("disabledAgentMcpServers")) {
            run { machine.connection.call("server.updateSettings", change("patch", change("setAgentMcpServerOff", buildJsonObject { put("name", failure.name); put("off", true) }))) }
        }
        else -> null
    }
    val thread = failure.threadId?.let { id -> Act(resources.getString(R.string.settings_tool_thread)) { navigator.open(Route.Thread(machine.id, id)) } }
    val about = listOfNotNull(machine.label, says, project).joinToString(" · ")
    val help = when {
        thread != null -> stringResource(R.string.settings_tool_thread)
        failure.definedBy == "agent" && out != null -> stringResource(R.string.settings_tool_turn_off)
        else -> null
    }
    if (thread == null && out == null) ValueRow(failure.name, note = about)
    else MenuRow(failure.name, help, note = about) { Menu(MenuHead(failure.name, about), groups = listOf(listOfNotNull(thread), listOfNotNull(out)).filter { it.isNotEmpty() }) }
}

/** The user approves in a browser, then brings back the address it ended on. */
@Composable
internal fun ToolSignIn(machine: Machine, server: String, onDone: () -> Unit, close: () -> Unit) {
    val links = LocalUriHandler.current
    val view = LocalView.current
    val work = rememberCoroutineScope()
    val failed = stringResource(R.string.settings_open_failed)
    var page by remember { mutableStateOf<String?>(null) }
    var pasted by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun open(url: String) = runCatching { links.openUri(url) }.onFailure { problem = failed }
    ScrollableSettingSheet(stringResource(R.string.settings_tool_sign_in, server)) {
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.settings_tool_sign_in_how), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
            Button(stringResource(R.string.settings_open_sign_in), Modifier.fillMaxWidth(), enabled = !busy) {
                page?.let { open(it); return@Button }
                busy = true
                problem = null
                work.launch {
                    attempt { machine.connection.call("mcpGateway.signIn.start", change("server", JsonPrimitive(server))).obj()?.get("authorizationUrl").str() }.onSuccess { url ->
                        if (url == null) {
                            Haptics.commit(view)
                            onDone()
                            close()
                        } else if (url.startsWith("http")) {
                            page = url
                            open(url)
                        }
                    }.onFailure { problem = it.message }
                    busy = false
                }
            }
            Reveal(page != null) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextBox(pasted, { pasted = it }, stringResource(R.string.settings_paste_address))
                    Button(stringResource(R.string.settings_continue_step), Modifier.fillMaxWidth(), enabled = !busy && pasted.isNotBlank()) {
                        busy = true
                        problem = null
                        work.launch {
                            attempt { machine.connection.call("mcpGateway.signIn.complete", buildJsonObject { put("server", server); put("callbackUrl", pasted.trim()) }) }.onSuccess {
                                Haptics.commit(view)
                                onDone()
                                close()
                            }.onFailure { problem = it.message }
                            busy = false
                        }
                    }
                }
            }
            Problem(problem)
        }
    }
}

/** What the form was opened with. */
private class ToolStart(val draft: ToolDraft, val opened: JsonObject?, val found: AgentTool?)

/** Adds a server, or changes one. [path] is `new`, `edit/<name>` or `found/<key>` for one an agent has in its own settings. */
@Composable
fun ToolFormPage(path: String, environmentId: String?, onBack: (() -> Unit)?) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val open = openSettings()
    val leave: () -> Unit = onBack ?: { open(SettingsPages.Tools, null, null) }
    // A link may omit the computer. Choose once, before there can be credentials in the form.
    var target by rememberSaveable(path, environmentId) { mutableStateOf(environmentId) }
    if (target == null && state.machines.size > 1) {
        SettingPage(stringResource(R.string.settings_tool_new), leave) {
            item {
                Rows(title = stringResource(R.string.settings_machine)) {
                    state.machines.forEach { computer ->
                        val note = when {
                            !computer.ready -> stringResource(R.string.settings_tool_offline)
                            !computer.keepsTools -> stringResource(R.string.settings_read_only)
                            else -> null
                        }
                        OpenRow(computer.label, enabled = note == null, note = note) { target = computer.id }
                    }
                }
            }
        }
        return
    }
    val machine = if (target == null) state.machines.singleOrNull() else state.machines.find { it.id == target }
    LaunchedEffect(machine?.id) { if (target == null) target = machine?.id }
    var start by remember(path, machine?.id) { mutableStateOf<Result<ToolStart?>?>(null) }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(path, machine?.id, machine?.ready, reads) {
        if (machine?.ready != true || start?.isSuccess == true) return@LaunchedEffect
        val configs = machine.settings["mcpServers"].obj() ?: JsonObject(emptyMap())
        val one = path.substringAfter('/', "")
        start = when (path.substringBefore('/')) {
            "edit" -> Result.success(configs[one].obj()?.let { config -> config["transport"].obj()?.let { ToolStart(ToolDraft.of(one, it), config, null) } })
            "found" -> attempt {
                machine.connection.call("tools.agentMcpServers").obj()?.get("servers").arr().orEmpty().mapNotNull { it.obj()?.let(::AgentTool) }.find { it.key == one }
                    ?.let { tool -> tool.transport?.let { ToolStart(ToolDraft.of(importedName(tool.name, configs.keys), it), null, tool) } }
            }
            else -> Result.success(ToolStart(ToolDraft(), null, null))
        }
    }
    val opened = start?.getOrNull()
    if (machine != null && opened != null) return ToolForm(machine, opened, leave)
    SettingPage(stringResource(R.string.settings_tool_new), leave) {
        item {
            when {
                machine?.ready != true && machine?.pending != true && !state.pending -> Empty(stringResource(R.string.settings_usage_offline), stringResource(R.string.settings_tool_offline))
                machine == null || start == null -> Rows { LoadingRows(4) }
                start?.isFailure == true -> Empty(stringResource(R.string.settings_agent_tools_unread), start?.exceptionOrNull()?.message.orEmpty(), action = stringResource(R.string.settings_pair_retry)) { start = null; reads++ }
                else -> Empty(stringResource(R.string.settings_tools_none), stringResource(R.string.settings_tool_gone))
            }
        }
    }
}

internal val Exact = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)

@Composable
internal fun ToolSaveProblem(text: String?) {
    BoxWithConstraints {
        Problem(text, Modifier.heightIn(max = maxHeight / 3).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp))
    }
}

@Composable
private fun ToolForm(machine: Machine, start: ToolStart, leave: () -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val view = LocalView.current
    val scope = rememberScopeOf()
    val work = rememberCoroutineScope()
    // In memory alone, never with the saved state of the page: a secret may be in it.
    var draft by remember { mutableStateOf(start.draft) }
    // What the computer has. A test saves first and stays here, and then the form goes on from there.
    var opened by remember { mutableStateOf(start.opened) }
    var kept by remember { mutableStateOf(start.draft) }
    var testing by remember { mutableStateOf(false) }
    var check by remember { mutableStateOf<ToolCheck?>(null) }
    var saving by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<String?>(null) }
    var tried by remember { mutableStateOf(false) }
    val left = remember { mutableStateSetOf<ToolField>() }
    // The one that still needs something is open from the start.
    var unfolded by remember { mutableStateOf(start.draft.variables.firstOrNull { it.secret && !it.keeps }?.id) }
    val places = remember { HashMap<Pair<ToolField, Int?>, BringIntoViewRequester>() }
    val ways = rememberWays(draft.filled != kept, saving || testing, leave)

    val adds = opened == null
    val configs = machine.settings["mcpServers"].obj() ?: JsonObject(emptyMap())
    val name = draft.name.trim()
    val gone = !adds && name !in configs
    // Once it is on its way, the computer may name it before it has answered.
    val problems = draft.problems(if (adds && !saving && !testing) configs.keys else emptySet())
    // An answer is about what was typed when it was asked for.
    LaunchedEffect(draft) { if (draft.filled != kept) check = null }
    fun say(problem: ToolProblem): String = when (problem.wrong) {
        ToolWrong.Name -> resources.getString(R.string.settings_tool_wrong_name)
        ToolWrong.Taken -> resources.getString(R.string.settings_tool_wrong_taken, machine.label)
        ToolWrong.Address -> resources.getString(R.string.settings_tool_wrong_address)
        ToolWrong.Spaces -> resources.getString(R.string.settings_tool_wrong_spaces)
        ToolWrong.Twice -> resources.getString(R.string.settings_tool_wrong_twice)
        ToolWrong.Value -> resources.getString(R.string.settings_tool_wrong_value)
        ToolWrong.Missing -> resources.getString(when (problem.field) { ToolField.Command -> R.string.settings_tool_wrong_command; ToolField.Address -> R.string.settings_tool_wrong_no_address; ToolField.Client -> R.string.settings_tool_wrong_client; else -> R.string.settings_tool_wrong_no_name })
    }
    fun problem(field: ToolField, variable: Int? = null, value: Boolean = false): String? =
        problems.firstOrNull { it.field == field && it.variable == variable && (field != ToolField.Variable || (it.wrong == ToolWrong.Value) == value) }
            ?.takeIf { tried || it.wrong.plain || it.wrong == ToolWrong.Address && field in left }?.let(::say)

    /** Shows what is still wrong. True when there is nothing. */
    fun complete(): Boolean {
        refusal = null
        val first = problems.firstOrNull()
        if (first != null) {
            tried = true
            Haptics.reject(view)
            if (first.variable != null) unfolded = first.variable
            work.launch {
                // A variable that unfolds for it needs a moment to have a place.
                repeat(12) { withFrameNanos { } }
                places[first.field to first.variable]?.bringIntoView()
            }
        }
        return first == null
    }
    fun refused(saved: Result<ToolSaved>) {
        refusal = when (saved.getOrNull()) {
            ToolSaved.Taken -> resources.getString(R.string.settings_tool_wrong_taken, machine.label)
            ToolSaved.Gone -> resources.getString(R.string.settings_tool_gone)
            ToolSaved.Changed -> resources.getString(R.string.settings_tool_changed)
            else -> saved.exceptionOrNull()?.message ?: resources.getString(R.string.settings_tools_failed)
        }
        Haptics.reject(view)
    }
    /** Only the computer can say whether it reaches a server, and only of one it has. All that was typed stays, whatever comes out. */
    fun test() {
        if (saving || testing || !complete()) return
        val sent = draft.filled
        check = null
        testing = true
        work.launch {
            try {
                if (opened == null || sent != kept) {
                    val before = opened
                    val saved = attempt { saveTool(machine.connection, sent, before, start.found?.sources?.let { all -> all.any { !it.off } } ?: true) }
                    if (saved.getOrNull() != ToolSaved.Done && saved.getOrNull() != ToolSaved.WithoutClient) return@launch refused(saved)
                    if (saved.getOrNull() == ToolSaved.WithoutClient) navigator.toast(resources.getString(R.string.settings_tool_client_old, machine.label))
                    opened = savedTool(machine.connection, name, before) ?: return@launch
                    kept = sent
                }
                check = attempt { checkTool(machine.connection, name) }.getOrDefault(ToolCheck.Unknown)
                if (check?.fine == true) Haptics.commit(view) else Haptics.reject(view)
            } finally {
                testing = false
            }
        }
    }
    fun save() {
        if (!complete()) return
        saving = true
        work.launch {
            val saved = attempt { saveTool(machine.connection, draft, opened, start.found?.sources?.let { all -> all.any { !it.off } } ?: true) }
            // One that was saved stays as it is until the page has gone.
            saving = saved.getOrNull().let { it == ToolSaved.Done || it == ToolSaved.WithoutClient }
            when (saved.getOrNull()) {
                ToolSaved.Done, ToolSaved.WithoutClient -> {
                    Haptics.commit(view)
                    if (adds && draft.http) scope.addedTool = machine.id to name
                    if (saved.getOrNull() == ToolSaved.WithoutClient) navigator.toast(resources.getString(R.string.settings_tool_client_old, machine.label))
                    return@launch ways.done()
                }
                else -> refused(saved)
            }
        }
    }

    val organization = if (adds) machine.toolsLockedBy else machine.policy?.takeIf { it.locks("mcpServers.$name") }?.organization
    val stop = when {
        gone && !saving && !testing -> stringResource(R.string.settings_tool_gone)
        !machine.ready -> stringResource(R.string.settings_tool_offline)
        organization != null -> stringResource(R.string.settings_managed_by, organization)
        !machine.keepsTools -> stringResource(R.string.settings_read_only)
        else -> null
    }
    val act = stringResource(if (saving) R.string.settings_saving else if (adds) R.string.settings_tool_add_now else R.string.settings_save)
    val ready = !saving && !testing && stop == null
    val go by rememberUpdatedState { save() }

    val busy = saving || testing
    @Composable fun Field(field: ToolField, value: String, label: Int, style: TextStyle = Vita.type.body, keyboard: KeyboardOptions = Exact, onChange: (String) -> Unit) = Column(Modifier.bringIntoViewRequester(places.getOrPut(field to null) { BringIntoViewRequester() })) {
        ToolInput(value, stringResource(label), !busy, style = style, keyboard = keyboard, onLeft = { left += field }, onChange = onChange)
        Wrong(problem(field))
    }

    SettingPage(
        if (adds) stringResource(R.string.settings_tool_new) else name, ways.back,
        footer = {
            ToolSaveProblem(refusal ?: stop)
            PageDock(remember(act, ready) { DockForm.Actions(null, null, DockAct(act, ready) { go() }) })
            DockRoom()
        },
    ) {
        // One part, so that a field keeps its place in the page however far down it is.
        item(key = "form") {
            Column {
                val forAll = stringResource(R.string.settings_tool_for_all, machine.label)
                val about = if (start.found == null) forAll else listOfNotNull(
                    forAll, stringResource(R.string.settings_tool_found_stays), start.found.dropped.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.settings_tool_dropped, listed(it)) },
                ).joinToString(" ")
                Section(note = about) {
                    if (adds && start.found == null) PickRow(
                        stringResource(R.string.settings_tool_reach), listOf(Choice(false, stringResource(R.string.settings_tool_command)), Choice(true, stringResource(R.string.settings_tool_address))), draft.http,
                        note = stringResource(if (draft.http) R.string.settings_tool_reach_address else R.string.settings_tool_reach_command, machine.label), enabled = !busy,
                    ) { draft = draft.copy(http = it) }
                    if (adds) Field(ToolField.Name, draft.name, R.string.settings_tool_name) { draft = draft.copy(name = it) }
                    if (draft.http) Field(ToolField.Address, draft.address, R.string.settings_tool_address, Vita.type.code, keyboard = Exact.copy(keyboardType = KeyboardType.Uri)) { draft = draft.copy(address = it) }
                    else {
                        Field(ToolField.Command, draft.command, R.string.settings_tool_command, Vita.type.code) { draft = draft.copy(command = it) }
                    }
                }
                if (!draft.http) Section(stringResource(R.string.agent_args)) {
                    ArgumentFields(draft.args, !busy) { draft = draft.copy(args = it) }
                }
                Section(stringResource(if (draft.http) R.string.settings_tool_headers_title else R.string.settings_tool_variables), stringResource(R.string.settings_tool_reference, "\${NAME}")) {
                    draft.variables.forEach { one ->
                        key(one.id) {
                            Box(Modifier.bringIntoViewRequester(places.getOrPut(ToolField.Variable to one.id) { BringIntoViewRequester() })) {
                                Variable(
                                    one, draft.http, machine.label, unfolded == one.id, !busy, problem(ToolField.Variable, one.id), problem(ToolField.Variable, one.id, value = true),
                                    { unfolded = if (unfolded == one.id) null else one.id }, { draft = draft.with(it) },
                                ) { draft = draft.copy(variables = draft.variables.filter { it.id != one.id }) }
                            }
                        }
                    }
                    ValueRow(stringResource(if (draft.http) R.string.settings_tool_header_add else R.string.settings_tool_variable_add), enabled = !busy) {
                        val next = draft.nextVariable()
                        // One that was added and left alone makes room for the next.
                        draft = draft.filled.let { it.copy(variables = it.variables + next) }
                        unfolded = next.id
                    }
                }
                Reveal(draft.http) {
                    val client = draft.client
                    Section(note = if (client.own) stringResource(R.string.settings_tool_client_places) else null) {
                        ToggleRow(stringResource(R.string.settings_tool_client), client.own, enabled = !busy, note = stringResource(R.string.settings_tool_client_detail)) { draft = draft.copy(client = client.copy(own = it)) }
                        Reveal(client.own) {
                            Field(ToolField.Client, client.id, R.string.settings_tool_client_id) { draft = draft.copy(client = draft.client.copy(id = it)) }
                            ToolInput(client.secret, stringResource(if (client.saved) R.string.settings_tool_client_secret_saved else R.string.settings_tool_client_secret), !busy, secret = true) { draft = draft.copy(client = draft.client.copy(secret = it)) }
                            Field(ToolField.Issuer, client.issuer, R.string.settings_tool_issuer, Vita.type.code, keyboard = Exact.copy(keyboardType = KeyboardType.Uri)) { draft = draft.copy(client = draft.client.copy(issuer = it)) }
                            Field(ToolField.Tokens, client.tokens, R.string.settings_tool_tokens, Vita.type.code, keyboard = Exact.copy(keyboardType = KeyboardType.Uri)) { draft = draft.copy(client = draft.client.copy(tokens = it)) }
                        }
                    }
                }
                // A program has no address. It shows whether it works when an agent starts it.
                Reveal(draft.http) {
                    val unsaved = adds || draft.filled != kept
                    Section {
                        ValueRow(
                            stringResource(if (unsaved) R.string.setup_test_save else R.string.setup_test), if (testing) stringResource(R.string.settings_checking) else null,
                            enabled = ready, note = stringResource(if (unsaved) R.string.setup_test_save_about else R.string.setup_test_about, machine.label),
                        ) { test() }
                    }
                    check?.let { found ->
                        val words = stringResource(found.text)
                        if (found.fine) Note(words, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) else Problem(words, Modifier.padding(horizontal = 4.dp))
                        if (found == ToolCheck.SignIn) Section { ValueRow(stringResource(R.string.settings_sign_in)) { navigator.sheet { close -> ToolSignIn(machine, name, { check = null }, close) } } }
                    }
                }
            }
        }
    }
}

/** A field of the form. What is typed is taken as it is, and only code and addresses look like code. */
@Composable
internal fun ToolInput(
    value: String, label: String, enabled: Boolean, secret: Boolean = false, lines: Boolean = false, style: TextStyle = Vita.type.body, keyboard: KeyboardOptions = Exact, onLeft: () -> Unit = {}, onChange: (String) -> Unit,
) {
    var inside by remember { mutableStateOf(false) }
    FormField(
        // A copied line often brings its end along, which no header may have in it.
        value, { onChange(if (lines) it else it.filter { letter -> letter != '\n' && letter != '\r' }) }, label,
        Modifier.onFocusChanged { if (inside && !it.isFocused) onLeft(); inside = it.isFocused },
        // An address goes on in a second line, or its end would be out of sight with large text.
        singleLine = secret, style = if (value.isEmpty() || secret) Vita.type.body else style, keyboard = if (secret) Exact.copy(keyboardType = KeyboardType.Password) else keyboard, enabled = enabled, secret = secret,
    )
}

/** What is wrong with the field above it, as near to it as its own words are. */
@Composable
private fun Wrong(text: String?) = Problem(text, Modifier.layout { measurable, constraints ->
    val words = measurable.measure(constraints)
    val up = 12.dp.roundToPx()
    layout(words.width, (words.height - up).coerceAtLeast(0)) { words.place(0, -up) }
})

/** One variable or header: a row with its name, which unfolds into what belongs to it. */
@Composable
internal fun Variable(
    one: ToolVariable, header: Boolean, machine: String, unfolded: Boolean, enabled: Boolean, wrongName: String?, wrongValue: String?,
    onFold: () -> Unit, onChange: (ToolVariable) -> Unit, editor: (@Composable () -> Unit)? = null, onRemove: () -> Unit,
) = Column {
    val kind = stringResource(if (header) R.string.settings_tool_header else R.string.settings_tool_variable)
    val folded = stringResource(if (unfolded) R.string.settings_unfolded else R.string.settings_folded)
    val value = when {
        unfolded -> stringResource(R.string.settings_done)
        one.keeps -> stringResource(R.string.settings_tool_saved)
        one.value.isEmpty() -> stringResource(R.string.settings_tool_no_value)
        one.secret -> stringResource(R.string.settings_tool_secret)
        else -> one.value
    }
    // Unfolded, its name stands in the field below.
    ValueRow(if (unfolded) kind else one.name.trim().ifEmpty { kind }, value, Modifier.semantics { stateDescription = "$value, $folded" }, onClick = onFold)
    if (!unfolded) Wrong(wrongName ?: wrongValue)
    Reveal(unfolded) {
        ToolInput(one.name, stringResource(R.string.settings_tool_name), enabled, style = Vita.type.code) { onChange(one.copy(name = it)) }
        Wrong(wrongName)
        if (editor == null) VariableValue(one, machine, enabled, wrongValue, onChange) else editor()
        ValueRow(stringResource(R.string.settings_machine_remove_action), enabled = enabled, danger = true, onClick = onRemove)
    }
}

@Composable
internal fun VariableValue(one: ToolVariable, machine: String, enabled: Boolean, problem: String?, onChange: (ToolVariable) -> Unit) {
    val label = stringResource(if (one.savedAs != null) R.string.settings_tool_value_saved else R.string.settings_tool_value)
    ToolInput(one.value, label, enabled, secret = one.secret, style = Vita.type.code) { onChange(one.copy(value = it)) }
    Wrong(problem)
    // What is saved can't be read, so it can only become plain once it is typed again.
    val note = stringResource(if (one.keeps) R.string.settings_tool_secret_kept else R.string.settings_tool_secret_detail, machine)
    ToggleRow(stringResource(R.string.settings_tool_secret), one.secret || one.keeps, enabled = enabled && !one.keeps, note = note) {
        onChange(one.copy(secret = it))
    }
}
