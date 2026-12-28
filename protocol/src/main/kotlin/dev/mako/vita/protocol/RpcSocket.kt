package dev.mako.vita.protocol

import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** A call the server answered with a declared error, a defect or an interrupt. */
class RpcException(val method: String, val errorTag: String?, message: String, val error: JsonElement?) : Exception(message)

/** The socket is gone. Calls in flight fail with this; nothing is ever sent again on their behalf. */
class SocketClosedException(message: String, val httpStatus: Int? = null, cause: Throwable? = null) :
    java.io.IOException(message, cause)

private const val PartPrefix = '\u001e'
private const val AckWindow = 4
private const val PingFrame = """{"_tag":"Ping"}"""
private val byteWindowedStreams = setOf("terminal.attach", "terminal.observe")

/**
 * One RPC connection to an environment: JSON messages over a WebSocket, many calls at once.
 *
 * Streams are pulled: the server may send [AckWindow] chunks before it waits for an acknowledgement,
 * which goes out only after the collector has handled them, so a slow screen slows the server down.
 */
class RpcSocket private constructor(
    private val scope: CoroutineScope,
    private val ackWindow: Int,
    private val clock: () -> Long,
) : Closeable {
    private sealed interface Event {
        class Chunk(val values: JsonArray) : Event
        class End(val value: JsonElement, val error: Throwable? = null) : Event
    }

    private class Call(val method: String, val events: Channel<Event>)

    private lateinit var socket: WebSocket
    private val calls = ConcurrentHashMap<String, Call>()
    @Volatile private var retiring = false
    private val nextId = AtomicLong()
    private val opened = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<SocketClosedException>()
    private var parts = StringBuilder()
    private var pinger: Job? = null

    @Volatile private var lastInbound = 0L

    /** Goes up with every frame. An answer can come within the same millisecond, so times can't be compared for it. */
    private val inbound = AtomicLong()

    /** Nobody is looking, so signs of life are asked for rarely and the radio may rest between them. */
    @Volatile var quiet = false

    /** Completes with the reason once the connection has ended. */
    val closed: Deferred<SocketClosedException> get() = ended

    suspend fun awaitOpen() = opened.await()

    suspend fun call(method: String, payload: JsonElement = JsonObject(emptyMap())): JsonElement {
        var result: JsonElement = JsonNull
        exchange(method, payload) { result = it }
        return result
    }

    fun stream(method: String, payload: JsonElement = JsonObject(emptyMap())): Flow<JsonElement> = flow {
        exchange(method, payload, onChunk = { chunk -> chunk.forEach { emit(it) } }, onValue = {})
    }

    private suspend inline fun exchange(
        method: String,
        payload: JsonElement,
        onChunk: (JsonArray) -> Unit = {},
        onValue: (JsonElement) -> Unit,
    ) {
        val id = nextId.incrementAndGet().toString()
        val call = Call(method, Channel(Channel.UNLIMITED))
        calls[id] = call
        var finished = false
        var unacked = 0
        val window = if (method in byteWindowedStreams) 1 else ackWindow
        try {
            if (ended.isCompleted) throw ended.await()
            send(buildJsonObject {
                put("_tag", "Request")
                put("id", id)
                put("tag", method)
                put("payload", payload)
                put("headers", JsonArray(emptyList()))
            })
            while (true) {
                when (val event = call.events.receive()) {
                    is Event.Chunk -> {
                        onChunk(event.values)
                        if (++unacked >= window) {
                            unacked = 0
                            send(control("Ack", id))
                        }
                    }
                    is Event.End -> {
                        finished = true
                        event.error?.let { throw it }
                        onValue(event.value)
                        return
                    }
                }
            }
        } finally {
            // Said first: a socket that retires closes as soon as there is no call left.
            if (!finished && !ended.isCompleted) send(control("Interrupt", id))
            calls.remove(id)
            if (retiring && calls.isEmpty()) close()
        }
    }

    /** Asks the server for a sign of life now, instead of waiting for the next idle ping. */
    suspend fun answers(withinMs: Long): Boolean {
        val asked = clock()
        val before = inbound.get()
        if (ended.isCompleted || !socket.send(PingFrame)) return false
        while (clock() - asked < withinMs) {
            if (inbound.get() != before) return true
            delay(20)
        }
        return false
    }

    @Volatile private var pong: CompletableDeferred<Long>? = null

    /** How long a word takes to the server and back now, in milliseconds. Null when it doesn't come back in time. */
    suspend fun roundTrip(withinMs: Long): Int? {
        val asked = System.nanoTime()
        val answer = CompletableDeferred<Long>().also { pong = it }
        if (ended.isCompleted || !socket.send(PingFrame)) return null
        return withTimeoutOrNull(withinMs) { ((answer.await() - asked) / 1_000_000).toInt().coerceAtLeast(1) }
    }

    private fun control(tag: String, id: String) = buildJsonObject {
        put("_tag", tag)
        put("requestId", id)
    }

    private fun send(message: JsonObject) {
        socket.send(message.toString())
    }

    private fun onText(text: String) {
        lastInbound = clock()
        inbound.incrementAndGet()
        if (text.isNotEmpty() && text[0] == PartPrefix) {
            parts.append(text, 1, text.length)
            return
        }
        val whole = if (parts.isEmpty()) text else parts.append(text).toString().also { parts = StringBuilder() }
        when (val message = WireJson.parseToJsonElement(whole)) {
            is JsonArray -> message.forEach { it.obj()?.let(::onMessage) }
            is JsonObject -> onMessage(message)
            else -> Unit
        }
    }

    private fun onMessage(message: JsonObject) {
        val id = message["requestId"]?.let { it.str() ?: it.toString() }
        when (message["_tag"].str()) {
            "Chunk" -> calls[id]?.events?.trySend(Event.Chunk(message["values"].arr() ?: return))
            "Exit" -> {
                val call = calls[id ?: return] ?: return
                val exit = message["exit"].obj()
                if (exit?.get("_tag").str() == "Success") {
                    call.events.trySend(Event.End(exit?.get("value") ?: JsonNull))
                } else {
                    call.events.trySend(Event.End(JsonNull, failure(call.method, exit?.get("cause").arr())))
                }
            }
            "Pong" -> pong?.complete(System.nanoTime())
            "Defect" -> finish(SocketClosedException(ConnectWords.current.serverProtocol()))
        }
    }

    private fun failure(method: String, cause: JsonArray?): RpcException {
        val reasons = cause.orEmpty().mapNotNull { it.obj() }
        val fail = reasons.firstOrNull { it["_tag"].str() == "Fail" }
        val error = fail?.get("error") ?: reasons.firstOrNull { it["_tag"].str() == "Die" }?.get("defect")
        // Some errors make their message on the server's side only and send what it was made of.
        val message = error.obj()?.let { it["message"].str() ?: it["detail"].str() }?.ifEmpty { null } ?: error.str() ?: error.obj()?.let(::requestError) ?: ConnectWords.current.serverFailed()
        return RpcException(method, error.obj()?.get("_tag").str(), message, error)
    }

    private fun finish(reason: SocketClosedException) {
        if (!ended.complete(reason)) return
        opened.completeExceptionally(reason)
        pinger?.cancel()
        calls.values.forEach { it.events.trySend(Event.End(JsonNull, reason)) }
        socket.cancel()
    }

    /** Pings only an idle socket, and gives up on one that stays silent for three of them. */
    private fun startPings() {
        pinger = scope.launch {
            var firstPing = 0L
            while (true) {
                val idle = clock() - lastInbound
                val interval = if (quiet) QuietPingIntervalMs else PingIntervalMs
                if (idle < interval) {
                    firstPing = 0L
                    delay(interval - idle)
                    continue
                }
                if (firstPing == 0L) firstPing = clock()
                if (clock() >= maxOf(lastInbound + interval * 3, firstPing + interval)) {
                    finish(SocketClosedException(ConnectWords.current.serverStopped()))
                    return@launch
                }
                socket.send(PingFrame)
                delay(interval)
            }
        }
    }

    /** Closes once nothing is under way any more. Whoever still waits for an answer or reads a stream gets it to the end. */
    fun retire() {
        // Either this observes the last removal, or its caller observes the retirement in exchange's finally.
        retiring = true
        if (calls.isEmpty()) close()
    }

    override fun close() {
        if (ended.isCompleted) return
        socket.close(1000, null)
        finish(SocketClosedException(ConnectWords.current.closed()))
    }

    companion object {
        private const val PingIntervalMs = 5_000L
        // Tunnels close a socket that says nothing for 100 seconds.
        private const val QuietPingIntervalMs = 45_000L

        /** Opens a socket on [request], whose URL already carries the ticket and client parameters. */
        fun open(
            client: OkHttpClient,
            request: Request,
            scope: CoroutineScope,
            serverAckWindow: Int = 1,
            clock: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
        ): RpcSocket {
            val url = request.url.newBuilder()
                .setQueryParameter("frameParts", "1")
                .setQueryParameter("ackWindow", AckWindow.toString())
                .build()
            val rpc = RpcSocket(scope, serverAckWindow.coerceIn(1, AckWindow), clock)
            rpc.lastInbound = clock()
            rpc.socket = client.newWebSocket(
                request.newBuilder().url(url).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        rpc.lastInbound = clock()
                        rpc.opened.complete(Unit)
                        rpc.startPings()
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) = rpc.onText(text)

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                        rpc.finish(SocketClosedException(reason.ifEmpty { ConnectWords.current.closed() }))
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                        rpc.finish(SocketClosedException(ConnectWords.current.closed(), response?.code, t))
                },
            )
            return rpc
        }
    }
}
