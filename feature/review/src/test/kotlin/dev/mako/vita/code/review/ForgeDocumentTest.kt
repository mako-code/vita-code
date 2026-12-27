package dev.mako.vita.code.review

import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.review.Forge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgeDocumentTest {
    private val place = ForgePlace("e", Forge.GitHub, "https://github.com/acme/web/pull/7", "/Users/sam/web", "acme/web")
    private fun spans(text: String) = forgeDocument(text, place).blocks.filterIsInstance<MdBlock.Paragraph>().flatMap { it.text }

    @Test
    fun `a path is only text, since the file may be another one here`() {
        val source = "Moves src/cart/Total.kt:12 and `src/cart/Total.kt` to ./lib/Total.kt, see #3"
        val spans = spans(source)
        assertEquals(source.replace("`", ""), spans.joinToString("") { it.text })
        assertEquals(listOf("https://github.com/acme/web/issues/3"), spans.mapNotNull { it.link })
    }

    @Test
    fun `pictures and links written for the page keep their place on it`() {
        assertEquals(listOf("https://github.com/acme/web/blob/abc/shot.png?raw=true"), forgeDocument("![Shot](../blob/abc/shot.png?raw=true)", place).media.map { it.url })
        assertEquals("the reader can touch it", listOf("../issues/3"), spans("See [the other](../issues/3).").mapNotNull { it.link })
    }

    @Test
    fun `signing uses the code host rather than a mention in the path or an address prefix`() {
        val own = place.copy(url = "https://git.example:8443/org/repo/-/merge_requests/2")
        assertTrue(own.signs("https://git.example:8443/avatar"))
        assertTrue(place.signs("https://private-user-images.githubusercontent.com/1/2.png"))
        assertTrue(place.signs("https://github.com/user-attachments/assets/1"))
        assertFalse(own.signs("https://git.example/avatar"))
        assertFalse(place.signs("https://github.com.example/icon.png"))
        assertFalse(place.signs("https://pictures.example/?src=github.com"))
        assertFalse(place.signs("https://pictures.example/gitlab.png"))
        assertFalse(place.signs("https://github.com@other.example/avatar"))
        assertFalse(place.copy(workspaceRoot = null).signs("https://github.com/any"))
    }
}
