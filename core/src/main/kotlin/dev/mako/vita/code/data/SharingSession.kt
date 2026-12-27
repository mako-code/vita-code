package dev.mako.vita.code.data

import dev.mako.vita.protocol.ConnectLink
import dev.mako.vita.protocol.LinkAction
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ShareChoice
import dev.mako.vita.protocol.SharingOption
import dev.mako.vita.protocol.SharingRights
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl

/** The socket, account and address the user saw. Nothing is replayed over a replacement session. */
class SharingSession internal constructor(
    private val computer: EnvironmentConnection,
    private val socket: RpcSocket,
    private val account: Connect,
    private val address: HttpUrl,
    private val route: SavedRoute,
    private val active: () -> Boolean,
    private val send: suspend (String, JsonObject?, () -> Boolean) -> JsonElement,
) {
    private fun user() = (account.account.value as? AccountState.SignedIn)?.account?.id
    private fun provider() = account.machines.value.list.find { it.id == computer.id }?.record?.endpoint?.providerKind
    private val login = account.loginVersion
    private val owner = user()
    private val kind = provider()
    private val throughTunnel get() = route.isRelay
    private val current get() = active() && account.loginVersion == login && user() == owner && provider() == kind
    fun changesRegistration(option: SharingOption, next: Boolean, before: ConnectLink?): Boolean =
        account.loginVersion == login && owner == user() && option.setting == null && before != null &&
            before.change(option, next, kind).action != LinkAction.Preferences

    suspend fun read(): ConnectLink = withTimeout(12_000) {
        val value = send("/api/connect/link-state", null) {
            current && computer.scopes.value?.contains(Scope.RelayRead.wire) == true
        }
        check(current)
        WireJson.decodeFromJsonElement(ConnectLink.serializer(), value)
    }

    fun choice(option: SharingOption, link: ConnectLink?, listsDevices: Boolean): ShareChoice? {
        val config = computer.config.value ?: return null
        val scopes = computer.scopes.value ?: return null
        return SharingRights(
            config, scopes, listsDevices, link, owner, account.relayOrigin, kind, throughTunnel, route.protectsAccount(),
        ).choice(option)
    }

    /** Only an explicit save reaches this point. [selected] rechecks scope and access information held by the page. */
    suspend fun save(
        option: SharingOption,
        next: Boolean,
        before: ConnectLink?,
        listsDevices: Boolean,
        selected: () -> Boolean,
    ) = withTimeout(90_000) {
        fun allowed() = current && selected() && choice(option, before, listsDevices)?.let { it.blocked(next) == null } == true
        check(allowed())
        if (option != SharingOption.Preview) {
            val actual = read()
            check(before != null && before.sameLink(actual) && allowed())
        }
        if (choice(option, before, listsDevices)?.enabled == next) return@withTimeout
        val setting = option.setting
        if (setting != null) {
            val result = socket.call("server.updateSettings", buildJsonObject { putJsonObject("patch") { put(setting, next) } })
            check(result.obj()?.get(setting).bool() == next)
            // Do not invite a second change until the subscribed controls agree with the receipt.
            withTimeout(5_000) {
                computer.config.first { config -> config?.settings?.get(setting).bool() == next }
            }
            return@withTimeout
        }
        val link = requireNotNull(before)
        val user = requireNotNull(owner)
        val change = link.change(option, next, kind)
        if (change.action == LinkAction.Disconnect) {
            val result = send("/api/connect/unlink", JsonObject(emptyMap()), ::allowed)
            check(result.obj()?.get("ok").bool() == true)
            // Removing a link can close this socket, but must never be attempted with a new account.
            account.removeLink(user, computer.id, login)
            return@withTimeout
        }
        if (change.action == LinkAction.Configure) {
            if (change.managed) {
                val status = socket.call("cloud.getRelayClientStatus").obj()?.get("status").str()
                if (status != "available") throw NeedsTunnelClient()
            }
            account.register(user, computer.id, address, change.managed, prove = { request ->
                requireNotNull(send("/api/connect/link-proof", request, ::allowed).str())
            }, install = { configuration ->
                val saved = send("/api/connect/relay-config", configuration, ::allowed)
                check(saved.obj()?.get("ok").bool() == true)
            }, valid = ::allowed)
        }
        val updated = send("/api/connect/preferences", change.preferences(), ::allowed)
        val state = WireJson.decodeFromJsonElement(ConnectLink.serializer(), updated)
        check(state.linked && !state.linkRevoked && state.cloudUserId == user)
        check(state.publishAgentActivity == change.publish && (change.hold == null || state.holdWebhooksWhileOffline == change.hold))
    }

    class NeedsTunnelClient : Exception()
}
