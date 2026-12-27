package dev.mako.vita.protocol

import dev.mako.vita.protocol.CatchUp.Change
import dev.mako.vita.protocol.CatchUp.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchUpTest {
    private val good = """
        Now: The list no longer stutters, and all tests pass.
        Asks: Commit to main or open a pull request?
        Changed: ui/ThreadList.kt | each row keeps its own state
        Changed: Scrolling | no late frames
        Next: Open a pull request | Open a pull request with this, and put `a | b` into it.
        Next: Commit to main | Commit this to main.
    """.trimIndent()
    private val read = CatchUp(
        "The list no longer stutters, and all tests pass.", "Commit to main or open a pull request?",
        listOf(Change("ui/ThreadList.kt", "each row keeps its own state"), Change("Scrolling", "no late frames")),
        listOf(Step("Open a pull request", "Open a pull request with this, and put `a | b` into it."), Step("Commit to main", "Commit this to main.")),
    )

    private fun all(text: String) = CatchUp.read(text, complete = true)
    private fun cut(text: String) = CatchUp.read(text, complete = false)

    @Test fun `a good answer has its three things`() = assertEquals(read, all(good))

    @Test fun `the order of the lines does not matter`() {
        assertEquals(read, all(good.lines().sortedBy { "Next Changed Asks Now".indexOf(it.substringBefore(':')) }.joinToString("\n\n")))
    }

    @Test fun `while it is written nothing is shown that will change or go again`() {
        var before = CatchUp.Nothing
        for (end in 0..good.length) {
            val now = cut(good.take(end))
            assertEquals("nothing unread at $end", "", now.rest)
            assertTrue("$end: ${now.now}", now.now.startsWith(before.now))
            assertTrue("a step is whole or not there at $end", now.next == read.next.take(now.next.size))
            assertTrue(now.changed.size >= before.changed.size && now.changed.zip(read.changed).all { (has, gets) -> has.name == gets.name && gets.what.startsWith(has.what) })
            before = now
        }
        assertEquals("the last line waits for its end", 1, before.next.size)
        assertEquals("no half words", "The list no longer", cut("Now: The list no longer stut").now)
        assertEquals("", cut("Now").rest)
        assertEquals("Without spaces it can't tell words apart", "列表不再卡顿，所有测试都已通过，代理正在等待您确认是否可以提交到主分支", cut("Now: 列表不再卡顿，所有测试都已通过，代理正在等待您确认是否可以提交到主分支").now)
    }

    @Test fun `an answer that broke off keeps what it had`() {
        val broken = all(good.substringBefore(" with this"))
        assertEquals(read.changed, broken.changed)
        assertEquals(listOf(Step("Open a pull request", "Open a pull request")), broken.next)
    }

    @Test fun `too much is cut to what fits`() {
        val long = all("Now: " + "It did one more thing here. ".repeat(60) + "\n" + (1..9).joinToString("\n") { "Changed: File$it.kt | changed\nNext: Do $it | Please do $it." })
        assertTrue(long.now.length <= 420 && long.now.endsWith("here."))
        assertEquals((1..5).map { "File$it.kt" }, long.changed.map { it.name })
        assertEquals(listOf("Do 1", "Do 2", "Do 3"), long.next.map { it.words })
        assertTrue(all("Now: " + "x".repeat(900)).now.length <= 420)
        assertTrue(all("Changed: A.kt | " + "word ".repeat(200)).changed.single().what.length <= 160)
    }

    @Test fun `the habits of models are read too`() {
        val text = """
            ## What changed:
            - **`Cart.kt`**: rounds once
            * Checkout — asks before it pays
            **Now:** It is done.
            It waits for you.
            **Next:**
            1. Run the tests | "Run the tests and show me the output."
            2. Ship it
            Asks: none
        """.trimIndent()
        val found = all(text)
        assertEquals(listOf(Change("Cart.kt", "rounds once"), Change("Checkout", "asks before it pays")), found.changed)
        assertEquals("It is done.", found.now)
        assertEquals("what has no label stays readable", "It waits for you.", found.rest)
        assertEquals(listOf(Step("Run the tests", "Run the tests and show me the output."), Step("Ship it", "Ship it")), found.next)
        assertNull(found.asks)
        assertEquals("__init__.py", all("Changed: `pkg/__init__.py` | new").changed.single().name?.substringAfterLast('/'))
    }

    @Test fun `what is no such answer is shown as it is`() {
        assertEquals(CatchUp(rest = "I could not find a chat.\nPlease try again."), all("I could not find a chat.\n\nPlease try again."))
        assertEquals("I could not find a", cut("I could not find a chat.").rest)
        assertTrue(all("").empty && all("```\n```").empty)
    }

    @Test fun `a name leads to a changed file only when it can mean one`() {
        val files = listOf("app/src/ThreadList.kt", "app/src/Main.kt", "core/src/Main.kt", "Makefile.am")
        assertEquals("app/src/ThreadList.kt", CatchUp.file("ThreadList.kt", files))
        assertEquals("app/src/ThreadList.kt", CatchUp.file("./src/ThreadList.kt:120", files))
        assertEquals("core/src/Main.kt", CatchUp.file("/Users/sam/shop/core/src/Main.kt", files))
        assertNull("could be two", CatchUp.file("Main.kt", files))
        assertNull(CatchUp.file("List.kt", files))
        assertNull(CatchUp.file("Scrolling", files))
        assertNull(CatchUp.file(null, files))
    }

    @Test fun `the prompt asks for what is read here`() {
        val example = WritingPrompts.catchUp("a", "b", "c").whole.substringAfter("<example>\n").substringBefore("\n</example>")
        val shown = all(example)
        assertTrue(shown.now.isNotEmpty() && shown.asks != null && shown.rest.isEmpty())
        assertEquals(2, shown.changed.size)
        assertEquals(2, shown.next.size)
    }
}
