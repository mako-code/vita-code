package dev.mako.vita.code.thread

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlPageTest {
    @Test fun `a page the agent made stays at its own address`() {
        val home = "https://tower.example:3773/api/assets/abc/page.html?sig=1"
        assertFalse(pageLeft(home, home))
        assertFalse("Its own colors and places are part of it", pageLeft(home, "$home#theme=dark"))
        // A form that posts gets here without the question a link is asked.
        for (other in listOf("https://evil.example/collect", "https://tower.example:3773/api/assets/abc/page.html?sig=2", "https://tower.example:3773/", "about:blank", "data:text/html,x")) assertTrue(other, pageLeft(home, other))
    }

    @Test
    fun `a link the page cannot open leaves the page where it is`() {
        for (link in listOf("mailto:sam@example.com", "tel:+4930123", "obsidian://open")) assertTrue(link, pageLeft("https://mac/api/assets/1#t3-theme=x", link))
    }
}
