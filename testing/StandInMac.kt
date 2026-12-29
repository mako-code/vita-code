package dev.mako.vita.code.testing

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

fun json(text: String): JsonObject = WireJson.parseToJsonElement(text) as JsonObject

/** What a request is refused with, named as the real server names it. */
class Refusal(val tag: String, message: String, val code: String? = null) : Exception(message)

/**
 * Plays a computer that says and refuses what the test tells it to. It speaks the real protocol, so the
 * app's own connection, uploads and outbox run as they do on a phone.
 */
class StandInMac(capabilities: String = """{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"sideChats":true,"freshContext":true,"questionAttachments":true,"pastedSecretFiles":true}""", val id: String = Id, label: String = Label) : AutoCloseable {
    class Call(val method: String, val payload: JsonObject)
    class Stored(val name: String, val bytes: ByteArray)

    private val web = MockWebServer()
    val url: String

    @Volatile var descriptor = json("""{"environmentId":"$id","label":"$label","serverVersion":"1.0.0","orchestrationProtocolVersion":${dev.mako.vita.protocol.OrchestrationProtocolVersion},"platform":{"os":"darwin","arch":"arm64"},"capabilities":$capabilities}""")
    @Volatile var scopes = dev.mako.vita.protocol.Scope.entries.map { it.wire }

    /** Everything that was asked, commands by their own type. */
    val calls = CopyOnWriteArrayList<Call>()
    fun asked(method: String) = calls.filter { it.method == method }.map { it.payload }

    /** Messages over the socket, to the app and from it. Each one wakes the phone. */
    val told = AtomicInteger()
    val heard = AtomicInteger()

    /** How many follow [stream] now, such as `orchestration.subscribeThread/id`. */
    fun followed(stream: String) = followers.count(stream)

    /** Answers by method or command type. One that throws a [Refusal] says no. */
    val answers = ConcurrentHashMap<String, (JsonObject) -> JsonElement>()

    /** A dispatch acknowledges the events just sent, even when the phone is still processing them. */
    fun receipt() = json("""{"sequence":${sequence.get()}}""")

    /** Methods that go on after their first answer although their name does not say so, such as `terminal.attach`. */
    val streams: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Files as they came in, by their id. Taking one out is losing it. */
    val stored = ConcurrentHashMap<String, Stored>()

    /** What the next uploads are answered with. Once it is empty they succeed. */
    val uploadAnswers = CopyOnWriteArrayList<Int>()
    @Volatile var uploadDelayMs = 0L
    val uploadTries = AtomicInteger()

    private val sockets = CopyOnWriteArrayList<WebSocket>()
    val hasOpenSockets: Boolean get() = sockets.isNotEmpty()

    /** Out of reach, as with the lid closed: nobody answers, and whoever was connected is cut off. */
    @Volatile var away = false
        set(value) { field = value; if (value) { sockets.forEach { it.close(1001, null) }; sockets.clear(); followers.clear() } }

    /** What the computer writes without a thread. */
    val texts = TextRoute()

    /** Plain web requests by path. */
    val pages = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    val visits = CopyOnWriteArrayList<RecordedRequest>()

    private val sequence = AtomicLong(1)
    private val names = ConcurrentHashMap<String, String>()

    /** Two files can be asked for at once, and each gets a name of its own. */
    private val uploads = AtomicInteger()
    private val followers = Subscriptions()

    @Volatile var config = json("""{"settings":{},"providers":[${provider("codex", "codex", "Codex")}]}""")
        set(value) { field = value; push("subscribeServerConfig", configItem()) }

    /** The settled threads it leaves out of its list, as the real one writes them: before when, and how many. */
    @Volatile var older: String? = null

    /** Set before the app connects. */
    @Volatile var projects = listOf("""{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"$Then","updatedAt":"$Then"}""")
    private val threads = ConcurrentHashMap<String, JsonObject>()

    /** Threads whose conversation is refused, as the real one does with those that were deleted. */
    val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val changed = ConcurrentHashMap<String, Long>()

    /** Runs before somebody who begins to follow a thread hears of it, such as to let them wait. Nothing else is answered meanwhile. */
    @Volatile var beforeThread: () -> Unit = {}

    /** What the snapshots of a thread say beside its projection. */
    private val beside = ConcurrentHashMap<String, JsonObject>()

