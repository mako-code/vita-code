package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ChatGptIssuer = "https://auth.openai.com"
private const val MaxLength = 16_384
private val client = Regex("oaiapp_[A-Za-z0-9_-]+")
private val redirect = Regex("http://127[.]0[.]0[.]1:([1-9][0-9]{0,4})/auth/callback")
private val challenge = Regex("[A-Za-z0-9_-]{43}")
private val stateToken = Regex("[A-Za-z0-9_-]{16,128}")

private fun HttpUrl.single(key: String) = queryParameterValues(key).singleOrNull()?.takeIf(String::isNotEmpty)
private fun String.wellFormed() = length in 1..MaxLength && none { it <= ' ' || it == '\\' || it == '#' || it == '\u007f' }

/** An authorization is bound to the exact browser callback, state and client in this one T3 request. */
class ChatGptPage private constructor(
    private val url: HttpUrl,
    private val callback: String,
    private val state: String,
    val port: Int,
) {
    override fun toString() = "ChatGptPage"

    /** Only the authorization request travels to another browser. In particular, never copy an ID token. */
    fun forOtherBrowser(): String {
        val safe = url.newBuilder().query(null)
        for (key in publicFields) url.single(key)?.let { safe.addQueryParameter(key, it) }
        return safe.build().toString()
    }

    /** Browsers sometimes omit the scheme in the address bar. No other changes are allowed to the destination. */
    fun callbackFrom(text: String): String? {
        val raw = text.trim().let { if (it.startsWith("127.0.0.1:")) "http://$it" else it }
        if (!raw.wellFormed() || !raw.startsWith("$callback?")) return null
        val parsed = raw.toHttpUrlOrNull() ?: return null
        if (parsed.single("state") != state) return null
        val code = parsed.queryParameterValues("code")
        val error = parsed.queryParameterValues("error")
        if (!(code.isEmpty() && !error.singleOrNull().isNullOrEmpty() || error.isEmpty() && !code.singleOrNull().isNullOrEmpty())) return null
        val clients = parsed.queryParameterValues("client_id")
        if (clients.isNotEmpty() && clients.singleOrNull()?.matches(client) != true) return null
        return parsed.toString()
    }

    companion object {
        private val publicFields = listOf("client_id", "agent_name_hint", "ext_agent_host_id", "response_type",
            "redirect_uri", "scope", "resource", "state", "nonce", "code_challenge_method", "code_challenge", "prompt")

        fun parse(address: String?): ChatGptPage? {
            if (address == null || !address.wellFormed() || !address.startsWith("$ChatGptIssuer/api/accounts/authorize?")) return null
            val url = address.toHttpUrlOrNull() ?: return null
            val callback = url.single("redirect_uri") ?: return null
            val port = redirect.matchEntire(callback)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 65535 } ?: return null
            val state = url.single("state")?.takeIf { it.matches(stateToken) } ?: return null
            val id = url.single("client_id") ?: return null
            if (id != "dynamic_agent_client" && !id.matches(client)) return null
            if (url.single("response_type") != "code" || url.single("code_challenge_method") != "S256" ||
                url.single("code_challenge")?.matches(challenge) != true
            ) return null
            return ChatGptPage(url, callback, state, port)
        }
    }
}

fun String.isChatGptMethod(): Boolean = this == "chatgpt" || this == "chatgpt-change-account" ||
    startsWith("chatgpt-profile:") && substringAfter(':').matches(client)

/** The destination server verifies the identity and signature. Reject mismatched or stale replies before import. */
class ChatGptProfile private constructor(
    private val registration: JsonObject,
    private val credentials: JsonObject,
    private val expires: Double,
) {
    override fun toString() = "ChatGptProfile"

    val email: String? get() = credentials["email"].str()?.takeIf { it.isNotBlank() && it.length <= 320 && it.none(Char::isISOControl) }

    fun forImport(now: Long): JsonObject? = if (expires <= now) null
        else JsonObject(mapOf("registration" to registration, "credentials" to credentials))

    companion object {
        private const val RequiredScope = "chatgpt.tokens.use.direct"
        private val credentialKeys = setOf("clientId", "accessToken", "refreshToken", "idToken", "issuer", "expiresAt",
            "earliestRefreshAt", "scopes", "subject", "email")
        private val registrationKeys = setOf("clientId", "subject", "email", "redirectUri", "connectionLabel", "sharingEnabled")

        /** Never send an identity token hint, or an unknown extension, back to a helper. */
        fun reconnect(data: JsonObject): JsonObject? {
            if (data["clientId"].str()?.matches(client) != true) return null
            data.present("redirectUri")?.let { field ->
                val uri = field.str()?.replace("http://localhost:", "http://127.0.0.1:") ?: return null
                val port = redirect.matchEntire(uri)?.groupValues?.get(1)?.toIntOrNull() ?: return null
                if (port > 65535) return null
            }
            if (data.present("email") != null && data["email"].str() == null) return null
            if ("subject" in data && data["subject"].str().isNullOrBlank()) return null
            return JsonObject(data.filterKeys { it in registrationKeys })
        }

        fun read(data: JsonObject?, expected: JsonObject?, now: Long): ChatGptProfile? {
            val registration = data?.get("registration").obj()?.let(::reconnect) ?: return null
            val credentials = data?.get("credentials").obj() ?: return null
            val subject = credentials["subject"].str()?.takeIf { it.isNotBlank() } ?: return null
            if (credentials["issuer"].str() != ChatGptIssuer || credentials["clientId"] != registration["clientId"] ||
                registration["subject"].str() != subject || ("email" in registration && registration["email"] != credentials["email"]) ||
                credentials["scopes"].arr()?.contains(JsonPrimitive(RequiredScope)) != true
            ) return null
            if (expected?.present("subject") != null && expected["subject"].str() != subject) return null
            if (expected != null && expected["clientId"] != registration["clientId"] &&
                expected["redirectUri"].str()?.startsWith("http://localhost:") != true
            ) return null
            if (credentials["email"] !== JsonNull && credentials["email"].str() == null) return null
            for (name in listOf("accessToken", "idToken", "refreshToken")) {
                if (name == "refreshToken" && credentials[name] === JsonNull) continue
                if (credentials[name].str()?.length !in 1..MaxLength) return null
            }
            val expires = credentials["expiresAt"].number()?.takeIf { it > now } ?: return null
            if (credentials["earliestRefreshAt"] !== JsonNull && credentials["earliestRefreshAt"].number() == null) return null
            return ChatGptProfile(registration, JsonObject(credentials.filterKeys { it in credentialKeys }), expires)
        }
    }
}
