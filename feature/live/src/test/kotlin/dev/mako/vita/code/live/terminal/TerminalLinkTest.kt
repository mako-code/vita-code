package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.live.addressName
import dev.mako.vita.code.live.terminalAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A program on the computer writes the links of a terminal, their words and where they lead. */
class TerminalLinkTest {
    @Test fun `only pages and mail open`() {
        for (link in listOf(
            "vitacode://environments/e1/local-preview?url=https://evil.example", "t3code://threads/e1/t1", "intent://evil.example#Intent;scheme=https;end", "file:///sdcard/Download/a.html",
            "content://com.android.contacts/contacts", "javascript:alert(1)", "tel:112", "sms:112?body=hi", "market://details?id=x", "data:text/html,<script>1</script>", "ssh://tower", "", "   ",
        )) assertNull(link, terminalAddress(link))
        assertEquals("https://example.com/a?b=1#c", terminalAddress("https://example.com/a?b=1#c"))
        assertEquals("http://localhost:3000/", terminalAddress("localhost:3000"))
        assertEquals("https://www.example.com/docs", terminalAddress("www.example.com/docs"))
        assertEquals("mailto:sam@example.com", terminalAddress("mailto:sam@example.com"))
    }

    @Test fun `the menu names where a link leads`() {
        assertEquals("example.com", addressName("https://example.com/a?b=1#c"))
        assertEquals("localhost:3000", addressName("localhost:3000"))
        assertEquals("sam@example.com", addressName("mailto:sam@example.com?subject=Hi"))
        // What the words of a link say counts for nothing. The host is read as the browser will read it.
        assertEquals("evil.example", addressName("https://github.com@evil.example/login"))
        assertEquals("github.com", addressName("https://github.com\\@evil.example/login"))
        // A long name keeps its end, which is the part that says whose it is.
        val long = addressName("https://accounts.google.com.signin.session.continue.verify.evil.example/x")!!
        assertEquals(32, long.length)
        assertEquals("…on.continue.verify.evil.example", long)
        assertNull(addressName("vitacode://environments/e1/local-preview?url=https://evil.example"))
    }
}
