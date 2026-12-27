package dev.mako.vita.code.connect

import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignInTest {
    @Test
    fun `finds the code people copy and leaves other numbers alone`() {
        assertEquals("424242", codeIn(" 424 242 "))
        assertEquals("424242", codeIn("424242 is your verification code"))
        assertNull(codeIn("Order 123456 has shipped"))
        assertNull(codeIn("Codes 123456 and 654321"))
        assertNull(codeIn("4242424"))
    }

    @Test
    fun `asks oldest first and announces a device once`() {
        val event = """{"type":"snapshot","payload":{"pairingLinks":[
            {"id":"2","createdAt":"2026-01-02T00:00:00.000Z","connectDeviceRequest":{"verificationCode":"BBBB-BBBB"}},
            {"id":"1","createdAt":"2026-01-01T00:00:00.000Z","connectDeviceRequest":{"verificationCode":"AAAA-AAAA","client":{"deviceType":"mobile","browser":"Safari","os":"iOS"}}},
            {"id":"3","createdAt":"2026-01-01T00:00:00.000Z"}],
            "connectDevices":[{"proofKeyThumbprint":"k","verificationCode":"x","approvedAt":"2026-01-05T00:00:00.000Z"}]}}"""
        val access = Access().apply(WireJson.parseToJsonElement(event))
        val asking = askingOf(mapOf("e" to ("Mac" to access)))
        assertEquals(listOf("AAAA-AAAA", "BBBB-BBBB"), asking.map { it.code })
        assertEquals("Safari on iOS", asking.first().device(RuntimeEnvironment.getApplication().resources))
        val hosts = mapOf("a" to ("Mac" to access), "b" to ("Box" to access))
        assertTrue("first look is silent", arrivalsOf(hosts, emptyMap()).devices.isEmpty())
        val later = arrivalsOf(hosts, mapOf("a" to 1L, "b" to 1L))
        assertEquals(1, later.devices.size)
        assertEquals(listOf("Mac", "Box"), later.machines)
        assertTrue(arrivalsOf(hosts, later.seen).devices.isEmpty())
    }
}
