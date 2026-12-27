package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a computer's owner lets others do with its sign-in. */
enum class RouteTrust { Off, Read, Act }

/** A computer as the router sees it. */
interface RoutePeer {
    val id: String
    val online: Boolean
    val trust: RouteTrust

    /** On this very device, and so nearer than any other. */
    val local: Boolean

    /** Changes with every new connection, after which a computer may have learned something. */
    val session: Any?
    fun serves(method: String): Boolean
    suspend fun call(method: String, payload: JsonElement): JsonElement
}

private val Reads = setOf("summary", "stack", "detail", "preview", "checks", "activity", "artifacts", "threadComments", "diffFileContents", "filesViewed", "changeBreakdown", "reviewerCandidates", "labelCandidates").mapTo(HashSet()) { "pullRequests.$it" }

// Guides are missing here on purpose. Each computer keeps its own.
private val Writes = setOf("setFilesViewed", "runAction", "update", "comment", "updateComment", "submitReview", "replyToThread", "setReaction", "setThreadResolution", "requestReviewers", "setLabels").mapTo(HashSet()) { "pullRequests.$it" }

private const val Invalidate = "pullRequests.invalidate"
private const val ProbeMs = 2_000L
private const val ReadMs = 30_000L
private const val Remembered = 256

class PeerSilentException : IOException(ReviewWords.current.peerSilent())

/**
 * Sends what concerns a pull request through another computer that is signed in to the same account
 * at the same host. Sign-ins stay where they are. Only the account's name is compared.
 */
class PullRouter(private val scope: CoroutineScope, private val peers: () -> List<RoutePeer>) {
    private class Used(val origin: String, val reference: JsonObject) { val targets: MutableSet<String> = ConcurrentHashMap.newKeySet() }

