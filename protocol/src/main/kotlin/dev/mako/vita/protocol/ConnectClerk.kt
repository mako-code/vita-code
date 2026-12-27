package dev.mako.vita.protocol

import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class ConnectAccount(val id: String, val email: String? = null, val name: String? = null, val imageUrl: String? = null)

/** What the account service asks for next. */
sealed interface SignInStep {
    /** A code is on its way to [email]. */
    data class EmailCode(val signInId: String, val email: String, val emailId: String) : SignInStep

    /** The account also has two-step verification. */
    data class SecondFactor(val signInId: String, val backupCodes: Boolean) : SignInStep
    data class Done(val sessionId: String) : SignInStep
}

/** The account service said no. [code] is its own name for the reason. */
class ClerkException(val status: Int, val code: String?, message: String) : IOException(message)

/** A signed-in account and the session that proves it. */
data class ClerkSession(val sessionId: String, val account: ConnectAccount)

/** A short-lived token, and when it stops working by the phone's clock. */
data class ClerkToken(val jwt: String, val expiresAtMs: Long)

/**
 * The account service's API for apps, spoken directly. It identifies this installation by one token
 * that it may replace in any answer; [onClientToken] must store each new one.
 */
class ClerkApi(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    private val template: String,
    private val clientToken: () -> String?,
    private val onClientToken: (String) -> Unit,
) {
    suspend fun begin(email: String): SignInStep {
        val signIn = call("POST", "client/sign_ins", mapOf("identifier" to email.trim())).required()
        return next(signIn, email.trim())
    }

    private suspend fun next(signIn: JsonObject, email: String): SignInStep {
        val id = signIn["id"].str() ?: throw IOException(ConnectWords.current.accountNoAnswer())
        return when (signIn["status"].str()) {
            "complete" -> done(signIn)
            "needs_second_factor" -> secondFactor(id, signIn)
            else -> {
                val factor = signIn["supported_first_factors"].arr().orEmpty().mapNotNull { it.obj() }
                    .firstOrNull { it["strategy"].str() == "email_code" }
                    ?: throw ClerkException(422, "strategy_not_available", ConnectWords.current.accountNoEmailCode())
                val step = SignInStep.EmailCode(id, email, factor["email_address_id"].str().orEmpty())
                resend(step)
                step
            }
        }
    }

    suspend fun resend(step: SignInStep.EmailCode) {
        call("POST", "client/sign_ins/${step.signInId}/prepare_first_factor", mapOf("strategy" to "email_code", "email_address_id" to step.emailId))
    }

    suspend fun confirm(step: SignInStep.EmailCode, code: String): SignInStep {
        val signIn = call("POST", "client/sign_ins/${step.signInId}/attempt_first_factor", mapOf("strategy" to "email_code", "code" to code)).required()
        return if (signIn["status"].str() == "needs_second_factor") secondFactor(step.signInId, signIn) else done(signIn)
    }

    suspend fun confirm(step: SignInStep.SecondFactor, code: String, backup: Boolean): SignInStep = done(
        call(
            "POST", "client/sign_ins/${step.signInId}/attempt_second_factor",
            mapOf("strategy" to if (backup) "backup_code" else "totp", "code" to code),
        ).required(),
    )

    private fun secondFactor(id: String, signIn: JsonObject): SignInStep {
        val offered = signIn["supported_second_factors"].arr().orEmpty().mapNotNull { it.obj()?.get("strategy").str() }
        return SignInStep.SecondFactor(id, backupCodes = "backup_code" in offered)
    }

    private fun done(signIn: JsonObject): SignInStep = SignInStep.Done(
        signIn["created_session_id"].str() ?: throw ClerkException(422, signIn["status"].str(), ConnectWords.current.accountMoreSteps()),
    )

    /** The live session, or null when the service confirms there is none. Failing to ask throws instead. */
    suspend fun session(): ClerkSession? {
        val client = call("GET", "client") ?: return null
        val sessions = client["sessions"].arr().orEmpty().mapNotNull { it.obj() }.filter { it["status"].str() in setOf("active", "pending") }
        val session = sessions.firstOrNull { it["id"].str() == client["last_active_session_id"].str() } ?: sessions.firstOrNull() ?: return null
        val account = session["user"].obj()?.let(::account) ?: return null
        return ClerkSession(session["id"].str() ?: return null, account)
    }

    /** A token for the relay, made from the session. */
    suspend fun token(sessionId: String): ClerkToken {
        val answer = call("POST", "client/sessions/$sessionId/tokens/$template", emptyMap()).required()
        val jwt = answer["jwt"].str() ?: throw IOException(ConnectWords.current.accountNoAnswer())
        val claims = jwtClaims(jwt)
        // Only the lifetime is used, so a phone clock that is off does not matter.
        val lifetime = (claims?.get("exp").long() ?: 0) - (claims?.get("iat").long() ?: 0)
        return ClerkToken(jwt, System.currentTimeMillis() + lifetime.coerceIn(0, 3600) * 1000)
    }

    suspend fun end(sessionId: String) {
        call("POST", "client/sessions/$sessionId/remove", emptyMap())
    }

    private fun account(user: JsonObject): ConnectAccount? {
        val primary = user["primary_email_address_id"].str()
        val emails = user["email_addresses"].arr().orEmpty().mapNotNull { it.obj() }
        val email = emails.firstOrNull { it["id"].str() == primary } ?: emails.firstOrNull()
        val name = listOfNotNull(user["first_name"].str(), user["last_name"].str()).joinToString(" ").trim()
        return ConnectAccount(
            id = user["id"].str() ?: return null,
            email = email?.get("email_address").str(),
            name = name.ifEmpty { null },
            imageUrl = user["image_url"].str().takeIf { user["has_image"].bool() == true },
        )
    }

    private fun JsonObject?.required(): JsonObject = this ?: throw IOException(ConnectWords.current.accountNoAnswer())

    private suspend fun call(method: String, path: String, fields: Map<String, String>? = null): JsonObject? {
        val url = base.newBuilder().addPathSegments("v1/$path").addQueryParameter("_is_native", "1").build()
        val request = Request.Builder().url(url).header("Clerk-API-Version", ApiVersion).header("Authorization", clientToken().orEmpty())
        if (method == "POST") request.post(FormBody.Builder().apply { fields.orEmpty().forEach { (k, v) -> add(k, v) } }.build())
        return http.newCall(request.build()).await().use { response ->
            withContext(Dispatchers.IO) {
                response.header("Authorization")?.takeIf { it.isNotBlank() }?.let { onClientToken(it.removePrefix("Bearer ")) }
                val read = runCatching { WireJson.parseToJsonElement(response.body.string()).obj() }
                val body = read.getOrNull()
                if (!response.isSuccessful) {
                    val error = body?.get("errors").arr()?.firstOrNull().obj()
                    val text = error?.get("long_message").str() ?: error?.get("message").str() ?: ConnectWords.current.accountTrouble(response.code)
                    throw ClerkException(response.code, error?.get("code").str(), text)
                }
                // An answer that broke off says nothing, and least of all that nobody is signed in.
                if (body == null) throw IOException(ConnectWords.current.accountNoAnswer(), read.exceptionOrNull())
                // Most answers come wrapped together with the client. A token comes as it is.
                if ("response" in body) body["response"].obj() else body
            }
        }
    }

    private companion object {
        const val ApiVersion = "2025-11-10"
    }
}

/** Reads a token's claims without checking its signature. Only for hints; the server decides. */
fun jwtClaims(jwt: String): JsonObject? = runCatching {
    WireJson.parseToJsonElement(String(Base64.getUrlDecoder().decode(jwt.split('.')[1]))).obj()
}.getOrNull()
