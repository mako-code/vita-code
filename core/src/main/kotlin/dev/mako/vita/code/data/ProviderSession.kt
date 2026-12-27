package dev.mako.vita.code.data

import dev.mako.vita.protocol.ChatGptPage
import dev.mako.vita.protocol.ChatGptProfile
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.isChatGptMethod
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** OAuth secrets may use T3 Connect, a TLS session or an explicitly local companion. Never a plain LAN connection. */
internal fun SavedRoute.protectsAccount(): Boolean {
    if (isRelay) return true
    val endpoint = url ?: return false
    return endpoint.isHttps || endpoint.host == "127.0.0.1" || endpoint.host == "::1"
}

/**
 * A sign-in belongs to exactly one RPC socket. An interrupted attempt is never replayed,
 * even when a faster route to the same environment is available.
 */
class ProviderSession internal constructor(
    private val socket: RpcSocket,
    private val sameSession: () -> Boolean,
) {
    val current: Boolean get() = sameSession() && !socket.closed.isCompleted

    suspend fun reconnect(instance: String, method: String): JsonObject? {
        check(current && method.isChatGptMethod())
        val result = socket.call("provider.chatgpt.reconnect-profile", buildJsonObject {
            put("instanceId", instance)
            put("methodId", method)
        })
        check(current)
        if (result === JsonNull) {
            check(!method.startsWith("chatgpt-profile:"))
            return null
        }
        check(method != "chatgpt-change-account")
        val profile = requireNotNull(result.obj()?.let(ChatGptProfile::reconnect))
        if (method.startsWith("chatgpt-profile:")) check(method.substringAfter(':') == profile["clientId"].str())
        return profile
    }

    suspend fun signInFor(
        environment: String,
        instance: String,
        expected: JsonObject?,
        onPage: (ChatGptPage?) -> Unit,
    ): ChatGptProfile {
        check(current)
        val payload = buildJsonObject {
            put("instanceId", instance)
            put("environmentId", environment)
            put("attemptId", UUID.randomUUID().toString())
            put("returnUrl", "https://app.t3.codes/settings/providers")
            put("profile", expected ?: JsonNull)
        }
        val finished = socket.stream("provider.chatgpt.handoff.subscribe", payload).first {
            check(current)
            val event = requireNotNull(it.obj())
            when (event["phase"].str()) {
                "auth" -> {
                    val state = requireNotNull(event["state"].obj())
                    when (state["phase"].str()) {
                        "idle", "starting", "verifying" -> onPage(null)
                        "waiting" -> {
                            val step = requireNotNull(state["interaction"].obj())
                            check(step["type"].str() == "browser" && step["requiresConsent"].bool() != true)
                            onPage(requireNotNull(ChatGptPage.parse(step["url"].str())))
                        }
                        else -> error("The sign-in ended.")
                    }
                    false
                }
                "finished" -> true
                else -> error("Unknown sign-in state.")
            }
        }
        check(current)
        return requireNotNull(ChatGptProfile.read(finished.obj()?.get("profile").obj(), expected, System.currentTimeMillis()))
    }

    suspend fun importAccount(instance: String, account: ChatGptProfile) {
        check(current)
        val result = socket.call("provider.chatgpt.import-profile", buildJsonObject {
            put("instanceId", instance)
            put("profile", requireNotNull(account.forImport(System.currentTimeMillis())))
        })
        check(result.obj()?.get("phase").str() == "succeeded")
    }
}
