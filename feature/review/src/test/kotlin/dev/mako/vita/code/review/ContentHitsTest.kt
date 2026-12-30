package dev.mako.vita.code.review

import dev.mako.vita.code.review.file.ContentHits
import dev.mako.vita.protocol.review.ContentMatch
import dev.mako.vita.protocol.review.ContentMatches
import dev.mako.vita.protocol.review.MatchRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a search inside the files has found. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ContentHitsTest {
    private val first = ContentMatch("src/shop.js", 4, "  const price = 3", listOf(MatchRange(8, 13)))
    private val second = ContentMatch("src/shop.js", 19, "  return price * count", listOf(MatchRange(9, 14)))
    private val other = ContentMatch("README.md", 2, "The price is a test.", listOf(MatchRange(4, 9)))

    @Test
    fun `lines stand under their file, and a touch opens that line`() = OnePage().use { page ->
        val opened = ArrayList<ContentMatch>()
        page.show { ContentHits(ContentMatches(listOf(first, second, other))) { match, _ -> opened += match } }
        page.until { "return price * count" in page.words() }
        val words = page.words()
        assertEquals("a file is named once", 1, words.count { "shop.js" in it })
        assertTrue(words.indexOf("4") < words.indexOf("19") && words.indexOf("19") < words.indexOfFirst { "README.md" in it })
        page.tap("return price * count")
        page.frames()
        assertEquals(listOf(second), opened)
        assertFalse("everything is here", words.any { "first" in it.lowercase() })
    }

    @Test
    fun `it says when there is more than it shows`() = OnePage().use { page ->
        val note = page.app.getString(R.string.review_matches_cut)
        page.show { ContentHits(ContentMatches(listOf(first), truncated = true)) { _, _ -> } }
        page.until { note in page.words() }
        assertTrue(note in page.words())
    }
}