    /**
     * Puts a thread up, or in place of what it was. [parts] are the rest of its projection, and [more] stands beside that, such as
     * the cursor its older history is asked for with. Whoever follows it gets a snapshot, or only the [events] by their types.
     */
    fun thread(id: String, row: String = "{}", parts: String = "{}", more: String = "{}", events: List<Pair<String, JsonElement>>? = null) {
        val whole = json(row(id, row))
        threads[id] = JsonObject(mapOf<String, JsonElement>("thread" to whole) + json(parts))
        beside[id] = json(more)
        val next = sequence.incrementAndGet()
        changed[id] = next
        if (whole["archivedAt"].str() != null) push("orchestration.subscribeShell", buildJsonObject { put("kind", "thread.removed"); put("sequence", next); put("threadId", id) })
        else push("orchestration.subscribeShell", buildJsonObject { put("kind", "thread.updated"); put("location", "active"); put("sequence", next); put("thread", whole) })
        if (events == null) return push("orchestration.subscribeThread/$id", threadItem(id))
        // In one go with whoever begins to follow now, or they would miss what comes between.
        synchronized(followers) {
            for ((type, payload) in events) {
                val at = sequence.incrementAndGet()
                changed[id] = at
                push("orchestration.subscribeThread/$id", buildJsonObject { put("kind", "event"); put("sequence", at); put("event", buildJsonObject { put("type", type); put("payload", payload) }) })
            }
        }
    }

    /** A side chat takes everything from its source but its name, as by the real one, and needs no turn there. */
    private fun fork(asked: JsonObject) {
        val source = threads[asked["sourceThreadId"].str().orEmpty()]?.get("thread").obj() ?: throw Refusal("OrchestrationDispatchError", "Thread ${asked["sourceThreadId"].str()} was deleted.")
        val target = asked["targetThreadId"].str()!!
        if (threads.containsKey(target)) throw Refusal("OrchestrationDispatchError", "Thread $target already exists. Use a new thread id.")
        if (source["lineage"].obj()?.get("sideChat").bool() == true) throw Refusal("OrchestrationDispatchError", "A side chat cannot start another side chat.")
        val title = asked["title"].str() ?: "${source["title"].str()} fork"
        thread(target, JsonObject(source + mapOf("id" to JsonPrimitive(target), "title" to JsonPrimitive(title), "lineage" to buildJsonObject {
            put("parentThreadId", source["id"].str()); put("rootThreadId", source["id"].str()); put("relationshipToParent", "fork"); put("sideChat", asked["sideChat"].bool() == true)
        })).toString())
    }

    /** Takes a thread away with its side chats and tasks. One that was used stays when only an unused one may go. */
    private fun delete(asked: JsonObject) {
        val id = asked["threadId"].str().orEmpty()
        val thread = threads[id] ?: throw Refusal("OrchestrationDispatchError", "No orchestration projection exists for thread $id.")
        if (asked["onlyIfUnused"].bool() == true && listOf("runs", "messages").any { !thread[it].arr().isNullOrEmpty() }) return
        val gone = mutableListOf(id)
        while (gone.addAll(threads.filter { (key, one) -> key !in gone && one["thread"].obj()?.get("lineage").obj()?.let { it["parentThreadId"].str() in gone && (it["sideChat"].bool() == true || it["relationshipToParent"].str() == "subagent") } == true }.keys)) Unit
        gone.forEach { remove(it, deleted = true) }
    }

    /** Pins a thread, or gives it a place among the others. */
    private fun place(type: String, asked: JsonObject) {
        val id = asked["threadId"].str().orEmpty()
        val thread = threads[id] ?: throw Refusal("OrchestrationDispatchError", "No orchestration projection exists for thread $id.")
        val key = asked["orderKey"] ?: JsonNull
        val now = JsonPrimitive(java.time.Instant.now().toString())
        val change = when (type) {
            "thread.pin" -> mapOf("pinnedAt" to now, "pinOrderKey" to key)
            "thread.unpin" -> mapOf("pinnedAt" to JsonNull, "pinOrderKey" to JsonNull)
            "thread.pin.reorder" -> mapOf("pinOrderKey" to key)
            else -> mapOf("activeOrderKey" to key, "activeOrderAt" to now)
        }
        thread(id, JsonObject(thread["thread"].obj().orEmpty() + change).toString(), JsonObject(thread - "thread").toString())
    }

