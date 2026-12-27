package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
class PictureCaptionBugsTest : GalleryScene() {
    @Test fun `a long error scrolls above the picture actions`() = with(stage(font = 2f)) {
        show(shells(), checkout().state())
        val picture = SeenPicture(PictureSource.File("t", "/page.png"), "page.png", "p", 1, 1, "m", said = "The new page")
        val copy = PictureCopy(graph, ThreadKey(host.environmentId, "t"), picture)
        val note = PictureNote(host, "Page", copy, null) {}
        val image = GalleryImage("page.png", file = Shots.chart("chart", 190f)).also { it.note = note }
        val call = GalleryCall(listOf(image), 0, null)
        over = { GalleryView(host, call) }
        until { "Save" in it }
        note.trouble = "The original picture could not be loaded. ".repeat(120)
        turn(800)
        shot("picture-error")
        val actions = listOf("Save", "Share").map { places(it).last() }
        assertTrue(actions.all { it.height > 0 && it.bottom <= root.height })
        assertTrue(places("The new page").last().height == 0f)
        scroll(50_000f)
        shot("picture-caption")
        assertTrue(places("The new page").last().height > 0)
        assertTrue(actions == listOf("Save", "Share").map { places(it).last() })
    }
}
