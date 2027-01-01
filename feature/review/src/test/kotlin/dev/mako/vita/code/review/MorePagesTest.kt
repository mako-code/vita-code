package dev.mako.vita.code.review

import android.app.Application
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MorePagesTest {
    private val host = mutableMapOf("1" to (listOf("a", "b") to "2"), "2" to (listOf("c") to "3"), "3" to (listOf("d") to null))
    private val read: suspend (String) -> Pair<List<String>, String?> = { host.getValue(it) }

    @Test
    fun `replies from a later page say what they say now after the conversation was read again`() = runBlocking {
        val more = MorePages<String>()
        more.renew("1", read)
        assertEquals("nothing is read before somebody asks", emptyList<List<String>>() to "1", more.pages to more.cursor)
        more.more(read)
        more.more(read)
        host["2"] = listOf("c, edited") to "3"
        more.renew("1", read)
        assertEquals(listOf(listOf("a", "b"), listOf("c, edited")) to "3", more.pages to more.cursor)
        more.more(read)
        assertEquals(null, more.cursor)
        more.more(read)
        assertEquals("the end is the end", 3, more.pages.size)
    }

    @Test
    fun `replies stay when they cannot be read again, and go when the host has fewer`() = runBlocking {
        val more = MorePages<String>()
        more.renew("1", read)
        more.more(read)
        more.more(read)
        runCatching { more.renew("1") { if (it == "2") throw IOException("lost") else read(it) } }
        assertFalse("readable but no longer safe to quote", more.current)
        assertEquals(null, more.findCurrent { it == "c" })
        assertEquals(listOf(listOf("a", "b"), listOf("c")) to "3", more.pages to more.cursor)
        host["1"] = listOf("a") to null
        more.renew("1", read)
        assertTrue(more.current)
        assertEquals("a", more.findCurrent { it == "a" })
        assertEquals(listOf(listOf("a")) to null, more.pages to more.cursor)
    }

    @Test fun `seeking a quoted reply stops on the right page or a repeated cursor`() = runBlocking {
        val more = MorePages<String>()
        more.renew("1", read)
        more.seek(read) { it == "c" }
        assertEquals("c", more.findCurrent { it == "c" })
        assertEquals("3", more.cursor)
        host["3"] = listOf("d") to "3"
        more.seek(read) { it == "gone" }
        assertEquals(3, more.pages.size)
        assertEquals("3", more.cursor)
    }
}
