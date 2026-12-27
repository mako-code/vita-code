package dev.mako.vita.protocol

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Streams a real browser tab and uses the real tunnel when VITA_TEST_URL and VITA_LIVE_CODE are set. */
class PreviewLiveTest {
    @Test
    fun `watches and controls a tab`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_LIVE_CODE")
        assumeTrue(url != null && code != null)
        val page = MockWebServer()
        page.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().addHeader("Content-Type", "text/html").body(
                "<title>Vita page</title><body style='margin:0'><input id=i style='width:300px;height:80px;font-size:40px'>" +
                    "<select id=s style='position:absolute;top:100px;left:0;width:200px;height:60px'><option>One<option>Two</select>" +
                    "<button style='position:absolute;top:200px;left:0;width:200px;height:60px' onclick=\"document.title=prompt('Name?','x')\">Ask</button>" +
                    "<input type=file style='position:absolute;top:300px;left:0;width:200px;height:60px'>",
            ).build()
        }
        page.start()
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita browser test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(120_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, true)
            val ticket = api.ticket(credential, "media")

            // The tunnel, first to a port that answers and then to one that does not.
            val tunneled = Channel<String>(Channel.UNLIMITED)
            fun tunnel(port: Int) = http.newWebSocket(
                Request.Builder().url(api.url("/api/preview/tunnel").newBuilder().addQueryParameter("wsTicket", ticket).addQueryParameter("port", "$port").build()).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".encodeUtf8())
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        tunneled.trySend(bytes.utf8())
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        tunneled.trySend("${response?.code} ${response?.header("x-t3-tunnel-port-refused")}")
                    }
                },
            )
            val open = tunnel(page.port)
            assertTrue(tunneled.receive().startsWith("HTTP/1.1 200"))
            open.cancel()
            while (tunneled.tryReceive().isSuccess) Unit
            kotlinx.coroutines.delay(100)
            while (tunneled.tryReceive().isSuccess) Unit
            tunnel(1)
            assertEquals("404 1", tunneled.receive())

            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject { put("requestCompletionMarker", true) }).first { shell.apply(it.obj()!!); shell.shell.live }
            val threadId = shell.shell.threads.keys.first()
            val snapshot = try {
                socket.call("preview.open", buildJsonObject {
                    put("threadId", threadId)
                    put("url", page.url("/").toString())
                    put("runtime", "server")
                }).obj()!!
            } catch (error: RpcException) {
                println("no browser on the server: ${error.message}")
                return@withTimeout
            }
            val tab = WireJson.decodeFromJsonElement(PreviewTab.serializer(), snapshot)
            val messages = Channel<JsonObject>(Channel.UNLIMITED)
            var frames = 0
            var jpeg: ByteString? = null
            val stream = http.newWebSocket(
                Request.Builder().url(
                    api.url("/api/preview-stream/ws").newBuilder().addQueryParameter("threadId", threadId).addQueryParameter("tabId", tab.tabId)
                        .addQueryParameter("maxWidth", "800").addQueryParameter("maxHeight", "1600").addQueryParameter("wsTicket", ticket).build(),
                ).build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        webSocket.send(PreviewInput.Ack.toString())
                        if (bytes.size > 0) {
                            frames++
                            jpeg = bytes
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        println("<- ${text.take(260)}")
                        messages.trySend(WireJson.parseToJsonElement(text).obj()!!)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        messages.trySend(buildJsonObject { put("type", "closed"); put("code", code); put("reason", reason) })
                    }
                },
            )
            suspend fun next(type: String, matching: (JsonObject) -> Boolean = { true }): JsonObject {
                while (true) {
                    val message = messages.receive()
                    if (message["type"].str() == type && matching(message)) return message
                    if (message["type"].str() == "closed") throw AssertionError("closed: $message")
                }
            }
            try {
                next("control")
                stream.send(PreviewInput.TakeControl.toString())
                next("control") { it["controller"].str() == "you" }
                stream.send(PreviewInput.resize(400, 700).toString())
                next("viewport") { it["width"].toString() == "400" }
                kotlinx.coroutines.delay(500)
                stream.send(PreviewInput.probe(50f, 40f).toString())
                assertEquals(true, next("probe")["editable"].bool())
                fun click(x: Float, y: Float) {
                    stream.send(PreviewInput.mouse("move", x, y, "none", 0, 0).toString())
                    stream.send(PreviewInput.mouse("down", x, y, "left", 1, 1).toString())
                    stream.send(PreviewInput.mouse("up", x, y, "left", 0, 1).toString())
                }
                click(50f, 130f)
                val menu = WireJson.decodeFromJsonElement(PreviewSelect.serializer(), next("selectMenu"))
                assertEquals(listOf("One", "Two"), menu.options.map { it.label })
                stream.send(PreviewInput.select(menu.id, 1).toString())
                click(50f, 230f)
                val control = WireJson.decodeFromJsonElement(PreviewControl.serializer(), next("control") { it["dialog"].obj() != null })
                assertEquals("prompt", control.dialog!!.type)
                stream.send(PreviewInput.dialog(control.dialog!!, true, "Renamed").toString())
                next("control") { it["dialog"].obj() == null }
                click(50f, 330f)
                val chooser = WireJson.decodeFromJsonElement(PreviewChooser.serializer(), next("fileChooser"))
                val cancel = api.url("/api/preview-stream/upload").newBuilder().addQueryParameter("threadId", threadId).addQueryParameter("tabId", tab.tabId)
                    .addQueryParameter("chooser", chooser.id).addQueryParameter("wsTicket", ticket).build()
                val empty = okhttp3.RequestBody.create(with(okhttp3.MediaType) { "multipart/form-data; boundary=vita-empty".toMediaType() }, "--vita-empty--\r\n")
                http.newCall(Request.Builder().url(cancel).post(empty).build()).execute().use { println("upload ${it.code} ${it.body.string()}") }
                next("fileChooserClosed")
                assertTrue(frames > 0)
                assertNotNull(jpeg)
                println("frames $frames, last ${jpeg!!.size} bytes")
                val list = PreviewTabs(threadId)
                list.list(socket.call("preview.list", buildJsonObject { put("threadId", threadId) }).obj()!!)
                assertEquals("Renamed", list.state.latest!!.title)
                for (viewport in listOf(PreviewViewport("freeform", 1440, 900), PreviewViewport("preset", 375, 667, "iphone-se"), PreviewViewport())) {
                    socket.call("preview.resize", buildJsonObject {
                        put("threadId", threadId)
                        put("tabId", tab.tabId)
                        put("viewport", kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = false }.encodeToJsonElement(PreviewViewport.serializer(), viewport))
                    })
                }
                socket.call("preview.adjust", buildJsonObject { put("threadId", threadId); put("tabId", tab.tabId); put("zoomFactor", previewZoom(1.0, 1)) })
            } finally {
                socket.call("preview.close", buildJsonObject { put("threadId", threadId); put("tabId", tab.tabId) })
                stream.cancel()
            }
            socket.close()
        }
        page.close()
        scope.cancel()
    }
}
