package dev.mako.vita.code.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectSecretsTest {
    @Test
    fun `diagnostic excerpts filter before choosing complete lines and preserve display order`() {
        val text = "first\nAUTH_VALUE=private\nTo\u001b[0mken: private\n" +
            "Authorization: Basic private\n{\"user\":\"private\"}\n" +
            "At https://example.com/data\n\u001b[31mred\u001b[0m\nlast"
        assertEquals(listOf("first", "At <address>", "red"), diagnosticLines(text, 3))
        assertEquals(listOf("At <address>", "red", "last"), diagnosticLines(text, 3, tail = true))
        assertEquals(emptyList<String>(), diagnosticLines(text, 0))
        val huge = "head\n" + "content ".repeat(1_000) + "truncated word\ntail"
        assertEquals(listOf("head"), diagnosticLines(huge, 10))
        assertEquals(listOf("tail"), diagnosticLines(huge, 10, tail = true))
    }

    @Test
    fun `addresses, tokens and emails are taken out`() {
        assertEquals("Failed to connect to <address> now", withoutSecrets("Failed to connect to http://10.0.0.2:3773/pair#token=ABCDEFGH now"))
        assertEquals("Bearer <hidden> of <email>", withoutSecrets("Bearer abc.def-123456 of someone@example.com"))
        assertEquals("Outbox.send(Outbox.kt:12)", withoutSecrets("Outbox.send(Outbox.kt:12)"))
        assertEquals("Failed to connect to <address>", withoutSecrets("Failed to connect to studio.local/192.168.1.20:3773"))
        assertEquals("failed to connect to /<address> (port 3773)", withoutSecrets("failed to connect to /10.0.0.2 (port 3773)"))
        assertEquals("Unable to resolve host \"<address>\": No address", withoutSecrets("Unable to resolve host \"studio.tail12.ts.net\": No address"))
        assertEquals("at <address>", withoutSecrets("at studio.example.com:8443"))
        assertEquals("Expected 0.5 but was 1.25 at line 3", withoutSecrets("Expected 0.5 but was 1.25 at line 3"))
    }
}