    fun remove(id: String, deleted: Boolean = false) {
        threads.remove(id)
        push("orchestration.subscribeShell", buildJsonObject {
            put("kind", "thread.removed")
            put("sequence", sequence.incrementAndGet())
            put("threadId", id)
            if (deleted) put("deleted", true)
        })
    }

    private fun configItem() = buildJsonObject { put("type", "snapshot"); put("config", config) }
    private fun threadItem(id: String) = buildJsonObject {
        put("kind", "snapshot"); put("snapshotSequence", sequence.incrementAndGet()); put("projection", threads[id] ?: JsonObject(emptyMap()))
        beside[id]?.forEach { (name, value) -> put(name, value) }
    }
    private val live = json("""{"kind":"synchronized"}""")

    fun push(stream: String, vararg items: JsonElement) = synchronized(followers) {
        followers.listeners(stream).forEach { (socket, id) -> socket.chunk(id, *items) }
    }

    private fun WebSocket.chunk(id: String, vararg items: JsonElement) = tell(JsonObject(mapOf("_tag" to JsonPrimitive("Chunk"), "requestId" to JsonPrimitive(id), "values" to JsonArray(items.toList()))).toString())

    private fun WebSocket.tell(text: String) = send(text).also { told.incrementAndGet() }

    private fun WebSocket.exit(id: String, build: () -> JsonElement) {
        val exit = try {
            JsonObject(mapOf("_tag" to JsonPrimitive("Success"), "value" to build()))
        } catch (no: Refusal) {
            val error = buildJsonObject {
                put("_tag", no.tag)
                put("message", no.message)
                no.code?.let { put("code", it) }
            }
            json("""{"_tag":"Failure","cause":[{"_tag":"Fail","error":$error}]}""")
        }
        tell(JsonObject(mapOf("_tag" to JsonPrimitive("Exit"), "requestId" to JsonPrimitive(id), "exit" to exit)).toString())
    }

    private val rpc = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = json(text)
            heard.incrementAndGet()
            when (frame["_tag"].str()) {
                "Ping" -> webSocket.tell("""{"_tag":"Pong"}""")
                "Interrupt" -> followers.interrupt(webSocket, frame["requestId"].str())
                "Request" -> answer(webSocket, frame["id"].str()!!, frame["tag"].str()!!, frame["payload"].obj() ?: JsonObject(emptyMap()))
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); forget(webSocket) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = forget(webSocket)

