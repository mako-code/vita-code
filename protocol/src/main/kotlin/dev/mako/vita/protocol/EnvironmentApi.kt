package dev.mako.vita.protocol

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** How requests to one environment prove who they are. */
@Serializable
sealed interface Credential {
    val token: String

    @Serializable
    data class Bearer(override val token: String) : Credential

    /** Bound to this device's key, so the token alone is useless to anyone else. */
    @Serializable
    data class Dpop(override val token: String, val expiresAtMs: Long) : Credential
}

class HttpStatusException(
    val status: Int,
    val errorTag: String?,
    message: String,
    val body: JsonElement?,
    /** False when only [status] is known, so the message is a general one. */
    val explained: Boolean = true,
) : IOException(message) {
    /** Whether the message tells the user more than that it did not work. */
    val saysWhy: Boolean get() = explained || status in listOf(401, 403, 413, 429) || status in 502..504
}

private const val TokenExchangeGrant = "urn:ietf:params:oauth:grant-type:token-exchange"
private const val AccessTokenType = "urn:ietf:params:oauth:token-type:access_token"
private const val BootstrapTokenType = "urn:t3:params:oauth:token-type:environment-bootstrap"
private val jsonMedia = "application/json".toMediaType()

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) =
            continuation.resume(response) { _, value, _ -> value.close() }
    })
}

/** Call.await handles cancellation until the headers arrive. Interrupt blocking body reads too,
 * even when a server stops sending data halfway through a transfer. */
suspend fun <T> Call.readResponse(read: CoroutineScope.(Response) -> T): T = withContext(Dispatchers.IO) {
    await().use { response ->
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { this@readResponse.cancel() }
            continuation.resumeWith(runCatching { read(response) })
        }
    }
}

/** The HTTP half of one environment: identity, tokens, tickets and large reads. */
class EnvironmentApi(
    private val http: OkHttpClient,
    val baseUrl: HttpUrl,
    private val key: DpopKey?,
) {
    @Serializable
    private data class TokenResult(val access_token: String, val token_type: String, val expires_in: Double)

    fun url(path: String): HttpUrl = baseUrl.newBuilder().encodedPath(path).query(null).fragment(null).build()

    suspend fun descriptor(): EnvironmentDescriptor =
        WireJson.decodeFromJsonElement(EnvironmentDescriptor.serializer(), get("/.well-known/t3/environment", null))

    /** Trades a one-time code for a session. The session is bound to [key] when the server can renew it. */
    suspend fun redeem(code: String, client: ClientIdentity, bindToKey: Boolean): Credential =
        exchange(code, BootstrapTokenType, client, bindToKey)

    /** Extends a key-bound session in place, so open sockets and the server's device list stay as they are. */
    suspend fun renew(credential: Credential.Dpop, client: ClientIdentity): Credential =
        exchange(credential.token, AccessTokenType, client, true)

    private suspend fun exchange(subject: String, type: String, client: ClientIdentity, bindToKey: Boolean): Credential {
        val target = url("/oauth/token")
        val form = FormBody.Builder()
            .add("grant_type", TokenExchangeGrant)
            .add("subject_token", subject)
            .add("subject_token_type", type)
            .add("requested_token_type", AccessTokenType)
            .add("client_label", client.label)
            .add("client_device_type", if (client.tablet) "tablet" else "mobile")
            .add("client_os", "Android")
            .build()
        val request = Request.Builder().url(target).post(form)
        if (bindToKey) request.header("DPoP", requireNotNull(key).proof("POST", target.toString()))
        val started = System.currentTimeMillis()
        val result = WireJson.decodeFromJsonElement(TokenResult.serializer(), execute(request.build()))
        return if (result.token_type.equals("DPoP", ignoreCase = true)) {
            Credential.Dpop(result.access_token, started + (result.expires_in * 1000).toLong())
        } else {
            Credential.Bearer(result.access_token)
        }
    }

    suspend fun get(path: String, credential: Credential?, query: Map<String, String> = emptyMap()): JsonElement {
        val target = url(path).newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return execute(authorized(Request.Builder().url(target).get(), "GET", target, credential))
    }

    suspend fun post(path: String, credential: Credential?, body: JsonElement = JsonObject(emptyMap())): JsonElement =
        post(path, credential, body.toString().toRequestBody(jsonMedia))

    suspend fun post(path: String, credential: Credential?, body: RequestBody): JsonElement {
        val target = url(path)
        return execute(authorized(Request.Builder().url(target).post(body), "POST", target, credential))
    }

    /** Adds the credential, and for a key-bound one a proof made for exactly this request. */
    fun authorized(request: Request.Builder, method: String, target: HttpUrl, credential: Credential?): Request {
        request.header("x-t3-orchestration-protocol", OrchestrationProtocolVersion.toString())
        when (credential) {
            null -> Unit
            is Credential.Bearer -> request.header("Authorization", "Bearer ${credential.token}")
            is Credential.Dpop -> {
                request.header("Authorization", "DPoP ${credential.token}")
                request.header("DPoP", requireNotNull(key).proof(method, target.toString(), credential.token))
            }
        }
        return request.build()
    }

    /** A short-lived ticket, so the long-lived token never appears in a socket URL. */
    suspend fun ticket(credential: Credential, use: String): String {
        val issued = try {
            post("/api/auth/websocket-ticket/$use", credential)
        } catch (error: HttpStatusException) {
            // Servers from before ticket audiences only have the bare route.
            if (error.status != 404) throw error
            post("/api/auth/websocket-ticket", credential)
        }
        return issued.obj()?.get("ticket").str() ?: throw IOException(ConnectWords.current.serverProtocol())
    }

    suspend fun openSocket(
        socketHttp: OkHttpClient,
        credential: Credential,
        scope: CoroutineScope,
        ackWindow: Int,
    ): RpcSocket {
        val target = url(if (baseUrl.encodedPath == "/") "/ws" else baseUrl.encodedPath)
        val url = target.newBuilder()
        val request = Request.Builder()
        when (credential) {
            is Credential.Bearer -> request.header("Authorization", "Bearer ${credential.token}")
            is Credential.Dpop -> {
                val ticket = ticket(credential, "rpc")
                url.addQueryParameter("wsTicket", ticket)
                url.addQueryParameter("dpop", requireNotNull(key).proof("GET", target.toString(), ticket))
            }
        }
        // T3 also reads the app, the phone and the way it is connected from here, for its usage statistics only.
        // This app takes no part in those, so it says nothing about itself.
        url.addQueryParameter("orchestrationProtocol", OrchestrationProtocolVersion.toString())
            .addQueryParameter("clientCapabilities", "settingsSecretReferences,httpUsageLimitSources")
        return RpcSocket.open(socketHttp, request.url(url.build()).build(), scope, ackWindow)
    }

    suspend fun execute(request: Request): JsonElement = http.newCall(request).readResponse { response ->
        val text = response.body.string()
        val json = runCatching { WireJson.parseToJsonElement(text) }.getOrNull()
        if (!response.isSuccessful) {
            val error = json.obj()
            val reason = (error?.get("message").str() ?: error?.get("error_description").str())?.ifBlank { null } ?: error?.let(::requestError)
            throw HttpStatusException(
                response.code, error?.get("_tag").str() ?: error?.get("error").str(), reason ?: statusError(response.code), json, explained = reason != null,
            )
        }
        json ?: JsonNull
    }
}
