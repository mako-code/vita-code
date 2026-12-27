package dev.mako.vita.code.thread

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal fun json(text: String): JsonObject = WireJson.parseToJsonElement(text).obj()!!

/** The line to a computer whose every answer the test gives itself, whenever it wants. */
internal class PlayedLine(connection: EnvironmentConnection, capabilities: String = "{}") {
    class Asked(val id: String, val method: String, val payload: JsonObject)

    val asked = CopyOnWriteArrayList<Asked>()
    val assets = ConcurrentHashMap<JsonObject, JsonObject>()
    fun asked(method: String) = asked.filter { it.method == method }
    private lateinit var ear: WebSocketListener
    private lateinit var socket: WebSocket

    private val http = object : OkHttpClient() {
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket = object : WebSocket {
            override fun request() = request
            override fun queueSize() = 0L
            override fun send(text: String): Boolean {
                val said = json(text)
                if (said["_tag"].str() == "Request") {
                    val call = Asked(said["id"].str()!!, said["tag"].str()!!, said["payload"].obj() ?: JsonObject(emptyMap()))
                    asked += call
                    if (call.method == "assets.createUrl") {
                        call.payload["resource"].obj()?.let(assets::get)?.let { answer(call, it) }
                    }
                }
                return true
            }
            override fun send(bytes: ByteString) = true
            override fun close(code: Int, reason: String?) = true
            override fun cancel() = Unit
        }.also { ear = listener; socket = it }
    }

    init {
        set(connection, "_descriptor", EnvironmentDescriptor(connection.id, "Tower Mac", capabilities = json(capabilities)))
        set(connection, "_socket", RpcSocket.open(http, Request.Builder().url("http://127.0.0.1/ws").build(), CoroutineScope(SupervisorJob() + Dispatchers.Default)))
        set(connection, "_mediaSession", Any())
    }

    fun disconnect() = ear.onFailure(socket, java.io.IOException("Connection lost"), null)

    private fun set(connection: EnvironmentConnection, field: String, value: Any) {
        @Suppress("UNCHECKED_CAST")
        (connection.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(connection) as MutableStateFlow<Any?>).value = value
    }

    fun tell(to: Asked, vararg values: JsonElement) = ear.onMessage(socket, """{"_tag":"Chunk","requestId":"${to.id}","values":[${values.joinToString()}]}""")
    fun answer(to: Asked, value: JsonElement) = ear.onMessage(socket, """{"_tag":"Exit","requestId":"${to.id}","exit":{"_tag":"Success","value":$value}}""")
    fun refuse(to: Asked, why: String) = ear.onMessage(socket, """{"_tag":"Exit","requestId":"${to.id}","exit":{"_tag":"Failure","cause":[{"_tag":"Fail","error":{"_tag":"OutputError","message":"$why"}}]}}""")
}
