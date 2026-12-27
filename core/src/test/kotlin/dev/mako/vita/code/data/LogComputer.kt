package dev.mako.vita.code.data

import dev.mako.vita.code.testing.Subscriptions
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

private const val ListStream = "orchestration.subscribeShell"
private const val ThreadStream = "orchestration.subscribeThread"

/** [EventLogs] behind real sockets, so the app's own connection and open threads talk to it. */
internal class LogComputer(names: Boolean = true) : AutoCloseable {
    val logs = EventLogs().apply { start(names) }
    private val web = MockWebServer()
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val followers = Subscriptions()

    /** What the list and threads were asked with, and how many snapshots went out, over either way. */
    val asked = CopyOnWriteArrayList<JsonObject>()
    val lists = AtomicInteger()
    val pages = AtomicInteger()
    @Volatile var away = false

    /** Without it every thread has to come over the socket. */
    @Volatile var web200 = true
    @Volatile var permissions = listOf(Scope.OrchestrationRead.wire)

    /** What a thread is answered with over HTTP, and how its older pages are. */
    @Volatile var window: (JsonObject) -> JsonObject = { it }
    @Volatile var history: ((HttpUrl) -> JsonObject)? = null

    fun followed(thread: String) = followers.count("$ThreadStream/$thread") > 0

    @Synchronized
    fun write(thread: String, text: String?) {
        val event = logs.write(thread, text)
        push(ListStream, logs.listItem(event))
        if (text != null) push("$ThreadStream/$thread", logs.threadItem(event))
    }

    @Synchronized
    fun delete(thread: String) {
        val gone = logs.listItem(logs.write(thread, null))
        push(ListStream, JsonObject(gone + ("deleted" to JsonPrimitive(true))))
    }

    /** So many times it can't read a thread although it has it. */
    @Volatile var trouble = 0
    @Volatile var threadFailure: String? = null

    /** Ends the stream of whoever follows [thread], with an error. */
    @Synchronized
    fun giveUp(thread: String, words: String) = followers.listeners("$ThreadStream/$thread").forEach { (socket, id) ->
        followers.interrupt(socket, id)
        socket.refuse(id, words)
    }

    /** Ends the stream of whoever follows [thread] as if all had been said. The socket stays. */
    @Synchronized
    fun finish(thread: String) = followers.listeners("$ThreadStream/$thread").forEach { (socket, id) ->
        followers.interrupt(socket, id)
        socket.send("""{"_tag":"Exit","requestId":"$id","exit":{"_tag":"Success"}}""")
    }

    /** Goes on with a text that nobody has the beginning of. */
    @Synchronized
    fun skipText(thread: String) = push("$ThreadStream/$thread", json("""{"kind":"text-delta","target":"message","id":"unknown","offset":9,"chunk":"rest"}"""))

    /** The server ends. What is done to its disk happens before it starts again. */
    @Synchronized
    fun again(names: Boolean = true, version: String = if (names) "2" else "1", meanwhile: EventLogs.() -> Unit = {}) {
        stop()
        logs.meanwhile()
        logs.start(names, version)
        away = false
    }

    @Synchronized
    fun stop() {
        away = true
        followers.clear()
        sockets.forEach { it.close(1001, null) }
        sockets.clear()
    }

    /** The way that was opened first breaks. Whoever came over another one stays. */
    @Synchronized
    fun cutFirst() {
        val first = sockets.removeAt(0)
        followers.close(first)
        first.close(1001, null)
    }

    val ways: Int get() = sockets.size

    private fun push(stream: String, item: JsonElement) = followers.listeners(stream).forEach { (socket, id) -> socket.chunk(id, listOf(item)) }
    private fun WebSocket.chunk(id: String, items: List<JsonElement>) = send(JsonObject(mapOf("_tag" to JsonPrimitive("Chunk"), "requestId" to JsonPrimitive(id), "values" to JsonArray(items))).toString())
    private fun WebSocket.refuse(id: String, words: String, tag: String = "Refused") = send("""{"_tag":"Exit","requestId":"$id","exit":{"_tag":"Failure","cause":[{"_tag":"Fail","error":{"_tag":"$tag","message":"$words"}}]}}""")

