package dev.mako.vita.code.live.device

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.KeyEvent
import android.view.Surface
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.live.LiveMachine
import dev.mako.vita.protocol.DeviceButton
import dev.mako.vita.protocol.DeviceHost
import dev.mako.vita.protocol.DeviceSession
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadDevice
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/**
 * Drives the app's device stream over a real connection. The test server has no device, so a
 * stand-in for its device hub speaks what the hub's own client expects.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceStreamLiveTest {
    private class Hub(val answer: Hub.(RecordedRequest) -> MockResponse) : AutoCloseable {
        val asked = CopyOnWriteArrayList<RecordedRequest>()
        val times = CopyOnWriteArrayList<Long>()
        val texts = CopyOnWriteArrayList<String>()
        val bytes = CopyOnWriteArrayList<ByteString>()
        @Volatile var socket: WebSocket? = null
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    asked += request
                    times += System.nanoTime() / 1_000_000
                    return this@Hub.answer(request)
                }
            }
            start()
        }

        fun asks(end: String) = asked.filter { it.url.encodedPath.endsWith(end) }

        fun talk(open: (WebSocket) -> Unit): MockResponse = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                open(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) { texts += text }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { this@Hub.bytes += bytes }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build()

        override fun close() = server.close()
    }

    private val phone = ThreadDevice(DeviceSession("t", "mac", "emulator-5554", "android"), "Pixel", "", DeviceHost("mac"))
    private val simulator = ThreadDevice(DeviceSession("t", "mac", "ABCD-12", "ios"), "iPhone", "", DeviceHost("mac"))
    private val leased = ThreadDevice(DeviceSession("t", "lab", "LEASE", "ios"), "iPhone", "", DeviceHost("lab", kind = "simlock"))

    private suspend fun EnvironmentConnection.stream(machine: LiveMachine, hub: Hub, device: ThreadDevice, seconds: Long = 25, use: suspend (DeviceStream) -> Unit) {
        over = false
        val stream = DeviceStream(this, machine.media("/api/device-hub/vendor", hub.server), device)
        stream.setSurface(Surface(SurfaceTexture(0)))
        val running = machine.scope.launch { stream.run() }
        try {
            withTimeout(seconds * 1_000) { use(stream) }
        } finally {
            running.cancel()
            running.join()
            over = true
            hub.close()
        }
    }

    /** Lets bodies that stay open end, or the stand-in could not close. */
    @Volatile private var over = false

    private suspend fun until(what: () -> Any?, check: () -> Boolean) = try {
        withTimeout(10_000) { while (!check()) delay(20) }
    } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("still ${what()}", error)
    }

    private fun jpeg(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
    }.toByteArray()

    private fun record(kind: Int, payload: ByteArray) = ByteBuffer.allocate(5 + payload.size).putInt(payload.size + 1).put(kind.toByte()).put(payload).array()

    private fun body(vararg parts: ByteArray, open: Boolean = false) = MockResponse.Builder().addHeader("Content-Type", "application/octet-stream").run {
        val buffer = Buffer().apply { parts.forEach(::write) }
        if (open) body(object : mockwebserver3.MockResponseBody {
            override val contentLength = -1L
            override fun writeTo(sink: okio.BufferedSink) {
                sink.writeAll(buffer)
                sink.flush()
                while (!over) Thread.sleep(50)
            }
        }) else body(buffer)
    }.build()

    private fun screen(orientation: String = "portrait", inputUnavailable: Boolean = false) =
        byteArrayOf(0x82.toByte()).plus("""{"width":1178,"height":2556,"orientation":"$orientation","inputUnavailable":$inputUnavailable}""".toByteArray()).toByteString()

    private val admitted = byteArrayOf(0x83.toByte()).toByteString()

    private fun ByteString.said() = "%02x ".format(this[0]) + substring(1).utf8()

    @Test
    fun `an android device gets touches, keys and buttons, and comes back`() = LiveMachine().use { machine ->
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect(localHub = true)
            val picture = "000000016742c032d90044012de5f0110000030001000003003c0f1832480000000168cb83cb200000000165b80004".decodeHex()
            var refused = false
            val hub = Hub { request ->
                if (!request.url.encodedPath.endsWith("/serve-emu/ws")) MockResponse(code = 404)
                else if (!refused) MockResponse(code = 401).also { refused = true }
                else talk { it.send(picture) }
            }
            connection.stream(machine, hub, phone) { stream ->
                stream.input.first { it }
                // The first ticket was refused, so the second try brought another at once.
                assertEquals(2, hub.asked.size)
                assertTrue(hub.times[1] - hub.times[0] < 900)
                assertEquals(2, hub.asked.map { it.url.queryParameter("wsTicket") }.toSet().size)
                hub.asked[1].url.let {
                    assertEquals("/api/device-hub/vendor/serve-emu/ws", it.encodedPath)
                    assertEquals(listOf("emulator-5554", "1", "mac"), listOf("device", "frame-meta", "hostId").map(it::queryParameter))
                }
                hub.texts.clear()
                stream.touch(DeviceStream.Touch.Down, 0.25f, 0.5f)
                stream.touch(DeviceStream.Touch.Move, 0.5f, 0.5f)
                stream.touch(DeviceStream.Touch.Up, 0.5f, 0.75f)
                stream.press(DeviceButton.Home)
                ShadowSystemClock.advanceBy(Duration.ofMillis(300))
                stream.press(DeviceButton.Home)
                ShadowSystemClock.advanceBy(Duration.ofMillis(500))
                stream.press(DeviceButton.Home)
                stream.press(DeviceButton.Back)
                stream.press(DeviceButton.Recents)
                stream.type("Grüße")
                stream.enter()
                stream.backspace(1)
                assertTrue(stream.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)))
                assertTrue(stream.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)))
                val expected = listOf(
                    """{"type":"touch","action":"down","x":0.25,"y":0.5}""", """{"type":"touch","action":"move","x":0.5,"y":0.5}""", """{"type":"touch","action":"up","x":0.5,"y":0.75}""",
                    """{"type":"home"}""", """{"type":"recents"}""", """{"type":"home"}""", """{"type":"back"}""", """{"type":"recents"}""",
                    """{"type":"text","text":"Grüße"}""", """{"type":"key","keycode":66}""", """{"type":"key","keycode":67}""", """{"type":"key","keycode":21}""", """{"type":"back"}""",
                )
                fun said() = hub.texts.filter { "reset-video" !in it }
                until(::said) { said().size >= expected.size }
                assertEquals(expected, said())

                // Lost, and back after a second
                val lost = System.nanoTime() / 1_000_000
                hub.socket!!.close(1011, "gone")
                until({ hub.asked.size }) { hub.asked.size == 3 }
                assertTrue(hub.times.last() - lost in 900..2_500)
                stream.input.first { it }
            }
        }
    }

    @Test
    fun `a simulator shows pictures, turns, and says when it takes no input`() = LiveMachine().use { machine ->
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect(localHub = true)
            val still = jpeg(200, 400)
            val hub = Hub { request ->
                val path = request.url.encodedPath
                when {
                    path.endsWith("/helper/ws") -> talk { it.send(screen()); it.send(admitted) }
                    path.endsWith("/helper/ABCD-12/stream.avcc") -> body(record(4, still), open = true)
                    path.endsWith("/helper/ABCD-12/stream.mjpeg") -> body(still, open = true)
                    else -> MockResponse(code = 404)
                }
            }
            connection.stream(machine, hub, simulator) { stream ->
                stream.phase.first { it == DeviceStream.Phase.Live }
                assertNotNull(stream.picture.value)
                stream.input.first { it }
                assertEquals(1178f / 2556, stream.shape.value!!.aspect, 0.001f)
                stream.touch(DeviceStream.Touch.Down, 0.25f, 0.5f)
                stream.press(DeviceButton.Home)
                stream.rotate()
                assertTrue(stream.type("A"))
                assertFalse(stream.type("ü"))
                val expected = listOf(
                    """03 {"type":"begin","x":0.25,"y":0.5}""", """04 {"button":"home"}""", """07 {"orientation":"landscape_left"}""",
                    """06 {"type":"down","usage":225}""", """06 {"type":"down","usage":4}""", """06 {"type":"up","usage":4}""", """06 {"type":"up","usage":225}""",
                )
                until({ hub.bytes.map { it.said() } }) { hub.bytes.size >= expected.size }
                assertEquals(expected, hub.bytes.map { it.said() })

                hub.socket!!.send(screen("landscape_left"))
                until({ stream.shape.value }) { stream.shape.value == DeviceShape(2556f / 1178, 90) }
                // The picture stays while the controls are away.
                hub.socket!!.send(screen(inputUnavailable = true))
                stream.input.first { !it }
                assertEquals(DeviceStream.Phase.Live, stream.phase.value)
                hub.socket!!.send(screen())
                stream.input.first { it }
                hub.socket!!.close(1011, "gone")
                stream.input.first { !it }
                assertEquals(DeviceStream.Phase.Live, stream.phase.value)
                stream.input.first { it }
                assertEquals(2, hub.asks("/helper/ws").size)
            }
        }
    }

    @Test
    fun `says why a device can't be shown`() = LiveMachine().use { machine ->
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect(localHub = true)
            suspend fun end(device: ThreadDevice, seconds: Long = 12, answer: Hub.(RecordedRequest) -> MockResponse): DeviceStream.Phase.Failed {
                lateinit var failed: DeviceStream.Phase.Failed
                connection.stream(machine, Hub(answer), device, seconds) { stream -> failed = stream.phase.first { it is DeviceStream.Phase.Failed } as DeviceStream.Phase.Failed }
                return failed
            }
            fun failed(trouble: DeviceStream.Trouble, detail: String? = null) = DeviceStream.Phase.Failed(trouble, detail)
            assertEquals(failed(DeviceStream.Trouble.Refused), end(phone) { MockResponse(code = 403) })
            assertEquals(failed(DeviceStream.Trouble.LeaseOver, "Time is up"), end(leased) { request ->
                if (request.url.encodedPath.endsWith("stream.avcc")) body(record(7, """{"reason":"Time is up"}""".toByteArray()), open = true) else talk { }
            })
            assertEquals(failed(DeviceStream.Trouble.LeaseOver, "Taken back"), end(leased) { request ->
                if (request.url.encodedPath.endsWith("stream.avcc")) body(open = true) else talk { it.close(4001, "Taken back") }
            })
            assertEquals(failed(DeviceStream.Trouble.Gone), end(leased) { request -> if (request.url.encodedPath.endsWith("stream.avcc")) MockResponse(code = 404) else talk { } })
            assertEquals(failed(DeviceStream.Trouble.WebRtcOnly), end(simulator) { request ->
                if (request.url.encodedPath.endsWith("stream.avcc")) MockResponse(code = 409, body = """{"error":"stream_transport_locked"}""") else MockResponse(code = 404)
            })
            // Connected, but never a picture
            val from = System.nanoTime()
            assertEquals(failed(DeviceStream.Trouble.NoPicture), end(phone, seconds = 20) { request -> if (request.url.encodedPath.endsWith("/ws")) talk { } else MockResponse(code = 404) })
            assertTrue((System.nanoTime() - from) / 1_000_000 in 14_900..17_500)
        }
    }

    @Test
    fun `the server takes the commands of the device menu`() = LiveMachine().use { machine ->
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect()
            suspend fun ask(method: String, build: JsonObjectBuilder.() -> Unit) = withTimeout(30_000) { connection.call(method, buildJsonObject(build)) }
            suspend fun refusal(method: String, build: JsonObjectBuilder.() -> Unit): String = try {
                "taken: ${ask(method, build)}"
            } catch (error: RpcException) {
                "${error.errorTag}: ${error.message}"
            }
            val state = ask("device.list") { put("inspectOnly", true) }.obj()!!
            val host = state["hosts"].arr()!!.first().obj()!!
            assertNotNull(host["tools"].obj()!!["hub"].obj()!!["requiredVersion"].str())
            assertTrue(state.containsKey("sessions"))
            // Nothing here may start a real device, so both name a host that does not exist.
            val unknown = "DeviceHostUnavailableError: no-such-host is not available: Unknown host."
            assertEquals(unknown, refusal("device.list") { put("retryHostId", "no-such-host") })
            assertEquals(unknown, refusal("device.shutdown") { put("hostId", "no-such-host"); put("deviceId", "none"); put("platform", "android") })
        }
    }
}
