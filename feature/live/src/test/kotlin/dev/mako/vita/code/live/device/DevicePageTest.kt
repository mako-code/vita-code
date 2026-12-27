package dev.mako.vita.code.live.device

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.view.Surface
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.live.DeviceScreen
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.SocketEffect
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The device page on a phone, against a stand-in for the device hub that sends the pictures of a simulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DevicePageTest {
    private val mac = StandInMac()
    private val sent = CopyOnWriteArrayList<ByteString>()
    @Volatile private var controls: WebSocket? = null
    @Volatile private var over = false
    private lateinit var stage: LiveStage

    /** An upright phone's screen, with a mark in its top left corner to show how it is turned. */
    private fun picture(width: Int = 589, height: Int = 1278): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.rgb(40, 60, 120))
        paint.color = Color.WHITE
        for (row in 0 until 6) for (column in 0 until 4) canvas.drawRoundRect(width * (0.08f + column * 0.23f), height * (0.1f + row * 0.11f), width * (0.24f + column * 0.23f), height * (0.1f + row * 0.11f) + width * 0.16f, 22f, 22f, paint)
        paint.color = Color.rgb(255, 160, 0)
        canvas.drawCircle(width * 0.12f, height * 0.05f, width * 0.05f, paint)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun screen(orientation: String = "portrait") = byteArrayOf(0x82.toByte()).plus("""{"width":1178,"height":2556,"orientation":"$orientation","inputUnavailable":false}""".toByteArray()).toByteString()

    /** Has no length, so only the end of the connection tells the app that this was all. */
    private fun endless(bytes: ByteArray) = MockResponse.Builder().addHeader("Content-Type", "application/octet-stream").body(object : MockResponseBody {
        override val contentLength = -1L
        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
            sink.flush()
            while (!over) Thread.sleep(10)
        }
    }).setHeader("Connection", "close").onResponseEnd(SocketEffect.ShutdownConnection).build()

    private fun open(sessions: Int = 1, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false) {
        val devices = listOf("A" to "iPhone 17 Pro", "B" to "iPad mini").take(sessions)
        mac.answers["subscribeDeviceState"] = {
            json("""{"hosts":[{"id":"mac","label":"Studio Mac"}],"devices":[${devices.joinToString(",") { (id, name) -> """{"hostId":"mac","id":"$id","platform":"ios","name":"$name","version":"iOS 26.2","booted":true}""" }}],"sessions":[${devices.joinToString(",") { (id, _) -> """{"threadId":"t","hostId":"mac","deviceId":"$id","platform":"ios"}""" }}]}""")
        }
        mac.thread("t")
        mac.pages["/api/auth/websocket-ticket/media"] = { MockResponse.Builder().code(200).body("""{"ticket":"x"}""").build() }
        val still = picture()
        for ((id, _) in devices) {
            mac.pages["/api/device-hub/vendor/serve-sim/helper/$id/stream.avcc"] = { endless(ByteBuffer.allocate(5 + still.size).putInt(still.size + 1).put(4).put(still).array()) }
            mac.pages["/api/device-hub/vendor/serve-sim/helper/$id/stream.mjpeg"] = { MockResponse.Builder().body(Buffer().write(still)).build() }
        }
        mac.pages["/api/device-hub/vendor/serve-sim/helper/ws"] = {
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    controls = webSocket
                    webSocket.send(screen())
                    webSocket.send(byteArrayOf(0x83.toByte()).toByteString())
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { sent += bytes }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            }).build()
        }
        stage = LiveStage(mac, dark, font, rtl)
        stage.show { DeviceScreen(Route.Device(mac.id, "t")) }
        stage.until("the device's view") { stage.find(stage.root) { it is DeviceView } != null }
        surface()
        stage.until("a picture and controls") { stream().phase.value == DeviceStream.Phase.Live && stream().input.value }
        stage.pass(400)
    }

    private fun stream() = DeviceView::class.java.getDeclaredField("stream").apply { isAccessible = true }.get(stage.view<DeviceView>()) as DeviceStream

    /** Nothing on the JVM makes the surface a video is drawn to. */
    private fun surface() = stream().setSurface(Surface(SurfaceTexture(0)))
    private fun said() = sent.map { "%02x ".format(it[0]) + it.substring(1).utf8() }

    @After fun end() {
        over = true
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    @Test
    fun `shows the device, turns with it, and takes a finger where the picture is`() {
        open()
        stage.shot("d-upright")
        val view = stage.view<DeviceView>()
        stage.fingers(view, listOf(view.width * 0.25f to view.height * 0.5f), listOf(view.width * 0.5f to view.height * 0.5f))
        stage.until("the touch") { said().any { "end" in it } }
        assertEquals("""03 {"type":"begin","x":0.25,"y":0.5}""", said().first())
        controls!!.send(screen("landscape_left"))
        stage.until("it is turned") { stream().shape.value?.rotation == 90 }
        stage.pass(400)
        assertTrue("wider than tall", stage.view<DeviceView>().let { it.width > it.height })
        stage.shot("d-turned")
    }

    @Test @Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
    fun `in landscape the controls stand beside the device, and a finger still lands where it is after a turn`() {
        open()
        stage.shot("d-land")
        val view = stage.view<DeviceView>()
        assertTrue("it has the height: ${view.height} of ${stage.root.height}", view.height > stage.root.height * 0.85f)
        assertTrue("${stage.words()}", listOf("iPhone 17 Pro", "Home", "App switcher", "Rotate device", "Keyboard", "Close device", "Device options").all(stage::sees))
        fun touched(): String {
            sent.clear()
            stage.fingers(view, listOf(view.width * 0.25f to view.height * 0.4f))
            stage.until("the touch") { said().any { "end" in it } }
            return said().first()
        }
        for ((orientation, x, y) in listOf(Triple("portrait", 0.25f, 0.4f), Triple("landscape_left", 0.4f, 0.75f), Triple("landscape_right", 0.6f, 0.25f), Triple("portrait_upside_down", 0.75f, 0.6f))) {
            controls!!.send(screen(orientation))
            stage.until(orientation) { stream().shape.value?.rotation == mapOf("portrait" to 0, "landscape_left" to 90, "portrait_upside_down" to 180, "landscape_right" to 270)[orientation] }
            stage.pass(600)
            val (rawX, rawY) = Regex("\"x\":([0-9.]+),\"y\":([0-9.]+)").find(touched())!!.destructured
            assertEquals(orientation, x, rawX.toFloat(), 0.01f)
            assertEquals(orientation, y, rawY.toFloat(), 0.01f)
        }
        stage.shot("d-land-turned")
    }

    @Test
    fun `paused controls and a lost connection are told apart`() {
        open()
        assertFalse(stage.sees("Controls paused") || stage.sees("Connection lost"))
        controls!!.send(byteArrayOf(0x82.toByte()).plus("""{"width":1178,"height":2556,"orientation":"portrait","inputUnavailable":true}""".toByteArray()).toByteString())
        stage.until("the pause") { stage.sees("Controls paused") }
        assertFalse(stage.sees("Connection lost"))
        stage.shot("d-paused")
        controls!!.send(screen())
        stage.until("the controls") { !stage.sees("Controls paused") }
        stage.host.stop()
        @Suppress("UNCHECKED_CAST")
        (stage.host.javaClass.getDeclaredField("_link").apply { isAccessible = true }.get(stage.host) as MutableStateFlow<Link>).value = Link.Connecting
        stage.until("the loss") { stage.sees("Connection lost") }
        assertFalse(stage.sees("Controls paused"))
        stage.pass(600)
        stage.shot("d-lost")
    }

    @Test
    fun `a device that is left takes its keyboard along`() {
        open()
        stage.tap("Keyboard")
        assertTrue(stage.asksForKeyboard)
        stage.show(null)
        assertFalse(stage.asksForKeyboard)
    }

    @Test
    fun `the screen stays on for a picture and not for a page that says there is none`() {
        open()
        val view = stage.view<DeviceView>()
        assertTrue(view.keepScreenOn)
        for (name in listOf("stream.avcc", "stream.mjpeg")) mac.pages["/api/device-hub/vendor/serve-sim/helper/A/$name"] = { MockResponse.Builder().code(404).build() }
        over = true
        stage.until("the picture is gone", 40_000) { stream().phase.value != DeviceStream.Phase.Live }
        stage.pass(400)
        assertFalse(view.keepScreenOn)
    }

    @Test
    fun `the screen goes off when the computer is gone and its last picture stays`() {
        open()
        val view = stage.view<DeviceView>()
        assertTrue(view.keepScreenOn)
        stage.host.stop()
        @Suppress("UNCHECKED_CAST")
        (stage.host.javaClass.getDeclaredField("_link").apply { isAccessible = true }.get(stage.host) as MutableStateFlow<Link>).value = Link.Connecting
        stage.pass(400)
        assertEquals("the stream does not say it", DeviceStream.Phase.Live, stream().phase.value)
        assertFalse(view.keepScreenOn)
    }

    /** The devices as the computer lists them now, by their ids. */
    private fun list(vararg ids: String) = mac.push("subscribeDeviceState", json(
        """{"hosts":[{"id":"mac","label":"Studio Mac"}],"devices":[{"hostId":"mac","id":"A","platform":"ios","name":"iPhone 17 Pro","version":"iOS 26.2","booted":true},{"hostId":"mac","id":"B","platform":"ios","name":"iPad mini","version":"iOS 26.2","booted":true}],"sessions":[${ids.joinToString { """{"threadId":"t","hostId":"mac","deviceId":"$it","platform":"ios"}""" }}]}""",
    ))

    @Test
    fun `a device that is opened again is not swapped for the next one`() {
        open(sessions = 2)
        assertTrue("${stage.words()}", stage.sees("iPhone 17 Pro"))
        val view = stage.view<DeviceView>()
        list("B", "A")
        stage.turn(500)
        assertTrue("${stage.words()}", stage.sees("iPhone 17 Pro") && !stage.sees("iPad mini"))
        assertTrue("the same picture goes on", view === stage.view<DeviceView>())
    }

    @Test
    fun `a device that is gone hands its touches to no other one`() {
        open(sessions = 2)
        list("B")
        stage.until("that it is gone") { stage.sees("Can’t show iPhone 17 Pro") }
        assertEquals("nothing to touch", null, stage.find(stage.root) { it is DeviceView })
        assertEquals(0, stage.backs)
        stage.tap("Open iPad mini")
        stage.until("the one that was chosen") { stage.find(stage.root) { it is DeviceView } != null && stage.sees("iPad mini") }
    }

    @Test
    fun `large words, light and mirrored`() {
        open(sessions = 2, dark = false, font = 2f, rtl = true)
        stage.shot("d-large-light-rtl")
    }
}
