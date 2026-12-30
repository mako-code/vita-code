package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Page as MenuPage
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.kit.ValueRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.ChatGptPage
import dev.mako.vita.protocol.awaitCallback
import dev.mako.vita.protocol.isChatGptMethod
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val Claude = "claudeAgent"

internal fun Machine.allowedDrivers() =
    policy?.limits?.get("providers").obj()?.get("allowedDrivers").arr()?.mapNotNull { it.str() }

internal fun Machine.accountsHere(allowed: List<String>? = allowedDrivers()): List<ServerProvider> {
    if (!may(Scope.ProvidersManage)) return emptyList()
    return config?.providers.orEmpty().filter {
        (allowed == null || it.driver in allowed) && (it.signsInHere || it.driver == Claude)
    }
}

/** What agents need on each computer: the programs first, then the accounts they work with, then the models these offer. */
@Composable
fun ProvidersPage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val graph = LocalGraph.current
    val failures by remember(graph) { ProgramRuns.of(graph) }.failures.collectAsStateWithLifecycle()
    EachComputerPage(stringResource(R.string.settings_accounts), onBack) { state ->
        if (state.available.any { it.updatesHere().isNotEmpty() } || failures.standing(state.machines).isNotEmpty()) section("updatePrograms") {
            UpdateProgramsRow(state.available)
            ProgramFailures(failures.standing(state.machines))
        }
        state.available.forEach { machine ->
            fun named(title: Int) = "${resources.getString(title)} · ${machine.label}"
            val allowed = machine.allowedDrivers()
            val models = machine.modelProviders()
            val manages = machine.may(Scope.ProvidersManage)
            val mayAddClaude = manages && (allowed == null || Claude in allowed)
            val agents = if (machine.allowsAcp()) machine.config?.providers.orEmpty().filter {
                it.driver == AcpDriver && (manages || it.enabled && it.nativeSessions?.list == true)
            } else emptyList()
            val programs = if (manages) machine.config?.providers.orEmpty().filter { it.hasProgram && (allowed == null || it.driver in allowed) } else emptyList()
            val (signing, claudes) = machine.accountsHere(allowed).partition { it.signsInHere }
            // Their accounts are behind their own rows.
            val accounts = signing.filterNot { it in agents }
            val none = manages && accounts.isEmpty() && claudes.isEmpty() && models.isEmpty() && programs.isEmpty() && agents.isEmpty()
            val alone = none && !machine.addsAgents() && !(mayAddClaude && machine.may(Scope.SettingsWrite))
            if (!manages || alone || programs.isNotEmpty() || agents.isNotEmpty() || machine.addsAgents() || machine.editableAgents().isNotEmpty()) section(
                "providers:${machine.id}", named(R.string.settings_page_providers), resources.getString(R.string.settings_for_everyone, machine.label).takeIf { manages && !alone },
            ) {
                if (!manages) Explained(stringResource(R.string.settings_limited_detail)) { ValueRow(stringResource(R.string.settings_limited)) }
                if (alone) Explained(stringResource(R.string.settings_no_providers_detail)) { ValueRow(stringResource(R.string.settings_no_providers)) }
                for (agent in agents) key(machine.connection, agent.instanceId) { AcpAccountRow(machine, agent) }
                for (provider in programs) key(machine.connection, provider.instanceId, "program") { ProgramRow(machine, provider) }
                AgentActions(machine)
            }
            if (accounts.isNotEmpty() || claudes.isNotEmpty() || mayAddClaude) section("accounts:${machine.id}", named(R.string.settings_accounts)) {
                accounts.forEach { provider ->
                    key(machine.connection, provider.instanceId) { ProviderAccount(machine, provider) }
                }
                claudes.forEach { provider ->
                    key(machine.connection, provider.instanceId) { ClaudeAccount(machine, provider) }
                }
                if (mayAddClaude) {
                    val navigator = LocalNavigator.current
                    ValueRow(stringResource(R.string.settings_claude_add), modifier = Modifier.spot(Spot.ClaudeAdd), enabled = machine.may(Scope.SettingsWrite)) { navigator.sheet { close -> ClaudeSheet(machine, null, close) } }
                }
            }
            if (models.isNotEmpty()) section("models:${machine.id}", named(R.string.settings_models)) {
                for (provider in models) key(machine.connection, provider.instanceId) { ProviderModelsRow(machine, provider) }
                AddModelRow(machine, models)
            }
            for (group in ServiceGroup.entries) {
                if (machine.offers(group) && (machine.canEdit(group) || machine.settings.services(group).isNotEmpty())) {
                    section("${group.field}:${machine.id}", named(group.title)) { ServiceRows(machine, group) }
                }
            }
            val grants = machine.usageAccounts().filter { it.allowed != null }
            if (grants.isNotEmpty()) section(
                "usage:${machine.id}", named(R.string.settings_usage_access_heading),
                resources.getString(R.string.settings_for_everyone, machine.label),
            ) {
                for (account in grants) key(machine.connection, account.id) { UsageAccessRow(machine, account) }
            }
            if (manages) {
                val activity = ProviderActivitySettings(machine.settings)
                if (activity.offered) section(
                    "activity:${machine.id}", named(R.string.settings_activity_title),
                    resources.getString(R.string.settings_for_everyone, machine.label),
                ) { ProviderActivityRows(machine, activity) }
            }
        }
    }
}

