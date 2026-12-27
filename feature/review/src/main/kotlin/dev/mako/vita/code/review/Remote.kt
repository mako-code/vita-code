package dev.mako.vita.code.review

import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.error
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.keptBytes
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** Answers kept on this phone, so lists, pull requests and changes can be read without a connection. */
class AnswerCache(private val directory: File) {
    init {
        directory.mkdirs()
    }

    private fun file(key: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(directory, name)
    }

    suspend fun read(key: String): JsonElement? = saved(key)?.value

    suspend fun saved(key: String): SavedAnswer? = withContext(Dispatchers.IO) {
        val file = file(key)
        // The time of the file says when it was last needed, so when it was answered is kept in it.
        runCatching { WireJson.parseToJsonElement(String(AtomicFile(file).keptBytes())) }.getOrNull()?.also { file.setLastModified(System.currentTimeMillis()) }?.let(::opened)
    }

    private fun opened(kept: JsonElement): SavedAnswer {
        val both = (kept as? JsonObject)?.takeIf { it.size == 2 }
        val at = both?.get(SavedAt).long()
        val value = both?.get(Value)
        return if (at == null || value == null) SavedAnswer(kept, null) else SavedAnswer(value, at)
    }

    suspend fun write(key: String, answer: JsonElement, at: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val value = JsonObject(mapOf(SavedAt to JsonPrimitive(at), Value to answer))
        val target = AtomicFile(file(key))
        runCatching {
            val stream = target.startWrite()
            runCatching { stream.write(value.toString().toByteArray()) }.onSuccess { target.finishWrite(stream) }.onFailure { target.failWrite(stream) }
        }
        trim()
    }

    private fun trim() {
        val files = directory.listFiles().orEmpty()
        var size = files.sumOf { it.length() }
        if (size <= Limit) return
        for (file in files.sortedBy { it.lastModified() }) {
            size -= file.length()
            file.delete()
            if (size <= Limit * 3 / 4) return
        }
    }

    private companion object {
        const val Limit = 48L * 1024 * 1024
        const val SavedAt = "vitaSavedAt"
        const val Value = "vitaAnswer"
    }
}

/** An answer from this phone, and when a computer gave it. An app before this one did not write that down. */
class SavedAnswer(val value: JsonElement, val at: Long?)

/** A failure whose message is already a sentence for the reader. */
class ToldException(message: String) : IOException(message)

/** What went wrong, for a person. */
fun Throwable.said(): String = when (this) {
    is ToldException -> message.orEmpty()
    is SocketClosedException -> say(R.string.review_connection_lost)
    is RpcException -> message?.replace(Regex("""^(?:Pull request|Issue) operation \S+ failed: """), "")?.ifBlank { null } ?: say(R.string.review_request_refused)
    is HttpStatusException -> if (status == 401 || status == 403) say(R.string.review_not_allowed) else message ?: say(R.string.review_request_failed)
    is SerializationException, is IllegalArgumentException -> say(R.string.review_answer_unreadable)
    is IOException -> say(R.string.review_no_answer)
    else -> message ?: say(R.string.review_unknown_problem)
}

suspend fun <T> EnvironmentConnection.ask(method: String, payload: JsonElement, into: DeserializationStrategy<T>): T {
    val answer = request(method, payload)
    return withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(into, answer) }
}

/** One answer of a server on screen: the saved copy first, then the live one. */
@Stable
class Answer<T> {
    var value by mutableStateOf<T?>(null)
        internal set
    /** Worded when it is shown, so that it is in the language of that moment. */
    val error: String? get() = failure?.said()
    var failure by mutableStateOf<Throwable?>(null)
        internal set
    var loading by mutableStateOf(false)
        internal set

    /** The server itself has answered since the screen opened. */
    var fresh by mutableStateOf(false)
        internal set
    internal var round by mutableIntStateOf(0)

    /** The last round that is over, whatever came of it. One that gave way to the next is not. */
    internal var over by mutableIntStateOf(0)

    fun refresh() {
        round++
    }

    /** Shows a change before the server repeats it. */
    fun edit(change: (T) -> T) {
        value = value?.let(change)
    }
}

/**
 * Reads [method] whenever the machine is reachable and again on [Answer.refresh]. The last answer is
 * kept on the phone unless [keep] is false.
 */
@Composable
fun <T> rememberAnswer(
    connection: EnvironmentConnection?,
    method: String,
    payload: JsonObject,
    into: DeserializationStrategy<T>,
    enabled: Boolean = true,
    keep: Boolean = true,
    load: (suspend (EnvironmentConnection) -> JsonElement)? = null,
): Answer<T> {
    val cache = review().cache
    val key = remember(connection?.id, method, payload) { "${connection?.id}\n$method\n$payload" }
    val answer = remember(key) { Answer<T>() }
    val online = connection.online()
    if (keep) {
        LaunchedEffect(key) {
            if (answer.value != null) return@LaunchedEffect
            val saved = cache.read(key) ?: return@LaunchedEffect
            val value = withContext(Dispatchers.Default) { runCatching { WireJson.decodeFromJsonElement(into, saved) }.getOrNull() }
            if (!answer.fresh && value != null) answer.value = value
        }
    }
    LaunchedEffect(key, online, enabled, answer.round) {
        val round = answer.round
        if (connection == null || !enabled || !online) return@LaunchedEffect
        answer.loading = true
        try {
            val raw = load?.invoke(connection) ?: connection.request(method, payload)
            val value = withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(into, raw) }
            answer.value = value
            answer.fresh = true
            answer.failure = null
            if (keep) cache.write(key, raw)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            answer.failure = error
        } finally {
            answer.loading = false
            if (isActive) answer.over = round
        }
    }
    return answer
}

@Composable
fun EnvironmentConnection?.online(): Boolean {
    if (this == null) return false
    val link by link.collectAsStateWithLifecycle()
    return link == Link.Online
}

/** Whether this session may do something. While that is unknown the answer is yes, and the server decides. */
@Composable
fun EnvironmentConnection?.may(scope: Scope): Boolean {
    if (this == null) return false
    val scopes by scopes.collectAsStateWithLifecycle()
    return scopes?.contains(scope.wire) ?: true
}

@Composable
fun EnvironmentConnection?.has(capability: String): Boolean {
    if (this == null) return false
    val descriptor by descriptor.collectAsStateWithLifecycle()
    return descriptor?.has(capability) == true
}

@Composable
fun connection(environmentId: String): EnvironmentConnection? {
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    return connections?.find { it.id == environmentId }
}

/** For what can fail without a word about it. */
internal suspend fun <T> attemptOr(otherwise: T, block: suspend () -> T): T = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    otherwise
}

/** Runs a write and answers with what went wrong, or null. */
suspend fun attempt(block: suspend () -> Unit): String? = try {
    block()
    null
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    error.said()
}

val Throwable?.reason: String? get() = (this as? RpcException)?.error?.obj()?.get("reason").str()
