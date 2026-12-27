package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl

@Serializable
data class ClientInfo(
    val label: String? = null,
    val deviceType: String? = null,
    val os: String? = null,
    val browser: String? = null,
    val ipAddress: String? = null,
) {
    val software: String get() = listOfNotNull(browser, os).distinct().joinToString(" · ")
}

@Serializable
data class ClientSession(
    val sessionId: String,
    val client: ClientInfo,
    val issuedAt: Millis,
    val expiresAt: Millis,
    val lastConnectedAt: Millis? = null,
    val connected: Boolean,
    val current: Boolean,
    val proofKeyThumbprint: String? = null,
    private val scopes: Set<String>,
    private val permissions: Set<String>? = null,
) {
    val granted: Set<String> get() = permissions ?: scopes
}

@Serializable
data class DeviceRequest(val verificationCode: String, val client: ClientInfo? = null)

@Serializable
data class PairingInvite(
    val id: String,
    val label: String? = null,
    val createdAt: Millis,
    val expiresAt: Millis,
    val connectDeviceRequest: DeviceRequest? = null,
    private val scopes: Set<String>,
    private val permissions: Set<String>? = null,
) {
    val granted: Set<String> get() = permissions ?: scopes
}

@Serializable
data class TrustedDevice(
    val proofKeyThumbprint: String,
    val verificationCode: String,
    val client: ClientInfo? = null,
    val approvedAt: Millis,
)

/** The access stream contains metadata only. An issued pairing secret never enters this list. */
@Serializable
data class AuthAccess(
    val clientSessions: List<ClientSession>,
    val pairingLinks: List<PairingInvite>,
    val connectDevices: List<TrustedDevice> = emptyList(),
    @kotlinx.serialization.Transient val listsConnectDevices: Boolean = false,
) {
    val current: ClientSession? get() = clientSessions.singleOrNull { it.current }

    // Revoking any session with a device key ends every session that uses it.
    fun canEnd(client: ClientSession): Boolean {
        val own = current ?: return false
        return !client.current && client.sessionId != own.sessionId &&
            (client.proofKeyThumbprint == null || own.proofKeyThumbprint != null && client.proofKeyThumbprint != own.proofKeyThumbprint)
    }

    fun canForget(device: TrustedDevice): Boolean =
        current?.proofKeyThumbprint?.let { it != device.proofKeyThumbprint } == true

    companion object {
        const val Stream = "subscribeAuthAccess"

        /** A reconnect always supplies a fresh snapshot, even after a server restart. */
        fun next(previous: AuthAccess?, event: JsonElement): AuthAccess {
            val value = requireNotNull(event.obj())
            require(value["version"].long() == 1L)
            val payload = requireNotNull(value["payload"].obj())
            val type = value["type"].str()
            if (type == "snapshot") return WireJson.decodeFromJsonElement<AuthAccess>(payload).copy(
                listsConnectDevices = payload["connectDevices"].arr() != null,
            )
            val before = requireNotNull(previous)
            return when (type) {
                "clientUpserted" -> {
                    val session = WireJson.decodeFromJsonElement<ClientSession>(payload)
                    before.copy(clientSessions = before.clientSessions.filterNot { it.sessionId == session.sessionId } + session)
                }
                "clientRemoved" -> {
                    val id = requireNotNull(payload["sessionId"].str())
                    before.copy(clientSessions = before.clientSessions.filterNot { it.sessionId == id })
                }
                "pairingLinkUpserted" -> {
                    val link = WireJson.decodeFromJsonElement<PairingInvite>(payload)
                    before.copy(pairingLinks = before.pairingLinks.filterNot { it.id == link.id } + link)
                }
                "pairingLinkRemoved" -> {
                    val id = requireNotNull(payload["id"].str())
                    before.copy(pairingLinks = before.pairingLinks.filterNot { it.id == id })
                }
                else -> error("Unknown access event")
            }
        }
    }
}

/** Exactly the grants the user picked. Leaving scopes out would give the server's default set. */
object NewPairing {
    const val Path = "/api/auth/pairing-token"
    val readOnly = setOf(Scope.OrchestrationRead, Scope.FilesystemRead, Scope.DiagnosticsRead, Scope.TerminalRead).mapTo(linkedSetOf()) { it.wire }
    val standard = Scope.entries.mapTo(linkedSetOf()) { it.wire }
    val grantable = standard + "relay:configure"

    /** Terminal input also grants a view of its output. Never imply that it can be write-only. */
    fun toggle(selected: Set<String>, permission: String, on: Boolean): Set<String> = when {
        on && permission == Scope.TerminalOperate.wire -> selected + permission + Scope.TerminalRead.wire
        !on && permission == Scope.TerminalRead.wire -> selected - permission - Scope.TerminalOperate.wire
        on -> selected + permission
        else -> selected - permission
    }

    fun input(label: String, selected: Set<String>, held: Set<String>): JsonObject {
        require(Scope.AccessWrite.wire in held && selected.isNotEmpty())
        require(held.containsAll(selected) && grantable.containsAll(selected))
        require(Scope.TerminalOperate.wire !in selected || Scope.TerminalRead.wire in selected)
        return buildJsonObject {
            label.trim().takeIf { it.isNotEmpty() }?.let { put("label", it) }
            putJsonArray("scopes") { selected.forEach { add(it) } }
        }
    }
}

/** Short lived and deliberately neither serializable nor printable. */
class IssuedPairing(answer: JsonObject) {
    val id: String = requireNotNull(answer["id"].str()?.takeIf(String::isNotBlank))
    val code: String = requireNotNull(answer["credential"].str()?.takeIf(String::isNotBlank))
    val expiresAt: Long = WireJson.decodeFromJsonElement(IsoMillis, answer.getValue("expiresAt"))

    fun link(address: HttpUrl): String {
        require(address.forPairing())
        val token = address.origin().newBuilder().addQueryParameter("token", code).build().encodedQuery
        return address.origin().newBuilder().encodedPath("/pair").encodedFragment(token).build().toString()
    }
}

/** A direct, already paired route. Loopback on a second device points to that device itself. */
fun SavedRoute.pairingAddress(): HttpUrl? =
    url?.takeIf { !isOverConnect && !learned && it.forPairing() }?.origin()

private fun HttpUrl.forPairing(): Boolean =
    username.isEmpty() && password.isEmpty() && !Hosts.isLoopback(host) &&
        !host.trimEnd('.').endsWith(".localhost") && host.trimEnd('.') !in setOf("localhost", "0.0.0.0", "::")
