package dev.mako.vita.code.settings

import kotlinx.coroutines.flow.first
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.settings
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.mcpServerIcon
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ToolGroup { SignedIn, NeedsSignIn, Other }

/** Why a server is not simply usable, or what a user may want to know about it. */
enum class ToolNote { TurnedOff, Local, PlainHttp, Unreachable, BadCertificate, Headers, NoSignIn }

/** One of a computer's own MCP servers, as its gateway sees it. */
data class ToolServer(val name: String, val summary: String, val unavailable: String?, val signIn: String, val badCertificate: Boolean, val icon: String? = null) {
    /** The gateway being off is told once for all, so it does not move a server to another group. */
    val group: ToolGroup
        get() = when {
            signIn == "signed-in" -> ToolGroup.SignedIn
            signIn == "signed-out" && (unavailable == null || unavailable == "labs-off") -> ToolGroup.NeedsSignIn
            else -> ToolGroup.Other
        }

    fun note(config: JsonObject?): ToolNote? = when {
        unavailable == "turned-off" -> ToolNote.TurnedOff
        unavailable == "runs-locally" -> ToolNote.Local
        unavailable == "insecure-address" -> ToolNote.PlainHttp
        group != ToolGroup.Other -> null
        signIn == "unreachable" -> if (badCertificate) ToolNote.BadCertificate else ToolNote.Unreachable
        signIn == "no-sign-in" -> if (config?.get("transport").obj()?.get("headers").arr().isNullOrEmpty()) ToolNote.NoSignIn else ToolNote.Headers
        else -> null
    }

    private val rank: Int
        get() = when {
            signIn == "signed-in" -> if (unavailable == null || unavailable == "labs-off") 0 else 1
            unavailable == "turned-off" -> 3
            unavailable == "insecure-address" -> 2
            unavailable == "runs-locally" -> 1
            else -> if (signIn == "unreachable") 0 else 1
        }

    companion object {
        val order: Comparator<ToolServer> = compareBy({ it.group }, { it.rank }, { it.name })

        fun of(json: JsonObject) = ToolServer(
            json["name"].str().orEmpty(), json["summary"].str().orEmpty(), json["unavailable"].str(), json["signIn"].str().orEmpty(), json["unreachableReason"].str() == "untrusted-certificate",
            mcpServerIcon(json["icon"]),
        )
    }
}

/** Whether agents are kept from it until somebody does something. One that was turned off on purpose is not. */
internal val ToolServer.blocked: Boolean
    get() = unavailable != "turned-off" && unavailable != "runs-locally" && (group == ToolGroup.NeedsSignIn || signIn == "unreachable" || unavailable == "insecure-address")

/** What gets a blocked server going again, in a word or two. Null where this phone may not do it. */
internal fun ToolServer.recovery(manages: Boolean): Int? = when {
    !blocked || !manages -> null
    unavailable == "insecure-address" -> R.string.setup_tool_address
    signIn == "unreachable" -> R.string.settings_check_again
    unavailable == "labs-off" -> R.string.setup_tool_gateway
    else -> R.string.settings_sign_in
}

/** How a check of one server went, in the words of this app. What the service said may hold a secret. */
internal enum class ToolCheck(val text: Int, val fine: Boolean) {
    Fine(R.string.setup_check_fine, true), SignIn(R.string.setup_check_sign_in, true), Off(R.string.setup_check_off, false),
    PlainHttp(R.string.settings_tool_http, false), Certificate(R.string.setup_reason_certificate, false), Unreachable(R.string.setup_reason_unreachable, false), Unknown(R.string.setup_check_unknown, false);

    companion object {
        fun of(server: ToolServer?): ToolCheck = when {
            server == null -> Unknown
            server.unavailable == "turned-off" -> Off
            server.unavailable == "insecure-address" -> PlainHttp
            server.signIn == "unreachable" -> if (server.badCertificate) Certificate else Unreachable
            server.signIn == "signed-out" -> SignIn
            server.signIn == "signed-in" || server.signIn == "no-sign-in" -> Fine
            else -> Unknown
        }
    }
}