    private val used = object : LinkedHashMap<String, Used>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Used>) = size > Remembered
    }
    private val unsupported = object : LinkedHashMap<Pair<Any?, String>, Unit>() {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<Any?, String>, Unit>) = size > Remembered
    }
    private val probes = ConcurrentHashMap<String, Deferred<JsonObject?>>()

    suspend fun call(origin: RoutePeer, method: String, payload: JsonElement): JsonElement {
        val input = payload.obj()
        return when {
            method == Invalidate -> invalidate(origin, input ?: JsonObject(emptyMap()))
            input == null || input["repository"].str() == null || input["number"] == null -> origin.call(method, payload)
            method in Reads -> read(origin, method, input)
            method in Writes -> write(origin, method, input)
            else -> origin.call(method, payload)
        }
    }

    private fun others(origin: RoutePeer, method: String, act: Boolean) = peers().filter { it.id != origin.id && it.online && it.serves(method) && allowed(origin.id, it.id, act) }

    /** Looked up anew each time, since a choice can be taken back while a request is on its way. */
    private fun allowed(origin: String, other: String, act: Boolean): Boolean {
        val now = peers()
        val both = listOf(now.find { it.id == origin }?.trust ?: return false, now.find { it.id == other }?.trust ?: return false)
        return if (act) both.all { it == RouteTrust.Act } else both.none { it == RouteTrust.Off }
    }

    private suspend fun read(origin: RoutePeer, method: String, input: JsonObject): JsonElement {
        if (others(origin, method, act = false).isEmpty() || known(origin, input)) return origin.call(method, input)
        // An old answer from the first computer must not win over a new one from the next.
        val strict = JsonObject(input + ("allowStale" to JsonPrimitive(false)))
        var asked = false
        var silent = false
        var answer: Result<JsonElement>? = null
        suspend fun own(): JsonElement {
            answer?.let { return it.getOrThrow() }
            asked = true
            return caught { patient { origin.call(method, strict) } }.also { answer = it; silent = it.exceptionOrNull() is PeerSilentException }.getOrThrow()
        }
        suspend fun plain() = if (!asked || silent) origin.call(method, input) else own()
        return try {
            if (origin.local) caught { own() }.getOrElse { routedRead(origin, method, strict, ::own, ::plain) } else routedRead(origin, method, strict, ::own, ::plain)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val mayBeOld = input["allowStale"].let { it == null || (it as? JsonPrimitive)?.content != "false" }
            if (mayBeOld && (method == "pullRequests.summary" || method == "pullRequests.detail")) origin.call(method, input) else throw error
        }
    }

    private suspend fun routedRead(origin: RoutePeer, method: String, input: JsonObject, own: suspend () -> JsonElement, plain: suspend () -> JsonElement): JsonElement {
        val identity = identity(origin, input, share = true) ?: return plain()
        val routed = input.asked(identity)
        val (near, far) = others(origin, method, act = false).partition { it.local }
        for (peer in near + far) {
            if (!sameAccount(peer, identity, input, share = true) || !allowed(origin.id, peer.id, act = false)) continue
            val answer = caught { patient { peer.call(method, routed) } }.getOrNull() ?: continue
            remember(origin, peer, input, identity)
            reportState(origin, input, answer)
            return answer.asFrom(input, identity, method)
        }
        return own().also { remember(origin, origin, input, identity) }
    }

    private suspend fun write(origin: RoutePeer, method: String, input: JsonObject): JsonElement {
        val filesOnly = method == "pullRequests.setFilesViewed"
        try {
            val answer = routedWrite(origin, method, input)
            if (!filesOnly) tellReaders(origin, input, filesOnly = false)
            return answer
        } finally {
            // Even a failed one may have marked some of its files.
            if (filesOnly) withContext(NonCancellable) { tellReaders(origin, input, filesOnly = true) }
        }
    }

    private suspend fun routedWrite(origin: RoutePeer, method: String, input: JsonObject): JsonElement {
        val others = others(origin, method, act = true)
        if (others.isEmpty() || known(origin, input)) return origin.call(method, input)
        val identity = identity(origin, input, share = false) ?: return origin.call(method, input)
        val routed = input.asked(identity)
        val (near, far) = others.partition { it.local }
        val order = if (origin.local) listOf(origin) + near + far else near + origin + far
        var refused: Throwable? = null
        for (peer in order) {
            val own = peer.id == origin.id
            // A change that may have arrived is never sent twice, so whether a computer can be reached is asked first.
            if (!peer.online) continue
            if (!own && (!sameAccount(peer, identity, input, share = false) || !allowed(origin.id, peer.id, act = true))) continue
            val answer = caught { peer.call(method, routed) }.getOrElse { error ->
                if (!beforeAnything(error)) throw error
                refused = error
                null
            } ?: continue
            remember(origin, peer, input, identity)
            if (own) return answer
            reportState(origin, input, answer)
            return answer.asFrom(input, identity, method)
        }
        throw refused ?: return origin.call(method, routed)
    }

    private suspend fun invalidate(origin: RoutePeer, input: JsonObject): JsonElement {
        val answer = origin.call(Invalidate, input)
        val wanted = input["reference"].obj()
        val targets = LinkedHashMap<String, JsonObject>()
        for (entry in entries(origin)) {
            if (wanted != null && !entry.reference.names(wanted)) continue
            entry.targets.forEach { targets[it] = entry.reference }
            if (wanted != null) targets[origin.id] = entry.reference
        }
        coroutineScope { targets.map { (id, reference) -> async { forget(origin, id, listOf(if (wanted == null) input else JsonObject(input + ("reference" to reference)))) } }.awaitAll() }
        return answer
    }

    /** Computers that answered before hold what they said for a while. After a change that is out of date. */
    private suspend fun tellReaders(origin: RoutePeer, input: JsonObject, filesOnly: Boolean) {
        val known = entries(origin)
        if (known.isEmpty()) return
        val targets = LinkedHashMap<String, LinkedHashSet<JsonObject>>()
        targets.getOrPut(origin.id) { LinkedHashSet() } += input.reference()
        for (entry in known) if (entry.reference.names(input.reference())) for (id in entry.targets + origin.id) targets.getOrPut(id) { LinkedHashSet() } += entry.reference
        coroutineScope {
            targets.map { (id, references) ->
                async {
                    forget(origin, id, references.map { reference -> buildJsonObject { put("reference", reference); if (filesOnly) put("filesViewedOnly", true) } } + if (filesOnly) emptyList() else listOf(JsonObject(emptyMap())))
                }
            }.awaitAll()
        }
    }

    private suspend fun forget(origin: RoutePeer, id: String, inputs: List<JsonObject>) {
        val peer = peers().find { it.id == id && it.online } ?: return
        if (id != origin.id && !allowed(origin.id, id, act = false)) return
        for (input in inputs) withTimeoutOrNull(1_000) { caught { peer.call(Invalidate, input) } }
    }

    private fun entries(origin: RoutePeer) = synchronized(used) { used.values.filter { it.origin == origin.id } }

    private fun remember(origin: RoutePeer, peer: RoutePeer, input: JsonObject, identity: JsonObject) = synchronized(used) {
        val reference = JsonObject(input.reference() + ("host" to identity.getValue("host")))
        used.getOrPut("${origin.id}\n${key(input)}\n${input["number"]}") { Used(origin.id, reference) }.targets += peer.id
    }

    private fun known(origin: RoutePeer, input: JsonObject) = synchronized(unsupported) { (origin.session to key(input)) in unsupported }

    /** Who the first computer is at the host, or null when it can't tell and so nobody may stand in. */
    private suspend fun identity(origin: RoutePeer, input: JsonObject, share: Boolean): JsonObject? = probe("${origin.id}\n${System.identityHashCode(origin.session)}\n${key(input)}", share) {
        try {
            origin.call("pullRequests.routing", input.reference()).obj()
        } catch (error: RpcException) {
            if (error.error.obj()?.get("reason").str() == "provider-unsupported") synchronized(unsupported) { unsupported[origin.session to key(input)] = Unit }
            null
        }
    }?.takeIf { it["host"].str() != null && it["accountId"].str() != null }

    /** An older computer would ignore whose account was meant, so it has to answer this question first. */
    private suspend fun sameAccount(peer: RoutePeer, identity: JsonObject, input: JsonObject, share: Boolean): Boolean {
        val host = identity["host"].str()!!
        val answer = probe("${peer.id}\n${System.identityHashCode(peer.session)}\n${host.lowercase()}\n${input["repository"].str()?.lowercase()}", share) {
            peer.call("pullRequests.routingIdentity", buildJsonObject { put("host", host); put("repository", input["repository"].str()) }).obj()
        } ?: return false
        return answer["provider"] == identity["provider"] && answer["host"].str().equals(host, true) && answer["accountId"] == identity["accountId"]
    }

    private suspend fun probe(key: String, share: Boolean, ask: suspend () -> JsonObject?): JsonObject? {
        suspend fun run() = withTimeoutOrNull(ProbeMs) { caught { ask() }.getOrNull() }
        if (!share) return run()
        // One screen reads many things at once, and they all start with the same question.
        val pending = probes.computeIfAbsent(key) { scope.async { run() } }
        pending.invokeOnCompletion { probes.remove(key, pending) }
        return pending.await()
    }

    /** The first computer keeps the threads, so it is told what another one saw. */
    private fun reportState(origin: RoutePeer, input: JsonObject, answer: JsonElement) {
        val state = answer.obj()?.get("state")?.takeIf { it.str() in setOf("open", "closed", "merged") } ?: return
        val draft = answer.obj()?.get("isDraft")
        scope.launch {
            withTimeoutOrNull(5_000) { caught { origin.call("pullRequests.reportState", buildJsonObject { put("reference", input.reference()); put("state", state); if (draft != null) put("isDraft", draft) }) } }
        }
    }

    private suspend fun <T : Any> patient(block: suspend () -> T): T = withTimeoutOrNull(ReadMs) { block() } ?: throw PeerSilentException()
}

