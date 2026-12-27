package dev.mako.vita.code.thread

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedRetryBugsTest : GalleryScene() {
    @Test fun `the inline action below missing output retries the request`() = with(stage()) {
        val line = linkedItem(""""type":"command_execution","input":"make","outputOmitted":true""")
        until { "make" in it }
        tap("make")
        val requests = line.asked("peerLinks.threadItem")
        requests.forEach { line.refuse(it, "Offline") }
        until { "Try again" in it }
        turn(500)
        shot("linked-retry")
        val label = places("Try again").last()
        val screen = seen()
        val y = label.center.y.toInt()
        assertEquals(screen.getPixel(0, y), screen.getPixel((label.left - 4 * root.resources.displayMetrics.density).toInt(), y))
        tap("Try again")
        assertTrue(line.asked("peerLinks.threadItem").size > requests.size)
    }
}
