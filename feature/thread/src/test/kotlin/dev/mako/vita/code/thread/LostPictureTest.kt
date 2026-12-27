package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SeenPicture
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
        assertFalse(gone("AssetWorkspaceAssetInspectionError"))
        assertFalse(gone(null))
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