private inline fun <T> caught(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

private fun key(input: JsonObject) = listOf(input["projectId"].str(), input["host"].str()?.lowercase(), input["repository"].str()?.lowercase()).joinToString("\n")

private fun JsonObject.reference() = JsonObject(filterKeys { it in setOf("projectId", "host", "repository", "number") })

private fun JsonObject.names(other: JsonObject) = this["projectId"] == other["projectId"] && this["repository"].str().equals(other["repository"].str(), true) && this["number"] == other["number"] &&
    (other["host"].str() == null || this["host"].str().equals(other["host"].str(), true))

private fun JsonObject.asked(identity: JsonObject) = JsonObject(this + mapOf("host" to identity.getValue("host"), "expectedAccountId" to identity.getValue("accountId")))

/** Another computer files the pull request under its own project. Here it stays where it was opened. */
private fun JsonElement.asFrom(input: JsonObject, identity: JsonObject, method: String): JsonElement {
    val fields = obj()?.takeIf { "projectId" in it } ?: return this
    val place = if (method == "pullRequests.detail") listOf("projectTitle", "workspaceRoot").mapNotNull { name -> identity[name]?.let { name to it } }.toMap() else emptyMap()
    return JsonObject(fields + ("projectId" to input.getValue("projectId")) + place)
}

private fun beforeAnything(error: Throwable): Boolean = error is RpcException && error.error.obj()?.let { it["_tag"].str() == "PullRequestOperationError" && it["operation"].str() == "routeIdentity" } == true
