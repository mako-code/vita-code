package dev.mako.vita.code.thread

import org.junit.Assert.assertTrue
import org.junit.Test

class PictureCompareBugsTest : GalleryScene() {
    @Test fun `close and back fade out just the comparison`() = with(stage()) {
        shop(); chat(); scroll(900f)
        tap(words().first { it.startsWith("after.png") })
        for (back in listOf(false, true)) {
            tap("Compare")
            if (back) goBack(wait = 0) else tap("Close", wait = 0)
            repeat(5) { frame() }
            assertTrue("Line between before and after" in words())
            goBack()
            assertTrue("Compare" in words() && "Line between before and after" !in words())
        }
        shot("after-comparison")
    }
}