/** The agents on [machine] that somebody is signed in to. */
internal fun signedIn(machine: Machine): List<String> = machine.config?.providers.orEmpty().filter { it.enabled && it.signedIn }.map { it.displayName ?: providerName(it.driver) }

private val ServerProvider.signsInHere: Boolean
    get() = setup?.canAuthenticate == true || (driver == "acpRegistry" && installed)

/** Sign-in pages come from the computer, so only web addresses are ever opened. */
private fun webPage(url: String?): String? = url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }

private val terminalCodes = Regex("\u001b\\[[0-?]*[ -/]*[@-~]")

@Composable
internal fun ProviderAccount(machine: Machine, provider: ServerProvider) {
    val id = provider.instanceId
    val driver = provider.driver
    val scope = SettingsScope.of(LocalGraph.current)
    val resources = LocalResources.current
    val links = LocalUriHandler.current
    val openPage = rememberOpenPage()
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var revealed by remember(provider.auth.email) { mutableStateOf(false) }
    val target = change("instanceId", JsonPrimitive(id))
    // Null until the computer has told how the sign-in stands.
    var retry by remember { mutableIntStateOf(0) }
    val home = machine.settings["providerInstances"].obj()?.get(id).obj()?.get("config").obj()?.get("homePath").str()
    val external = driver == AcpDriver && provider.setup?.canAuthenticate == false
    val told = key(retry, driver, home, provider.auth.email, external) {
        produceState<Result<JsonObject>?>(null) {
            if (external) {
                value = Result.success(change("phase", JsonPrimitive("idle")))
                return@produceState
            }
            machine.connection.follow("provider.auth.subscribe", target)
                .catch { value = Result.failure(it) }
                .collect { state -> state.obj()?.let { value = Result.success(it) } }
        }.value
    }
    val auth = told?.getOrNull()
    val phase = auth?.get("phase").str()
    val flow = auth?.get("flowId").str()
    val interaction = auth?.get("interaction").obj()
    val kind = interaction?.get("type").str()
    val step = interaction?.get("id").str()
    val canReply = !flow.isNullOrBlank() && !step.isNullOrBlank() && !busy
    val active = phase == "starting" || phase == "waiting" || phase == "verifying"
    val account = provider.auth
    var signedOut by remember(account, phase) { mutableStateOf(false) }
    val signedIn = !signedOut && (provider.signedIn || (account.status == "unknown" && phase == "succeeded"))
    val setup = provider.setup
    val methods = auth?.get("methods").arr()?.mapNotNull { it.obj() }
    val registry = driver == AcpDriver
    val discovering = registry && !external && !active && !signedIn && told?.isFailure != true && methods == null
    val elsewhere = !active && !signedIn && (setup?.canAuthenticate == false || (registry && methods?.isEmpty() == true))
    val enabled = provider.enabled
    val installed = provider.installed
    val canSignIn = !active && !elsewhere && setup?.canAuthenticate != false && enabled && installed
    val ready = !busy && told?.isSuccess == true && !discovering
    val agentLogout = registry && account.canLogout == true && setup?.canAuthenticate != true
    val canSignOut = !active && !agentLogout && signedIn && (account.canLogout ?: setup?.canAuthenticate) == true
    val byKey = driver == "antigravity" && account.type in setOf("gemini-api-key", "agent-platform")
    val name = provider.displayName ?: providerName(driver)
    val email = account.email?.trim()?.takeIf { it.isNotEmpty() && signedIn && !active && enabled }

    fun run(method: String, input: JsonObject, then: (JsonElement) -> Unit = {}) {
        if (busy) return
        // A menu can stay open across a reconnect or a change of account on the computer.
        val host = machine.connection
        val current = scope.state.value.available.find { it.connection === host }
        val live = current?.copy(link = host.link.value, config = host.config.value, granted = host.scopes.value)
        val now = live?.accountsHere()?.find { it.instanceId == id }
        if (live == null || !live.ready || now == null || now.driver != driver || now.auth != account ||
            now.displayName != provider.displayName || now.enabled != enabled || now.installed != installed ||
            now.setup != setup || live.settings["providerInstances"].obj()?.get(id) != machine.settings["providerInstances"].obj()?.get(id)
        ) {
            problem = resources.getString(R.string.settings_models_changed)
            return
        }
        busy = true
        problem = null
        work.launch {
            attempt { host.call(method, input) }.onSuccess(then).onFailure {
                problem = resources.getString(if (method == "provider.auth.logout" || method == "provider.auth.removeMethod")
                    R.string.settings_provider_failed else R.string.settings_sign_in_failed)
            }
            busy = false
        }
    }
    var phoneFlow by remember(machine.connection, id, home, account) { mutableStateOf<String?>(null) }
    fun signIn(method: String? = null) {
        val selected = method ?: methods?.singleOrNull()?.get("id").str()
        val onPhone = driver == "codex" && selected?.isChatGptMethod() == true
        phoneFlow = null
        val input = buildJsonObject {
            put("instanceId", id)
            method?.let { put("methodId", it) }
            if (onPhone) put("callbackMode", "client")
        }
        run("provider.auth.start", input) { if (onPhone) phoneFlow = it.obj()?.get("flowId").str() }
    }
    fun respond(response: JsonObject, then: () -> Unit = {}) {
        if (!canReply) return
        run("provider.auth.respond", JsonObject(target + mapOf("flowId" to JsonPrimitive(flow), "interactionId" to JsonPrimitive(step), "response" to response))) { then() }
    }
    fun ways() = methods.orEmpty().map { method -> Act(method["name"].str().orEmpty(), method["description"].str()) { signIn(method["id"].str()) } }
    val signInWith = resources.getString(R.string.settings_sign_in_with)
    val several = (methods?.size ?: 0) > 1
    fun options(): Menu {
        val change = if (!canSignIn || !signedIn) null else if (several) MenuPage(resources.getString(R.string.settings_change_account), enabled = ready) { listOf(ways()) } else Act(resources.getString(R.string.settings_change_account), enabled = ready) { signIn() }
        val removable = methods.orEmpty().filter { it["canRemove"].bool() == true }.map { method ->
            val way = method["name"].str().orEmpty()
            Ask(resources.getString(R.string.settings_method_remove, way), resources.getString(R.string.settings_machine_remove_title, way), resources.getString(R.string.settings_machine_remove_action), enabled = ready) {
                run("provider.auth.removeMethod", JsonObject(target + ("methodId" to (method["id"] ?: JsonPrimitive("")))))
            }
        }
        val out = if (!canSignOut) null else Ask(resources.getString(R.string.settings_sign_out), resources.getString(R.string.settings_sign_out_title, name), resources.getString(R.string.settings_sign_out), enabled = ready) { run("provider.auth.logout", target) }
        val explanation = when {
            out != null -> resources.getString(R.string.settings_sign_out_detail, machine.label)
            driver == "githubCopilot" && provider.signedIn && account.canLogout == false && canSignIn ->
                resources.getString(R.string.settings_copilot_login)
            else -> null
        }
        return Menu(MenuHead(name, explanation), groups = listOf(listOfNotNull(change), listOfNotNull(out) + removable).filter { it.isNotEmpty() })
    }

    val status = when {
        active -> auth?.get("message").str() ?: stringResource(R.string.settings_signing_in)
        phase == "failed" -> stringResource(R.string.settings_sign_in_failed)
        !enabled -> stringResource(R.string.settings_turned_off)
        signedIn -> stringResource(R.string.settings_signed_in)
        discovering -> stringResource(R.string.settings_discovering)
        elsewhere -> stringResource(R.string.settings_sign_in_elsewhere)
        provider.unchecked -> stringResource(R.string.settings_checking)
        !installed -> stringResource(R.string.settings_not_installed)
        byKey -> stringResource(R.string.settings_connect_models)
        else -> stringResource(R.string.settings_not_signed_in)
    }
    val detail = listOfNotNull(providerName(driver).takeIf { it != name && !registry }, status, email?.let { if (revealed) it else masked(it) }).joinToString("  ·  ")
    val docs = webPage(setup?.documentationUrl)
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 0.dp)
    ValueRow(name, modifier = Modifier.menuOrigin(origin), note = detail, onClick = if (email == null) null else ({ revealed = !revealed }), trailing = {
        when {
            !installed && enabled && !provider.unchecked && setup?.canInstall == true && machine.may(Scope.OrchestrationRead) ->
                Button(stringResource(R.string.vita_install), tone = Tone.Quiet) { navigator.sheet { ProgramSheet(machine, id) } }
            told?.isFailure == true -> Button(stringResource(R.string.settings_pair_retry), tone = Tone.Quiet) { retry++ }
            elsewhere && docs != null -> Button(stringResource(R.string.settings_docs), tone = Tone.Quiet) { openPage(docs) }
            active && flow != null -> Button(stringResource(R.string.settings_cancel), tone = Tone.Quiet, enabled = !busy) { run("provider.auth.cancel", JsonObject(target + ("flowId" to JsonPrimitive(flow)))) }
            signedIn && (canSignIn || canSignOut) && ready -> IconButton(Icons.More, stringResource(R.string.settings_account_options, name), Modifier.slim(), tint = Vita.colors.muted) { menus.open(options(), origin) }
            canSignIn && !signedIn -> Button(stringResource(if (byKey) R.string.settings_pair_connect else R.string.settings_sign_in), tone = Tone.Quiet, enabled = ready) {
                if (several) menus.open(Menu(MenuHead(signInWith), groups = listOf(ways())), origin) else signIn()
            }
        }
    })

    if (driver == "codex" && canSignIn && ready && !methods.isNullOrEmpty()) TransferRow(machine, provider, methods)

    if (!active && registry) {
        val action = account.action
        if (action != null) key(action) {
            val signIn = stringResource(R.string.settings_open_sign_in)
            AskRow(signIn, stringResource(R.string.settings_tool_sign_in, action.host), signIn, enabled = !busy, danger = false,
                detail = action.message.ifBlank { null }) {
                run("server.acceptAcpRegistryUrlAuth", JsonObject(target + ("elicitationId" to JsonPrimitive(action.id)))) { result ->
                    if (result.obj()?.get("accepted") == JsonPrimitive(true)) openPage(action.url)
                    else problem = resources.getString(R.string.settings_router_expired)
                }
            }
        }
        if (agentLogout) {
            val label = stringResource(R.string.settings_sign_out)
            if (!signedOut) AskRow(label, stringResource(R.string.settings_sign_out_title, name), label, enabled = !busy,
                detail = stringResource(R.string.settings_sign_out_detail, machine.label)) {
                run("server.logoutAcpRegistry", target) { result ->
                    if (result.obj()?.get("loggedOut") == JsonPrimitive(true)) signedOut = true
                    else problem = resources.getString(R.string.acp_action_failed)
                }
            }
        }
    }

    val page = webPage(if (kind == "browser" || kind == "deviceCode") interaction?.get("url").str() else auth?.get("authorizationUrl").str())
    val wantsAnswer = page != null && if (kind == "browser") interaction?.get("acceptsCallback").bool() == true else interaction == null
    val fromPhone = driver == "codex" && phoneFlow != null && phoneFlow == flow && kind == "browser"
    val chatPage = remember(fromPhone, page) { if (fromPhone) ChatGptPage.parse(page) else null }
    // What is typed belongs to one step. The next step starts empty.
    var typed by remember(flow, step, driver, home, provider.auth.email) { mutableStateOf(emptyMap<String, String>()) }
    fun complete(returned: String) {
        val address = if (fromPhone) chatPage?.callbackFrom(returned) else returned.trim()
        if (address == null || flow == null) {
            problem = resources.getString(R.string.transfer_invalid)
            return
        }
        run("provider.auth.complete", JsonObject(target + mapOf("flowId" to JsonPrimitive(flow), "callbackUrl" to JsonPrimitive(address)))) {
            typed = emptyMap()
        }
    }
    Reveal(active && (page != null || interaction != null)) {
        Column(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (kind == "plaintextStorage") {
                var sent by remember(flow, step) { mutableStateOf(false) }
                fun decide(allow: Boolean) {
                    if (sent || !canReply) return
                    respond(buildJsonObject { put("type", "plaintextStorage"); put("allow", allow) }) { sent = true }
                }
                Text(
                    stringResource(R.string.settings_plaintext_warning, name, machine.label),
                    Vita.type.body, Modifier.padding(horizontal = 8.dp),
                )
                Button(stringResource(R.string.settings_deny), Modifier.fillMaxWidth(), enabled = canReply && !sent) { decide(false) }
                Button(stringResource(R.string.settings_save_plain), Modifier.fillMaxWidth(), Tone.Quiet, canReply && !sent) { decide(true) }
            }
            if (kind == "deviceCode") {
                Text(stringResource(R.string.settings_enter_code), Vita.type.small, Modifier.padding(horizontal = 8.dp), color = Vita.colors.muted)
                val code = interaction?.get("userCode").str()
                if (!code.isNullOrBlank()) {
                    val copy = rememberCopy(sensitive = true)
                    ValueRow(code, stringResource(R.string.settings_copy)) { copy(code) }
                }
            }
            if (page != null && fromPhone && chatPage == null) Problem(stringResource(R.string.transfer_invalid))
            else if (page != null) key(page, flow, step, active) {
                // Leaving or changing the interaction immediately closes this browser callback.
                val browserScope = rememberCoroutineScope()
                var waiting by remember { mutableStateOf<Job?>(null) }
                Button(stringResource(R.string.settings_open_sign_in), Modifier.fillMaxWidth(), enabled = active && !busy && (interaction?.get("requiresConsent").bool() != true || canReply)) {
                    fun open() {
                        if (chatPage == null || waiting?.isActive == true) {
                            runCatching { links.openUri(chatPage?.forOtherBrowser() ?: page) }
                                .onFailure { problem = resources.getString(R.string.settings_open_failed) }
                            return
                        }
                        problem = null
                        waiting = browserScope.launch {
                            val result = attempt {
                                chatPage.awaitCallback(resources.getString(R.string.transfer_browser)) {
                                    links.openUri(chatPage.forOtherBrowser())
                                }
                            }.getOrNull()
                            if (result != null) complete(result)
                            else problem = resources.getString(R.string.settings_sign_in_failed)
                        }
                    }
                    if (interaction?.get("requiresConsent").bool() == true) respond(buildJsonObject { put("type", "browser"); put("action", "accept") }) { open() } else open()
                }
            }
            if (wantsAnswer) {
                val code = interaction?.get("callbackKind").str() == "code"
                SecretBox(typed["callback"].orEmpty(), stringResource(if (code) R.string.settings_paste_code else R.string.settings_paste_address), code) { typed = typed + ("callback" to it) }
                Button(stringResource(R.string.settings_continue_step), Modifier.fillMaxWidth(), Tone.Quiet, !busy && flow != null && !typed["callback"].isNullOrBlank()) {
                    complete(typed["callback"].orEmpty())
                }
            }
            if (kind == "terminal") {
                SelectionContainer(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) { Text(interaction?.get("output").str().orEmpty().replace(terminalCodes, ""), Vita.type.code) }
                SecretBox(typed["input"].orEmpty(), stringResource(R.string.settings_terminal_answer), true) { typed = typed + ("input" to it.take(4_095)) }
                Button(stringResource(R.string.settings_send), Modifier.fillMaxWidth(), Tone.Quiet, canReply) {
                    respond(buildJsonObject { put("type", "terminal"); put("data", typed["input"].orEmpty() + "\r") }) { typed = emptyMap() }
                }
            }
            if (kind == "credentials") {
                val fields = interaction?.get("fields").arr().orEmpty().mapNotNull { it.obj() }
                fields.forEach { field ->
                    val key = field["name"].str().orEmpty()
                    SecretBox(typed[key].orEmpty(), field["label"].str().orEmpty(), field["secret"].bool() == true) { typed = typed + (key to it) }
                }
                Button(stringResource(R.string.settings_pair_connect), Modifier.fillMaxWidth(), enabled = canReply) {
                    respond(buildJsonObject { put("type", "credentials"); put("values", JsonObject(typed.mapValues { JsonPrimitive(it.value) })) }) { typed = emptyMap() }
                }
            }
        }
    }
    Problem(if (told?.isFailure == true) stringResource(R.string.settings_auth_unavailable, name) else problem)
}

