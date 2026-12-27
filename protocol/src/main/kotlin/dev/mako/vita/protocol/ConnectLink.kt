package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl

/** Only the fields of GET /api/connect/link-state that affect the device's choices. */
@Serializable
data class ConnectLink(
    val linked: Boolean,
    val cloudUserId: String? = null,
    val relayUrl: String? = null,
    val managedTunnelActive: Boolean? = null,
    val publishAgentActivity: Boolean,
    val holdWebhooksWhileOffline: Boolean? = null,
    val linkRevoked: Boolean = false,
    val linkableHere: Boolean? = null,
    val reachability: JsonObject? = null,
) {
    fun tunnel(kind: String?): Boolean = linked && !linkRevoked && managedTunnelActive != false &&
        (kind == null || kind == ManagedKind)

    fun change(option: SharingOption, enabled: Boolean, kind: String?): LinkChange {
        val active = tunnel(kind)
        val tunnel = if (option == SharingOption.Tunnel) enabled else active
        val publish = if (option == SharingOption.Activity) enabled else publishAgentActivity
        val hold = if (option == SharingOption.Webhooks) enabled else null
        require(option == SharingOption.Tunnel || option == SharingOption.Activity ||
            option == SharingOption.Webhooks && active && holdWebhooksWhileOffline != null)
        val action = when {
            !tunnel && !publish -> LinkAction.Disconnect
            !linked || linkRevoked || tunnel != active -> LinkAction.Configure
            else -> LinkAction.Preferences
        }
        return LinkChange(action, tunnel, publish, hold)
    }

    /** Diagnostics can change while a confirmation is open. The link's identity and preferences cannot. */
    fun sameLink(other: ConnectLink): Boolean = copy(reachability = null) == other.copy(reachability = null)
}

enum class SharingOption(val setting: String? = null) {
    Approval("requireConnectDeviceApproval"), Tunnel, Preview("enablePreviewTunnel"), Activity, Webhooks,
}

enum class LinkAction { Configure, Preferences, Disconnect }
data class LinkChange(
    val action: LinkAction,
    val managed: Boolean,
    val publish: Boolean,
    val hold: Boolean?,
) {
    fun preferences(): JsonObject = buildJsonObject {
        put("publishAgentActivity", publish)
        if (hold != null) put("holdWebhooksWhileOffline", hold)
    }
}

private const val ManagedKind = "cloudflare_tunnel"

/** Bind a T3 Connect challenge to one verified environment. Only its origin can receive the response. */
class LinkRegistration(
    private val environment: String,
    private val account: String,
    private val address: HttpUrl,
    private val issuer: String,
    val managed: Boolean,
) {
    private val kind = if (managed) ManagedKind else "manual"

    init {
        require(address.isHttps || address.host == "127.0.0.1" || address.host == "::1")
        require(address.username.isEmpty() && address.password.isEmpty() && address.query == null && address.fragment == null)
        require(environment.isNotBlank() && account.isNotBlank())
    }

    fun request(proof: String? = null): JsonObject = buildJsonObject {
        put("notificationsEnabled", true)
        put("liveActivitiesEnabled", true)
        put("managedTunnelsEnabled", managed)
        if (proof != null) put("proof", proof.also { require(it.isNotBlank()) })
    }

    fun challenge(value: String): JsonObject = buildJsonObject {
        require(value.isNotBlank())
        val http = address.toString().removeSuffix("/")
        put("challenge", value)
        put("relayIssuer", issuer)
        putJsonObject("endpoint") {
            put("providerKind", kind)
            put("httpBaseUrl", http)
            put("wsBaseUrl", "ws" + http.removePrefix("http"))
        }
        putJsonObject("origin") {
            put("localHttpHost", "127.0.0.1")
            put("localHttpPort", address.port)
        }
    }

    fun configuration(reply: JsonObject): JsonObject {
        fun required(name: String) = requireNotNull(reply[name].str()?.takeIf(String::isNotBlank))
        require(reply["ok"].bool() == true && required("environmentId") == environment && required("cloudUserId") == account)
        require(reply["endpoint"].obj()?.get("providerKind").str() == kind)
        val runtime = if (managed) {
            val tunnel = requireNotNull(reply["endpointRuntime"].obj())
            require(tunnel["providerKind"].str() == kind)
            require(!tunnel["connectorToken"].str().isNullOrBlank())
            JsonObject(tunnel.filterKeys { it == "providerKind" || it == "connectorToken" || it == "tunnelId" || it == "tunnelName" })
        } else {
            require(reply["endpointRuntime"] == JsonNull)
            JsonNull
        }
        return buildJsonObject {
            put("relayUrl", issuer)
            put("relayIssuer", required("relayIssuer"))
            put("cloudUserId", account)
            put("environmentCredential", required("environmentCredential"))
            put("cloudMintPublicKey", required("cloudMintPublicKey"))
            put("endpointRuntime", runtime)
        }
    }
}
