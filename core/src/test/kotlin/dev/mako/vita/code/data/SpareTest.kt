package dev.mako.vita.code.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpareTest {
    @Test fun `previews share at most one eighth of each heap, up to 32 MiB`() {
        val mb = 1024L * 1024
        for (size in listOf(64, 96, 128, 192, 256, 512, 1024)) {
            val total = Spare.Pictures.entries.sumOf { it.bytes(size * mb) }
            assertTrue("$size MiB heap", total in 1..minOf(32 * mb, size * mb / 8))
        }
    }

    @Test fun `a large preview does not evict other rows and Android can reclaim everything`() {
        val items = Spare.Cache<String, Long>(100, 4) { _, bytes -> bytes }
        for (i in 1..5) items.put("$i", 1)
        assertNull(items["1"])
        assertEquals(1L, items["2"])
        items.put("large", 50)
        assertEquals(1L, items["2"])
        assertNull(items["3"])
        items.put("huge", Long.MAX_VALUE)
        assertNull(items["huge"])
        assertEquals(50L, items["large"])
        Spare.drop()
        assertNull(items["large"])
        assertNull(items["2"])
    }
}