/** A field for something that should not be read over a shoulder, learned by the keyboard or kept. */
@Composable
fun SecretBox(value: String, label: String, secret: Boolean, onChange: (String) -> Unit) = androidx.compose.foundation.text.BasicTextField(
    value, { onChange(it.take(16_384)) }, Modifier.fillMaxWidth().then(SecretLabel(label)), textStyle = Vita.type.body.copy(color = Vita.colors.ink),
    cursorBrush = androidx.compose.ui.graphics.SolidColor(Vita.colors.accent), singleLine = true,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri),
    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    decorationBox = { field ->
        Row(Modifier.heightIn(min = 52.dp).then(FieldFill()).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(label, Vita.type.body, color = Vita.colors.faint, maxLines = 1)
                field()
            }
        }
    },
)

/** Claude on servers without an in-app sign-in: each account is a folder that is signed in already. */
@Composable
private fun ClaudeAccount(machine: Machine, provider: ServerProvider) {
    val id = provider.instanceId
    val scope = SettingsScope.of(LocalGraph.current)
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val stored = machine.settings["providerInstances"].obj()?.get(id).obj()
    val folder = stored?.get("config").obj()?.get("homePath").str().orEmpty()
    val name = provider.displayName ?: providerName(Claude)
    val status = when {
        !provider.enabled -> R.string.settings_turned_off
        provider.signedIn -> R.string.settings_signed_in
        provider.auth.status == "unauthenticated" -> R.string.settings_not_signed_in
        provider.unchecked -> R.string.settings_checking
        !provider.installed -> R.string.settings_not_installed
        else -> null
    }
    val locked = machine.policy?.takeIf { it.locks("providerInstances.$id") }?.organization
    val detail = listOfNotNull("Claude".takeIf { name != it }, status?.let { stringResource(it) }, folder.ifEmpty { stringResource(R.string.settings_claude_default) }, locked?.let { stringResource(R.string.settings_managed_by, it) })
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 0.dp)
    fun options() = Menu(
        MenuHead(name, resources.getString(R.string.settings_claude_remove, machine.label).takeIf { id != Claude }),
        groups = listOfNotNull(
            listOf(Act(resources.getString(R.string.settings_edit)) { navigator.sheet { close -> ClaudeSheet(machine, id, close) } }),
            listOf(
                Ask(resources.getString(R.string.settings_machine_remove_action), resources.getString(R.string.settings_machine_remove_title, name), resources.getString(R.string.settings_machine_remove_action)) {
                    if (scope.canChangeClaude(machine, id, adding = false)) {
                        work.launch {
                            attempt { machine.mutateProvider("remove", id, null) }
                                .onFailure { problem = resources.getString(R.string.settings_provider_failed) }
                        }
                    } else problem = resources.getString(R.string.settings_models_changed)
                },
            ).takeIf { id != Claude },
        ),
    )
    ValueRow(name, detail.joinToString("  ·  "), Modifier.menuOrigin(origin), onClick = if (locked == null && machine.may(Scope.SettingsWrite)) ({ menus.open(options(), origin) }) else null)
    Problem(problem)
}

