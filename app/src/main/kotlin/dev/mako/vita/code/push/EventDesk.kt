package dev.mako.vita.code.push

import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** The computer answered, and no push will come from it until [trouble] is gone. */
class DeskRefusal(val trouble: PushTrouble, cause: Throwable? = null) : IOException(trouble.name, cause)

/** What a computer had to say when it was asked to go on telling. */
enum class Telling {
    /** It had not been telling until now. */
    New,
    GoesOn,

    /** It had, and the last push it tried did not get through. T3 Code gives such a one up after a few minutes. */
    Failing,
}

/** The sign-in for events does not count any more. */
class SignInEnded(cause: Throwable) : IOException(cause)

/**
 * What one computer is asked for so that it tells of its news by itself. T3 Code hands events only to a client that has
 * signed in as one (MCP, SEP-3415), so this phone signs one in that may read and nothing else, and approves it itself.
 */
class EventDesk(private val api: EnvironmentApi) {
    class SignIn(val token: String, val seconds: Long)

    /** Signs in under [name], which the computer lists beside its other clients. [owner] is this phone's own sign-in. */
    suspend fun signIn(owner: Credential, name: String): SignIn {
        val client = asked(PushTrouble.TooOld, 404, 405) {
            api.post("/oauth/mcp/register", null, buildJsonObject {
                put("client_name", name)
                put("redirect_uris", JsonArray(listOf(JsonPrimitive(Back))))
                put("token_endpoint_auth_method", "none")
            })
        }.obj()?.get("client_id").str() ?: throw DeskRefusal(PushTrouble.TooOld)
        val verifier = random(32)
        val wish = buildJsonObject {
            put("response_type", "code")
            put("client_id", client)
            put("redirect_uri", Back)
            put("code_challenge", base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
            put("code_challenge_method", "S256")
        }
        // Only a session that may give others access gets this mark.
        val mark = asked(PushTrouble.NotAllowed, 401, 403) { api.post("/oauth/mcp/approval", owner, wish) }.obj()?.get("csrfToken").str()
            ?: throw DeskRefusal(PushTrouble.NotAllowed)
        val back = asked(PushTrouble.NotAllowed, 400, 401, 403) {
            api.post("/oauth/mcp/decision", owner, buildJsonObject {
                put("authorization", wish)
                putJsonObject("decision") {
                    put("_tag", "browser-session")
                    put("access", "read-only")
                    put("csrfToken", mark)
                }
            })
        }.obj()?.get("redirectTo").str()
        val code = back?.toHttpUrlOrNull()?.queryParameter("code") ?: throw DeskRefusal(PushTrouble.NotAllowed)
        val given = post("/oauth/mcp/token", FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", Back).add("client_id", client).add("code_verifier", verifier).build()).obj()
        return SignIn(given?.get("access_token").str() ?: throw DeskRefusal(PushTrouble.NotAllowed), given?.get("expires_in").long() ?: 0)
    }

    /** Asks for [news] at [address] for another hour. */
    suspend fun hold(token: String, news: String, address: String, secret: String): Telling {
        val answer = events(token, "events/subscribe", news) {
            delivery(address, secret)
            put("ttlMs", LeaseMs)
        }
        val error = answer["error"].obj()
        if (error != null) {
            throw DeskRefusal(if (error["code"].long() in listOf(UnknownEvent, UnknownMethod)) PushTrouble.TooOld else PushTrouble.NoWay)
        }
        val status = answer["result"].obj()?.get("deliveryStatus").obj() ?: return Telling.New
        return if (status["lastError"].str() == null) Telling.GoesOn else Telling.Failing
    }

    /** Takes the wish back. One that is not known any more is as good. */
    suspend fun drop(token: String, news: String, address: String, secret: String) {
        events(token, "events/unsubscribe", news) { delivery(address, secret) }
    }

    /** Ends the sign-in on the computer. */
    suspend fun signOut(token: String) {
        post("/oauth/mcp/revoke", FormBody.Builder().add("token", token).build())
    }

    private fun JsonObjectBuilder.delivery(address: String, secret: String) = putJsonObject("delivery") {
        put("mode", "webhook")
        put("url", address)
        put("secret", "whsec_$secret")
    }

    private suspend fun events(token: String, method: String, news: String, more: JsonObjectBuilder.() -> Unit): JsonObject {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            putJsonObject("params") {
                put("name", news)
                more()
                putJsonObject("_meta") {
                    put("$Mcp/protocolVersion", Protocol)
                    putJsonObject("$Mcp/clientCapabilities") { putJsonObject("extensions") { putJsonObject("$Mcp/events") {} } }
                    putJsonObject("$Mcp/clientInfo") { put("name", "Vita Code"); put("version", "1") }
                }
            }
        }
        val request = Request.Builder().url(api.url("/mcp")).post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $token").header("Accept", "application/json, text/event-stream")
            .header("Mcp-Method", method).header("Mcp-Name", news).header("Mcp-Protocol-Version", Protocol)
        return try {
            api.execute(request.build()).obj() ?: throw DeskRefusal(PushTrouble.TooOld)
        } catch (error: HttpStatusException) {
            throw when (error.status) {
                401 -> SignInEnded(error)
                400, 404, 405 -> DeskRefusal(PushTrouble.TooOld, error)
                else -> error
            }
        }
    }

    private suspend fun post(path: String, form: RequestBody) = api.post(path, null, form)

    private suspend fun <T> asked(trouble: PushTrouble, vararg statuses: Int, ask: suspend () -> T): T = try {
        ask()
    } catch (error: HttpStatusException) {
        throw if (error.status in statuses) DeskRefusal(trouble, error) else error
    }

    private companion object {
        const val Mcp = "io.modelcontextprotocol"
        const val Protocol = "2026-07-28"

        /** Nothing listens there. The code in the address is read from the computer's answer. */
        const val Back = "http://127.0.0.1/vita-push"
        const val UnknownEvent = -32023L
        const val UnknownMethod = -32601L
    }
}

private val random = SecureRandom()

internal fun random(bytes: Int): String = base64Url(ByteArray(bytes).also(random::nextBytes))

/** For what is written into a `whsec_`, whose alphabet is the plain one. */
internal fun randomSecret(): String = Base64.getEncoder().encodeToString(ByteArray(32).also(random::nextBytes))

private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
