package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Back closes what was opened from a search first, and the search stays as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchBackTest {
    /** A search kept in another tab cannot swallow Back on Home. */
    private fun Phone.checkReviewTabs() {
        for ((link, label) in listOf("issues" to "Search issues", "pull-requests" to "Search pull requests")) {
            follow("vitacode://$link")
            until(label) { hears(label) }
            tap(label)
            until("search") { hears("Close search") }
            follow("vitacode://home")
            turn(900)
            assertTrue(on("Home"))
            assertFalse("a hidden $link search still takes Back", activity.onBackPressedDispatcher.hasEnabledCallbacks())
            follow("vitacode://$link")
            until("search preserved") { hears("Close search") }
            back()
            assertFalse(hears("Close search"))
            assertTrue(hears(label))
        }
    }

    @Test
    fun `back from a found thread leads to what was found`() = StandInMac().use { mac ->
        listOf("Refund the shoes", "Stock of the shoes").forEachIndexed { index, title -> mac.thread("t$index", """{"title":"$title"}""", StandInMac.Finished.let { "{$it}" }) }
        val phone = Phone()
        phone.join(mac)
        phone.until("the list") { phone.hears("Refund the shoes") }
        phone.tap("Search threads")
        phone.type("refund")
        phone.until("only what was found") { phone.hears("Refund the shoes") && !phone.hears("Stock of the shoes") }
        val row = phone.spoken().first { it.startsWith("Refund the shoes") }
        fun found() = phone.hears("Cancel") && row in phone.spoken() && !phone.hears("Stock of the shoes")
        assertTrue(found())
        // Once when it lies there whole, and once while it still opens.
        for (wait in listOf(1_500L, 60L)) {
            phone.tap(row, wait)
            if (wait > 1_000) assertFalse("the thread is in front", found())
            phone.back(1_500)
            assertTrue("after $wait ms: ${phone.spoken()}", found())
        }
        phone.back(800)
        assertTrue("and then the search closes", !phone.hears("Cancel") && phone.hears("Stock of the shoes"))
        phone.checkReviewTabs()
        phone.end()
    }
}
