package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SeenPicture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LostPictureTest {
    @Test
    fun `only a missing file is gone, not a project the computer can't place`() {
        fun gone(tag: String?) = RpcException("assets.createUrl", tag, "No", null).saysGone
        assertTrue(gone("AssetWorkspaceAssetNotFoundError"))
        assertTrue(gone("AssetAttachmentNotFoundError"))
        assertFalse(gone("AssetWorkspaceContextNotFoundError"))
        assertFalse(gone("ThreadNotFoundError"))
        assertFalse(gone("AssetWorkspaceAssetInspectionError"))
        assertFalse(gone(null))
    }

    @Test
    fun `an inline load can precede indexing but must match the file and chat`() = runTest {
        val path = "/tmp/sample.png"
        val file = SeenPicture(PictureSource.File("t", path), "sample.png", "one", 1, 1, "m", "r")
        val seen = MutableStateFlow(listOf(file.copy(source = PictureSource.File("other", path))))
        val pending = async(start = CoroutineStart.UNDISPATCHED) { seen.displayedFile("t", path) }
        assertFalse(pending.isCompleted)
        seen.value += file
        assertEquals(file, pending.await())
        assertEquals(null, seen.displayedFile("t", "/tmp/unrelated.png"))
        assertEquals(0, seen.subscriptionCount.value)
    }

    @Test
    fun `only recent file views from this run of this chat are candidates for a private copy`() {
        fun picture(id: String) = SeenPicture(PictureSource.File("t", "/tmp/$id.png"), "$id.png", id, 1, 1, "m", "r")
        val item = picture("last")
        val skip = listOf(
            item.copy(source = PictureSource.File("child", "/tmp/elsewhere.png")), item.copy(run = "older"),
            item.copy(shown = true), item.copy(film = true), item.copy(guess = true),
            item.copy(source = PictureSource.Web("https://example.test/a.png")),
            item.copy(source = PictureSource.Sent("id", "a.png", "image/png")),
            item.copy(source = PictureSource.Output("t", "last", 0)),
        )
        val many = (1..20).map { picture(it.toString()) }
        assertEquals(many.takeLast(12).asReversed(), recentFiles(many + skip, "t", "r").toList())
        val budget = PreviewBudget(20)
        budget.spend(12)
        assertEquals(8L, budget.remaining)
        budget.spend(15)
        assertEquals(0L, budget.remaining)
    }

    @Test
    fun `a whole failed batch leaves one retry without hiding a successful batch or a file that returns`() {
        fun picture(id: String, moment: String, order: Long) = WallPicture(
            ThreadKey("mac", "t"), SeenPicture(PictureSource.File("t", "/tmp/$id.png"), "$id.png", id, order, order, moment, "run", size = MediaSize(1080, 2400)),
        )
        val batch = listOf(picture("one", "first", 1), picture("two", "first", 2), picture("three", "second", 3))
        val layout = WallLayout({ null })
        fun wall(lost: Set<String>) = layout.ofChat(batch.map { it.copy(lost = it.picture.entry in lost) }, emptyMap(), WallRoom(1000, 10, 300))
        wall(emptySet()).items.filterIsInstance<WallItem.Row>().flatMap { it.tiles }.forEach(layout::seen)
        assertEquals(3, wall(setOf("one")).pictures.size)
        val missing = wall(setOf("one", "two"))
        assertEquals(2, missing.items.filterIsInstance<WallItem.Lost>().single().count)
        assertEquals(listOf("three"), missing.pictures.map { it.picture.entry })
        assertEquals(setOf("one", "three"), wall(setOf("two")).pictures.mapTo(HashSet()) { it.picture.entry })
    }

    @Test
    fun `one that is asked for again gets its place back while its neighbours are on screen`() {
        fun picture(id: String, at: Long, lost: Boolean) = WallPicture(
            ThreadKey("mac", "t"), SeenPicture(PictureSource.File("t", "/tmp/$id.png"), "$id.png", id, at, at, id, "r", shown = true, size = MediaSize(1080, 2400)), lost,
        )
        val layout = WallLayout({ null })
        val room = WallRoom(1_000, 10, 300)
        val here = picture("here", 1, lost = false)
        val first = layout.ofChat(listOf(here, picture("gone", 2, lost = true)), emptyMap(), room)
        layout.seen(first.items.filterIsInstance<WallItem.Row>().first().tiles.first())
        val line = first.items.filterIsInstance<WallItem.Lost>().single()
        assertEquals(listOf("gone"), line.pictures.map { it.picture.entry })
        layout.again(line.pictures)
        val after = layout.ofChat(listOf(here, picture("gone", 2, lost = false)), emptyMap(), room)
        assertTrue(after.items.none { it is WallItem.Lost })
        assertEquals(setOf("here", "gone"), after.pictures.mapTo(HashSet()) { it.picture.entry })
    }
}
