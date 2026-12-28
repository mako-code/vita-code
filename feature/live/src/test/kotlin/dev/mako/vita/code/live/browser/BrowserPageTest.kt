package dev.mako.vita.code.live.browser

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import dev.mako.vita.code.live.BrowserScreen
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ThreadBrowserFloat
import dev.mako.vita.protocol.str
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import mockwebserver3.MockResponse
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The browser page on a phone, against a computer that sends real pictures of a page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserPageTest {
    private val mac = StandInMac()
    private val said = CopyOnWriteArrayList<JsonObject>()
    @Volatile private var viewer: WebSocket? = null
    @Volatile private var viewers = 0
    @Volatile private var draws = true
    @Volatile private var size = 411 to 760

    /** The page waits for a file. As by the real computer, each viewer is asked under a new id, and one that left can't answer. */
    @Volatile private var asks = false
    @Volatile private var asked: String? = null
    internal lateinit var stage: LiveStage

    private fun tab(id: String = "1", url: String = "https://shop.example.com/checkout", title: String = "Checkout", more: String = "") =
        """{"threadId":"t","tabId":"$id","navStatus":{"_tag":"Success","url":"$url","title":"$title"},"runtime":"server","canGoBack":true,"updatedAt":"2026-12-01T09:00:0${id}Z"$more}"""

    private fun tabs(vararg tabs: String) {
        mac.answers["preview.list"] = { json("""{"serverEpoch":"e","revision":1,"sessions":[${tabs.joinToString(",")}]}""") }
        mac.answers["subscribePreviewEvents"] = { json("""{"type":"none"}""") }
    }

    /** A page with a head, lines and a button, so that a picture shows where it is cut or stretched. */
    private fun page(width: Int, height: Int, ink: Int = Color.rgb(20, 90, 200)): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.WHITE)
        paint.color = ink
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.08f, paint)
        paint.color = Color.LTGRAY
        for (line in 0 until 12) canvas.drawRect(width * 0.06f, height * (0.14f + line * 0.05f), width * (0.6f + 0.3f * (line % 3) / 2), height * (0.155f + line * 0.05f), paint)
        paint.color = ink
        canvas.drawRoundRect(width * 0.06f, height * 0.86f, width * 0.94f, height * 0.94f, 24f, 24f, paint)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun draw(ink: Int = Color.rgb(20, 90, 200)) = viewer!!.send(page(size.first * 2, size.second * 2, ink).toByteString())
    internal fun control(who: String, more: String = "") = viewer!!.send("""{"type":"control","canOperate":true,"controller":"$who"$more}""")

    private fun askForFile() {
        asks = true
        asked = "chooser-$viewers"
        viewer!!.send("""{"type":"fileChooser","id":"$asked","multiple":false,"accept":""}""")
    }

    internal fun open(vararg tabs: String = arrayOf(tab()), dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, wait: Boolean = true) {
        tabs(*tabs)
        mac.thread("t")
        mac.pages["/api/auth/websocket-ticket/media"] = { MockResponse.Builder().code(200).body("""{"ticket":"x"}""").build() }
        mac.pages["/api/preview-stream/ws"] = {
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    viewer = webSocket
                    viewers++
                    webSocket.send("""{"type":"frameCapSupported"}""")
                    webSocket.send("""{"type":"control","canOperate":true,"controller":"you"}""")
                    webSocket.send("""{"type":"viewport","width":${size.first},"height":${size.second}}""")
                    if (asks) askForFile()
                    if (draws) webSocket.send(page(size.first * 2, size.second * 2).toByteString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) { json(text).let { if (it["type"].str() != "ack") said += it } }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { left(webSocket); webSocket.close(1000, null) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = left(webSocket)

                /** Word of an old viewer can come after the next one was asked. */
                private fun left(webSocket: WebSocket) { if (webSocket === viewer) asked = null }
            }).build()
        }
        stage = LiveStage(mac, dark, font, rtl)
        stage.show { BrowserScreen(Route.Browser(mac.id, "t")) }
        if (wait) stage.until("a picture") { !stage.sees("Connecting") && viewer != null && picture() != null }
    }

    private fun picture() = PageView::class.java.getDeclaredField("frame").apply { isAccessible = true }.get(stage.view<PageView>()) as Bitmap?
    internal fun of(type: String) = said.filter { it["type"].str() == type }
    private fun JsonObject.number(name: String) = (getValue(name) as JsonPrimitive).float

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    @Test
    fun `lifting the first of two fingers does not throw the page`() {
        open()
        val view = stage.view<PageView>()
        stage.fingers(view, listOf(200f to 1500f), listOf(200f to 1460f), listOf(200f to 1450f, 800f to 400f), listOf(800f to 400f), listOf(800f to 395f))
        stage.turn(100)
        val far = of("wheel").maxOf { kotlin.math.abs(it.number("deltaY")) }
        assertTrue("the page moved $far of its own pixels at once", far < 40)
    }

    @Test
    fun `a page that is left takes its keyboard along`() {
        open()
        stage.view<PageView>().showKeyboard()
        stage.turn(100)
        assertTrue(stage.asksForKeyboard)
        stage.show(null)
        assertFalse(stage.asksForKeyboard)
    }

    @Test
    fun `a moment without a connection does not blank the page`() {
        open()
        stage.shot("b-page")
        draws = false
        val before = viewers
        viewer!!.close(1011, "gone")
        stage.until("it is asked again") { viewers > before }
        stage.pass(600)
        stage.shot("b-reconnecting")
        assertFalse("the last picture is still there: ${stage.words()}", stage.sees("Connecting"))
        draw()
        stage.turn(200)
        stage.shot("b-back")
        assertEquals(before + 1, viewers)
    }

    @Test
    fun `a longer moment keeps the picture and its place, and says that input is paused`() {
        open()
        stage.until("the first size") { of("resize").isNotEmpty() }
        stage.turn(300)
        val view = stage.view<PageView>()
        val place = view.width to view.height
        val shown = picture()
        val sizes = of("resize").map { it.number("width") to it.number("height") }.distinct()
        assertFalse(stage.sees("Input is paused"))
        draws = false
        val before = viewers
        viewer!!.close(1011, "gone")
        stage.until("it says so") { stage.sees("Input is paused until the page is back.") }
        // The new stream has nothing to show yet, however long that goes on.
        stage.until("it is asked again") { viewers > before }
        stage.pass(3_000)
        stage.shot("b-paused")
        assertTrue("whose page it is: ${stage.words()}", stage.sees("shop.example.com"))
        assertFalse("nothing covers the page: ${stage.words()}", stage.sees("Connecting to the browser"))
        assertTrue("the same picture", shown === picture())
        said.clear()
        stage.fingers(view, listOf(view.width * 0.5f to view.height * 0.5f))
        stage.turn(100)
        assertEquals("input is paused indeed", emptyList<JsonObject>(), of("mouse"))
        assertEquals(place, view.width to view.height)
        draw()
        stage.until("the page listens again") { !stage.sees("Input is paused") }
        stage.turn(400)
        assertEquals(place, view.width to view.height)
        assertTrue("the page never changed its size", sizes.containsAll(of("resize").map { it.number("width") to it.number("height") }))
    }

    @Test
    fun `a desktop page lies whole in the middle, and a tap hits what is under the finger`() {
        size = 1440 to 900
        open()
        val view = stage.view<PageView>()
        stage.shot("b-desktop")
        val high = view.width * 900f / 1440
        val top = (view.height - high) / 2
        stage.fingers(view, listOf(view.width * 0.25f to top + high * 0.5f))
        stage.until("the tap") { of("mouse").any { it["action"].str() == "up" } }
        val tap = of("mouse").first { it["action"].str() == "down" }
        assertEquals(360f, tap.number("x"), 2f)
        assertEquals(450f, tap.number("y"), 2f)
        said.clear()
        stage.fingers(view, listOf(view.width * 0.5f to top / 2))
        stage.turn(100)
        assertEquals("beside the page nothing is touched", emptyList<JsonObject>(), of("mouse"))
    }

    @Test
    fun `typing, the keyboard and scrolling reach the page`() {
        open()
        val view = stage.view<PageView>()
        stage.until("the first size") { of("resize").isNotEmpty() }
        val before = of("resize").size
        view.showKeyboard()
        stage.keyboard(true)
        stage.until("a lower page") { of("resize").size > before }
        stage.turn(300)
        assertEquals("one size for the keyboard", 1, of("resize").size - before)
        assertTrue(of("resize").last().number("height") < of("resize").first().number("height") - 150)
        stage.shot("b-keyboard")
        view.onCreateInputConnection(android.view.inputmethod.EditorInfo())!!.run { commitText("Größe 漢 👍", 1); commitText("\n", 1); deleteSurroundingText(1, 0) }
        stage.until("the keys") { of("key").count { it["key"].str() == "Backspace" } == 2 }
        assertEquals("Größe 漢 👍", of("text").single()["text"].str())
        assertEquals(listOf("Enter", "Enter", "Backspace", "Backspace"), of("key").map { it["key"].str() })
        stage.fingers(view, listOf(400f to 800f), listOf(400f to 700f), listOf(400f to 500f), listOf(400f to 300f))
        stage.until("the wheel") { of("wheel").isNotEmpty() }
        assertTrue(of("wheel").first().number("deltaY") > 0)
        stage.turn(400)
        stage.shot("b-scrolled")
        assertTrue(stage.sees("Show browser controls"))
    }

    @Test
    fun `Reload fetches a document that the phone draws itself`() {
        mac.pages["/api/assets/report.pdf"] = { MockResponse.Builder().code(404).build() }
        open(tab(url = "${mac.url}/api/assets/report.pdf"))
        fun fetched() = mac.visits.count { it.url.encodedPath == "/api/assets/report.pdf" }
        stage.until("the document") { fetched() == 1 }
        stage.tap("Reload")
        stage.until("it is fetched again") { fetched() == 2 }
        stage.until("the page is told as well") { of("reload").isNotEmpty() }
    }

    @Test
    fun `a page that never draws says so, and a new try shows it`() {
        draws = false
        open(wait = false)
        stage.until("the stream") { viewer != null }
        // It gives up after 15 seconds, by the page's clock.
        stage.pass(15_000)
        stage.until("it says so", 20_000) { stage.sees("Reconnect") }
        stage.shot("b-slow")
        draws = true
        stage.tap("Reconnect")
        stage.until("a picture") { picture() != null && !stage.sees("Reconnect") }
    }

    @Test
    fun `the states around a page`() {
        open(tab("1"), tab("2", "https://docs.example.com/a/very/long/path", "A page whose title goes on and on for longer than any line"))
        control("agent")
        viewer!!.send("""{"type":"pointer","phase":"click","x":200,"y":300,"sequence":1}""")
        stage.until("who acts") { stage.sees("Take control") }
        stage.pass(400)
        stage.shot("b-agent")
        control("you", ""","dialog":{"type":"prompt","message":"What should the new list be called?","defaultValue":"Groceries","dialogId":"d"}""")
        stage.until("the question") { stage.sees("What should the new list") }
        stage.pass(600)
        stage.shot("b-prompt")
        control("you")
        stage.until("it is gone") { !stage.sees("What should the new list") }
        viewer!!.send("""{"type":"selectMenu","id":"s","selectedIndex":1,"options":[{"label":"Express"},{"label":"Standard"},{"label":"Pickup","disabled":true}]}""")
        stage.until("the choice") { stage.sees("Standard") }
        stage.pass(800)
        stage.shot("b-select")
        stage.tap("Express")
        stage.until("the answer") { of("selectMenu").isNotEmpty() }
        assertEquals(0f, of("selectMenu").single().number("index"), 0f)
        viewer!!.send("""{"type":"hostSetup","need":"libraries","command":"sudo npx t3 browser setup"}""")
        viewer!!.close(4503, "")
        stage.until("what is missing") { stage.sees("sudo npx t3 browser setup") }
        stage.pass(600)
        stage.shot("b-setup")
    }

    /** Chooses a file for the page in Android's picker, with [meanwhile] while the app is out of sight. What reaches the page is returned. */
    private fun chooseFile(meanwhile: () -> Unit = {}): List<String> {
        val sent = CopyOnWriteArrayList<String>()
        mac.pages["/api/preview-stream/upload"] = { request ->
            if (asked == null || request.url.queryParameter("chooser") != asked) MockResponse.Builder().code(409).body("The page's file picker is no longer open.").build()
            else {
                sent += request.body!!.utf8()
                asks = false
                viewer!!.send("""{"type":"fileChooserClosed","id":"$asked"}""")
                MockResponse.Builder().code(200).body("{}").build()
            }
        }
        open()
        askForFile()
        stage.tap("Choose file")
        val phone = shadowOf(stage.activity)
        val picker = phone.nextStartedActivityForResult.intent
        // The picker is a page of another app, so this one is out of sight until it is done.
        stage.leave()
        stage.until("the stream lets go") { asked == null }
        stage.pass(1_000)
        meanwhile()
        val file = Uri.parse("content://files/list.csv")
        shadowOf(stage.activity.contentResolver).registerInputStream(file, "milk, eggs".byteInputStream())
        phone.receiveResult(picker, Activity.RESULT_OK, Intent().setData(file))
        stage.come()
        return sent
    }

    @Test
    fun `a file chosen in Android's own picker reaches the page`() {
        // On resume another tab's close event can beat the list of open tabs.
        val list = CountDownLatch(1)
        val sent = try {
            lateinit var page: PageView
            val files = chooseFile {
                page = stage.view<PageView>()
                val answer = mac.answers.getValue("preview.list")
                mac.answers["preview.list"] = { payload ->
                    list.await(12, TimeUnit.SECONDS)
                    answer(payload)
                }
                mac.answers["subscribePreviewEvents"] = { json("""{"type":"closed","threadId":"t","tabId":"2","revision":2,"serverEpoch":"e"}""") }
            }
            stage.until("the picker result reaches the original tab") { files.isNotEmpty() || !page.isAttachedToWindow }
            assertTrue("Closing another tab discarded the original browser tab", page.isAttachedToWindow)
            files
        } finally {
            list.countDown()
        }
        assertTrue(sent.single(), "milk, eggs" in sent.single())
        stage.until("the question is gone") { !stage.sees("The page asks for a file.") && !stage.sees("Sending") }
        assertEquals(emptyList<String>(), stage.toasts)
    }

    @Test
    fun `a file does not go to a later question of the page`() {
        val sent = chooseFile { asks = false }
        stage.until("the page is back") { viewers == 2 }
        stage.until("nobody asks for the file any more") { stage.toasts.isNotEmpty() }
        askForFile()
        stage.until("it asks") { stage.sees("The page asks for a file.") }
        stage.pass(1_000)
        // Whatever was sent would have come by now.
        stage.turn(200)
        assertEquals(emptyList<String>(), sent)
        assertEquals(listOf("Couldn’t send the files."), stage.toasts)
    }

    @Test
    fun `a file that is being saved arrives although the browser is closed`() {
        val rest = CountDownLatch(1)
        mac.pages["/api/preview-stream/download"] = {
            rest.await(10, TimeUnit.SECONDS)
            MockResponse.Builder().code(200).body("the whole app").build()
        }
        open()
        viewer!!.send("""{"type":"download","id":"d","fileName":"shop.zip","sizeBytes":13}""")
        stage.tap("Save to this phone")
        stage.until("it is fetched") { mac.visits.any { it.url.encodedPath == "/api/preview-stream/download" } }
        stage.show(null)
        rest.countDown()
        stage.until("it is saved") { stage.toasts.isNotEmpty() }
        assertEquals(listOf("Saved to Download/Vita Code."), stage.toasts)
    }

    @Test
    fun `the small view follows the agent to the tab it brings up next`() {
        fun raised(id: String, title: String) = tab(id, title = title, more = ""","reveal":true""")
        fun event(at: Int, tab: String) = mac.push("subscribePreviewEvents", json("""{"type":"opened","threadId":"t","serverEpoch":"e","revision":$at,"tabId":"${json(tab)["tabId"].str()}","snapshot":$tab}"""))
        val asked = CopyOnWriteArrayList<String?>()
        mac.descriptor = json(mac.descriptor.toString().replace("\"capabilities\":{", "\"capabilities\":{\"serverBrowser\":true,"))
        open(tab("1"))
        val streams = mac.pages.getValue("/api/preview-stream/ws")
        mac.pages["/api/preview-stream/ws"] = { request -> asked += request.url.queryParameter("tabId"); streams(request) }
        stage.show { ThreadBrowserFloat(stage.host, "t") }
        stage.turn(500)
        assertFalse("one that was open before stays quiet: ${stage.words()}", stage.sees("Orders"))
        event(2, raised("2", "Orders"))
        stage.until("the first") { stage.sees("Orders") && asked.lastOrNull() == "2" }
        stage.pass(800)
        event(3, raised("3", "Basket"))
        stage.until("the next") { stage.sees("Basket") && asked.last() == "3" }
        assertFalse("${stage.words()}", stage.sees("Orders"))
        stage.pass(800)
        stage.tap(stage.words().first { "Basket" in it })
        assertEquals("3", (stage.opened.last() as Route.Browser).tabId)
        stage.pass(1_200)
        assertFalse("it goes when it was opened", stage.sees("Basket"))
    }

    @Test
    fun `light, large words and mirrored`() {
        open(tab("1"), tab("2"), dark = false, font = 2f, rtl = true)
        stage.shot("b-large-light-rtl")
        control("another-viewer")
        stage.until("who acts") { stage.sees("Take control") }
        stage.pass(600)
        stage.shot("b-other-large-light-rtl")
    }

    @Test @Config(sdk = [35], qualifiers = "de-w320dp-h640dp-320dpi")
    fun small() {
        size = 320 to 520
        open(tab("1"), tab("2"))
        stage.shot("b-small-de")
        control("agent")
        stage.turn(400)
        stage.shot("b-small-agent-de")
    }
}