        /** Whoever listened over a line that is gone listens no more. */
        private fun forget(webSocket: WebSocket) { sockets -= webSocket; followers.close(webSocket) }
    }

    private fun answer(socket: WebSocket, id: String, method: String, payload: JsonObject) {
        fun follow(name: String, vararg first: JsonElement) { followers.follow(name, socket, id); socket.chunk(id, *first) }
        when (method) {
            "orchestration.subscribeShell" -> follow(method, buildJsonObject {
                put("kind", "snapshot")
                put("snapshot", JsonObject(mapOf(
                    "snapshotSequence" to JsonPrimitive(sequence.incrementAndGet()),
                    "projects" to JsonArray(projects.map(::json)),
                    "threads" to JsonArray(threads.values.mapNotNull { it["thread"].obj() }.filter { it["archivedAt"].str() == null }),
                ) + older?.let { mapOf("olderSettled" to json(it)) }.orEmpty()))
            }, live)
            "subscribeServerConfig" -> follow(method, configItem())
            "orchestration.subscribeThread" -> payload["threadId"].str()!!.let { thread ->
                beforeThread()
                if (thread in gone) return socket.exit(id) { throw Refusal("OrchestrationV2GetThreadProjectionError", "Thread $thread was not found.") }
                // Whoever has seen everything is only told so, as by the real one.
                val seen = payload["afterSequence"].long() ?: -1
                // In one go with what is pushed, or a change just now would be told to nobody.
                synchronized(followers) { if (seen >= (changed[thread] ?: 0)) follow("$method/$thread", live) else follow("$method/$thread", threadItem(thread), live) }
            }
            "orchestration.dispatchCommand" -> {
                val type = payload["type"].str()!!
                calls += Call(type, payload)
                Thread {
                    socket.exit(id) {
                        answers[type]?.invoke(payload) ?: run {
                            when (type) {
                                "thread.fork" -> fork(payload)
                                "thread.delete" -> delete(payload)
                                "thread.pin", "thread.unpin", "thread.pin.reorder", "thread.active.reorder" -> place(type, payload)
                            }
                            receipt()
                        }
                    }
                }.start()
            }
            else -> {
                calls += Call(method, payload)
                if ((method.startsWith("orchestration.subscribe") || method.startsWith("subscribe") || method in streams) && answers[method] != null) return follow(method, answers.getValue(method)(payload))
                Thread { socket.exit(id) { (answers[method] ?: ::usual.let { usual -> { asked -> usual(method, asked) } })(payload) } }.start()
            }
        }
    }

    private fun usual(method: String, payload: JsonObject): JsonElement = when (method) {
        "attachments.createUploadUrl" -> "file-${uploads.incrementAndGet()}".let { id ->
            names[id] = payload["name"].str().orEmpty()
            json("""{"attachmentId":"$id","relativeUrl":"/api/attachments/upload/$id"}""")
        }
        "attachments.delete" -> { stored.remove(payload["attachmentId"].str()) ?: throw Refusal("AssetAttachmentNotFoundError", "Attachment not found"); JsonObject(emptyMap()) }
        "assets.createUrl" -> payload["resource"].obj()!!["attachmentId"].str().let { id ->
            if (!stored.containsKey(id.orEmpty())) throw Refusal("AssetAttachmentNotFoundError", "Attachment not found")
            json("""{"relativeUrl":"/api/assets/$id","expiresAt":${System.currentTimeMillis() + 600_000}}""")
        }
        else -> throw Refusal("UnknownMethod", "This computer does not know $method")
    }

    init {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // A computer reads an address decoded, once.
                val path = "/" + request.url.pathSegments.joinToString("/")
                fun say(body: JsonElement) = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(body.toString()).build()
                if (away) return MockResponse.Builder().code(503).build()
                pages[path]?.let { visits += request; return it(request) }
                return when {
                    path == "/api/voice/post-process" -> texts.answer(request)
                    path.startsWith("/api/orchestration/threads/") && path.endsWith("/bounded") && threads.containsKey(path.split('/')[4]) -> say(threadItem(path.split('/')[4]))
                    path == "/ws" -> MockResponse.Builder().webSocketUpgrade(rpc).build()
                    path == "/.well-known/t3/environment" -> say(descriptor)
                    path == "/api/auth/session" -> say(json("""{"authenticated":true,"permissions":${JsonArray(scopes.map(::JsonPrimitive))}}"""))
                    path.startsWith("/api/attachments/upload/") -> {
                        uploadTries.incrementAndGet()
                        val code = uploadAnswers.removeFirstOrNull() ?: 200
                        val id = path.substringAfterLast('/')
                        if (code == 200) stored[id] = Stored(names[id].orEmpty(), request.body?.toByteArray() ?: ByteArray(0))
                        MockResponse.Builder().code(code).headersDelay(uploadDelayMs, TimeUnit.MILLISECONDS).body("{}").build()
                    }
                    path.startsWith("/api/assets/") -> stored[path.substringAfterLast('/')]?.let { MockResponse.Builder().code(200).body(okio.Buffer().write(it.bytes)).build() } ?: MockResponse.Builder().code(404).build()
                    else -> MockResponse.Builder().code(404).body("{}").build()
                }
            }
        }
        web.start()
        url = "http://127.0.0.1:${web.port}"
    }

    override fun close() = web.close()

    companion object {
        const val Id = "stand-in"
        const val Label = "Studio Mac"
        const val Then = "2026-12-01T09:00:00.000Z"

        /** A thread's row as the real one sends it, with [more] in it. */
        fun row(id: String, more: String = "{}") = JsonObject(
            json("""{"id":"$id","projectId":"p","title":"Thread $id","modelSelection":{"instanceId":"codex","model":"m"},"providerInstanceId":"codex","runtimeMode":"full-access","interactionMode":"default","createdAt":"$Then","updatedAt":"$Then"}""") + json(more),
        ).toString()

        fun provider(id: String, driver: String, name: String, more: String = "") =
            """{"instanceId":"$id","driver":"$driver","displayName":"$name","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"m","name":"Model One","isDefault":true}]${if (more.isEmpty()) "" else ",$more"}}"""

        /** A turn that ended well, which most of what a composer offers needs. */
        const val Finished = """"runs":[{"id":"r1","ordinal":1,"status":"completed","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then","completedAt":"$Then"}],"messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"}]"""
        const val Running = """"runs":[{"id":"r1","ordinal":1,"status":"running","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then"}],"messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"}]"""
    }
}
