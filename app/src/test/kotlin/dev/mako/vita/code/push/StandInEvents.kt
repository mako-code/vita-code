package dev.mako.vita.code.push

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.mako.vita.code.Phone
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.join
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * The part of T3 Code that hands out events: signing a client in and its webhooks, with the refusals of the real one
 * (`McpOAuth.ts`, and `effect/ai/McpServer` as T3 patches it).
 */
class StandInEvents(private val mac: StandInMac) {
    class Lease(val news: String, val url: String, val secret: String, val token: String) { @Volatile var lastError: String? = null }

    /** Who is told now. */
    val leases = CopyOnWriteArrayList<Lease>()

    /** Every wish as it came, also those that only went on. */
    val wishes = CopyOnWriteArrayList<String>()
    val clients = CopyOnWriteArrayList<String>()

    /** News that was asked for with what the helpers of agents do, which T3 Code leaves out unless asked. */
    val withHelpers = CopyOnWriteArrayList<String>()
    val tokens = ConcurrentHashMap<String, String>()

    @Volatile var mayApprove = true
    @Volatile var knowsEvents = true
    @Volatile var relayAnswers = true

    /** Addresses the relay takes nothing for any more. */
    val ended: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The names and addresses this computer was called by with a sign-in for events, or to get or end one. */
    val calledAt: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val codes = ConcurrentHashMap<String, String>()

    /** T3 Code tried to tell of [news] five times and gave it up. */
    fun fails(news: String) { leases.first { it.news == news }.lastError = "http_5xx" }

    private fun say(text: String, code: Int = 200) = MockResponse.Builder().code(code).setHeader("Content-Type", "application/json").body(text).build()
    private fun RecordedRequest.text() = body?.utf8().orEmpty()
    private fun RecordedRequest.form() = text().split("&").associate { pair -> pair.split("=").let { (name, value) -> name to java.net.URLDecoder.decode(value, "UTF-8") } }

    init {
        answer()
        for ((path, page) in mac.pages.filterKeys { it == "/mcp" || it.startsWith("/oauth/mcp/") }) mac.pages[path] = { asked -> calledAt += asked.headers["Host"].orEmpty().substringBeforeLast(':'); page(asked) }
    }

    private fun answer() {
        mac.pages["/oauth/mcp/register"] = { asked ->
            if (!knowsEvents) say("{}", 404) else {
                clients += json(asked.text())["client_name"].str()!!
                say("""{"client_id":"client-${clients.size}","client_name":"x"}""", 201)
            }
        }
        mac.pages["/oauth/mcp/approval"] = { asked ->
            val known = asked.headers["Authorization"] != null && json(asked.text())["code_challenge_method"].str() == "S256"
            say("""{"clientName":"x","redirectHost":"127.0.0.1","environmentHost":"y"${if (known && mayApprove) ""","csrfToken":"mark","oneClickAccess":["read-only"]""" else ""}}""")
        }
        mac.pages["/oauth/mcp/decision"] = { asked ->
            val body = json(asked.text())
            val decision = body["decision"].obj()!!
            val wish = body["authorization"].obj()!!
            if (decision["csrfToken"].str() != "mark" || decision["access"].str() != "read-only" || asked.headers["Authorization"] == null) say("""{"message":"no"}""", 400)
            else {
                val code = "code-${codes.size + 1}"
                codes[code] = wish["code_challenge"].str()!!
                say("""{"redirectTo":"${wish["redirect_uri"].str()}?code=$code&iss=x"}""")
            }
        }
        mac.pages["/oauth/mcp/token"] = { asked ->
            val form = asked.form()
            val challenge = codes.remove(form["code"])
            val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(form["code_verifier"].orEmpty().toByteArray()))
            if (challenge != proof || form["grant_type"] != "authorization_code") say("""{"error":"invalid_grant"}""", 400)
            else "token-${clients.size}".let { token -> tokens[token] = clients.last(); say("""{"access_token":"$token","token_type":"Bearer","expires_in":2592000}""") }
        }
        mac.pages["/oauth/mcp/revoke"] = { asked -> end(asked.form()["token"].orEmpty()); say("") }
        mac.pages["/mcp"] = { asked -> events(asked) }
    }

    /** Somebody takes the sign-in back at the computer. */
    fun end(token: String) {
        tokens.remove(token)
        leases.removeAll { it.token == token }
    }

    /** T3 Code starts again. It knows its sign-ins, and nobody who wanted to be told. */
    fun restart() = leases.clear()

    fun told(news: String): String? = leases.find { it.news == news }?.url

    private fun events(asked: RecordedRequest): MockResponse {
        val token = asked.headers["Authorization"].orEmpty().removePrefix("Bearer ")
        if (!tokens.containsKey(token)) return say("""{"error":"invalid_token"}""", 401)
        val body = json(asked.text())
        val params = body["params"] as JsonObject
        val method = body["method"].str()!!
        val news = params["name"].str()!!
        if (asked.headers["Mcp-Method"] != method || asked.headers["Mcp-Name"] != news || asked.headers["Mcp-Protocol-Version"] != "2026-07-28") return say("{}", 400)
        fun error(code: Int) = say("""{"jsonrpc":"2.0","id":1,"error":{"code":$code,"message":"no"}}""")
        if (news !in listOf("thread.needs_input", "thread.run_settled", "thread.input_resolved")) return error(-32023)
        val delivery = params["delivery"].obj()!!
        val url = delivery["url"].str()!!
        val secret = delivery["secret"].str()!!
        val live = leases.find { it.news == news && it.url == url && it.token == token }
        if (method == "events/unsubscribe") return if (leases.remove(live)) say("""{"jsonrpc":"2.0","id":1,"result":{}}""") else error(-32023)
        if (delivery["mode"].str() != "webhook" || !url.startsWith("https://") || Base64.getDecoder().decode(secret.removePrefix("whsec_")).size !in 24..64) return error(-32602)
        if (params["ttlMs"]!!.jsonPrimitive.content.toLong() > 3_600_000) return error(-32602)
        wishes += news
        if (params["arguments"].obj()?.get("includeSubagentChildren")?.jsonPrimitive?.content == "true") withHelpers += news
        if (live == null) {
            if (!relayAnswers || url in ended) return error(-32027)
            leases += Lease(news, url, secret, token)
        }
        val status = if (live == null) "" else ""","deliveryStatus":{"active":true,"lastDeliveryAt":null,"lastError":${live.lastError?.let { "\"$it\"" }}}"""
        return say("""{"jsonrpc":"2.0","id":1,"result":{"id":"sub","refreshBefore":null,"cursor":"a.1","truncated":false$status}}""")
    }
}

/** The same computer under a name of the tailnet, or under the one it has at home. */
internal val StandInMac.inTailnet: String get() = url.toHttpUrl().newBuilder().host("$id.tail1.ts.net").build().toString()
internal val StandInMac.atHome: String get() = url.toHttpUrl().newBuilder().host("$id.local").build().toString()

internal fun Phone.vpn(on: Boolean) {
    val connectivity = app.getSystemService(ConnectivityManager::class.java)
    val way = ShadowNetworkCapabilities.newInstance().also { if (on) shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_VPN) }
    shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, way)
}

/** Joins [mac] where nobody else can read along. */
internal fun Phone.joinPrivately(mac: StandInMac): EnvironmentConnection {
    vpn(true)
    return join(mac, at = mac.inTailnet)
}