    @Synchronized
    private fun answer(socket: WebSocket, id: String, method: String, payload: JsonObject) {
        when (method) {
            ListStream -> {
                asked += payload
                followers.follow(method, socket, id)
                socket.chunk(id, logs.list(payload).also { if (it.first()["snapshot"] != null) lists.incrementAndGet() })
            }
            ThreadStream -> {
                asked += payload
                val thread = payload["threadId"].str()!!
                threadFailure?.let { return run { socket.refuse(id, "A private diagnostic.", it) } }
                val items = logs.thread(thread, payload)?.takeIf { trouble == 0 || trouble-- == 0 } ?: return run { socket.refuse(id, "Failed to load orchestration V2 thread $thread") }
                followers.follow("$method/$thread", socket, id)
                socket.chunk(id, items.also { if (it.first()["projection"] != null) pages.incrementAndGet() })
            }
            "subscribeServerConfig" -> socket.chunk(id, listOf(json("""{"type":"snapshot","config":{"settings":{},"providers":[]}}""")))
            else -> socket.refuse(id, "This computer does not know $method")
        }
    }

    private val rpc = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = json(text)
            when (frame["_tag"].str()) {
                "Ping" -> webSocket.send("""{"_tag":"Pong"}""")
                "Interrupt" -> followers.interrupt(webSocket, frame["requestId"].str())
                "Request" -> if (!away) answer(webSocket, frame["id"].str()!!, frame["tag"].str()!!, frame["payload"].obj() ?: JsonObject(emptyMap()))
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { followers.close(webSocket); sockets -= webSocket; webSocket.close(1000, null) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { followers.close(webSocket); sockets -= webSocket }
    }

    init {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                fun say(body: JsonElement) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(body.toString()).build()
                if (away) return MockResponse(code = 503)
                val path = request.url.encodedPath
                Regex("/api/orchestration/threads/([^/]+)/bounded").matchEntire(path)?.let { match ->
                    if (!web200) return MockResponse(code = 500, body = "{}")
                    val page = synchronized(this@LogComputer) { logs.page(match.groupValues[1]) } ?: return MockResponse(code = 404, body = """{"_tag":"EnvironmentResourceNotFoundError"}""")
                    pages.incrementAndGet()
                    return say(window(page))
                }
                if (path.endsWith("/history")) history?.let { return say(it(request.url)) }
                return when (path) {
                    "/ws" -> MockResponse.Builder().webSocketUpgrade(rpc).build()
                    "/.well-known/t3/environment" -> say(json("""{"environmentId":"${StandInMac.Id}","label":"Mac","serverVersion":"${logs.version}","orchestrationProtocolVersion":$OrchestrationProtocolVersion,"capabilities":{}}"""))
                    "/api/auth/session" -> say(json("""{"authenticated":true,"permissions":${JsonArray(permissions.map(::JsonPrimitive))}}"""))
                    else -> MockResponse(code = 404, body = "{}")
                }
            }
        }
        web.start()
    }

    val url = "http://127.0.0.1:${web.port}"

    override fun close() {
        stop()
        web.close()
    }
}

/** The app as it runs from one start to the next. What it saves in [folder] is there for the one after it. */
internal class LogPhone(computer: LogComputer, folder: File) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lists = ShellCache(File(folder, "shells"), scope)
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val key = SoftwareDpopKey.generate()
    private val client = ClientIdentity("Vita log test", "0.0.1", false)
    val connection = EnvironmentConnection(
        SavedEnvironment(StandInMac.Id, "Mac", listOf(SavedRoute.paired(computer.url.toHttpUrl(), Credential.Bearer("token")))), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client,
        Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope), { true }, lists, scope, { },
    )

    suspend fun until(what: String, ready: () -> Boolean) {
        val end = System.nanoTime() + 12_000_000_000
        while (!ready()) {
            check(System.nanoTime() < end) { "$what did not happen. The list has ${titles()}" }
            connection.wake()
            delay(15)
        }
    }

    suspend fun online() = withTimeout(12_000) { connection.link.first { it == Link.Online } }
    fun titles() = connection.shell.value.threads.mapValues { it.value.title }

    /** Whether the next start would find the list just as it is shown now: the same place in the same log, with the same threads. */
    suspend fun saved(): Boolean {
        val shown = connection.shell.value
        val kept = lists.load(StandInMac.Id) ?: return false
        return kept["snapshotSequence"].long() == shown.sequence && kept["eventLogId"].str() == shown.eventLogId &&
            kept["threads"].arr().orEmpty().mapNotNull { it.obj() }.associate { it["id"].str() to it["title"].str() } == titles()
    }

    /** Gives the list [ms] to get to the disk, and goes on whether it did or not. */
    suspend fun settle(ms: Long = 1_500) { withTimeoutOrNull(ms) { while (!saved()) delay(5) } }

    /** Android puts the app away, which saves the list, and ends it. */
    suspend fun leave() {
        connection.alertness = Alertness.Listening
        settle()
        close()
    }

    override fun close() {
        connection.stop()
        scope.cancel()
        // The next class may run in this process.
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}
