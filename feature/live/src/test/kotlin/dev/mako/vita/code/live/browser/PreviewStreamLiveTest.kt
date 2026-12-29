package dev.mako.vita.code.live.browser

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import dev.mako.vita.code.data.PreviewStream
import dev.mako.vita.code.live.LiveMachine
import dev.mako.vita.protocol.PreviewHostSetup
import dev.mako.vita.protocol.PreviewInput
import dev.mako.vita.protocol.PreviewPointer
import dev.mako.vita.protocol.PreviewTab
import dev.mako.vita.protocol.PreviewTabs
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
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
import okhttp3.Credentials
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Uses a real browser tab the way the app does, when VITA_TEST_URL and VITA_TEST_CODES are set. */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewStreamLiveTest {
    private val asked = CopyOnWriteArrayList<RecordedRequest>()
    private val page = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                val answer = MockResponse.Builder()
                return when (request.url.encodedPath) {
                    "/" -> answer.addHeader("Content-Type", "text/html").addHeader("Set-Cookie", "visit=1").body(Page).build()
                    "/kept.js" -> answer.addHeader("Content-Type", "text/javascript").addHeader("Cache-Control", "max-age=3600").body("window.kept=1").build()
                    "/report" -> answer.addHeader("Content-Type", "application/octet-stream").addHeader("Content-Disposition", "attachment; filename=\"report.bin\"").body("the report").build()
                    "/secret" ->
                        if (request.headers["Authorization"] == Credentials.basic("ada", "lovelace")) answer.addHeader("Content-Type", "text/html").body("<title>Let in</title>").build()
                        else answer.code(401).addHeader("WWW-Authenticate", "Basic realm=\"vault\"").body("no").build()
                    else -> answer.code(404).build()
                }
            }
        }
        start()
    }

    private fun asks(path: String) = asked.filter { it.url.encodedPath == path }

    @Test
    fun `pastes, copies, downloads, uploads, clears and lets go`() = LiveMachine().use { machine ->
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect()
            val thread = connection.shell.value.threads.keys.first()
            val snapshot = connection.call("preview.open", buildJsonObject { put("threadId", thread); put("url", page.url("/").toString()); put("runtime", "server") }).obj()!!
            val tab = WireJson.decodeFromJsonElement(PreviewTab.serializer(), snapshot).tabId
            suspend fun title(): String {
                val tabs = PreviewTabs(thread)
                tabs.list(connection.call("preview.list", buildJsonObject { put("threadId", thread) }).obj()!!)
                return tabs.state.tabs.first { it.tabId == tab }.title
            }
            suspend fun adjust(build: JsonObjectBuilder.() -> Unit) =
                WireJson.decodeFromJsonElement(PreviewTab.serializer(), connection.call("preview.adjust", buildJsonObject { put("threadId", thread); put("tabId", tab); build() }).obj()!!)
            suspend fun until(what: String, check: suspend () -> Boolean) = try {
                withTimeout(10_000) { while (!check()) delay(50) }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError("$what never happened, title ${title()}", error)
            }
            val stream = PreviewStream(connection, machine.media, thread, tab, interactive = true)
            val running = launch { stream.run() }
            try {
                withTimeout(90_000) {
                    stream.resize(400, 700, 1f)
                    stream.phase.first { it == PreviewStream.Phase.Live }
                    assertNotNull(stream.frame.value)
                    stream.control.first { it?.mine == true }
                    stream.viewport.first { it?.width == 400 }
                    fun click(y: Float) {
                        stream.send(PreviewInput.mouse("move", 50f, y, "none", 0, 0))
                        stream.send(PreviewInput.mouse("down", 50f, y, "left", 1, 1))
                        stream.send(PreviewInput.mouse("up", 50f, y, "left", 0, 1))
                    }

                    // Paste
                    click(30f)
                    stream.send(PreviewInput.text("Grüße 👋"))
                    until("paste") { title() == "Grüße 👋" }

                    // Copying in the page
                    val copied = async { stream.events.filterIsInstance<PreviewStream.Event.Clipboard>().first() }
                    delay(100)
                    val command = PreviewInput.modifiers(false, false, true, false)
                    for ((key, code) in listOf("a" to 65, "c" to 67)) for (down in listOf(true, false)) stream.send(PreviewInput.key(down, key, "Key${key.uppercase()}", code, null, command))
                    assertEquals("Grüße 👋", copied.await().text)

                    // A download, fetched to this side
                    val finished = async { stream.events.filterIsInstance<PreviewStream.Event.Download>().first() }
                    delay(100)
                    click(230f)
                    val file = finished.await().file
                    assertEquals("report.bin", file.fileName)
                    assertEquals("the report", stream.download(file.id).use { it.body.string() })

                    // A refused upload keeps the offer, a good one ends it
                    click(330f)
                    val chooser = stream.chooser.first { it != null }!!
                    assertTrue(chooser.multiple)
                    try {
                        stream.upload(chooser.copy(id = "not-${chooser.id}"), listOf("a.txt" to "a".toRequestBody()))
                        fail("a wrong picker took files")
                    } catch (error: IOException) {
                        println("refused: ${error.message}")
                    }
                    assertEquals(chooser, stream.chooser.value)
                    stream.upload(chooser, listOf("ä one.txt" to "one".toRequestBody(), "two.txt" to "second".toRequestBody()))
                    assertNull(stream.chooser.value)
                    until("upload") { title() == "ä one.txt:3,two.txt:6" }

                    // Appearance
                    assertEquals("dark", adjust { put("colorScheme", "dark") }.colorScheme)
                    until("dark") { title() == "dark" }
                    adjust { put("colorScheme", "light") }
                    until("light") { title() == "light" }

                    // A normal reload keeps what is stored, a hard one asks again
                    val loads = asks("/").size
                    val scripts = asks("/kept.js").size
                    stream.send(PreviewInput.Reload)
                    until("reload") { asks("/").size == loads + 1 }
                    delay(500)
                    assertEquals(scripts, asks("/kept.js").size)
                    adjust { put("hardReload", true) }
                    until("hard reload") { asks("/kept.js").size == scripts + 1 }

                    // Site data
                    assertEquals("visit=1", asks("/").last().headers["Cookie"])
                    adjust { put("clear", "cookies") }
                    delay(300)
                    val before = asks("/").size
                    if (asks("/").last().headers["Cookie"] != null) stream.send(PreviewInput.Reload)
                    until("a visit without cookies") { asks("/").size > before - 1 && asks("/").last().headers["Cookie"] == null }
                    val cached = asks("/kept.js").size
                    adjust { put("clear", "cache") }
                    delay(300)
                    if (asks("/kept.js").size == cached) stream.send(PreviewInput.Reload)
                    until("an empty cache") { asks("/kept.js").size > cached }

                    // A login, before the page has drawn anything
                    stream.send(PreviewInput.navigate(page.url("/secret").toString()))
                    val login = stream.control.first { it?.dialog?.type == "auth" }!!.dialog!!
                    assertNotNull(login.authChallengeId)
                    val second = PreviewStream(connection, machine.media, thread, tab, interactive = true)
                    val watching = launch { second.run() }
                    second.resize(400, 700, 1f)
                    second.control.first { it?.dialog?.type == "auth" }
                    second.phase.first { it == PreviewStream.Phase.Live }
                    watching.cancel()
                    stream.send(PreviewInput.dialog(login, true, "ada", "lovelace"))
                    until("login") { title() == "Let in" }

                    // Letting go
                    assertTrue(stream.send(PreviewInput.ReleaseControl))
                    stream.control.first { it != null && !it.mine }
                    assertFalse(stream.send(PreviewInput.text("too late")))

                    connection.call("preview.close", buildJsonObject { put("threadId", thread); put("tabId", tab) })
                    stream.phase.first { it == PreviewStream.Phase.Gone }
                    running.join()
                }
            } finally {
                running.cancel()
                runCatching { connection.call("preview.close", buildJsonObject { put("threadId", thread); put("tabId", tab) }) }
            }
        }
    }

    /** One visit to a stand-in for the stream, which says and does what a real one would in trouble. */
    private class Visit(val ticket: String?, val at: Long)

    private fun standIn(answer: (Int) -> MockResponse): Pair<MockWebServer, LinkedBlockingQueue<Visit>> {
        val visits = LinkedBlockingQueue<Visit>()
        var count = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                visits += Visit(request.url.queryParameter("wsTicket"), System.nanoTime() / 1_000_000)
                return answer(count++)
            }
        }
        server.start()
        return server to visits
    }

    private fun talk(vararg texts: String, code: Int?, reason: String = "") = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            texts.forEach(webSocket::send)
            if (code != null) webSocket.close(code, reason)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }).build()

    @Test
    fun `gets over drops and refusals, and says what it can't get over`() = LiveMachine().use { machine ->
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect(localHub = true)
            suspend fun follow(answer: (Int) -> MockResponse, watch: suspend (PreviewStream, LinkedBlockingQueue<Visit>) -> Unit) {
                val (server, visits) = standIn(answer)
                val stream = PreviewStream(connection, machine.media("/api/preview-stream", server), "thread", "tab", interactive = true)
                val running = launch { stream.run() }
                stream.resize(400, 700, 1f)
                try {
                    withTimeout(14_000) { watch(stream, visits) }
                } finally {
                    running.cancel()
                    server.close()
                }
            }

            // Drops: waits longer each time
            follow({ talk(code = 1012, reason = "reconnect") }) { _, visits ->
                while (visits.size < 5) delay(20)
                val times = visits.map { it.at }
                times.zipWithNext { a, b -> b - a }.zip(listOf(500L, 1_000L, 2_000L, 4_000L)).forEach { (waited, meant) ->
                    assertTrue("$waited for $meant", waited in meant - 50..meant + 700)
                }
            }

            // Refusals: a new ticket at once, one more after two seconds, then a sentence
            follow({ MockResponse(code = 401) }) { stream, visits ->
                assertEquals(PreviewStream.Phase.Broken(PreviewStream.Trouble.Refused), stream.phase.first { it is PreviewStream.Phase.Failed })
                val all = visits.toList()
                assertEquals(3, all.size)
                assertEquals(3, all.map { it.ticket }.toSet().size)
                assertTrue(all[1].at - all[0].at < 1_000)
                assertTrue(all[2].at - all[1].at in 1_900..3_500)
            }

            val command = "sudo npx t3 browser setup --user ada"
            follow({ talk("""{"type":"hostSetup","need":"libraries","command":"$command"}""", code = 4503, reason = """{"need":"libraries","command":"short"}""") }) { stream, visits ->
                assertEquals(PreviewStream.Phase.Setup(PreviewHostSetup("libraries", command)), stream.phase.first { it is PreviewStream.Phase.Failed })
                delay(1_200)
                assertEquals(1, visits.size)
            }
            follow({ talk("""{"type":"unavailable","message":"Chrome can't run here."}""", code = 4500, reason = "short") }) { stream, _ ->
                assertEquals(PreviewStream.Phase.Broken(PreviewStream.Trouble.Unavailable, "Chrome can't run here."), stream.phase.first { it is PreviewStream.Phase.Failed })
            }
            follow({ talk(code = 4404, reason = "tab closed") }) { stream, visits ->
                assertEquals(PreviewStream.Phase.Gone, stream.phase.first { it is PreviewStream.Phase.Failed })
                delay(1_200)
                assertEquals(1, visits.size)
            }

        }
    }

    @Test
    fun `draws the agent's pointer until the user takes over`() = LiveMachine().use { machine ->
        lateinit var stream: PreviewStream
        val pointer = runBlocking(Dispatchers.Default) {
            val connection = machine.connect(localHub = true)
            val says = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"type":"control","canOperate":true,"controller":"agent","generation":1,"dialog":null}""")
                    webSocket.send("""{"type":"viewport","width":400,"height":700}""")
                    machine.scope.launch {
                        var count = 0
                        while (webSocket.send("""{"type":"pointer","phase":"click","x":200,"y":350,"sequence":${++count}}""")) delay(100)
                    }
                }
            }).build()
            val (server, _) = standIn { says }
            stream = PreviewStream(connection, machine.media("/api/preview-stream", server), "thread", "tab", interactive = true)
            val running = launch { stream.run() }
            stream.resize(400, 700, 1f)
            withTimeout(10_000) {
                stream.events.filterIsInstance<PreviewStream.Event.Pointer>().first().pointer.also { stream.viewport.first { it != null } }
            }.also {
                running.cancel()
                server.close()
            }
        }
        drawsPointer(stream, pointer)
    }

    private fun drawsPointer(stream: PreviewStream, pointer: PreviewPointer) {
        val view = PageView(RuntimeEnvironment.getApplication(), stream)
        view.layout(0, 0, 400, 700)
        view.setPage(stream.viewport.value)
        view.show(Bitmap.createBitmap(400, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) })
        /** How many points around the pointer's place show something else than the page. */
        fun drawn(): Int {
            val bitmap = Bitmap.createBitmap(400, 700, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            var changed = 0
            for (x in 180..225) for (y in 330..380) if (bitmap.getPixel(x, y) != Color.GRAY) changed++
            return changed
        }
        assertEquals(0, drawn())
        view.point(pointer, byAgent = true)
        val clicked = drawn()
        Thread.sleep(1_000)
        val resting = drawn()
        // The ring of a click is gone by now, the arrow is not.
        assertTrue("$clicked then $resting", resting in 1..<clicked)
        view.point(pointer, byAgent = false)
        Thread.sleep(1_000)
        assertEquals(0, drawn())
        view.point(pointer, byAgent = true)
        view.setMine(true)
        assertEquals(0, drawn())
    }

    private companion object {
        const val Page = """<title>Vita page</title><script src="/kept.js"></script><body style="margin:0">
<style>input,a{position:absolute;left:0;width:200px;height:60px;display:block}</style>
<input style="top:0" oninput="document.title=this.value">
<a style="top:200px;background:#ccc" href="/report">Report</a>
<input type="file" multiple style="top:300px" onchange="document.title=[...this.files].map(f=>f.name+':'+f.size).join(',')">
<script>matchMedia('(prefers-color-scheme: dark)').addEventListener('change',e=>document.title=e.matches?'dark':'light')</script>"""
    }
}
