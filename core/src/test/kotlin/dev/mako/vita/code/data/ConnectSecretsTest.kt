package dev.mako.vita.code.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectSecretsTest {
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