/** Asks the computer how [name], which it has saved, answers it now. */
internal suspend fun checkTool(connection: EnvironmentConnection, name: String): ToolCheck {
    val servers = kotlinx.coroutines.withTimeoutOrNull(30_000) { connection.call("mcpGateway.servers").obj() }?.get("servers").arr().orEmpty()
    return ToolCheck.of(servers.mapNotNull { it.obj()?.let(ToolServer::of) }.find { it.name == name })
}

/** What [name] is on the computer once it has told of a change to [before], or after a moment when there was none to tell. */
internal suspend fun savedTool(connection: EnvironmentConnection, name: String, before: JsonObject?): JsonObject? {
    fun now(settings: JsonObject) = settings["mcpServers"].obj()?.get(name).obj()
    return kotlinx.coroutines.withTimeoutOrNull(3_000) { connection.config.first { config -> now(config.settings()).let { it != null && it != before } } }?.let { now(it.settings()) }
        ?: now(connection.config.value.settings())
}

/** What the gateway being off stops: signing in, using sign-ins, or both. */
fun gatewayOffStops(enabled: Boolean, servers: List<ToolServer>): Pair<Boolean, Boolean>? {
    if (enabled) return null
    val off = servers.filter { it.unavailable == "labs-off" }
    return (off.any { it.signIn == "signed-out" } to off.any { it.signIn == "signed-in" }).takeIf { it.first || it.second }
}

/** A server an agent has in its own configuration. */
class AgentTool(json: JsonObject) {
    class Source(val agent: String, val driver: String, val file: String, val project: String?, val off: Boolean)

    val name = json["name"].str().orEmpty()
    val transport: JsonObject? = json["transport"].obj()
    val sources = json["sources"].arr().orEmpty().mapNotNull { it.obj() }.map { Source(it["agent"].str().orEmpty(), it["driver"].str().orEmpty(), it["file"].str().orEmpty(), it["project"].str(), it["disabled"].bool() == true) }

    /** What T3 Code has no place for, such as a working folder. */
    val dropped: List<String> = json["dropped"].arr().orEmpty().mapNotNull { it.str() }

    /** The same for as long as the server is, and fit for a link. */
    val key: String = Integer.toHexString(listOf(name, transport.toString()).hashCode())
    val summary: String? = transport?.let(::toolAddress) ?: "SSE".takeIf { json["unsupported"].str() == "sse" }
    val from: String get() = sources.map { source -> source.project?.let { "${source.agent} · ${it.trimEnd('/').substringAfterLast('/')}" } ?: source.agent }.distinct().joinToString()

    /** Claude loads it in every project, so it can be started with every session. */
    val everywhereInClaude: Boolean get() = sources.any { it.driver == "claudeAgent" && it.project == null }
}

fun toolAddress(transport: JsonObject): String =
    if (transport["type"].str() == "http") transport["url"].str().orEmpty() else (listOf(transport["command"].str().orEmpty()) + transport["args"].arr().orEmpty().mapNotNull { it.str() }).joinToString(" ")

private fun JsonObject.variables(): List<JsonObject> = this[if (this["type"].str() == "http") "headers" else "env"].arr().orEmpty().mapNotNull { it.obj() }

private fun sameServer(found: JsonObject, saved: JsonObject): Boolean {
    val http = found["type"].str() == "http"
    if (http != (saved["type"].str() == "http")) return false
    // Arguments are compared one by one, because ["a b"] and ["a", "b"] look the same as one line.
    val address: List<JsonElement?> = if (http) listOf(found["url"]) else listOf(found["command"]) + found["args"].arr().orEmpty()
    if (address != if (http) listOf(saved["url"]) else listOf(saved["command"]) + saved["args"].arr().orEmpty()) return false
    val left = saved.variables().toMutableList()
    if (left.size != found.variables().size) return false
    // A secret value never leaves the computer, so it matches any. Known values pick their partners first.
    return found.variables().sortedBy { it["sensitive"].bool() == true }.all { variable ->
        val at = left.indexOfFirst { own ->
            own["name"].str().equals(variable["name"].str(), ignoreCase = http) && (variable["sensitive"].bool() == true || own["value"] == variable["value"])
        }
        if (at >= 0) left.removeAt(at)
        at >= 0
    }
}

private const val NameLimit = 48
private val ToolName = Regex("[a-z][a-z0-9_-]{0,${NameLimit - 1}}")

