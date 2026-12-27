package dev.mako.vita.protocol

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class RelayEndpoint(val httpBaseUrl: String, val wsBaseUrl: String, val providerKind: String = "manual")

/** A machine on the signed-in account. */
@Serializable
data class RelayMachine(val environmentId: String, val label: String, val endpoint: RelayEndpoint, val linkedAt: Millis) {
    /** Linked only to publish agent activity, so it cannot be connected to. */
    val publishesOnly: Boolean get() = endpoint.providerKind == "manual"
}

@Serializable
data class RelayStatus(
    val environmentId: String,
    val endpoint: RelayEndpoint,
    val status: String,
    val descriptor: EnvironmentDescriptor? = null,
    val error: String? = null,
    val offlineReason: String? = null,
    val traceId: String? = null,
) {
    val online: Boolean get() = status == "online"
}

/** A one-time code for one machine, spent there with the same device key. */
@Serializable
data class RelayBootstrap(val environmentId: String, val endpoint: RelayEndpoint, val credential: String)

/** A machine that asked to join the account through its command line. */
@Serializable
data class HostRequest(
    val requestId: String,
    val status: String,
    val environmentId: String,
    val environmentPublicKey: String,
    val hostKeyThumbprint: String,
    val reported: Reported,
    val observed: Observed? = null,
    val createdAt: Millis,
    val expiresAt: Millis,
) {
    @Serializable
    data class Reported(val hostName: String, val platform: String, val arch: String, val version: String)

    @Serializable
    data class Observed(val country: String? = null, val city: String? = null, val asOrganization: String? = null)

    val code: String? get() = hostRequestCode(requestId, environmentPublicKey, hostKeyThumbprint)

    /** Where the request came from, such as "Berlin, DE · Hetzner". */
    val seenFrom: String?
        get() {
            val place = listOfNotNull(observed?.city, observed?.country).filter { it.isNotBlank() }.joinToString(", ")
            return listOfNotNull(place, observed?.asOrganization).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { null }
        }
}

@Serializable
data class RelayToken(val accountId: String, val thumbprint: String, val scopes: List<String>, val token: String, val expiresAtMs: Long)

class RelayException(val status: Int, val tag: String?, val reason: String?, message: String, val traceId: String?, val body: JsonObject?) :
    IOException(message) {
    val rejectedToken: Boolean get() = tag == "RelayAuthInvalidError" && reason == "invalid_bearer"
}

