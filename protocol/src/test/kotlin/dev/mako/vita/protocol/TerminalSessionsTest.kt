package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSessionsTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject

    private fun List<TerminalFeed>.text() = filterIsInstance<TerminalFeed.Text>().joinToString("") { it.data }

    private fun snapshot(history: String, sequence: Int, generation: String = "g1", more: String = "") =
        json("""{"type":"snapshot","snapshot":{"threadId":"t","terminalId":"term-1","cwd":"/a","worktreePath":null,"status":"running","pid":1,"history":"$history","sequence":$sequence,"sessionGeneration":"$generation"$more}}""")

    @Test
    fun `resumes from where it left off and ignores what it has seen`() {
        val first = TerminalState().reduce(snapshot("one", 3, more = ""","cols":90,"rows":20"""))
        assertEquals(TerminalFeed.Reset, first.feed.first())
        assertEquals("one", first.feed.text())
        assertEquals(TerminalGrid(90, 20), first.state.grid)

        assertTrue(first.state.reduce(json("""{"type":"output","data":"x","sequence":3}""")).feed.isEmpty())
        val second = first.state.reduce(json("""{"type":"output","data":"two","sequence":4}"""))
        assertEquals("two", second.feed.text())

        val again = second.state.reduce(snapshot("three", 6, more = ""","incremental":true"""))
        assertEquals(listOf(TerminalFeed.Text("three")), again.feed)
        assertEquals(second.state.attachment + 1, again.state.attachment)
        assertEquals(second.state.shell, again.state.shell)
        assertTrue(again.state.reduce(snapshot("three", 6, more = ""","incremental":true""")).feed.isEmpty())
    }

    @Test
    fun `starts over for another generation or a restart`() {
        val first = TerminalState().reduce(snapshot("one", 3)).state
        val other = first.reduce(snapshot("two", 1, generation = "g2", more = ""","incremental":true"""))
        assertEquals(TerminalFeed.Reset, other.feed.first())
        assertEquals(first.shell + 1, other.state.shell)
    }

    @Test
    fun `clearing erases the text and forgets the cursor`() {
        val cleared = TerminalState().reduce(snapshot("one", 3)).state.reduce(json("""{"type":"cleared","pendingControlSequence":"\u001b[3"}"""))
        assertEquals("\u001b[H\u001b[2J\u001b[3J\u001b[3", cleared.feed.text())
        assertNull(cleared.state.generation)
        assertNull(cleared.state.sequence)
    }

    @Test
    fun `swallows the rest of a sequence the server cut`() {
        val state = TerminalSequence.after(0, "\u001b]0;ti")
        val first = TerminalState().reduce(snapshot("one", 3, more = ""","historySequenceState":$state""")).state
        val next = first.reduce(json("""{"type":"output","data":"tle","sequence":4}"""))
        assertTrue(next.feed.isEmpty())
        assertEquals("shown", next.state.reduce(json("""{"type":"output","data":"\u0007shown","sequence":5}""")).feed.text())
    }

    @Test
    fun `reopens an ended shell on a visit but not under a reader`() {
        val ended = TerminalState(status = "exited", version = 1)
        val running = TerminalState(status = "running", version = 1)
        assertEquals(TerminalLifecycle.Command.Reopen, TerminalLifecycle().follow(ended).second)
        assertNull(TerminalLifecycle().follow(ended).first.follow(ended).second)
        assertNull(TerminalLifecycle().observed().follow(ended).second)
        assertEquals(TerminalLifecycle.Command.Exit, TerminalLifecycle().follow(running).first.follow(ended).second)
        // It ended while nobody was looking, so the next visit starts it again.
        assertEquals(TerminalLifecycle.Command.Reopen, TerminalLifecycle().follow(running).first.detached(true).follow(ended).second)
        assertNull(TerminalLifecycle().follow(running).first.detached(false).follow(ended).second)
    }

    @Test
    fun `numbers and orders terminals`() {
        assertEquals("term-2", nextTerminalId(listOf("term-1", "term-3")))
        assertEquals("term-1-abc", nextTerminalId(emptyList(), "abc"))
        assertEquals("Terminal 4", terminalTitle("term-4-0a1b2c3d-0a1b-0a1b-0a1b-0a1b2c3d4e5f"))
        assertEquals(listOf("term-1", "term-2", "term-10"), listOf("term-10", "term-2", "term-1").sortedWith(terminalOrder))
        val live = listOf("term-1", "term-3", "term-10").map { TerminalSummary("t", it, status = "running") }
        assertEquals("term-3", fallbackTerminal(live, "term-10"))
        assertEquals("term-3", fallbackTerminal(live, "term-1"))
        assertNull(fallbackTerminal(live.take(1), "term-1"))
    }

    @Test
    fun `knows an idle terminal in any language`() {
        val german = object : LiveWords {
            override fun terminal(number: String) = "Nummer $number"
        }
        assertEquals("Nummer 1", TerminalSummary("t", "term-1", label = "Terminal 1").title(german))
        assertEquals("vim", TerminalSummary("t", "term-1", label = "vim", hasRunningSubprocess = true).title(german))
    }

    @Test
    fun `turns held modifiers into what programs expect`() {
        assertEquals(ModifiedInput.Write("\u0003"), modifiedInput("c", TerminalModifier.Ctrl, HostPlatform.Mac))
        assertEquals(ModifiedInput.Paste, modifiedInput("v", TerminalModifier.Ctrl, HostPlatform.Linux))
        assertEquals(ModifiedInput.Write("\u0016"), modifiedInput("v", TerminalModifier.Ctrl, HostPlatform.Mac))
        assertEquals(ModifiedInput.Paste, modifiedInput("V", TerminalModifier.Meta, HostPlatform.Mac))
        assertEquals(ModifiedInput.Write("\u001b[1;5A"), modifiedInput("\u001b[A", TerminalModifier.Ctrl, HostPlatform.Linux))
        assertEquals("\u001f\u0000\u001b\u001c\u001d\u001e\u001f\u007f", "/2345678".map { ctrl(it.toString()) }.joinToString(""))
        for (whole in listOf("1", "9", "/usr", "42")) assertEquals(whole, ctrl(whole))
        assertEquals("\u001b[1;2H", TerminalKey.Home.sequence(shift = true))
        assertEquals("\u001bOP", TerminalKey.F1.sequence())
        assertEquals("\u001b[5;3~", TerminalKey.PageUp.sequence(alt = true))
    }

    @Test
    fun `makes a paste safe to type`() {
        assertEquals("a\rb\rc  d", encodeTerminalPaste("a\r\nb\nc\u001b\u0003d", false))
        assertEquals("\u001b[200~a\u001b[201~", encodeTerminalPaste("a", true))
        assertEquals("", encodeTerminalPaste("", true))
    }
}