/** Names T3 Code goes by itself. */
private val OwnNames = setOf("t3-code", "t3-code-direct")

private fun importedBase(name: String) = name.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").replace(Regex("^[^a-z]+"), "").trimEnd('-').take(NameLimit).ifEmpty { "server" }
private fun numbered(base: String, number: Int) = "${base.take(NameLimit - "$number".length - 1)}-$number"

/** Whether [candidate] is what importing a server called [name] would have named it. */
fun isImportedName(name: String, candidate: String): Boolean {
    val base = importedBase(name)
    val number = Regex("-(\\d+)$").find(candidate)?.groupValues?.get(1)?.toIntOrNull()
    return candidate == base || (number != null && number >= 2 && candidate == numbered(base, number))
}

/** What a server an agent calls [name] is called in T3 Code, where [taken] are there already. */
fun importedName(name: String, taken: Set<String>): String {
    val base = importedBase(name)
    return (sequenceOf(base) + generateSequence(2) { it + 1 }.map { numbered(base, it) }).first { it !in taken && it !in OwnNames }
}

/** True when T3 Code already has this server at the same address with the same variables. */
fun AgentTool.isAdded(configs: JsonObject): Boolean =
    transport != null && configs.any { (name, config) -> isImportedName(this.name, name) && config.obj()?.get("transport").obj()?.let { sameServer(transport, it) } == true }

/** Servers of the agents that T3 Code keeps off. One that T3 Code provides itself does not count. */
fun JsonObject.agentToolsOff(): List<String> {
    val own = this["mcpServers"].obj().orEmpty().keys + this["projectSettingsOverrides"].obj().orEmpty().values.flatMap { project ->
        project.obj()?.get("mcpServers").obj().orEmpty().filterValues { it.obj()?.get("transport").obj() != null }.keys
    }
    return this["disabledAgentMcpServers"].arr().orEmpty().mapNotNull { it.str() }.filter { it !in own }
}

/** A variable of a command, or a header of an address, while somebody writes it. It never says what is in it. */
data class ToolVariable(
    val id: Int, val name: String = "", val value: String = "", val secret: Boolean = true,
    /** The name its secret is kept under. The computer never sends the value itself. */
    val savedAs: String? = null,
    /** Set only by the agent editor, for a reference on one specific computer. */
    val store: SecretStore? = null,
) {
    /** The saved secret stays as it is. */
    val keeps: Boolean get() = store == null && savedAs != null && value.isEmpty()
    val blank: Boolean get() = store == null && savedAs == null && name.isBlank() && value.isEmpty()

    override fun toString() = "ToolVariable $id"
}

/** A client the user registered with a server's sign-in, for servers where T3 Code can't register one itself. */
data class ToolClient(val own: Boolean = false, val id: String = "", val secret: String = "", val saved: Boolean = false, val issuer: String = "", val tokens: String = "") {
    override fun toString() = "ToolClient"
}

enum class ToolField { Name, Command, Address, Variable, Client, Issuer, Tokens }

/** What is wrong with a field. What is [plain] is wrong with every further letter, and is said while somebody types. */
enum class ToolWrong(val plain: Boolean) { Name(true), Taken(true), Missing(false), Address(false), Spaces(true), Twice(true), Value(false) }

data class ToolProblem(val field: ToolField, val wrong: ToolWrong, val variable: Int? = null)

/**
 * An MCP server while somebody writes it. It lives in memory alone: whatever is typed here may be a secret, so none
 * of it is saved with the page, and it does not say what is in it where it could be written down.
 */