/** The sheet and confirmation can outlive both an account and permission to edit it.
 * Check pending local changes as well as the latest update on the connection. */
private fun SettingsScope.canChangeClaude(opened: Machine, id: String, adding: Boolean): Boolean {
    val host = opened.connection
    val latest = state.value.available.find { it.connection === host } ?: return false
    val saved = opened.settings["providerInstances"].obj()?.get(id)
    val original = opened.config?.providers?.find { it.instanceId == id }
    fun Machine.matches(): Boolean {
        if (!ready || !may(Scope.SettingsWrite) || !may(Scope.ProvidersManage) ||
            allowedDrivers()?.contains(Claude) == false || policy?.locks("providerInstances.$id") == true
        ) return false
        val current = settings["providerInstances"].obj()?.get(id)
        val provider = config?.providers?.find { it.instanceId == id }
        if (adding) return current == null && provider == null
        return original?.driver == Claude && provider?.driver == Claude && provider.auth == original.auth &&
            provider.displayName == original.displayName && current == saved &&
            (current == null || current.obj()?.get("driver").str() == Claude)
    }
    return latest.matches() && latest.copy(link = host.link.value, config = host.config.value, granted = host.scopes.value).matches()
}

internal suspend fun Machine.mutateProvider(operation: String, id: String, instance: JsonObject?): JsonElement = connection.call("server.updateSettings", buildJsonObject {
    put("patch", JsonObject(emptyMap()))
    put("providerInstanceMutation", buildJsonObject {
        put("operation", operation)
        put("instanceId", id)
        instance?.let { put("instance", it) }
    })
})

