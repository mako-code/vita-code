package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.ClientSession
import dev.mako.vita.protocol.IssuedPairing
import dev.mako.vita.protocol.NewPairing
import dev.mako.vita.protocol.PairingInvite
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TrustedDevice
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun Set<String>?.allows(scope: Scope) = this?.contains(scope.wire) == true
internal fun Machine.maySeeAccess() = may(Scope.AccessRead) || may(Scope.AccessWrite)
internal fun Machine.mayInvite() = may(Scope.AccessWrite) && config?.policy?.limits?.get("remoteClients").bool() != false

/** One selected computer, for the lifetime of its visible page. Never stores pairing codes. */
internal class AccessMonitor(private val connection: EnvironmentConnection) {
    var snapshot: AuthAccess? by mutableStateOf(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var generation by mutableIntStateOf(0)
        private set

    fun retry() {
        failed = false
        snapshot = null
        generation++
    }

    /** A silent subscription is a failure too. A late first answer can still recover. */
    suspend fun watch() = coroutineScope {
        failed = false
        val deadline = launch {
            delay(10_000)
            if (snapshot == null) failed = true
        }
        try {
            var previous: AuthAccess? = null
            connection.follow(AuthAccess.Stream)
                .map { event -> AuthAccess.next(previous, event).also { previous = it } }
                .flowOn(Dispatchers.Default)
                .collect {
                    deadline.cancel()
                    failed = false
                    snapshot = it
                }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            deadline.cancel()
            snapshot = null
        }
    }

    private fun writable(): Boolean =
        !busy && connection.link.value == Link.Online && connection.scopes.value.allows(Scope.AccessWrite) && snapshot != null

    /** Validate the target again after confirmation, including the other sessions a change would end. */
    suspend fun send(change: AccessChange): Boolean {
        val listing = snapshot ?: return false
        if (!writable() || !change.stillApplies(listing)) return false
        if (change is AccessChange.Approve && !mayIssue()) return false
        busy = true
        return try {
            val result = attempt { connection.post(change.path, change.body).obj() }.getOrNull()
            val ok = when (change) {
                is AccessChange.Approve -> result?.get("approved").bool() == true
                is AccessChange.Others -> result?.get("revokedCount").long() != null
                else -> result?.get("revoked").bool() == true
            }
            // Older hosts do not send a delta after changing device trust.
            retry()
            ok
        } finally {
            busy = false
        }
    }

    private fun mayIssue() = connection.config.value?.policy?.limits?.get("remoteClients").bool() != false

    suspend fun create(label: String, selected: Set<String>): IssuedPairing? {
        if (!writable() || !mayIssue()) return null
        busy = true
        return try {
            attempt {
                val input = NewPairing.input(label, selected, connection.scopes.value.orEmpty())
                IssuedPairing(requireNotNull(connection.post(NewPairing.Path, input).obj()))
            }.getOrNull()
        } finally {
            busy = false
        }
    }
}

/** Only server-issued identifiers go in access requests. Labels and verification codes only identify a device to a person. */
internal sealed class AccessChange(val path: String, val body: JsonObject) {
    abstract fun stillApplies(access: AuthAccess): Boolean

    class End(private val client: ClientSession) :
        AccessChange("/api/auth/clients/revoke", buildJsonObject { put("sessionId", client.sessionId) }) {
        override fun stillApplies(access: AuthAccess) = access.canEnd(client) && access.clientSessions.any {
            it.sessionId == client.sessionId && it.proofKeyThumbprint == client.proofKeyThumbprint &&
                it.client == client.client && !it.current
        }
    }

    class Others(before: AuthAccess) : AccessChange("/api/auth/clients/revoke-others", buildJsonObject {}) {
        private val signedIn = before.current?.sessionId
        private val sessions = before.others()
        private val devices = before.othersTrusted()
        override fun stillApplies(access: AuthAccess) =
            signedIn != null && access.current?.sessionId == signedIn && sessions != null && devices != null &&
                (sessions.isNotEmpty() || devices.isNotEmpty()) && access.others() == sessions && access.othersTrusted() == devices

        private fun AuthAccess.others() = clientSessions.filterNot { it.current }.takeIf { it.all(::canEnd) }
            ?.associate { it.sessionId to it.proofKeyThumbprint }

        // Revoking all others also withdraws device approvals even when they have no session.
        private fun AuthAccess.othersTrusted(): Set<String>? {
            if (connectDevices.isEmpty()) return emptySet()
            val own = current?.proofKeyThumbprint ?: return null
            return connectDevices.mapTo(HashSet()) { it.proofKeyThumbprint } - own
        }
    }

    class Cancel(private val invite: PairingInvite) :
        AccessChange("/api/auth/pairing-links/revoke", buildJsonObject { put("id", invite.id) }) {
        override fun stillApplies(access: AuthAccess) = invite in access.pairingLinks
    }

    class Approve(private val invite: PairingInvite) :
        AccessChange("/api/auth/connect-devices/approve", buildJsonObject { put("pairingLinkId", invite.id) }) {
        override fun stillApplies(access: AuthAccess) = invite.connectDeviceRequest?.verificationCode?.isNotBlank() == true &&
            invite.expiresAt > System.currentTimeMillis() && invite in access.pairingLinks
    }

    class Forget(private val device: TrustedDevice) :
        AccessChange("/api/auth/connect-devices/revoke", buildJsonObject { put("proofKeyThumbprint", device.proofKeyThumbprint) }) {
        override fun stillApplies(access: AuthAccess) = access.canForget(device) && device in access.connectDevices
    }
}
