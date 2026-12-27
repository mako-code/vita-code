package dev.mako.vita.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenPicturesTest {
    private var clock = 0L

    private fun item(type: String, id: String = "i${clock + 1}", change: TurnItem.() -> TurnItem = { this }): TimelineRow {
        clock++
        val item = TurnItem(id = id, type = type, threadId = "t", runId = "r", ordinal = clock, status = "completed", updatedAt = clock * 1_000).change()
        return TimelineRow(visibility = "local", sourceThreadId = "t", sourceItemId = id, item = item)
    }

    private fun says(text: String, change: TurnItem.() -> TurnItem = { this }) = item("assistant_message") { copy(text = text).change() }
    private fun looks(path: String, size: MediaSize? = MediaSize(1080, 2400)) = item("dynamic_tool") { copy(toolName = "Read", viewedImagePath = path, viewedImageDimensions = size) }
    private fun find(vararg rows: TimelineRow) = ThreadState(rows = rows.toList()).seenPictures("t", "/work/shop")

    @Test
    fun `what an agent looked at has the words it said before`() {
        val found = find(says("The dialog is done.\n\nNow I check the settings page:"), looks("/tmp/settings.png")).single()
        assertEquals("Now I check the settings page", found.said)
        assertEquals(PictureSource.File("t", "/tmp/settings.png"), found.source)
        assertEquals(MediaSize(1080, 2400), found.size)
        assertTrue(!found.shown)
    }

    @Test
    fun `with nothing said before, the next words count`() {
        assertEquals("The button is cut off.", find(item("user_message"), looks("/tmp/a.png"), says("The button is cut off.")).single().said)
    }

    @Test
    fun `an answer shows pictures, films, links and pairs in a table`() {
        val text = "Here is the page.\n\n![Dark theme, wide](shots/dark.png)\n\n![](/tmp/run.mp4)\n\nAlso [the log](/tmp/log.txt) and [phone.png](/tmp/phone.png).\n\n| Before | After |\n| --- | --- |\n| ![](/tmp/b.png) | ![](/tmp/a.png) |"
        val found = find(says(text) { copy(mediaSizes = mapOf("shots/dark.png" to MediaSize(1600, 900))) })
        assertEquals(listOf("dark.png", "run.mp4", "phone.png", "b.png", "a.png"), found.map { it.name })
        assertEquals(listOf("Dark theme, wide", "Here is the page.", "Here is the page.", "Also the log and phone.png.", "Also the log and phone.png."), found.map { it.said })
        assertEquals(listOf(null, null, null, "Before", "After"), found.map { it.label })
        assertEquals(listOf(false, true, false, false, false), found.map { it.film })
        assertEquals(MediaSize(1600, 900), found[0].size)
        assertEquals(PictureSource.File("t", "/work/shop/shots/dark.png", hostOnly = true), found[0].source)
        assertTrue(found.all { it.shown })
    }

    @Test
    fun `icons, small files and what the user sent are left out`() {
        val asks = item("user_message") { copy(attachments = listOf(Attachment("image", "sent-77", "mine.png", "image/png"))) }
        val found = find(asks, looks("/w/res/drawable/x.png"), looks("/w/logo.svg"), looks("/tmp/dot.png", MediaSize(64, 64)), looks("/data/attachments/sent-77.png"), looks("/tmp/real.png"))
        assertEquals(listOf("real.png"), found.map { it.name })
    }

    @Test
    fun `tools that take pictures are asked, others are not`() {
        fun tool(name: String, image: Boolean? = null) = item("dynamic_tool") { copy(toolName = name, outputOmitted = true, input = buildJsonObject { image?.let { put("includeImage", it) } }) }
        val found = find(tool("mcp__t3-code__device_screenshot", null), tool("mcp__t3-code__preview_snapshot", false), tool("mcp__t3-code__preview_snapshot", true), tool("browser_take_screenshot"), tool("mcp__screenshot-server__list_files"))
        assertEquals(3, found.size)
        assertTrue(found.all { it.guess && it.source is PictureSource.Output })
    }

    @Test
    fun `a file written again is there once, where it was shown`() {
        val found = find(looks("/tmp/a.png"), says("One more."), looks("/tmp/a.png"), says("Done.\n\n![The new dialog](/tmp/a.png)"), looks("/tmp/a.png"))
        assertEquals("The new dialog", found.single().said)
        assertTrue(found.single().shown)
    }

    @Test
    fun `what was known of parts not loaded now stays`() {
        val old = find(looks("/tmp/old.png"))
        val fold = item("command_execution") { copy(deferredWork = DeferredWork("c", 200, 40)) }
        val inFold = old.single().copy(entry = "f", ordinal = 20, source = PictureSource.File("t", "/tmp/fold.png"))
        val gone = old.single().copy(entry = "g", ordinal = 45, source = PictureSource.File("t", "/tmp/undone.png"))
        clock = 50
        val state = ThreadState(rows = listOf(fold, looks("/tmp/new.png")), partial = true)
        assertEquals(listOf("old.png", "/tmp/fold.png", "new.png"), mergePictures(old + inFold + gone, state, "t", null).map { if (it.entry == "f") "/tmp/fold.png" else it.name })
        val whole = state.copy(partial = false, rows = state.rows.drop(1))
        assertEquals(listOf("new.png"), mergePictures(old + inFold + gone, whole, "t", null).map { it.name })
    }

    @Test
    fun `what the computer said of a tool's picture stays when the thread goes on`() {
        val rows = List(4) { item("dynamic_tool") { copy(toolName = "device_screenshot", outputOmitted = true) } }
        val state = ThreadState(rows = rows)
        val (sized, plain, none, open) = state.seenPictures("t", null)
        val known = listOf(sized.copy(size = MediaSize(1080, 2400), guess = false), plain.copy(guess = false), none.copy(size = MediaSize(0, 0)), open)
        val next = mergePictures(known, state.copy(rows = rows + says("Done.")), "t", null)
        assertEquals("a picture, one of unknown size, none at all, and one not asked for yet", listOf(false, false, true, true), next.map { it.guess })
        assertEquals(known.map { it.size }, next.map { it.size })
    }

    @Test
    fun `the news of a turn takes what its answer showed last, else what a tool took`() {
        fun tell(vararg rows: TimelineRow) = ThreadState(rows = rows.toList()).picturesToTell("t", "/work/shop", "r").map { it.name.ifEmpty { "tool" } }
        fun shot(run: String = "r") = item("dynamic_tool") { copy(runId = run, toolName = "device_screenshot", outputOmitted = true) }
        assertEquals(listOf("b.png", "a.png"), tell(shot(), says("![](/tmp/a.png)\n\n![](/tmp/b.png)"), shot()))
        assertEquals("none was shown", listOf("tool"), tell(shot(), looks("/tmp/looked.png"), says("Done.")))
        assertEquals("only looked at", emptyList<String>(), tell(looks("/work/shop/logo.png"), says("Done.")))
        assertEquals("the turn before", emptyList<String>(), tell(shot("q"), says("![](/tmp/old.png)") { copy(runId = "q") }, says("Done.")))
        assertEquals("another host", emptyList<String>(), tell(says("![](https://pictures.example.org/a.png)")))
        assertEquals("the user's own", emptyList<String>(), tell(says("![](/data/userdata/attachments/one.png)")))
        assertEquals("an icon", emptyList<String>(), tell(says("![](/tmp/dot.png)") { copy(mediaSizes = mapOf("/tmp/dot.png" to MediaSize(32, 32))) }))
        assertEquals("no more than three are tried", 3, tell(says((1..5).joinToString("\n\n") { "![](/tmp/$it.png)" })).size)
    }

    private fun series(count: Int, moment: String = "m", size: MediaSize? = MediaSize(1080, 2400), shown: Boolean = false, name: String = "step") = (1..count).map {
        clock++
        SeenPicture(PictureSource.File("t", "/tmp/$name-$it.png"), "$name-$it.png", "e$clock", clock, clock, moment, "r", shown = shown, size = size)
    }

    @Test
    fun `many equal steps of one moment lie on one pile`() {
        val moment = pictureMoments(series(10)).single()
        assertEquals(10, moment.piles.single().pictures.size)
        assertEquals("step-10.png", moment.piles.single().top.name)
        assertEquals(3, pictureMoments(series(3)).single().piles.size)
        assertEquals("shown ones are never hidden", 6, pictureMoments(series(6, shown = true)).single().piles.size)
        assertEquals("nothing is known of their size", 6, pictureMoments(series(6, size = null)).single().piles.size)
    }

    @Test
    fun `pictures known to look alike are piled across moments, different ones are not`() {
        val all = (1..6).flatMap { series(1, "m$it") }
        assertEquals(6, pictureMoments(all).size)
        assertEquals(1, pictureMoments(all) { _, _ -> true }.size)
        assertEquals(5, pictureMoments(series(5)) { _, _ -> false }.single().piles.size)
    }

    @Test
    fun `moments run from the newest back, and within one as it is read`() {
        val moments = pictureMoments(series(2, "a", name = "a") + series(2, "b", name = "b"))
        assertEquals(listOf("b", "a"), moments.map { it.id })
        assertEquals(listOf("b-1.png", "b-2.png"), moments[0].piles.map { it.top.name })
    }

    @Test
    fun `a picture is compared with its like`() {
        val home = series(1, name = "home")
        val steps = series(2)
        val other = series(1, name = "zoo")
        assertEquals("step-1.png", earlierOf(steps[1], home + steps + other)!!.name)
        assertEquals("step-2.png", earlierOf(other[0], home + steps + other)!!.name)
        assertNull(earlierOf(home[0], home + steps + other))
        assertNull(earlierOf(series(1, size = MediaSize(5, 5), name = "x")[0], home + steps))
    }

    @Test
    fun `rows fill the width in true proportions`() {
        val phones = wallRows(List(10) { 0.45f }, 388f, 6f, 210f)
        for (row in phones.dropLast(1)) assertEquals(388f, row.widths.sum() + 6f * (row.widths.size - 1), 0.5f)
        assertTrue(phones.all { row -> row.widths.all { it / row.height in 0.449f..0.451f } })
        assertEquals((0 until 10).toList(), phones.flatMap { row -> row.widths.indices.map { row.first + it } })
        assertEquals("one wide picture fills the width", 388f, wallRows(listOf(16f / 9), 388f, 6f, 210f).single().widths.single(), 0.5f)
        assertTrue("one phone is not blown up", wallRows(listOf(0.45f), 388f, 6f, 210f).single().height <= 210f * 1.35f)
        assertEquals("a page of ten screens is cut", 0.42f, wallRows(listOf(0.05f), 388f, 6f, 210f).single().let { it.widths[0] / it.height }, 0.001f)
        assertTrue(wallRows(List(500) { listOf(null, 0.45f, 1.78f, 0.1f, 9f)[it % 5] }, 800f, 6f, 210f).all { it.height in 90f..290f })
    }
}
