package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.live.TerminalScreen
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TerminalFeed
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The terminal page with the real emulator, when VITA_TERMINAL_LIB names a build of it for this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalPageTest {
    private val mac = StandInMac()
    private val at = AtomicLong(1)
    private val esc = "\u001b"
    private lateinit var stage: LiveStage

    @Before fun library() {
        val library = System.getenv("VITA_TERMINAL_LIB")
        assumeTrue(library != null)
        System.setProperty("vita.terminal.library", library)
    }

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    private fun summary(id: String, label: String = "", status: String = "running") =
        """{"threadId":"t","terminalId":"$id","cwd":"/Users/sam/shop","status":"$status","label":"$label","updatedAt":"${StandInMac.Then}"}"""

    private fun open(history: String = "sam@studio shop % ", ids: List<String> = listOf("term-1"), dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, route: Route.Terminal = Route.Terminal(mac.id, "t")) {
        mac.thread("t")
        mac.streams += "terminal.attach"
        mac.answers["subscribeTerminalMetadata"] = { json("""{"type":"snapshot","terminals":[${ids.joinToString(",") { summary(it) }}]}""") }
        mac.answers["terminal.attach"] = { asked ->
            json("""{"type":"snapshot","snapshot":{"threadId":"t","terminalId":"${asked["terminalId"].str()}","cwd":"/Users/sam/shop","status":"running","history":${JsonPrimitive(history)},"sequence":${at.get()},"sessionGeneration":"g","cols":${asked["cols"].long()},"rows":${asked["rows"].long()}}}""")
        }
        for (method in listOf("terminal.write", "terminal.resize", "terminal.clear", "terminal.close")) mac.answers[method] = { JsonObject(emptyMap()) }
        stage = LiveStage(mac, dark, font, rtl)
        stage.show { TerminalScreen(route) }
        stage.until("the shell") { mac.asked("terminal.attach").isNotEmpty() && screen().isNotBlank() }
    }

    private fun output(text: String) = mac.push("terminal.attach", json("""{"type":"output","sequence":${at.incrementAndGet()},"data":${JsonPrimitive(text)}}"""))
    private fun view() = stage.view<TerminalView>()
    /** Drawing is what lets the next frame be taken, and nothing draws on the JVM by itself. */
    private fun screen(): String = (stage.find(stage.root) { it is TerminalView } as TerminalView?)?.let { view ->
        view.draw(android.graphics.Canvas(blank))
        view.visibleText()
    }.orEmpty()
    private val blank by lazy { android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888) }
    /** The text once a fling has come to rest and every frame is taken. */
    private fun atRest(): String {
        var before = ""
        stage.until("rest") { screen().let { now -> (now == before && now.isNotBlank()).also { before = now; stage.turn(60) } } }
        return before
    }
    private fun until(what: String, ready: (String) -> Boolean) = stage.until(what) { ready(screen()) }

    private val colorful = buildString {
        append("$esc[1;32m➜$esc[0m  $esc[36mshop$esc[0m $esc[1;34mgit:($esc[31mcheckout-v2$esc[34m)$esc[0m npm test\r\n\r\n")
        append(" $esc[42;30m PASS $esc[0m src/cart.test.ts\r\n $esc[41;97m FAIL $esc[0m src/$esc[1mcheckout$esc[0m.test.ts\r\n")
        append("   $esc[32m✓$esc[0m adds a line $esc[2m(3 ms)$esc[0m\r\n   $esc[31m✕$esc[0m refuses an empty address\r\n")
        append("┌──────────┬────────┐\r\n│ 漢字テスト │ 👩‍💻 ok  │\r\n├──────────┼────────┤\r\n│ ▁▂▃▄▅▆▇█ │ é ü ß  │\r\n└──────────┴────────┘\r\n")
        for (i in 0 until 36) append("$esc[48;5;${16 + i * 6}m ")
        append("$esc[0m\r\n$esc[4mlink$esc[0m $esc[4:3;58;2;255;120;0mwavy$esc[0m $esc[9mgone$esc[0m $esc[3mslanted$esc[0m $esc[7mturned$esc[0m\r\n")
    }

    @Test
    fun `colors, wide letters and emoji`() {
        open(colorful)
        until("the last line") { "slanted" in it }
        stage.shot("t-colors")
        assertTrue(screen(), "漢字テスト" in screen() && "👩‍💻" in screen())
    }

    @Test
    fun `a program that fills the screen`() {
        open()
        output("$esc[?1049h$esc[2J$esc[H$esc[7m htop $esc[0m" + (2..20).joinToString("") { "$esc[$it;1Hrow $it" })
        until("its screen") { "row 20" in it }
        output("$esc[5;1H$esc[2Kchanged")
        until("one line anew") { "changed" in it && "row 5" !in it && "row 6" in it }
        stage.shot("t-full")
        output("$esc[?1049l")
        until("the shell again") { "sam@studio" in it && "row 6" !in it }
    }

    @Test
    fun `ten thousand lines at once, and a reader who scrolled back stays where they are`() {
        open()
        val from = System.nanoTime()
        output((1..10_000).joinToString("\r\n") { "line $it of the build" })
        until("the last line") { "line 10000 of" in it }
        println("10000 lines were there after ${(System.nanoTime() - from) / 1_000_000} ms")
        val view = view()
        stage.fingers(view, listOf(400f to 500f), listOf(400f to 700f), listOf(400f to 1000f), listOf(400f to 1300f), listOf(400f to 1300f))
        val reading = atRest().lines().first()
        assertFalse("line 10000 of" in screen())
        output("\r\n" + (1..50).joinToString("\r\n") { "more $it" })
        assertEquals(reading, atRest().lines().first())
        // The first finger lifts while another one is down.
        stage.fingers(view, listOf(400f to 600f), listOf(400f to 640f), listOf(400f to 660f, 500f to 1500f), listOf(500f to 1500f), listOf(500f to 1505f))
        val after = atRest().lines().first()
        fun number(line: String) = Regex("line (\\d+)").find(line)!!.groupValues[1].toInt()
        val moved = number(reading) - number(after)
        assertTrue("the text moved $moved lines for a finger that went 60 pixels", moved in 0..4)
        stage.shot("t-back")
    }

    @Test
    fun `the keyboard tells the shell one new size, and many lines are pasted as one`() {
        open()
        output("$esc[?2004h")
        stage.turn(500)
        val before = mac.asked("terminal.resize").size
        stage.keyboard(true)
        stage.turn(300)
        assertEquals("one size for the keyboard", 1, mac.asked("terminal.resize").size - before)
        stage.shot("t-keyboard")
        val text = (1..400).joinToString("\n") { "echo $it" }
        stage.activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(null, text))
        stage.tap("Paste")
        stage.until("the end of the paste") { mac.asked("terminal.write").any { "$esc[201~" in it["data"].str().orEmpty() } }
        val pasted = mac.asked("terminal.write").joinToString("") { it["data"].str().orEmpty() }
        assertTrue(pasted.startsWith("$esc[200~echo 1") && pasted.endsWith("echo 400$esc[201~"))
        stage.keyboard(false)
        stage.turn(200)
        assertEquals("and one when it goes", 2, mac.asked("terminal.resize").size - before)
    }

    @Test @Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
    fun `keys that are put away give the shell one new size, and typing brings them back`() {
        open()
        stage.turn(500)
        val before = mac.asked("terminal.resize").size
        val high = view().height
        stage.tap("Hide shortcut keys")
        stage.turn(800)
        assertTrue("more to read", view().height > high)
        assertEquals("one size for the keys", 1, mac.asked("terminal.resize").size - before)
        assertTrue("its name stays: ${stage.words()}", stage.sees("Terminal 1"))
        stage.shot("t-folded")
        stage.keyboard(true)
        stage.until("the keys") { stage.sees("Escape") }
    }

    @Test
    fun `a terminal that could not be cleared says so`() {
        open()
        stage.tap("Clear the terminal")
        stage.until("the order") { mac.asked("terminal.clear").size == 1 }
        stage.turn(300)
        assertEquals(emptyList<String>(), stage.toasts)
        mac.answers["terminal.clear"] = { throw Refusal("TerminalError", "No such terminal") }
        stage.tap("Clear the terminal")
        stage.until("the reason") { stage.toasts == listOf("Couldn’t clear the terminal. Check the connection and try again.") }
    }

    @Test
    fun `one that ends gives way to the next, and the last one leads back`() {
        open(ids = listOf("term-1", "term-2"), route = Route.Terminal(mac.id, "t", "term-2"))
        stage.until("the second one") { stage.sees("Terminal 2") }
        mac.push("subscribeTerminalMetadata", json("""{"type":"remove","threadId":"t","terminalId":"term-2"}"""))
        mac.push("terminal.attach", json("""{"type":"exited"}"""))
        stage.until("the first one") { stage.sees("Terminal 1") }
        assertEquals(0, stage.backs)
        stage.until("it is attached") { mac.asked("terminal.attach").last()["terminalId"].str() == "term-1" && screen().isNotBlank() }
        stage.turn(200)
        mac.push("subscribeTerminalMetadata", json("""{"type":"remove","threadId":"t","terminalId":"term-1"}"""))
        mac.push("terminal.attach", json("""{"type":"exited"}"""))
        stage.until("the chat") { stage.backs == 1 }
    }

    @Test
    fun `a temporarily detached view resumes the same shell without reopening it`() {
        open()
        stage.turn(500)
        val terminal = view()
        val parent = terminal.parent as android.view.ViewGroup
        assertTrue(terminal.isAttachedToWindow)
        parent.removeView(terminal)
        assertFalse(terminal.isAttachedToWindow)
        output("\r\nwhile moving")
        parent.addView(terminal)
        assertTrue(terminal.isAttachedToWindow)
        until("text from the same shell") { "while moving" in it }
        assertEquals(1, mac.asked("terminal.attach").size)
    }

    @Test
    fun `the first draw can use text produced before the view attached`() {
        open()
        val ready = TerminalEmulator()
        try {
            runBlocking { ready.feed(listOf(TerminalFeed.Text("ready to read"))) }
            view().show(ready)
            // Draw this frame before another animation callback can run.
            assertTrue("the first frame was blank", "ready to read" in screen())
        } finally {
            view().hide()
            ready.close()
        }
    }

    @Test
    fun `another pairing with the same names starts without a resume cursor`() {
        open("first pairing")
        stage.end()
        open("second pairing")
        stage.until("both connections have attached") { mac.asked("terminal.attach").size == 2 }
        val fresh = mac.asked("terminal.attach").last()
        assertFalse("a new pairing has no old session", "resume" in fresh || "afterSequence" in fresh || "sessionGeneration" in fresh)
        until("only the new text") { "second pairing" in it && "first pairing" !in it }
    }

    @Test
    fun `memory pressure releases hidden terminals and keeps the visible shell alive`() {
        open("still there")
        Spare.drop()
        output("\r\nmore")
        until("the open terminal keeps working") { "still there" in it && "more" in it }
        stage.show(null)
        Spare.drop()
        stage.show { TerminalScreen(Route.Terminal(mac.id, "t")) }
        stage.until("reattached") { mac.asked("terminal.attach").size == 2 }
        assertFalse("without the old output we need all of it", "afterSequence" in mac.asked("terminal.attach").last())
        until("restored from the computer") { "still there" in it && "more" !in it }
    }

    @Test
    fun `deleting one thread discards its terminal and pending script but leaves the others alone`() {
        open()
        val scripts = stage.host.terminalAccess.value
        val launch = TerminalLaunch("/tmp", null, input = "echo example")
        scripts.put("t", "next", launch)
        scripts.put("other", "next", launch)
        stage.show(null)
        mac.remove("t", deleted = true)
        stage.until("deletion applied") { "t" !in stage.host.shell.value.threads }
        assertEquals(null, scripts.take("t", "next"))
        assertEquals(launch, scripts.take("other", "next"))
        assertEquals(null, scripts.take("other", "next"))
        mac.thread("t")
        stage.until("restoration applied") { "t" in stage.host.shell.value.threads }
        stage.show { TerminalScreen(Route.Terminal(mac.id, "t")) }
        stage.until("attached after restore") { mac.asked("terminal.attach").size == 2 }
        assertFalse("a restored chat starts fresh", "afterSequence" in mac.asked("terminal.attach").last())
    }

    @Test
    fun `an open terminal cannot follow an immediate replacement of the same chat`() {
        open()
        mac.remove("t", deleted = true)
        mac.thread("t", """{"title":"Another chat"}""")
        stage.until("both updates applied") { stage.host.shell.value.threads["t"]?.title == "Another chat" }
        stage.until("the old terminal is gone") { stage.sees("Thread unavailable") && stage.find(stage.root) { it is TerminalView } == null }
        assertEquals(1, mac.asked("terminal.attach").size)
        stage.tap("Back")
        assertEquals(1, stage.backs)
    }

    @Test
    fun `revoking terminal access forgets the scrollback before the next grant`() {
        open()
        val allowed = mac.scopes
        val without = allowed - setOf(Scope.TerminalRead.wire, Scope.TerminalOperate.wire)
        fun reconnect(scopes: List<String>) {
            stage.host.stop()
            mac.scopes = scopes
            stage.host.start()
            stage.until("new permissions") { stage.host.scopes.value == scopes.toSet() }
        }
        reconnect(without)
        stage.until("the shell is hidden") { stage.find(stage.root) { it is TerminalView } == null }
        val count = mac.asked("terminal.attach").size
        reconnect(allowed)
        stage.until("the shell is available") { mac.asked("terminal.attach").size > count && screen().isNotBlank() }
        assertFalse("a new grant starts fresh", "afterSequence" in mac.asked("terminal.attach").last())
    }

    @Test
    fun `a phone that is put away lets go of the shell, and picks it up again`() {
        open()
        stage.leave()
        output("\r\nwhile away")
        stage.turn(300)
        stage.come()
        stage.until("it is attached again") { mac.asked("terminal.attach").size == 2 }
        assertEquals("it goes on where it was", "true", mac.asked("terminal.attach").last()["resume"].toString())
    }

    @Test
    fun `light, large words and mirrored`() {
        open(colorful, dark = false, font = 2f, rtl = true)
        until("the last line") { "slanted" in it }
        stage.shot("t-large-light-rtl")
    }

    @Test @Config(sdk = [35], qualifiers = "de-w320dp-h640dp-320dpi")
    fun small() {
        open(colorful)
        until("the last line") { "slanted" in it }
        stage.keyboard(true)
        stage.shot("t-small-de")
    }
}