data class ToolDraft(
    val name: String = "", val http: Boolean = false, val command: String = "",
    /** Empty arguments, spaces and embedded line breaks are significant. */
    val args: List<String> = emptyList(),
    val address: String = "", val variables: List<ToolVariable> = emptyList(), val client: ToolClient = ToolClient(),
) {
    override fun toString() = "ToolDraft"

    /** Without variables that were added and left alone. */
    val filled: ToolDraft get() = copy(variables = variables.filter { !it.blank })

    fun with(variable: ToolVariable) = copy(variables = variables.map { if (it.id == variable.id) variable else it })
    fun nextVariable() = ToolVariable((variables.maxOfOrNull { it.id } ?: 0) + 1)

    /** Everything that keeps it from being saved, in the order of the page. */
    fun problems(taken: Set<String>): List<ToolProblem> = buildList {
        fun wrong(field: ToolField, wrong: ToolWrong, variable: Int? = null) = add(ToolProblem(field, wrong, variable))
        val name = name.trim()
        if (name.isEmpty()) wrong(ToolField.Name, ToolWrong.Missing) else if (!ToolName.matches(name)) wrong(ToolField.Name, ToolWrong.Name) else if (name in taken || name in OwnNames) wrong(ToolField.Name, ToolWrong.Taken)
        if (!http && command.isBlank()) wrong(ToolField.Command, ToolWrong.Missing)
        if (http) if (address.isBlank()) wrong(ToolField.Address, ToolWrong.Missing) else if (!isToolAddress(address.trim())) wrong(ToolField.Address, ToolWrong.Address)
        val seen = HashSet<String>()
        for (one in variables.filter { !it.blank }) {
            val called = one.name.trim()
            if (called.isEmpty()) wrong(ToolField.Variable, ToolWrong.Missing, one.id)
            else if (called.any { it.isWhitespace() || it == '=' || it == ':' }) wrong(ToolField.Variable, ToolWrong.Spaces, one.id)
            else if (!seen.add(if (http) called.lowercase() else called)) wrong(ToolField.Variable, ToolWrong.Twice, one.id)
            if (one.secret && one.value.isEmpty() && !one.keeps) wrong(ToolField.Variable, ToolWrong.Value, one.id)
        }
        if (http && client.own) {
            if (client.id.isBlank()) wrong(ToolField.Client, ToolWrong.Missing)
            if (client.issuer.isNotBlank() && client.issuer.trim().toHttpUrlOrNull() == null) wrong(ToolField.Issuer, ToolWrong.Address)
            if (client.tokens.isNotBlank() && client.tokens.trim().toHttpUrlOrNull() == null) wrong(ToolField.Tokens, ToolWrong.Address)
        }
    }

    /** As the computer takes it. What [before] holds and this app does not know stays. */
    fun transport(before: JsonObject?): JsonObject {
        val known = before?.takeIf { it["type"].str() == if (http) "http" else "stdio" }.orEmpty().filterKeys { it !in Known }
        val own = JsonArray(variables.filter { !it.blank }.map(::wire))
        val mine = buildJsonObject {
            if (http) {
                put("type", "http")
                put("url", address.trim())
                put("headers", own)
                if (client.own) put("oauth", client.wire(before?.get("oauth").obj()))
            } else {
                put("type", "stdio")
                put("command", command.trim())
                put("args", JsonArray(args.map(::JsonPrimitive)))
                put("env", own)
            }
        }
        return JsonObject(known + mine)
    }

    private fun wire(one: ToolVariable) = buildJsonObject {
        val called = one.name.trim()
        put("name", called)
        put("value", one.value)
        put("sensitive", one.secret || one.keeps)
        if (one.keeps) {
            put("valueRedacted", true)
            // Under a new name the computer has to be told where the secret lies.
            if (one.savedAs != called) put("storedAs", buildJsonObject { put("server", name.trim()); put("variable", one.savedAs) })
        }
    }

    private fun ToolClient.wire(before: JsonObject?) = JsonObject(before.orEmpty().filterKeys { it !in KnownOfClient } + buildJsonObject {
        put("clientId", this@wire.id.trim())
        if (issuer.isNotBlank()) put("issuer", issuer.trim())
        if (tokens.isNotBlank()) put("tokenEndpoint", tokens.trim())
        if (secret.isNotEmpty()) put("clientSecret", buildJsonObject { put("value", secret); put("sensitive", true) })
        else if (saved) put("clientSecret", buildJsonObject { put("value", ""); put("sensitive", true); put("valueRedacted", true) })
    })

    companion object {
        private val Known = setOf("type", "command", "args", "env", "url", "headers", "oauth")
        private val KnownOfClient = setOf("clientId", "issuer", "tokenEndpoint", "clientSecret")

        fun of(name: String, transport: JsonObject): ToolDraft {
            val args = transport["args"].arr().orEmpty().mapNotNull { it.str() }
            val client = transport["oauth"].obj()
            val secret = client?.get("clientSecret").obj()
            return ToolDraft(
                name, transport["type"].str() == "http", transport["command"].str().orEmpty(), args, transport["url"].str().orEmpty(),
                transport.variables().mapIndexed { at, one ->
                    val called = one["name"].str().orEmpty()
                    val sensitive = one["sensitive"].bool() == true
                    // A secret that came along although it should not have is not shown either.
                    val saved = one["valueRedacted"].bool() == true || sensitive && !one["value"].str().isNullOrEmpty()
                    ToolVariable(at + 1, called, if (sensitive || saved) "" else one["value"].str().orEmpty(), sensitive || saved, called.takeIf { saved })
                },
                if (client == null) ToolClient() else ToolClient(
                    true, client["clientId"].str().orEmpty(), "", secret?.get("valueRedacted").bool() == true || !secret?.get("value").str().isNullOrEmpty(),
                    client["issuer"].str().orEmpty(), client["tokenEndpoint"].str().orEmpty(),
                ),
            )
        }
    }
}

