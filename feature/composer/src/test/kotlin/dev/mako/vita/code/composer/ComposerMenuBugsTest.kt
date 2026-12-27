package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.fileLink
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

internal class ComposerMenuBugsTest : WritingTest() {
    @Test
    fun `the year command opens locally from either the menu or the send button`() = with(stage) {
        thread(host, "t")
        until("the box") { sees("Reply") }
        type("/wra")
        until("local command") { canTap("/wrapped") }
        tap("/wrapped", first = true)
        until("recap") { opened.isNotEmpty() }
        assertEquals(Route.Settings("wrapped"), opened.single())
        assertEquals("", draft().string)
        type("/wrapped")
        tap("Send")
        until("typed command") { opened.size == 2 }
        assertEquals(Route.Settings("wrapped"), opened.last())
        assertEquals("", draft().string)
        assertFalse(mac.asked("orchestration.dispatchCommand").any { "/wrapped" in it.toString() })
    }

    @Test
    fun `a repeated older thread appears once in mentions`() = with(stage) {
        val older = StandInMac.row("older")
        mac.answers["orchestration.searchThreads"] = { json("""{"threads":[$older,$older]}""") }
        thread(host, "t"); until("the box") { sees("Reply") }
        type("@older"); until("the mention") { sees("Thread older") }
        assertEquals(1, words().count { it == "Thread older" })
    }
}

internal class FileMentionTest : WritingTest() {
    @Test
    fun `a path with spaces replaces the whole mention and Back dismisses late results`() = with(stage) {
        val path = "art/Design Notes.md"
        val files = json("""{"entries":[{"kind":"file","path":"$path"},{"kind":"file","path":"DesignNavigation.kt"}]}""")
        mac.answers["projects.searchEntries"] = { files }
        thread(host, "t")
        until("the box") { sees("Reply") }
        type("See @Design")
        until("both files") { canTap("Design Notes.md") && canTap("DesignNavigation.kt") }
        type("See @Design N")
        until("only the spaced name") { canTap("Design Notes.md") && !canTap("DesignNavigation.kt") }
        shot("file-spaces")
        tap("Design Notes.md")
        assertEquals("See ${fileLink(path)} ", draft().string)

        type("Ask @Design")
        until("the name") { canTap("Design Notes.md") }
        type("Ask @Design whether we should change the layout")
        until("a bounded lookup") { mac.asked("projects.searchEntries").any { it["query"].str() == "Design whether" } }
        turn(350)
        assertFalse(canTap("Design Notes.md"))
        assertFalse(mac.asked("projects.searchEntries").any { "layout" in it["query"].str().orEmpty() })

        val entered = CountDownLatch(1)
        val reply = CountDownLatch(1)
        mac.answers["projects.searchEntries"] = {
            entered.countDown()
            reply.await(15, TimeUnit.SECONDS)
            files
        }
        try {
            type("@Sh")
            until("the local project while a search is pending") { canTap("Shop") && entered.count == 0L }
            pressBack()
        } finally {
            reply.countDown()
        }
        turn(600)
        assertFalse(canTap("Design Notes.md") || canTap("Shop"))
        assertEquals("@Sh", draft().string)
        val searches = mac.asked("projects.searchEntries").size
        type("@Sh and some more words")
        turn(350)
        assertEquals("Back ends autocomplete across spaces", searches, mac.asked("projects.searchEntries").size)
        type("@Design")
        assertEquals("replacing a chip keeps the new mention intact", "@Design", draft().string)
        until("a replacement starts a fresh search") { canTap("Design Notes.md") }
    }
}