/** The instance to save, with every field the form does not show left as it was. */
internal fun claudeInstance(stored: JsonObject?, name: String, folder: String, adding: Boolean): JsonObject {
    val config = stored?.get("config").obj().orEmpty() - "homePath" + if (folder.isEmpty()) emptyMap() else mapOf("homePath" to JsonPrimitive(folder))
    return JsonObject(
        (stored ?: change("driver", JsonPrimitive(Claude))) - "displayName" - "config" +
            listOfNotNull(
                ("enabled" to JsonPrimitive(true)).takeIf { adding }, ("displayName" to JsonPrimitive(name)).takeIf { name.isNotEmpty() }, ("config" to JsonObject(config)).takeIf { config.isNotEmpty() },
            ),
    )
}

/** An id made from the name that no other instance has. */
internal fun claudeInstanceId(name: String, taken: Set<String>): String {
    val slug = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(48)
    val base = if (slug.isEmpty()) Claude else "${Claude}_$slug"
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base.take(64 - "_$it".length)}_$it" }.first { it !in taken && it != Claude }
}

/** The heading and instructions can fill the space above the keyboard on their own. */
@Composable
internal fun ScrollableSettingSheet(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) { SettingSheet(title, content) }
}

@Composable
internal fun ClaudeSheet(machine: Machine, id: String?, close: () -> Unit) {
    val scope = SettingsScope.of(LocalGraph.current)
    val resources = LocalResources.current
    val instances = machine.settings["providerInstances"].obj().orEmpty()
    val stored = id?.let { instances[it].obj() }
    val work = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(stored?.get("displayName").str().orEmpty()) }
    var folder by rememberSaveable { mutableStateOf(stored?.get("config").obj()?.get("homePath").str().orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val adding = id == null
    val needs = stringResource(R.string.settings_claude_needs)
    ScrollableSettingSheet(stringResource(if (adding) R.string.settings_claude_add else R.string.settings_claude_edit)) {
        Text(stringResource(R.string.settings_claude_detail, machine.label), Vita.type.small, Modifier.padding(horizontal = 24.dp).padding(bottom = 14.dp), color = Vita.colors.muted)
        TextBox(name, { name = it }, stringResource(R.string.settings_claude_name), Modifier.padding(horizontal = 12.dp))
        TextBox(folder, { folder = it }, stringResource(R.string.settings_claude_folder), Modifier.padding(horizontal = 12.dp).padding(top = 8.dp))
        Problem(problem)
        Button(stringResource(if (adding) R.string.settings_add else R.string.settings_save), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), enabled = !busy) {
            if (adding && (name.isBlank() || folder.isBlank())) {
                problem = needs
                return@Button
            }
            val target = id ?: claudeInstanceId(name, instances.keys + machine.config?.providers.orEmpty().map { it.instanceId })
            if (!scope.canChangeClaude(machine, target, adding)) {
                problem = resources.getString(R.string.settings_models_changed)
                return@Button
            }
            val instance = claudeInstance(stored, name.trim(), folder.trim(), adding)
            busy = true
            problem = null
            work.launch {
                attempt {
                    machine.mutateProvider(if (adding) "create" else "upsert", target, instance)
                }.onSuccess { close() }.onFailure { problem = resources.getString(R.string.settings_provider_failed) }
                busy = false
            }
        }
    }
}