/** The T3 Connect relay. It brokers sign-ins to machines; the conversation itself never passes through it. */
class RelayApi(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    private val key: () -> DpopKey,
    private val loadTokens: () -> List<RelayToken>,
    private val saveTokens: (List<RelayToken>) -> Unit,
) {
    private val exchanging = Mutex()

    @Serializable
    private data class Machines(val environments: List<RelayMachine>)

    @Serializable
    private data class HostRequests(val requests: List<HostRequest>)

    @Serializable
    private data class Exchanged(val access_token: String, val expires_in: Long, val scope: String)

    suspend fun machines(accountToken: String): List<RelayMachine> =
        WireJson.decodeFromJsonElement(Machines.serializer(), bearer("GET", "v1/environments", accountToken)).environments

    /** Takes a machine off the account and frees its place. */
    suspend fun deregister(accountToken: String, environmentId: String) {
        bearer("DELETE", "v1/client/environment-links/$environmentId", accountToken)
    }

    /** Account credentials only travel to this relay, never to the paired computer. */
    suspend fun linkChallenge(accountToken: String, request: LinkRegistration): String {
        val result = bearer("POST", "v1/client/environment-link-challenges", accountToken, request.request()).obj()
        return requireNotNull(result?.get("challenge").str()?.takeIf(String::isNotBlank))
    }

    suspend fun register(accountToken: String, request: LinkRegistration, proof: String): JsonObject {
        val reply = requireNotNull(bearer("POST", "v1/client/environment-links", accountToken, request.request(proof)).obj())
        return request.configuration(reply)
    }

    suspend fun hostRequests(accountToken: String): List<HostRequest> =
        WireJson.decodeFromJsonElement(HostRequests.serializer(), bearer("GET", "v1/client/host-requests", accountToken)).requests.once("requests of computers") { it.requestId }

    /** Names the exact key the user compared, so another key can never ride along. */
    suspend fun approve(accountToken: String, request: HostRequest) {
        bearer("POST", "v1/client/host-requests/${request.requestId}/approve", accountToken, buildJsonObject { put("hostKeyThumbprint", request.hostKeyThumbprint) })
    }

    suspend fun reject(accountToken: String, request: HostRequest) {
        bearer("POST", "v1/client/host-requests/${request.requestId}/reject", accountToken)
    }

    suspend fun status(accountToken: String, environmentId: String): RelayStatus = WireJson.decodeFromJsonElement(
        RelayStatus.serializer(),
        proven(accountToken, listOf(StatusScope, ConnectScope), "v1/environments/$environmentId/status", null),
    )

    suspend fun connect(accountToken: String, environmentId: String): RelayBootstrap = WireJson.decodeFromJsonElement(
        RelayBootstrap.serializer(),
        proven(accountToken, listOf(ConnectScope), "v1/environments/$environmentId/connect", buildJsonObject { put("clientKeyThumbprint", key().thumbprint()) }),
    )

    private suspend fun bearer(method: String, path: String, token: String, body: JsonObject? = null): JsonElement =
        send(Request.Builder().url(url(path)).header("Authorization", "Bearer $token").method(method, body(method, body)).build())

    /** A token the relay turned down before its time is replaced once. */
    private suspend fun proven(accountToken: String, scopes: List<String>, path: String, body: JsonObject?): JsonElement {
        val first = accessToken(accountToken, scopes, null)
        return try {
            provenOnce(first, path, body)
        } catch (error: RelayException) {
            if (!error.rejectedToken) throw error
            provenOnce(accessToken(accountToken, scopes, first), path, body)
        }
    }

    private suspend fun provenOnce(token: String, path: String, body: JsonObject?): JsonElement {
        val target = url(path)
        return send(
            Request.Builder().url(target).header("Authorization", "DPoP $token")
                .header("DPoP", key().proof("POST", target.toString(), token)).post(body("POST", body)!!).build(),
        )
    }

    private suspend fun accessToken(accountToken: String, scopes: List<String>, rejected: String?): String = exchanging.withLock {
        val accountId = jwtClaims(accountToken)?.get("sub").str().orEmpty()
        val thumbprint = key().thumbprint()
        val now = System.currentTimeMillis()
        val live = loadTokens().filter { it.expiresAtMs > now + 5_000 && it.token != rejected }
        live.firstOrNull { it.accountId == accountId && it.thumbprint == thumbprint && it.scopes.containsAll(scopes) }?.let { return@withLock it.token }
        val target = url("v1/client/dpop-token")
        val form = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange")
            .add("subject_token", accountToken)
            .add("subject_token_type", "urn:ietf:params:oauth:token-type:jwt")
            .add("requested_token_type", "urn:ietf:params:oauth:token-type:access_token")
            .add("resource", base.originText())
            .add("scope", scopes.joinToString(" "))
            .add("client_id", ClientId)
            .build()
        val answer = send(Request.Builder().url(target).header("DPoP", key().proof("POST", target.toString())).post(form).build())
        val granted = WireJson.decodeFromJsonElement(Exchanged.serializer(), answer)
        if (granted.scope.split(' ').filter { it.isNotEmpty() }.toSet() != scopes.toSet()) {
            throw RelayException(403, "ScopesUnexpected", null, ConnectWords.current.relayScopes(), null, null)
        }
        saveTokens(live + RelayToken(accountId, thumbprint, scopes, granted.access_token, now + granted.expires_in * 1000))
        granted.access_token
    }

    private fun url(path: String): HttpUrl = base.newBuilder().addPathSegments(path).build()

    private fun body(method: String, body: JsonObject?): RequestBody? =
        if (method == "GET") null else (body?.toString() ?: "").toRequestBody(if (body == null) null else Json)

    private suspend fun send(request: Request): JsonElement = withTimeoutOrNull(TimeoutMs) {
        http.newCall(request).await().use { response ->
            withContext(Dispatchers.IO) {
                val json = runCatching { WireJson.parseToJsonElement(response.body.string()) }.getOrNull()
                if (!response.isSuccessful) {
                    val error = json.obj()
                    val trace = error?.get("traceId").str() ?: response.header("traceparent")?.split('-')?.getOrNull(1)
                    val tag = error?.get("_tag").str()
                    val reason = error?.get("reason").str()
                    throw RelayException(response.code, tag, reason, relayRefusal(tag, reason, response.code), trace, error)
                }
                json ?: throw IOException(ConnectWords.current.relayUnreadable())
            }
        }
    } ?: throw IOException(ConnectWords.current.relaySlow())

    private companion object {
        const val ClientId = "t3-mobile"
        const val ConnectScope = "environment:connect"
        const val StatusScope = "environment:status"
        const val TimeoutMs = 10_000L
        val Json = "application/json".toMediaType()
    }
}

/** A relay refusal in words that say what to do. */
fun relayRefusal(tag: String?, reason: String?, status: Int): String = with(ConnectWords.current) {
    when (tag) {
        "RelayAuthInvalidError" -> if (reason == "invalid_dpop") relayClock() else relayRefused()
        "RelayEnvironmentConnectNotAuthorizedError" -> when (reason) {
            "environment_link_not_found" -> relayNotLinked()
            "managed_endpoint_allocation_not_ready" -> relayTunnelPending()
            "endpoint_provider_not_managed" -> relayActivityOnly()
            else -> relayNotAllowed()
        }
        "RelayEnvironmentEndpointUnavailableError" -> relayNoReach()
        "RelayEnvironmentEndpointTimedOutError" -> relaySlowComputer()
        "RelayEnvironmentLinkUnavailableError" -> relayNoTunnel()
        "RelayHostRequestInvalidError" -> if (reason == "key_mismatch") requestKeyChanged() else requestTurnedDown()
        "RelayHostRequestNotFoundError" -> requestGone()
        "RelayHostRequestConflictError" -> requestAnswered()
        "RelayHostRequestRateLimitedError" -> requestTooMany()
        else -> if (status == 504) relayBusy() else relayTrouble(status)
    }
}
