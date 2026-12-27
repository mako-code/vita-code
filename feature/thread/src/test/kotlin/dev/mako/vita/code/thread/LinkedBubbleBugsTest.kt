package dev.mako.vita.code.thread

import org.junit.Assert.assertNotEquals
import org.junit.Test

class LinkedBubbleBugsTest : GalleryScene() {
    @Test fun `a sent message has a smaller corner at the lower end`() = with(stage()) {
        linkedItem(""""type":"user_message","messageId":"m","text":"Please check the page"""")
        until { "Please check the page" in it }
        turn(500)
        shot("linked-bubble")
        val text = places("Please check the page").last()
        val density = root.resources.displayMetrics.density
        val screen = seen()
        // Four dp inside the right edge, only the smaller corner reaches this far.
        val x = (text.right + 12 * density).toInt()
        assertNotEquals(screen.getPixel(x, (text.top - 7 * density).toInt()), screen.getPixel(x, (text.bottom + 7 * density).toInt()))
    }
}
