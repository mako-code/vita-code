package dev.mako.vita.code.thread

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mark beside a tool's line is drawn without a tap, so nobody but the computer is asked for it. */
class ToolMarkTest {
    @Test fun `a tool's mark is fetched only from the computer itself`() {
        val mac = "http://studio.tail1.ts.net:3773"
        assertTrue(ownIcon("http://studio.tail1.ts.net:3773/api/assets/icon.png", mac))
        assertTrue(ownIcon("data:image/png;base64,AAAA", mac))
        val strangers = listOf(
            "http://studio.tail1.ts.net:3774/icon", "https://studio.tail1.ts.net:3773/icon", "http://person@studio.tail1.ts.net:3773/icon",
            "https://www.google.com/s2/favicons?domain=internal.example", "https://tracker.example/i.png?thread=t1", "//tracker.example/i.png",
            "http://studio.tail1.ts.net.evil.example/i.png", "http://studio.tail1.ts.net@evil.example/i.png", "file:///data/data/app/files/vault", "data:text/html,<p>",
        )
        for (url in strangers) assertFalse(url, ownIcon(url, mac))
    }
}
