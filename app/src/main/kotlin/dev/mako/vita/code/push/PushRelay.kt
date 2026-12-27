package dev.mako.vita.code.push

import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What names this app in somebody's Firebase project. All of it is public. */
@Serializable
data class FirebaseProject(val project: String, val sender: String, val app: String, val key: String)

/**
 * The relay the user has entered, with what it said of itself. The app is built with none. [ready] is false only
 * in a file of an earlier version, which [PushBook.withoutBuiltIn] sees to.
 */
@Serializable
data class PushRelay(
    val address: String,
    /** What its owner lets phones in with. */
    val password: String = "",
    /** What addresses are sealed to. */
    val key: String = "",
    val firebase: FirebaseProject? = null,
    /** When it was asked last. */
    val asked: Long = 0,
) {
    val point: ByteArray? get() = relayKey(key)
    val ready: Boolean get() = firebase != null && point != null

    /** Whether a name this phone got for [other] is still the right one. A new key or password only makes new addresses. */
    fun isSameAs(other: PushRelay?): Boolean = other != null && address == other.address && firebase == other.firebase

    /** Without the password, wherever this is written. */
    override fun toString() = "PushRelay($address)"
}

sealed interface RelayAnswer {
    data class Good(val relay: PushRelay) : RelayAnswer
    data class Bad(val trouble: RelayTrouble) : RelayAnswer
}

/**
 * Asks a relay for its key and for what names the app with the id [application] in its Firebase project, and tries
 * whether the password is right.
 */
class RelayDoor(http: OkHttpClient, private val application: String, private val now: () -> Long = System::currentTimeMillis) {
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(TimeoutMs, TimeUnit.MILLISECONDS).build()

    suspend fun ask(address: String, password: String): RelayAnswer = try {
        val (status, said) = get("$address/v1/app")
        when {
            status == 200 -> read(address, said).let { if (it is RelayAnswer.Good) enter(it.relay.copy(password = password)) else it }
            status >= 500 || status == 429 -> bad(RelayTrouble.Unreachable)
            // Relays from before the app asked them for anything know this address alone.
            status == 404 && relayKey(get("$address/v1/key").second?.get("key").str().orEmpty()) != null -> bad(RelayTrouble.TooOld)
            else -> bad(RelayTrouble.NotARelay)
        }
    } catch (_: IOException) {
        bad(RelayTrouble.Unreachable)
    }

    private fun bad(trouble: RelayTrouble) = RelayAnswer.Bad(trouble)

    /**
     * Says hello as T3 Code does before its first webhook, at an address for a phone that does not exist. So the password
     * goes nowhere but sealed, and the relay tells no phone and not Google.
     */
    private suspend fun enter(relay: PushRelay): RelayAnswer {
        val secret = randomSecret()
        val hello = pushAddress(relay.address, requireNotNull(relay.point), Place("hello-${random(9)}", secret, random(9), false, now() + HelloLivesMs, relay.password))
        val body = """{"type":"verification","challenge":"${random(9)}"}"""
        val (id, time) = random(9) to "${now() / 1_000}"
        val signature = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(Base64.getDecoder().decode(secret), algorithm))
            Base64.getEncoder().encodeToString(doFinal("$id.$time.$body".toByteArray()))
        }
        val asked = Request.Builder().url(hello).post(body.toRequestBody("application/json".toMediaType()))
            .header("webhook-id", id).header("webhook-timestamp", time).header("webhook-signature", "v1,$signature")
        return when (get(asked).first) {
            // Refused for the time alone, which is looked at after the password.
            200, 401 -> RelayAnswer.Good(relay)
            // Too many tries are only counted where the password is wrong.
            410, 429 -> bad(if (relay.password.isEmpty()) RelayTrouble.NoPassword else RelayTrouble.WrongPassword)
            else -> bad(RelayTrouble.Unreachable)
        }
    }

    private fun read(address: String, said: JsonObject?): RelayAnswer {
        val key = said?.get("key").str()?.takeIf { relayKey(it) != null } ?: return bad(RelayTrouble.NotARelay)
        val mine = said?.get("apps").obj()?.get(application).obj() ?: return bad(RelayTrouble.NotReady)
        val firebase = FirebaseProject(said?.get("project").str().orEmpty(), said?.get("sender").str().orEmpty(), mine["id"].str().orEmpty(), mine["key"].str().orEmpty())
        // Firebase ends the app over values of another shape.
        val whole = Project.matches(firebase.project) && Sender.matches(firebase.sender) && App.matches(firebase.app) && Key.matches(firebase.key)
        return if (whole) RelayAnswer.Good(PushRelay(address, key = key, firebase = firebase)) else bad(RelayTrouble.NotReady)
    }

    /** The answer and its body, or no body where it is no JSON of a sensible size. */
    private suspend fun get(asked: Request.Builder): Pair<Int, JsonObject?> = http.newCall(asked.build()).await().use { response ->
        withContext(Dispatchers.IO) {
            val body = response.body.source()
            val text = if (body.request(MostBytes + 1)) null else body.readUtf8()
            response.code to try {
                text?.let(WireJson::parseToJsonElement).obj()
            } catch (_: SerializationException) {
                null
            }
        }
    }

    private suspend fun get(url: String) = get(Request.Builder().url(url))

    private companion object {
        const val TimeoutMs = 8_000L
        const val HelloLivesMs = 10 * 60_000L
        const val MostBytes = 16 * 1024L
        val Project = Regex("[a-z0-9][a-z0-9.:-]{2,62}")
        val Sender = Regex("\\d{4,20}")
        val App = Regex("1:\\d{4,20}:android:[0-9a-f]{6,64}")
        val Key = Regex("AIza[\\w-]{35}")
    }
}
