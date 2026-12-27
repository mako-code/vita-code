package dev.mako.vita.code.thread

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRelayTest {
    private val source = "https://machine.test:4773/api/assets/token.abc/get-weather.html?t3-color-scheme=dark"
    private val page = mcpRelayDocument(source, "camera; clipboard-write", "the-secret", "the</script>proof")

    @Test
    fun `the app's frame gets no origin and only what it declared`() {
        assertTrue(page.contains("""frame.setAttribute("sandbox","allow-scripts allow-forms");"""))
        assertTrue(page.contains("""frame.setAttribute("allow","camera; clipboard-write");"""))
        assertTrue(page.contains("""frame.setAttribute("referrerpolicy","no-referrer");"""))
        for (power in listOf("allow-same-origin", "allow-top-navigation", "allow-popups", "allow-modals", "allow-downloads")) assertFalse(power, page.contains(power))
    }

    @Test
    fun `the frame may show only the app's own document`() {
        assertTrue(page.contains("default-src 'none'"))
        assertTrue(page.contains("frame-src https://machine.test:4773/api/assets/token.abc/get-weather.html\""))
    }

    @Test
    fun `values cannot break out of the script`() {
        assertTrue(page.contains("""proof="the\u003c/script>proof""""))
        assertEquals(1, Regex("</script>").findAll(page).count())
        assertFalse(page.contains("$"))
    }

    private val origin = "https://abc.invalid"
    private fun read(data: String?, main: Boolean = true, from: String = origin) = readRelayMessage(data, "s", main, from, origin)

    @Test
    fun `only the relay itself is heard`() {
        val good = """{"secret":"s","active":true,"message":{"jsonrpc":"2.0"}}"""
        assertTrue((read(good) as RelayMessage.FromApp).active)
        assertTrue(read(good, from = "$origin/") is RelayMessage.FromApp)
        assertNull(read(good, main = false))
        assertNull(read(good, from = "null"))
        assertNull(read(good, from = "https://abc.invalid.evil.test"))
        assertNull(read(good.replace("\"s\"", "\"t\"")))
        assertNull(read("""{"active":true,"message":{}}"""))
        assertNull(read("""{"secret":"s"}"""))
        assertNull(read("not json"))
        assertNull(read(null))
        assertNull(read("""{"secret":"s","message":"${"x".repeat(2_000_000)}"}"""))
    }

    @Test
    fun `a tap counts only when the relay says so in so many words`() {
        assertFalse((read("""{"secret":"s","active":"true","message":{}}""") as RelayMessage.FromApp).active)
        assertFalse((read("""{"secret":"s","message":{"active":true}}""") as RelayMessage.FromApp).active)
    }

    @Test
    fun `an app cannot speak in the relay's name`() {
        assertEquals(RelayMessage.Navigated, read("""{"secret":"s","stopped":"navigated"}"""))
        assertEquals(RelayMessage.Unlinked, read("""{"secret":"s","stopped":"unlinked"}"""))
        assertTrue(read("""{"secret":"s","active":false,"message":{"stopped":"navigated","secret":"s"}}""") is RelayMessage.FromApp)
    }

    @Test
    fun `an app is as tall as it asks within bounds`() {
        assertEquals(80, mcpInlineHeight(3.0))
        assertEquals(200, mcpInlineHeight(199.6))
        assertEquals(420, mcpInlineHeight(5_000.0))
        assertNull(mcpInlineHeight(Double.NaN))
        assertNull(mcpInlineHeight(Double.POSITIVE_INFINITY))
    }
}
