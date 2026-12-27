package dev.mako.vita.code.data

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadRowLayoutTest {
    @Test
    fun `nothing stored is the standard rows, and an own layout reads back the same, even one that is just like them`() {
        assertEquals(ThreadRowLayout.Default, ThreadRowLayout.resolve(emptyMap()))
        assertTrue(ThreadRowLayout.Default.stored().isNotEmpty())
        assertEquals(ThreadRowLayout.Default, ThreadRowLayout.resolve(ThreadRowLayout.Default.stored()))
        val own = ThreadRowLayout.Default.move("time", RowLine.Bottom, 1).withForm("title", "truncate").addSpacer(RowLine.Top)
        assertEquals(own.stored(), ThreadRowLayout.resolve(own.stored()).stored())
        assertEquals("truncate", own[RowLine.Top].first { it.item == RowItem.Title }.form)
    }

    @Test
    fun `a stored layout loses what is unknown or doubled and gains what it never named`() {
        val layout = ThreadRowLayout.resolve(mapOf("top" to listOf("time", "weather", "time"), "hidden" to listOf("title:odd")))
        assertEquals(RowItem.Time, layout[RowLine.Top].first().item)
        val items = RowLine.entries.flatMap { layout[it] }.map { it.item }
        assertEquals((RowItem.entries - RowItem.Spacer).toSet(), items.toSet())
        assertEquals("each item once", items.size, items.distinct().size)
        assertTrue("the title is never hidden", layout[RowLine.Hidden].none { it.item == RowItem.Title })
    }

    @Test
    fun `the title cannot be hidden and a hidden spacer is gone`() {
        assertEquals(ThreadRowLayout.Default, ThreadRowLayout.Default.move("title", RowLine.Hidden, 0))
        assertEquals(0, ThreadRowLayout.Default.move("spacer-0", RowLine.Hidden, 0).spacers)
    }

    @Test
    fun `an agent's layout wins only when it is newer than this device's change`() {
        fun server(at: String) = WireJson.parseToJsonElement("""{"defaultSidebarRowLayoutSetAt":"$at","defaultSidebarRowLayout":{"top":["title"]}}""").obj()!!
        val all = listOf(server("2026-12-01T00:00:00.000Z"), server("2026-12-03T00:00:00.000Z"))
        assertEquals("2026-12-03T00:00:00.000Z", ThreadRowLayout.newestFromAgents(all, "2026-12-02T00:00:00.000Z")?.second)
        assertNull(ThreadRowLayout.newestFromAgents(all, "2026-12-04T00:00:00.000Z"))
    }
}
