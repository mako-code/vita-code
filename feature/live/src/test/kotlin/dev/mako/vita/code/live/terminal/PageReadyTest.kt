package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.WireJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A script's page is offered once its port answers, however long that takes, and not before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageReadyTest {
    private val stream = "subscribeDiscoveredLocalServers"
    private val mac = StandInMac()
    private val opened = ArrayList<String>()
    private lateinit var stage: LiveStage

    @After fun end() {
        stage.end()
        mac.close()
    }

    private fun show(preview: String?, opens: Boolean, running: String = "") {
        mac.streams += stream
        mac.answers[stream] = { servers(running) }
        stage = LiveStage(mac)
        stage.show { PageReady(stage.host, "t", "one", preview, opens, { opened += it }) { } }
        stage.until("the computer is asked for its servers") { mac.asked(stream).isNotEmpty() }
        stage.turn(200)
    }

    private fun servers(list: String) = WireJson.parseToJsonElement("""{"servers":[$list],"scannedAt":"2026-01-01T00:00:00.000Z"}""")
    private fun now(list: String) { mac.push(stream, servers(list)); stage.turn(400) }
    private val vite = """{"host":"localhost","port":5173,"url":"http://localhost:5173/","processName":"vite","pid":1,"terminal":null}"""

    @Test fun `a slow server gets its page opened once, when it answers`() {
        show("http://localhost:5173/shop", opens = true)
        assertTrue(opened.isEmpty())
        assertFalse(stage.sees("Open page"))
        now("""{"host":"localhost","port":9229,"url":"http://localhost:9229/","processName":"node","pid":2,"terminal":null}""")
        assertTrue("another port is not it", opened.isEmpty())
        now(vite)
        stage.until("the page opens") { opened.isNotEmpty() }
        now("")
        now(vite)
        assertEquals("a restart does not take anybody there again", listOf("http://localhost:5173/shop"), opened)
    }

    @Test fun `one that fails opens nothing`() {
        show("http://localhost:5173/", opens = true)
        now("")
        stage.turn(500)
        assertTrue(opened.isEmpty())
        assertFalse(stage.sees("Open page"))
    }

    @Test fun `one that is running already is offered at once, and stays away once it is put away`() {
        show("http://localhost:5173/", opens = false, running = vite)
        stage.until("the row") { stage.sees("Open page") }
        assertTrue("nobody asked for it to open by itself", opened.isEmpty())
        stage.shot("page-ready")
        stage.tap("Open page")
        assertEquals(listOf("http://localhost:5173/"), opened)
        stage.tap("Hide this page")
        stage.turn(500)
        assertFalse(stage.sees("Open page"))
        now("")
        now(vite)
        assertFalse(stage.sees("Open page"))
    }

    @Test fun `in the bar of a terminal it stands above the keys`() {
        mac.streams += stream
        mac.answers[stream] = { servers("") }
        stage = LiveStage(mac)
        stage.show { PageDock { PageReady(stage.host, "t", "one", null, false, { opened += it }) { Text("keys", Vita.type.body) } } }
        stage.until("the computer is asked for its servers") { mac.asked(stream).isNotEmpty() }
        now(""" {"host":"localhost","port":47812,"url":"http://localhost:47812","processName":"python3","pid":1,"terminal":{"threadId":"t","terminalId":"one"},"agent":null}""")
        stage.until("the row") { stage.sees("Open page") && stage.sees("keys") }
        stage.turn(600)
        stage.shot("page-ready-bar")
        assertTrue("it does not lie on the keys", stage.placeOf("localhost:47812").bottom <= stage.placeOf("keys").top)
    }
}
