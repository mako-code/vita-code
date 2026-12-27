package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryBugsTest : GalleryScene() {
    @Test fun `a long history yields the latest page in order and the full remaining count`() = with(stage()) {
        val shell = shells()
        val now = System.currentTimeMillis()
        val sample = shell.threads.getValue("t")
        val threads = (0 until 10_000).associate { n ->
            val id = "chat-$n"
            val day = (n * 17L % 31) * 86_400_000
            id to sample.copy(id = id, archivedAt = now.takeIf { n % 11 == 0 }, latestRunCompletedAt = now - day)
        }
        show(shell.copy(threads = threads), checkout().state())
        val shelf = PictureShelf.of(graph)
        val visible = threads.values.filter { it.archivedAt == null }.sortedByDescending { it.latestRunCompletedAt }
        val computers = listOf(host.connection)
        runBlocking {
            val total = shelf.unread(computers, recent = false)
            assertEquals(visible.size, total.count)
            assertTrue(total.next.isEmpty())
            val latest = shelf.unread(computers, recent = true, most = 12)
            assertEquals(visible.count { now - it.latestRunCompletedAt!! < 14 * 86_400_000L }, latest.count)
            assertEquals(visible.take(12), latest.next.map { it.second })
            assertEquals(visible.take(24), shelf.unread(computers, recent = false, most = 24).next.map { it.second })
        }
    }

    @Test fun `two chats with the same attachment and entry ids have independent thumbnails`() = with(stage()) {
        show(shells(), checkout().state())
        val picture = SeenPicture(PictureSource.Sent("a", "shot.png", "image/png"), "shot.png", "entry", 1, 1, "m")
        fun copy(chat: String) = PictureCopy(graph, ThreadKey(host.environmentId, chat), picture)
        val first = copy("t")
        val second = copy("other")
        assertNotEquals(first.file, second.file)
        assertNotEquals(first.name, second.name)
        assertNotEquals(first, second)
        assertEquals(first, copy("t"))
    }

    @Test fun `a phone screenshot in Now has room for a tap`() = with(stage()) {
        val script = Script().apply {
            turn("Show the screen")
            looked("/tmp/portrait.png", 1080, 2400)
            done()
        }
        show(shells(), script.state())
        photographed(script)
        over = { NowPictures(host, 24.dp, { it() }) { rows -> Column { rows() } } }
        until { all -> all.any { it.startsWith("portrait.png,") } }
        val tile = places(words().first { it.startsWith("portrait.png,") }).last()
        assertTrue("The tile is ${tile.width}px wide", tile.width >= 48 * root.resources.displayMetrics.density)
    }
}
