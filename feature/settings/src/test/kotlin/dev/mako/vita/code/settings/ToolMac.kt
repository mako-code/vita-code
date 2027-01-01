package dev.mako.vita.code.settings

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

internal fun until(what: String, met: () -> Boolean) {
    repeat(1000) { if (met()) return; org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
    error("Never: $what")
}

/** Keeps neither alive: what a computer answers often leads back to the test and its page. */
private val playing = WeakHashMap<Graph, MutableList<WeakReference<StandInMac>>>()

/** The test computers this app is connected to. */
internal val Graph.played: List<StandInMac> get() = playing[this].orEmpty().mapNotNull { it.get() }

/** Connect the app to a test computer. A second host can be added to exercise a shared setting. */
internal fun Graph.follows(mac: StandInMac, label: String = StandInMac.Label, append: Boolean = false, waitForScopes: Boolean = true): EnvironmentConnection {
    playing.getOrPut(this) { ArrayList() }.add(WeakReference(mac))
    val http = OkHttpClient()
    val cache = environments.javaClass.getDeclaredField("cache").apply { isAccessible = true }.get(environments)
    val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
    val yes: () -> Boolean = { true }
    val saved: () -> Unit = {}
    val host = make.newInstance(
        SavedEnvironment(mac.id, label, listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in")))), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(),
        SoftwareDpopKey.generate(), ClientIdentity("Vita test", "0.0.1", false), connect, yes, cache, scope, saved,
    ) as EnvironmentConnection
    installTestComputers(listOf(host), append)
    host.start()
    // The connection publishes scopes just before it finishes checking permissions.
    until("connected") {
        host.link.value == Link.Online && host.config.value != null && host.shell.value.live &&
            (!waitForScopes || host.scopes.value != null && host.permissionCheck.value == PermissionCheck.Idle)
    }
    return host
}

/** Keeps MCP servers as the real server does: a secret goes in and never comes out again. */
internal class ToolMac(servers: String = "{}", more: String = "{}", private val knowsClients: Boolean = true) : AutoCloseable {
    val mac = StandInMac()
    val secrets = HashMap<String, String>()

    /** Refused with these words from now on. */
    @Volatile var refuses: String? = null

    /** By server: `signed-out`, `no-sign-in` and so on. */
    @Volatile var signIns = mapOf<String, String>()

    init {
        settings(JsonObject(json("""{"mcpServers":$servers,"mcpGatewayEnabled":true,"disabledAgentMcpServers":[],"eagerMcpServers":[]}""") + json(more)))
        mac.answers["server.updateSettings"] = { asked ->
            refuses?.let { throw dev.mako.vita.code.testing.Refusal("ServerSettingsError", it) }
            val patch = asked["patch"].obj()!!["mcpServers"].obj().orEmpty()
            val now = tools.toMutableMap()
            patch.forEach { (name, config) -> if (config is JsonNull) now -= name else now[name] = kept(name, config.obj()!!) }
            put(JsonObject(now))
            mac.config["settings"].obj()!!
        }
        mac.answers["mcpGateway.signOut"] = { json("{}") }
        mac.answers["mcpGateway.servers"] = {
            JsonObject(mapOf("enabled" to JsonPrimitive(true), "servers" to JsonArray(tools.map { (name, config) ->
                val transport = config.obj()!!["transport"].obj()!!
                val http = transport["type"].str() == "http"
                val off = config.obj()!!["enabled"].bool() == false
                JsonObject(buildMap {
                    put("name", JsonPrimitive(name)); put("summary", JsonPrimitive(toolAddress(transport)))
                    put("signIn", JsonPrimitive(signIns[name] ?: "no-sign-in"))
                    if (off) put("unavailable", JsonPrimitive("turned-off")) else if (!http) put("unavailable", JsonPrimitive("runs-locally"))
                })
            })))
        }
        mac.answers["tools.agentMcpServers"] = { json("""{"servers":[]}""") }
    }

    val tools: JsonObject get() = mac.config["settings"].obj()!!["mcpServers"].obj()!!
    fun put(tools: JsonObject) = settings(JsonObject(mac.config["settings"].obj()!! + ("mcpServers" to tools)))
    private fun settings(all: JsonObject) { mac.config = JsonObject(mac.config + ("settings" to all)) }

    private fun kept(server: String, config: JsonObject): JsonObject {
        val transport = config["transport"].obj()!!
        fun hide(name: String, one: JsonObject): JsonObject {
            val value = one["value"].str().orEmpty()
            if (one["sensitive"].bool() != true) return one
            if (value.isNotEmpty()) secrets["$server/$name"] = value
            else one["storedAs"].obj()?.let { from -> secrets["$server/$name"] = secrets.remove("${from["server"].str() ?: server}/${from["variable"].str()}")!! }
            return JsonObject(one - "storedAs" + mapOf("value" to JsonPrimitive(""), "valueRedacted" to JsonPrimitive(true)))
        }
        val list = if (transport["type"].str() == "http") "headers" else "env"
        val client = transport["oauth"].obj()?.takeIf { knowsClients }?.let { own -> own["clientSecret"].obj()?.let { JsonObject(own + ("clientSecret" to hide("oauth", it))) } ?: own }
        return JsonObject(config + ("transport" to JsonObject(transport - "oauth" + (list to JsonArray(transport[list].arr().orEmpty().map { hide(it.obj()!!["name"].str()!!, it.obj()!!) })) + if (client == null) emptyMap() else mapOf("oauth" to client))))
    }

    override fun close() = mac.close()

    companion object {
        /** A command with a saved secret and a plain variable, an address with a saved header, and one that is off. */
        const val Some = """{
          "database":{"enabled":true,"transport":{"type":"stdio","command":"npx","args":["-y","db-server","--read only"],"env":[{"name":"DB_TOKEN","value":"","sensitive":true,"valueRedacted":true},{"name":"DB_HOST","value":"localhost","sensitive":false}]}},
          "tickets":{"enabled":true,"transport":{"type":"http","url":"https://tickets.example.com/mcp","headers":[{"name":"Authorization","value":"","sensitive":true,"valueRedacted":true}],"oauth":{"clientId":"phone","issuer":"https://id.example.com","clientSecret":{"value":"","sensitive":true,"valueRedacted":true}}}},
          "notes":{"enabled":false,"transport":{"type":"http","url":"https://notes.example.com/mcp","headers":[]}}}"""
    }
}