/** `${NAME}`, `${NAME:-default}` and `${env:NAME}`, which the computer fills in when an agent starts. */
private val Reference = Regex("""\$\{(?:env:)?[A-Za-z_][A-Za-z0-9_]*(?::-[^}]*)?\}""")

/** Whether [text] is a web address once the computer has filled it in. What begins with a reference may be anything. */
internal fun isToolAddress(text: String): Boolean {
    if (Reference.matchesAt(text, 0)) return true
    val filled = Reference.replace(text) { if (Regex(":\\d*$").containsMatchIn(text.substring(0, it.range.first))) "1" else "x" }
    return filled.toHttpUrlOrNull() != null
}

/** What became of a server that was to be saved. */
enum class ToolSaved {
    Done,

    /** Saved, but an older T3 Code has no place for a client of one's own and left it out. */
    WithoutClient,

    /** Somebody removed it in the meantime. Nothing was saved, or it would be there again. */
    Gone,

    /** A new one has the name of one that was added in the meantime. Nothing was saved, or that one would be lost. */
    Taken,

    /** Somebody changed it in the meantime. Nothing was saved, or their change would be lost. */
    Changed,
}

private fun EnvironmentConnection.tools(): JsonObject = config.value.settings()["mcpServers"].obj() ?: JsonObject(emptyMap())

/** Saves [draft]. [opened] is what was there when an existing server was opened, and [on] whether agents get a new one. */
suspend fun saveTool(connection: EnvironmentConnection, draft: ToolDraft, opened: JsonObject?, on: Boolean = true): ToolSaved {
    val name = draft.name.trim()
    val now = connection.tools()[name].obj()
    val before = now?.get("transport").obj()
    if (opened == null && now != null) return ToolSaved.Taken
    if (opened != null && now == null) return ToolSaved.Gone
    if (opened != null && before != opened["transport"].obj()) return ToolSaved.Changed
    val transport = draft.transport(before)
    // A sign-in belongs to an address. Left behind there, neither Sign out nor Remove would reach it any more.
    if (opened != null && before?.get("type").str() == "http" && before?.get("url") != transport["url"]) {
        connection.call("mcpGateway.signOut", buildJsonObject { put("server", name) })
        if (name !in connection.tools()) return ToolSaved.Gone
    }
    val config = JsonObject(now.orEmpty() + buildJsonObject { put("enabled", if (opened == null) on else now?.get("enabled").bool() ?: true); put("transport", transport) })
    val answer = connection.call("server.updateSettings", change("patch", change("mcpServers", change(name, config))))
    val kept = answer.obj()?.get("mcpServers").obj()?.get(name).obj()?.get("transport").obj()
    return if (kept != null && "oauth" in transport && kept["oauth"].obj() == null) ToolSaved.WithoutClient else ToolSaved.Done
}

/** Takes a server away. Its sign-in goes first, while the server is still known by name. */
suspend fun removeTool(connection: EnvironmentConnection, name: String, http: Boolean) {
    if (http) connection.call("mcpGateway.signOut", buildJsonObject { put("server", name); put("removingFrom", JsonNull) })
    connection.call("server.updateSettings", change("patch", change("mcpServers", change(name, JsonNull))))
}
